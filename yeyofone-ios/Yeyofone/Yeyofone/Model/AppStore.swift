//
//  AppStore.swift
//  Yeyofone
//
//  Screen state for the whole app, the iOS counterpart of Android's YeyoFoneViewModel.
//  Accounts, contacts and history are stored on the device; registration and calls run on
//  SipEngine (PJSIP through the shared YeyoFone bridge). A demo store with sample data and
//  no engine backs SwiftUI previews and the debug-only -YFScreen launch argument.
//

import Foundation
import AVFoundation
import Observation
import os

/// State changes only; never account secrets. View with Console or `log stream --predicate 'subsystem == "com.yeyofone.app"'`.
nonisolated private let log = Logger(subsystem: "com.yeyofone.app", category: "sip")

enum AppScreen: Equatable {
    /// `messages` is the Chat tab's contact list; picking someone opens `chat`.
    case home, contacts, history, messages, chat, settings
    case dial(destination: String)
    case accounts
    case accountDetail(UUID)
    case accountEditor(UUID?, scanned: ScannedSipAccount? = nil)
    case audioSettings, videoSettings, incomingCallsSettings, languageSettings, recordings
    case advancedSettings, socialSettings, about, licenses
    case appearanceSettings, premium, enterprise, translate
    /// A setting release builds don't offer yet; the value is its (localized) title.
    case unavailable(String)
}

enum Tab: Int, CaseIterable {
    case home, keypad, contacts, calls, chat, settings

    /// Chat isn't implemented, so like Android's release builds the tab only shows in debug builds.
    static var visible: [Tab] {
        #if DEBUG
        allCases
        #else
        allCases.filter { $0 != .chat }
        #endif
    }
}

/// Which page of the in-call flow is showing over the active call.
enum CallPage { case main, options, transfer, keypad, addPerson }

@Observable
final class AppStore {
    var screen: AppScreen = .home

    var accounts: [SipAccount] = [] {
        didSet {
            save(accounts, to: "accounts")
            voipPush?.bindings.refresh()
            for (id, wake) in pendingWakes where !accounts.contains(where: { $0.id == wake.account && $0.enabled }) {
                endWake(id)
            }
            applyCallWaiting()
        }
    }
    var registration: [UUID: RegistrationState] = [:]
    var preferences: [UUID: AccountPreferences] = [:] {
        didSet {
            save(preferences, to: "preferences")
            applyCallWaiting()
        }
    }
    var contacts: [Contact] = [] {
        didSet { save(contacts, to: "contacts") }
    }
    var history: [CallLog] = [] {
        didSet { save(history, to: "history") }
    }
    /// Call forwarding per account, exactly as the relay last confirmed it; never what was typed.
    var forwarding: [UUID: ForwardingState] = [:] {
        didSet { save(forwarding, to: "forwarding") }
    }
    /// Accounts with a relay credential in the Keychain (it authorizes forwarding changes).
    private(set) var relayCredentialAccounts: Set<UUID> = []

    var activeCall: CallSession? {
        didSet {
            if activeCall == nil { remoteRoster = nil; conferenceLeft = []; endingAllCalls = false }
            #if DEBUG
            if (activeCall == nil) != (oldValue == nil) { updateLevelLogging() }
            #endif
        }
    }
    /// The conference someone else organised that this phone is part of, as its organiser shared it.
    var remoteRoster: ConferenceRoster?
    /// The organiser of a conference I left, so the ended-call screen can offer to rejoin it.
    var leftConferenceHost: String?
    /// People who hung up during my conference: still shown, as "Left", and let back in if they call.
    var conferenceLeft: [RosterMember] = [] {
        didSet {
            guard conferenceLeft != oldValue else { return }
            updateSpeakerDetection()
            scheduleRosterShare()
            // The engine answers 486 Busy to calls during a call; let the people who left ring through.
            engine?.setBusyCallers(conferenceLeft.map(\.ext))
        }
    }
    /// I hung up the whole call, so legs ending now are not people leaving the conference.
    private var endingAllCalls = false
    /// The conference screen stays up while two people are merged, or while someone who left can still rejoin.
    var inConference: Bool { conferenceMerged || (activeCall != nil && !conferenceLeft.isEmpty) }
    /// Extensions already sent the current roster, so they can be told when the conference ends.
    private var rosterRecipients: Set<String> = []
    private var rosterTask: Task<Void, Never>?
    /// A call on another device of the account that can be continued here ("Continue call on this device?").
    var handoffOffer: HandoffOffer?
    var incomingCall: CallSession?
    /// Call waiting: the call put on hold when a waiting call was answered. Swap brings it back.
    var heldCall: CallSession?
    var consultationCall: CallSession? {
        // The conference is over once the second leg is gone.
        didSet {
            if consultationCall == nil { conferenceMerged = false; addingPerson = false }
            scheduleRosterShare()
        }
    }
    /// The active call and the consultation call have been merged into a three-way conference.
    var conferenceMerged = false {
        didSet { if conferenceMerged != oldValue { updateSpeakerDetection(); scheduleRosterShare() } }
    }
    /// Who is talking in the conference: "you", "first" (the original caller) and/or "second".
    var speaking: Set<String> = []
    private var speakerTask: Task<Void, Never>?
    /// Someone is being added to the call: they are dialled while the call carries on and join once they answer.
    var addingPerson = false
    private var mergeInFlight = false
    var callPage: CallPage = .main
    var endedSummary: CallSummary?
    /// The AI assistant's notes for the call in `endedSummary`, once it has started on them.
    var endedNotes: NotesState?
    /// A short message shown over the current screen, such as a failed call.
    var notice: String?
    /// The Team room video conference preview, shown over everything except calls.
    var teamRoomOpen = false

    var availableRoutes: [AudioRoute] = [.earpiece, .speaker]
    var selectedRoute: AudioRoute = .earpiece {
        didSet {
            guard !refreshingAudioRoutes, engine != nil, activeCall != nil else { return }
            do {
                try AudioController.select(selectedRoute)
            } catch {
                log.error("Audio route selection failed: \(error.localizedDescription)")
                notice = String(localized: "The audio device could not be selected. Check that it is connected.")
            }
            refreshAudioRoutes()
        }
    }

    /// Empty until a conversation is opened from the contact list or a call summary.
    var chatContactName = ""
    var chatContactNumber = ""
    /// Every conversation this session, keyed by the contact's number.
    var chatConversations: [String: [ChatMessage]] = [:]
    var chatContactOnline = false
    var chatMessages: [ChatMessage] = []
    var contactTyping = false

    @ObservationIgnored private let persists: Bool
    @ObservationIgnored private var engine: SipEngine?
    @ObservationIgnored private var accountTokens: [UUID: UInt64] = [:]
    @ObservationIgnored private var nextAccountToken: UInt64 = 1
    @ObservationIgnored private var nextCallToken: UInt64 = 1
    @ObservationIgnored private var finishedCalls: Set<UInt64> = []
    @ObservationIgnored private var pendingTransfers: Set<UInt64> = []
    @ObservationIgnored private var retries: [UUID: Task<Void, Never>] = [:]
    @ObservationIgnored private var voipPush: VoIPPushClient?
    private struct PendingWake {
        let account: UUID
        let call: CallSession
        var timeout: Task<Void, Never>?
        var stateCheck: Task<Void, Never>?
        var answer: ((Bool) -> Void)?
    }
    @ObservationIgnored private var pendingWakes: [UUID: PendingWake] = [:]
    @ObservationIgnored private var callKit: CallKitController?
    // Call handoff (see CallHandoff): this launch's device id, the call being announced to the
    // account's other devices, and the latest engine view of each call.
    @ObservationIgnored private let handoffDevice = "ios-\(UUID().uuidString)"
    @ObservationIgnored private var announced: (token: UInt64, account: UInt64, callId: String)?
    @ObservationIgnored private var announceTask: Task<Void, Never>?
    @ObservationIgnored private var engineCalls: [UInt64: EngineCall] = [:]
    @ObservationIgnored private var handoffOffers: [String: HandoffOffer] = [:]
    @ObservationIgnored private var dismissedOffers: Set<String> = []
    @ObservationIgnored private var offerExpiry: Task<Void, Never>?
    /// True while a call that CallKit doesn't manage has activated the audio session itself.
    @ObservationIgnored private var ownsAudioSession = false
    @ObservationIgnored private var refreshingAudioRoutes = false
    @ObservationIgnored private var audioRouteTask: Task<Void, Never>?
    /// Tells the engine when the device changes network, so registrations and calls follow (M08).
    @ObservationIgnored private var networkMonitor: NetworkChangeMonitor?

    init(demo: Bool = false) {
        persists = !demo
        if demo {
            accounts = SampleData.accounts
            contacts = SampleData.contacts
            history = SampleData.history
            for account in accounts {
                registration[account.id] = account.enabled ? .registered : .notRegistered
            }
            return
        }
        accounts = LocalStore.load([SipAccount].self, from: "accounts") ?? []
        preferences = LocalStore.load([UUID: AccountPreferences].self, from: "preferences") ?? [:]
        contacts = LocalStore.load([Contact].self, from: "contacts") ?? []
        history = LocalStore.load([CallLog].self, from: "history") ?? []
        forwarding = LocalStore.load([UUID: ForwardingState].self, from: "forwarding") ?? [:]
        relayCredentialAccounts = Set(accounts.map(\.id).filter { relayCredential(for: $0) != nil })
        startEngine()
        audioRouteTask = Task { [weak self] in
            for await _ in NotificationCenter.default.notifications(named: AVAudioSession.routeChangeNotification) {
                guard !Task.isCancelled else { break }
                self?.refreshAudioRoutes()
            }
        }
        refreshAudioRoutes()
    }

    deinit {
        audioRouteTask?.cancel()
        networkMonitor?.cancel()
    }

    var selectedOutgoingAccountID: UUID?
    var outgoingAccount: SipAccount? {
        if let id = selectedOutgoingAccountID {
            return accounts.first { $0.id == id && $0.enabled }
        }
        return accounts.first { $0.enabled && accountTokens[$0.id] != nil }
    }

    var primaryAccount: SipAccount? { accounts.first }

    var isPrimaryRegistered: Bool {
        primaryAccount.map { registration[$0.id] == .registered } ?? false
    }

    var selectedTab: Tab? {
        switch screen {
        case .home: .home
        case .dial: .keypad
        case .contacts: .contacts
        case .history: .calls
        case .messages, .chat: .chat
        case .settings, .accounts: .settings
        default: nil
        }
    }

    func select(_ tab: Tab) {
        switch tab {
        case .home: screen = .home
        case .keypad: screen = .dial(destination: "")
        case .contacts: screen = .contacts
        case .calls: screen = .history
        case .chat: screen = .messages
        case .settings: screen = .settings
        }
    }

    // MARK: Accounts

    func preferences(for id: UUID) -> AccountPreferences { preferences[id] ?? AccountPreferences() }

    func setPreferences(_ value: AccountPreferences, for id: UUID) { preferences[id] = value }

    func setEnabled(_ id: UUID, _ enabled: Bool) {
        guard let index = accounts.firstIndex(where: { $0.id == id }) else { return }
        if !enabled, let credential = relayCredential(for: id) { voipPush?.bindings.revoke(id, credential: credential) }
        accounts[index].enabled = enabled
        if enabled {
            register(id)
        } else {
            retries.removeValue(forKey: id)?.cancel()
            if let token = accountTokens[id] {
                if [activeCall, heldCall, consultationCall, incomingCall].contains(where: { $0?.accountToken == token }) {
                    engine?.register(token: token, renew: false)
                } else {
                    removeFromEngine(id)
                }
            }
            registration[id] = .notRegistered
        }
    }

    /// Sends a fresh REGISTER, adding the account to the engine first if needed.
    func register(_ id: UUID) {
        guard let account = accounts.first(where: { $0.id == id }), account.enabled else { return }
        guard engine != nil else { return }
        if let token = accountTokens[id] {
            registration[id] = .registering
            engine?.register(token: token, renew: true)
        } else {
            addToEngine(account)
        }
    }

    /// Saves the account; a non-empty `password` replaces the stored one.
    @discardableResult
    func save(_ account: SipAccount, password: String?, turnPassword: String? = nil) -> Bool {
        let network: AccountNetworkSettings
        do { network = try AccountNetworkSettings(account) } catch { notice = error.localizedDescription; return false }
        if let turnPassword, turnPassword.contains("\0") || turnPassword.utf8.count > 4096 {
            notice = AccountNetworkSettings.Invalid.turnCredentials.localizedDescription
            return false
        }
        let previous = accounts.first { $0.id == account.id }
        let previousTurn = PasswordStore.password(for: account.id, kind: .relay(for: account))
        let replacingTurn = !(turnPassword ?? "").isEmpty && !network.turn.isEmpty
        if !network.turn.isEmpty && !replacingTurn {
            guard previousTurn?.isEmpty == false else {
                notice = AccountNetworkSettings.Invalid.turnCredentials.localizedDescription
                return false
            }
        }
        if replacingTurn, let turnPassword, !PasswordStore.setPassword(turnPassword, for: account.id, kind: .relay(for: account)) {
            notice = String(localized: "Could not save the TURN password in Keychain.")
            return false
        }
        if let password, !password.isEmpty, !PasswordStore.setPassword(password, for: account.id) {
            if replacingTurn {
                if let previousTurn { PasswordStore.setPassword(previousTurn, for: account.id, kind: .relay(for: account)) }
                else { PasswordStore.deletePassword(for: account.id, kind: .relay(for: account)) }
            }
            notice = String(localized: "Could not save the SIP password in Keychain.")
            return false
        }
        if let index = accounts.firstIndex(where: { $0.id == account.id }) {
            if (!account.enabled || accounts[index].username != account.username), let credential = relayCredential(for: account.id) {
                voipPush?.bindings.revoke(account.id, credential: credential)
            }
            accounts[index] = account
        } else {
            accounts.append(account)
        }
        removeFromEngine(account.id)
        if let previous, !previous.turnServer.isEmpty,
           PasswordStore.Kind.relay(for: previous) != .relay(for: account) {
            PasswordStore.deletePassword(for: previous.id, kind: .relay(for: previous))
        }
        if account.enabled { addToEngine(account) } else { registration[account.id] = .notRegistered }
        return true
    }

    func deleteAccount(_ id: UUID) {
        removeFromEngine(id)
        PasswordStore.deletePassword(for: id)
        if let account = accounts.first(where: { $0.id == id }) {
            PasswordStore.deletePassword(for: id, kind: .relay(for: account))
        }
        removeRelayCredential(for: id)
        accounts.removeAll { $0.id == id }
        registration[id] = nil
        preferences[id] = nil
        screen = .accounts
    }

    // MARK: Call forwarding

    /// Whether this build has a relay to save forwarding through.
    var forwardingAvailable: Bool { ForwardingRelay.isConfigured }

    func forwardingState(for id: UUID) -> ForwardingState? { forwarding[id] }

    func hasRelayCredential(_ id: UUID) -> Bool { relayCredentialAccounts.contains(id) }

    func relayCredentialScope(for id: UUID) -> (tenant: String, device: String)? {
        relayCredential(for: id).map { ($0.tenant, $0.device) }
    }

    private func relayCredential(for id: UUID) -> RelayCredential? {
        guard let account = accounts.first(where: { $0.id == id }),
              let json = PasswordStore.password(for: id, kind: .relayCredential) else { return nil }
        return try? RelayCredential.parse(json, sipUsername: account.username)
    }

    /// Checks and stores an operator-issued relay credential, then reads the account's forwarding.
    /// Returns a message to show when the credential can't be used.
    func importRelayCredential(_ json: String, for id: UUID) -> String? {
        guard let account = accounts.first(where: { $0.id == id }) else { return nil }
        do {
            _ = try RelayCredential.parse(json, sipUsername: account.username)
        } catch let problem as RelayCredential.Problem {
            return problem.message
        } catch {
            return RelayCredential.Problem.notJSON.message
        }
        let trimmed = json.trimmingCharacters(in: .whitespacesAndNewlines)
        guard PasswordStore.setPassword(trimmed, for: id, kind: .relayCredential) else {
            return String(localized: "Could not save the credential in Keychain.")
        }
        relayCredentialAccounts.insert(id)
        voipPush?.bindings.refresh()
        forwarding[id] = nil
        Task { await refreshForwarding(id) }
        return nil
    }

    func removeRelayCredential(for id: UUID) {
        if let credential = relayCredential(for: id) { voipPush?.bindings.revoke(id, credential: credential) }
        PasswordStore.deletePassword(for: id, kind: .relayCredential)
        relayCredentialAccounts.remove(id)
        for (key, wake) in pendingWakes where wake.account == id { endWake(key) }
        voipPush?.bindings.refresh()
        forwarding[id] = nil
    }

    /// Reads the account's forwarding from the relay. The cached state is kept when the relay
    /// can't be reached, and cleared when it no longer accepts the credential.
    @discardableResult
    func refreshForwarding(_ id: UUID) async -> ForwardingResult {
        let result = await ForwardingRelay.get(relayCredential(for: id))
        apply(result, to: id)
        return result
    }

    /// Saves forwarding through the relay; the shown state changes only once the relay confirms it.
    func setForwarding(_ state: ForwardingState, for id: UUID) async -> ForwardingResult {
        let result = await ForwardingRelay.set(state, relayCredential(for: id))
        apply(result, to: id)
        return result
    }

    private func apply(_ result: ForwardingResult, to id: UUID) {
        switch result {
        case let .success(state): forwarding[id] = state
        case .rejected, .notFound, .notConfigured: forwarding[id] = nil
        case .invalid, .failed: break
        }
        log.info("Forwarding for account \(id): \(result.kind)")
    }

    /// Registration can lapse while iOS suspends the app, so refresh it when the app comes back.
    func refreshRegistrations() {
        for account in accounts where account.enabled { register(account.id) }
        // Forwarding may have changed on the phone system or another device while the app was away.
        if forwardingAvailable {
            for id in relayCredentialAccounts { Task { await refreshForwarding(id) } }
        }
    }

    private func addToEngine(_ account: SipAccount) {
        guard let engine else { return }
        guard let password = PasswordStore.password(for: account.id) else {
            registration[account.id] = .failed
            return
        }
        let network: AccountNetworkSettings
        do { network = try AccountNetworkSettings(account) } catch {
            registration[account.id] = .failed
            notice = error.localizedDescription
            return
        }
        let turnPassword = network.turn.isEmpty ? "" : PasswordStore.password(for: account.id, kind: .relay(for: account))
        guard let turnPassword, network.turn.isEmpty || !turnPassword.isEmpty else {
            registration[account.id] = .failed
            notice = AccountNetworkSettings.Invalid.turnCredentials.localizedDescription
            return
        }
        let token = nextAccountToken
        nextAccountToken += 1
        accountTokens[account.id] = token
        registration[account.id] = .registering
        engine.addAccount(
            token: token, username: account.username, authenticationUsername: account.authenticationUsername,
            host: account.domain, password: password,
            port: account.port, transport: account.transport, requireSRTP: account.srtpEnabled, network: network,
            expiry: account.registrationExpirySeconds, ice: account.iceEnabled, turnPassword: turnPassword
        ) { [weak self] code in
            guard let self, accountTokens[account.id] == token else { return }
            log.info("Account \(token) added to engine: \(code)")
            if code == 0 {
                self.engine?.register(token: token, renew: true)
            } else {
                accountTokens[account.id] = nil
                registration[account.id] = .failed
                if code == -12 {
                    notice = String(localized: "Enabled accounts must use the same STUN server on this device.")
                }
            }
        }
    }

    private func removeFromEngine(_ id: UUID) {
        retries.removeValue(forKey: id)?.cancel()
        guard let token = accountTokens.removeValue(forKey: id) else { return }
        engine?.removeAccount(token: token)
    }

    private func scheduleRetry(_ id: UUID) {
        guard retries[id] == nil else { return }
        retries[id] = Task { [weak self] in
            try? await Task.sleep(for: .seconds(30))
            guard let self, !Task.isCancelled else { return }
            retries[id] = nil
            if registration[id] == .failed { register(id) }
        }
    }

    // MARK: Contacts

    func saveContact(_ contact: Contact) {
        if let index = contacts.firstIndex(where: { $0.id == contact.id }) {
            contacts[index] = contact
        } else {
            contacts.append(contact)
        }
    }

    func deleteContact(_ id: UUID) { contacts.removeAll { $0.id == id } }

    func toggleFavorite(_ id: UUID) {
        guard let index = contacts.firstIndex(where: { $0.id == id }) else { return }
        contacts[index].favorite.toggle()
    }

    func contactName(for number: String) -> String? {
        contacts.first { $0.number == number }?.displayName
    }

    // MARK: Calls

    func startCall(to destination: String) {
        let number = destination.trimmingCharacters(in: .whitespaces)
        guard !number.isEmpty, activeCall == nil, incomingCall == nil, let engine else { return }
        guard let account = outgoingAccount, let accountToken = accountTokens[account.id] else {
            notice = String(localized: "Add a SIP account to make calls")
            return
        }
        guard let uri = sipUri(number, account: account) else { return }
        Task {
            guard await AudioController.requestMicrophone() else {
                notice = String(localized: "Microphone permission is required to place a call")
                return
            }
            guard activeCall == nil, incomingCall == nil, accountTokens[account.id] == accountToken else { return }
            let token = newCallToken()
            activeCall = CallSession(token: token, accountToken: accountToken, remoteName: contactName(for: number) ?? number,
                                     remoteNumber: number, direction: .outgoing, state: .calling)
            callPage = .main
            do {
                try AudioController.activateSession()
            } catch {
                activeCall = nil
                log.error("Audio session activation failed: \(error.localizedDescription)")
                notice = String(localized: "Call audio could not start. Check your audio device.")
                return
            }
            ownsAudioSession = true
            prepareAudioRoutes()
            engine.startCall(account: accountToken, token: token, uri: uri) { [weak self] code in
                log.info("Call \(token) start: \(code)")
                guard let self, code != 0, activeCall?.token == token else { return }
                activeCall = nil
                notice = String(localized: "Call failed")
            }
        }
    }

    // The in-app buttons below route through CallKit for calls it manages, so the system UI stays in
    // step; CallKit then calls back into the matching answer/end/mute/hold implementation.

    func acceptIncoming() {
        guard let call = incomingCall else { return }
        if let callKit, callKit.isManaged(call.id) {
            callKit.requestAnswer(call.id)
        } else {
            answerIncoming(id: call.id) { _ in }
        }
    }

    func declineIncoming() {
        guard let call = incomingCall else { return }
        if let callKit, callKit.isManaged(call.id) {
            callKit.requestEnd(call.id)
        } else {
            rejectIncoming(call)
        }
    }

    func endCall() {
        guard let call = activeCall else { return }
        if let callKit, callKit.isManaged(call.id) {
            callKit.requestEnd(call.id)
        } else {
            hangUpActive()
        }
    }

    func setMuted(_ muted: Bool) {
        guard let call = activeCall else { return }
        if let callKit, callKit.isManaged(call.id) {
            callKit.requestMute(call.id, muted)
        } else {
            applyMute(id: call.id, muted)
        }
    }

    func setHeld(_ held: Bool) {
        guard let call = activeCall else { return }
        if let callKit, callKit.isManaged(call.id) {
            callKit.requestHold(call.id, held)
        } else {
            applyHold(id: call.id, held) { _ in }
        }
    }

    private func answerIncoming(id: UUID, completion: @escaping (Bool) -> Void) {
        if pendingWakes[id] != nil {
            pendingWakes[id]?.answer?(false)
            pendingWakes[id]?.answer = completion
            return
        }
        guard let call = incomingCall, call.id == id else {
            completion(false)
            return
        }
        guard let engine else {
            incomingCall = nil
            activeCall = CallSession(remoteName: call.remoteName, remoteNumber: call.remoteNumber,
                                     direction: .incoming, state: .connected, connectedAt: Date())
            completion(true)
            return
        }
        let viaCallKit = callKit?.isManaged(id) == true
        Task {
            guard await AudioController.requestMicrophone() else {
                notice = String(localized: "Microphone permission is required to place a call")
                completion(false)
                return
            }
            guard incomingCall?.token == call.token else {
                completion(false)
                return
            }
            incomingCall = nil
            var answered = call
            answered.state = .connecting
            // Call waiting: the current call goes on hold (unless it is already ending) and waits in heldCall.
            if let current = activeCall {
                if !current.held, !endingAllCalls { requestHold(current, true) }
                heldCall = activeCall
                endingAllCalls = false
                callPage = .main
            }
            activeCall = answered
            callPage = .main
            if !viaCallKit {
                do {
                    try AudioController.activateSession()
                } catch {
                    incomingCall = call
                    activeCall = nil
                    log.error("Audio session activation failed: \(error.localizedDescription)")
                    notice = String(localized: "Call audio could not start. Check your audio device.")
                    completion(false)
                    return
                }
                ownsAudioSession = true
            }
            prepareAudioRoutes()
            engine.answer(token: call.token, deferAudio: viaCallKit) { [weak self] code in
                log.info("Call \(call.token) answer: \(code)")
                if code != 0 { self?.notice = String(localized: "Call failed") }
                completion(code == 0)
            }
        }
    }

    private func rejectIncoming(_ call: CallSession) {
        incomingCall = nil
        finishedCalls.insert(call.token)
        engine?.reject(token: call.token)
        finish(call)
    }

    /// End requested by CallKit: from the system UI, or our own end transaction.
    private func endFromSystem(_ id: UUID) {
        if pendingWakes[id] != nil { endWake(id); return }
        if let call = incomingCall, call.id == id {
            rejectIncoming(call)
        } else if activeCall?.id == id {
            hangUpActive()
        } else if let held = heldCall, held.id == id {
            engine?.hangup(token: held.token)
        }
    }

    private func applyMute(id: UUID, _ muted: Bool) {
        guard let call = activeCall, call.id == id else { return }
        activeCall?.muted = muted
        engine?.mute(token: call.token, muted: muted)
    }

    private func applyHold(id: UUID, _ held: Bool, completion: @escaping (Bool) -> Void) {
        if var waiting = heldCall, waiting.id == id {
            waiting.held = held
            if waiting.connectedAt != nil { waiting.state = held ? .held : .connected }
            if !held, let current = activeCall {
                // Taking the held call off hold brings it to the front (the current call is held by now).
                heldCall = current
                activeCall = waiting
            } else {
                heldCall = waiting
            }
            guard let engine else { return completion(true) }
            engine.hold(token: waiting.token, held: held) { code in completion(code == 0) }
            return
        }
        guard var call = activeCall, call.id == id else {
            completion(false)
            return
        }
        call.held = held
        if call.connectedAt != nil { call.state = held ? .held : .connected }
        activeCall = call
        guard let engine else {
            completion(true)
            return
        }
        // The engine refuses while a transfer or another hold is in progress; its next snapshot restores the state.
        engine.hold(token: call.token, held: held) { code in completion(code == 0) }
    }

    /// CallKit reset (for example the system's call service restarted): end everything.
    private func endAllCalls() {
        if let call = incomingCall { rejectIncoming(call) }
        if activeCall != nil { hangUpActive() }
    }

    private func hangUpActive() {
        guard let call = activeCall else { return }
        guard let engine, call.token != 0 else {
            activeCall = nil
            consultationCall = nil
            callPage = .main
            finish(call)
            return
        }
        endingAllCalls = true
        if let consultation = consultationCall { engine.hangup(token: consultation.token) }
        if call.recording { engine.recordStop(token: call.token) }
        engine.hangup(token: call.token)
    }

    /// Starts or stops recording the active call to Documents/recordings (a WAV named for the other party).
    func setRecording(_ on: Bool) {
        guard let engine, let call = activeCall, call.token != 0, call.recording != on else { return }
        if on {
            try? FileManager.default.createDirectory(at: SavedRecording.folder, withIntermediateDirectories: true)
            let file = SavedRecording.newFile(for: call.remoteName)
            engine.recordStart(token: call.token, path: file.path) { [weak self] code in
                if code == 0 {
                    self?.activeCall?.recording = true
                    self?.activeCall?.recordingURL = file
                }
            }
        } else {
            engine.recordStop(token: call.token)
            activeCall?.recording = false
        }
    }

    /// Turns the AI assistant on or off for the active call. It records the call (unless it already
    /// is) and, once the call ends, makes the notes on this iPhone.
    func setAssistant(_ on: Bool) {
        guard let call = activeCall, call.token != 0, call.assistant != on else { return }
        guard on else {
            activeCall?.assistant = false
            return
        }
        Task { @MainActor in
            guard await CallNotesService.requestAuthorization() else {
                notice = String(localized: "Speech recognition is turned off for YeyoFone in Settings.")
                return
            }
            guard activeCall?.id == call.id else { return }
            activeCall?.assistant = true
            if !(activeCall?.recording ?? false) { setRecording(true) }
        }
    }

    func sendDtmf(_ digit: String) {
        guard let call = activeCall, let character = digit.first else { return }
        engine?.sendDtmf(token: call.token, digit: character)
    }

    func blindTransfer(to destination: String) {
        let number = destination.trimmingCharacters(in: .whitespaces)
        guard !number.isEmpty, let call = activeCall else { return }
        guard let engine else { endCall(); return }
        guard let account = accountForCall(call), let uri = sipUri(number, account: account, forTransfer: true) else { return }
        callPage = .main
        pendingTransfers.insert(call.token)
        engine.transfer(token: call.token, uri: uri) { [weak self] code in
            guard let self, code != 0 else { return }
            pendingTransfers.remove(call.token)
            notice = String(localized: "Transfer failed")
        }
    }

    func startConsultation(to destination: String, keepingCallLive: Bool = false) {
        let number = destination.trimmingCharacters(in: .whitespaces)
        guard !number.isEmpty, let original = activeCall, consultationCall == nil else { return }
        guard let engine else {
            consultationCall = CallSession(remoteName: contactName(for: number) ?? number, remoteNumber: number,
                                           direction: .outgoing, state: .connected, connectedAt: Date())
            return
        }
        guard let account = accountForCall(original), let uri = sipUri(number, account: account) else { return }
        let accountToken = original.accountToken
        let token = newCallToken()
        consultationCall = CallSession(token: token, accountToken: accountToken, remoteName: contactName(for: number) ?? number,
                                       remoteNumber: number, direction: .outgoing, state: .calling)
        engine.startCall(account: accountToken, token: token, uri: uri, keepingCallLive: keepingCallLive) { [weak self] code in
            guard let self, code != 0, consultationCall?.token == token else { return }
            consultationCall = nil
            notice = String(localized: "Call failed")
        }
    }

    func completeTransfer() {
        guard let call = activeCall, let consultation = consultationCall else { return }
        guard let engine else {
            endCall()
            return
        }
        pendingTransfers.insert(call.token)
        engine.transfer(token: call.token, uri: nil, consultation: consultation.token) { [weak self] code in
            guard let self, code != 0 else { return }
            pendingTransfers.remove(call.token)
            notice = String(localized: "Transfer failed")
        }
    }

    #if DEBUG
    private var levelLogTask: Task<Void, Never>?

    /// Debug only: while a call is up, prints this phone's microphone level and the level of the
    /// incoming voice twice a second (0-255), to see whether the microphone is being captured.
    private func updateLevelLogging() {
        levelLogTask?.cancel()
        guard activeCall != nil, let engine else { return }
        levelLogTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self, let call = activeCall, call.token != 0 else { return }
                let mic = await engine.level(token: 0)
                let remote = await engine.level(token: call.token)
                print("MICLEVEL \(Date().formatted(.dateTime.hour().minute().second())) mic=\(mic) remote=\(remote) muted=\(call.muted) held=\(call.held) route=\(selectedRoute)")
                try? await Task.sleep(for: .milliseconds(500))
            }
        }
    }
    #endif

    /// Picks up the roster an organiser sent this phone; only believed from the person on the call.
    private func receiveRoster(from user: String, data: Data) {
        guard let roster = ConferenceRoster.parse(data), roster.host == user,
              let call = activeCall, call.remoteNumber == user else { return }
        remoteRoster = roster.ended ? nil : roster
    }

    /// Shares who is on the conference with each person on it, after a short pause so quick
    /// changes go out as one message.
    private func scheduleRosterShare() {
        rosterTask?.cancel()
        rosterTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(150))
            guard !Task.isCancelled else { return }
            self?.shareRoster()
        }
    }

    private func shareRoster() {
        guard let engine, let account = callingAccount, let accountToken = accountTokens[account.id] else { return }
        func send(_ roster: ConferenceRoster, to user: String) {
            if let data = roster.json() { engine.sendPeerMessage(account: accountToken, user: user, body: data) }
        }
        guard let first = activeCall, first.token != 0 else {
            rosterRecipients.removeAll()
            return
        }
        let second = consultationCall
        let sharing = conferenceMerged || (addingPerson && second != nil) || !conferenceLeft.isEmpty
        guard sharing else {
            // No conference any more: tell everyone who was told about it.
            let ended = ConferenceRoster(host: account.username, members: [], ended: true)
            rosterRecipients.forEach { send(ended, to: $0) }
            rosterRecipients.removeAll()
            return
        }
        let calling = second.map { !(conferenceMerged || $0.state == .connected) } ?? false
        var members = [
            RosterMember(ext: account.username, name: account.displayName.isEmpty ? account.username : account.displayName, calling: false),
            RosterMember(ext: first.remoteNumber, name: first.remoteName, calling: false),
        ]
        if let second { members.append(RosterMember(ext: second.remoteNumber, name: second.remoteName, calling: calling)) }
        let left = conferenceLeft.filter { gone in !members.contains { $0.ext == gone.ext } }.map {
            RosterMember(ext: $0.ext, name: contactName(for: $0.ext) ?? $0.name, calling: false)
        }
        // Who is talking, as extensions, so people on the conference can light the same rings.
        let talking = speaking.compactMap { id -> String? in
            switch id {
            case "you": return account.username
            case "first": return first.remoteNumber
            case "second": return second?.remoteNumber
            default: return nil
            }
        }
        let roster = ConferenceRoster(host: account.username, members: members, speaking: talking, left: left)
        // The person still being called isn't told yet; they join the conference when they answer.
        var recipients: Set<String> = [first.remoteNumber]
        if let second, !calling { recipients.insert(second.remoteNumber) }
        recipients.forEach { send(roster, to: $0) }
        let ended = ConferenceRoster(host: account.username, members: [], ended: true)
        rosterRecipients.subtracting(recipients).forEach { send(ended, to: $0) }
        rosterRecipients = recipients
    }

    /// While a conference is up, samples each voice's level a few times a second to find who is talking.
    private func updateSpeakerDetection() {
        speakerTask?.cancel()
        speaking = []
        guard inConference, let engine else { return }
        speakerTask = Task { [weak self] in
            var lastLoud: [String: Date] = [:]
            while !Task.isCancelled {
                guard let self else { return }
                var sources: [(String, UInt64)] = []
                if let token = activeCall?.token, token != 0 { sources.append(("first", token)) }
                if let token = consultationCall?.token, token != 0 { sources.append(("second", token)) }
                // Token 0 reads the microphone; skip it while muted so silence isn't shown as speech.
                if !(activeCall?.muted ?? false) { sources.append(("you", 0)) }
                let now = Date()
                for (id, token) in sources where await engine.level(token: token) > 8 { lastLoud[id] = now }
                // Keep the ring on briefly after a voice drops so it doesn't flicker between words.
                let current = Set(lastLoud.filter { now.timeIntervalSince($0.value) < 0.5 }.keys)
                if current != speaking { speaking = current; scheduleRosterShare() }
                try? await Task.sleep(for: .milliseconds(200))
            }
        }
    }

    /// Calls a contact without holding anyone; they are merged into the conference as soon as they answer.
    /// The calling engine joins two other people to you (a three-way call), so only one can be added.
    func addPerson(_ contact: Contact) {
        guard activeCall != nil, consultationCall == nil, !conferenceMerged else { return }
        addingPerson = true
        startConsultation(to: contact.number, keepingCallLive: true)
        if consultationCall == nil { addingPerson = false }
        callPage = .main
    }

    /// Whether the call screen has room for a waiting call: no held or second call, and not in a
    /// conference (where only people rejoining get through).
    private var roomForWaiting: Bool {
        heldCall == nil && consultationCall == nil && !inConference && !addingPerson
    }

    /// Tells the engine whether a waiting call may reach the app at all. The engine's switch is global,
    /// so it stays on while any account wants call waiting; `incomingDecision` then applies the
    /// receiving account's own setting.
    private func applyCallWaiting() {
        engine?.setCallWaiting(accounts.contains { $0.enabled && preferences(for: $0.id).callWaiting })
    }

    /// Applies the receiving account's Allow Incoming, Do Not Disturb, Call Waiting and Auto Answer.
    private func incomingDecision(for call: EngineCall) -> IncomingCallDecision {
        guard let account = accounts.first(where: { accountTokens[$0.id] == call.accountToken }) else {
            return .reject(status: IncomingCallPolicy.busy)
        }
        let otherCalls = [activeCall, heldCall, consultationCall, incomingCall].compactMap { $0 }.count
        return IncomingCallPolicy.decide(preferences(for: account.id), otherCalls: otherCalls, roomForWaiting: roomForWaiting)
    }

    /// Turns away a call the receiving account's preferences block, without ringing; it shows as missed.
    private func turnAway(_ call: EngineCall, number: String, status: Int32) {
        log.info("Call \(call.token) turned away by account preferences (\(status))")
        finishedCalls.insert(call.token)
        engine?.reject(token: call.token, status: status)
        logHistory(CallSession(id: systemID(for: call) ?? UUID(), token: call.token, accountToken: call.accountToken, remoteName: contactName(for: number) ?? number,
                               remoteNumber: number, direction: .incoming, state: .ringing))
    }

    /// Swaps the current call and the held one: the current call goes on hold and the held call resumes.
    func swapCalls() {
        guard let current = activeCall, let waiting = heldCall else { return }
        requestHold(current, true)
        requestHold(waiting, false)
    }

    /// Ends the call that is on hold; the current call carries on.
    func endHeldCall() {
        guard let held = heldCall else { return }
        if let callKit, callKit.isManaged(held.id) { callKit.requestEnd(held.id) } else { engine?.hangup(token: held.token) }
    }

    private func requestHold(_ session: CallSession, _ held: Bool) {
        if let callKit, callKit.isManaged(session.id) { callKit.requestHold(session.id, held) } else { applyHold(id: session.id, held) { _ in } }
    }

    /// Calls someone who left back into the conference; they are merged in as soon as they answer.
    func callBack(_ ext: String) {
        guard activeCall != nil, consultationCall == nil, !conferenceMerged else { return }
        addingPerson = true
        startConsultation(to: ext, keepingCallLive: true)
        if consultationCall == nil { addingPerson = false }
    }

    /// Mutes or unmutes your microphone for everyone in the conference.
    /// This phone's own extension, from the account it calls with.
    var selfExtension: String { callingAccount?.username ?? "" }

    func setConferenceMuted(_ muted: Bool) {
        setMuted(muted)
        if let consultation = consultationCall, consultation.token != 0 {
            engine?.mute(token: consultation.token, muted: muted)
            consultationCall?.muted = muted
        }
    }

    /// Joins the held call and the consultation call into one three-way conference.
    func mergeCalls() {
        guard let call = activeCall, let consultation = consultationCall, consultation.state == .connected,
              !conferenceMerged, !mergeInFlight else { return }
        mergeInFlight = true
        guard let engine else {
            mergeInFlight = false
            conferenceMerged = true
            addingPerson = false
            callPage = .main
            return
        }
        engine.merge(first: call.token, second: consultation.token) { [weak self] code in
            guard let self else { return }
            mergeInFlight = false
            if code == 0 {
                conferenceMerged = true
                addingPerson = false
                conferenceLeft.removeAll { $0.ext == consultation.remoteNumber || $0.ext == call.remoteNumber }
                callPage = .main
                if call.muted { engine.mute(token: consultation.token, muted: true) }
                activeCall?.held = false
                if activeCall?.connectedAt != nil { activeCall?.state = .connected }
            } else {
                notice = String(localized: "Could not merge the calls")
            }
        }
    }

    func returnToCaller() {
        if let consultation = consultationCall { engine?.hangup(token: consultation.token) }
        consultationCall = nil
        setHeld(false)
        callPage = .main
    }

    /// Hangs up on a conference someone else organised, remembering it so I can rejoin.
    func leaveConference() {
        if let call = activeCall, let roster = remoteRoster, roster.host == call.remoteNumber {
            leftConferenceHost = roster.host
        }
        endCall()
    }

    /// Calls the organiser of the conference I left; their phone joins me back in.
    func rejoinConference() {
        guard let host = leftConferenceHost else { return }
        leftConferenceHost = nil
        endedSummary = nil
        startCall(to: host)
    }

    func dismissSummary() {
        leftConferenceHost = nil
        endedSummary = nil
        endedNotes = nil
        screen = .history
    }

    func callAgain() {
        guard let summary = endedSummary else { return }
        leftConferenceHost = nil
        endedSummary = nil
        startCall(to: summary.callerNumber)
    }

    private func accountForCall(_ call: CallSession) -> SipAccount? {
        guard let account = accounts.first(where: { accountTokens[$0.id] == call.accountToken }) else {
            notice = String(localized: "This call’s SIP account is unavailable")
            return nil
        }
        return account
    }

    private var callingAccount: SipAccount? {
        if let activeCall { return accounts.first { accountTokens[$0.id] == activeCall.accountToken } }
        return outgoingAccount
    }

    private func sipUri(_ destination: String, account: SipAccount, forTransfer: Bool = false) -> String? {
        do {
            return try SipDestination.resolve(destination, host: account.domain, port: account.port,
                                              transport: account.transport, forTransfer: forTransfer)
        } catch SipDestination.Failure.differentServer {
            notice = String(localized: "The address must match this account’s SIP server, port and transport.")
        } catch {
            notice = String(localized: "Enter a valid extension or SIP address.")
        }
        return nil
    }

    private func newCallToken() -> UInt64 {
        defer { nextCallToken += 1 }
        return nextCallToken
    }

    private func prepareAudioRoutes() {
        // Preserve the system's headset choice. Assigning .earpiece here used to actively
        // select the built-in microphone every time a call started or was answered.
        refreshAudioRoutes()
    }

    private func refreshAudioRoutes() {
        refreshingAudioRoutes = true
        defer { refreshingAudioRoutes = false }
        availableRoutes = AudioController.availableRoutes()
        selectedRoute = AudioController.currentRoute()
        log.debug("Audio route: \(self.selectedRoute.rawValue, privacy: .public)")
    }

    /// `elsewhere`: the PBX moved the call to another device of the account, or that device answered it.
    private func finish(_ call: CallSession, elsewhere: Bool = false) {
        let answered = call.connectedAt != nil
        if activeCall == nil, incomingCall == nil, consultationCall == nil, heldCall == nil {
            AudioController.resetRoute()
        }
        callKit?.reportEnded(id: call.id, answered: answered, elsewhere: elsewhere)
        if ownsAudioSession, activeCall == nil, incomingCall == nil, heldCall == nil {
            ownsAudioSession = false
            AudioController.deactivateSession()
        }
        let duration = call.connectedAt.map { Date().timeIntervalSince($0) } ?? 0
        logHistory(call, elsewhere: elsewhere)
        // A waiting call that was declined or missed while another call carries on: no summary screen.
        guard activeCall == nil, heldCall == nil else { return }
        guard !elsewhere else {
            notice = String(localized: "Call continued on another device")
            return
        }
        endedNotes = nil
        if call.assistant, let url = call.recordingURL {
            endedNotes = .working
            Task { @MainActor [weak self] in
                let state = await CallNotesService.process(recording: url)
                // Only show the result while the summary it belongs to is still on screen.
                if self?.endedSummary != nil { self?.endedNotes = state }
            }
        }
        endedSummary = CallSummary(
            callerName: call.remoteName,
            callerNumber: call.remoteNumber,
            direction: call.direction,
            wasAnswered: answered,
            duration: duration,
            endedAt: Date()
        )
    }

    /// Adds an ended call to the call history.
    private func logHistory(_ call: CallSession, elsewhere: Bool = false) {
        let wakeIdentity = call.direction == .incoming && (call.id.uuid.6 >> 4) == 8
        if wakeIdentity && history.contains(where: { $0.id == call.id }) { return }
        let answered = call.connectedAt != nil
        let duration = call.connectedAt.map { Date().timeIntervalSince($0) } ?? 0
        let type: CallType = call.direction == .outgoing ? .outgoing : (answered || elsewhere ? .incoming : .missed)
        history.insert(
            CallLog(
                id: wakeIdentity ? call.id : UUID(),
                contactName: call.remoteName,
                number: call.remoteNumber,
                callType: type,
                timestamp: Date(),
                duration: answered ? duration : nil
            ),
            at: 0
        )
    }

    /// Lists someone who hung up during my conference as having left.
    private func markLeft(_ call: CallSession) {
        guard !conferenceLeft.contains(where: { $0.ext == call.remoteNumber }) else { return }
        conferenceLeft.append(RosterMember(ext: call.remoteNumber, name: call.remoteName, calling: false))
    }

    // MARK: Call handoff

    /// Tells the account's other devices about the active call so one of them can take it over.
    private func announce(_ call: EngineCall, force: Bool = false) {
        guard let session = activeCall, session.token == call.token, call.state == InviteState.confirmed,
              let dialog = call.dialog else { return }
        if !force, announced?.token == call.token { return }
        guard let body = CallHandoff.announcement(device: handoffDevice, dialog: dialog, session: session) else { return }
        engine?.sendHandoff(account: call.accountToken, body: body)
        guard announced?.token != call.token else { return }
        announced = (call.token, call.accountToken, dialog.callId)
        announceTask?.cancel()
        announceTask = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: CallHandoff.repeatInterval)
                guard !Task.isCancelled, let self, let current = announced,
                      let latest = engineCalls[current.token] else { return }
                announce(latest, force: true)
            }
        }
    }

    private func stopAnnouncing(_ token: UInt64) {
        guard let current = announced, current.token == token else { return }
        announced = nil
        announceTask?.cancel()
        announceTask = nil
        if let body = CallHandoff.ended(device: handoffDevice, callId: current.callId) {
            engine?.sendHandoff(account: current.account, body: body)
        }
    }

    private func receiveHandoff(account: UInt64, data: Data) {
        guard let message = CallHandoff.decode(data), message.device != handoffDevice else { return }
        switch message.type {
        case "query":
            // Another device just registered and asks for calls it could take over.
            if let current = announced, current.account == account, let latest = engineCalls[current.token] {
                announce(latest, force: true)
            }
        case "call":
            guard let offer = CallHandoff.offer(from: message, account: account) else { return }
            handoffOffers[offer.id] = offer
            refreshHandoffOffer()
        case "ended":
            if let callId = message.callId { handoffOffers[callId] = nil }
            refreshHandoffOffer()
        default:
            break
        }
    }

    /// Shows the newest live offer that wasn't dismissed, and drops offers that stopped being refreshed.
    private func refreshHandoffOffer() {
        let now = Date()
        handoffOffers = handoffOffers.filter { now.timeIntervalSince($0.value.seen) < CallHandoff.offerLifetime }
        let next = handoffOffers.values.filter { !dismissedOffers.contains($0.id) }.max { $0.seen < $1.seen }
        if next?.id != handoffOffer?.id || (next == nil) != (handoffOffer == nil) { handoffOffer = next }
        if handoffOffers.isEmpty {
            offerExpiry?.cancel()
            offerExpiry = nil
        } else if offerExpiry == nil {
            offerExpiry = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(5))
                    guard !Task.isCancelled, let self else { return }
                    refreshHandoffOffer()
                }
            }
        }
    }

    func dismissHandoff() {
        guard let offer = handoffOffer else { return }
        dismissedOffers.insert(offer.id)
        refreshHandoffOffer()
    }

    /// Moves the offered call here with an INVITE that replaces the other device's dialog; the
    /// other party stays connected and the other device's leg ends.
    func continueHandoff() {
        guard let offer = handoffOffer, activeCall == nil, incomingCall == nil, let engine,
              let account = accounts.first(where: { accountTokens[$0.id] == offer.accountToken }) else { return }
        guard let uri = sipUri(offer.remote, account: account) else { return }
        handoffOffers[offer.id] = nil
        refreshHandoffOffer()
        Task {
            guard await AudioController.requestMicrophone() else {
                notice = String(localized: "Microphone permission is required to place a call")
                return
            }
            guard activeCall == nil else { return }
            let token = newCallToken()
            var session = CallSession(token: token, accountToken: offer.accountToken,
                                      remoteName: offer.remoteName ?? contactName(for: offer.remote) ?? offer.remote,
                                      remoteNumber: offer.remote, direction: .outgoing, state: .connecting)
            session.connectedAt = offer.connectedAt
            activeCall = session
            callPage = .main
            do {
                try AudioController.activateSession()
            } catch {
                activeCall = nil
                log.error("Audio session activation failed: \(error.localizedDescription)")
                notice = String(localized: "Call audio could not start. Check your audio device.")
                return
            }
            ownsAudioSession = true
            prepareAudioRoutes()
            engine.startCallReplacing(account: offer.accountToken, token: token, uri: uri,
                                      callId: offer.id, toTag: offer.remoteTag, fromTag: offer.localTag) { [weak self] code in
                log.info("Call \(token) handoff start: \(code)")
                guard let self, code != 0, activeCall?.token == token else { return }
                activeCall = nil
                notice = String(localized: "The call could not be moved to this device.")
            }
        }
    }

    // MARK: Engine

    private func systemID(for call: EngineCall) -> UUID? {
        guard voipPush != nil, call.incoming, let wireID = call.inboundWireID,
              let account = accounts.first(where: { accountTokens[$0.id] == call.accountToken }) else { return nil }
        return VoIPCallWake.systemID(account: account.id, wireID: wireID)
    }

    private func receiveWake(_ payload: [AnyHashable: Any], mustReport: Bool, completion: @escaping () -> Void) {
        guard let callKit else { completion(); return }
        let unknown = String(localized: "Unknown caller")
        guard let wake = VoIPCallWake(payload), accounts.contains(where: { $0.id == wake.account && $0.enabled }),
              let credential = relayCredential(for: wake.account), !history.contains(where: { $0.id == wake.id }) else {
            // A required-to-report delivery can already be expired or address a removed account.
            guard mustReport else { completion(); return }
            let id = VoIPCallWake.identity(in: payload) ?? UUID()
            let live = [incomingCall, activeCall, heldCall, consultationCall].contains { $0?.id == id }
            callKit.reportWake(id: id, mustReport: true, number: unknown, name: unknown) { _ in
                if !live { callKit.reportEnded(id: id, answered: false) }
                completion()
            }
            return
        }
        let id = wake.id
        let known = [incomingCall, activeCall, heldCall, consultationCall].compactMap { $0 }.first { $0.id == id }
        if pendingWakes[id] == nil && known == nil {
            let call = CallSession(id: id, accountToken: accountTokens[wake.account] ?? 0, remoteName: unknown,
                                   remoteNumber: unknown, direction: .incoming, state: .ringing)
            pendingWakes[id] = PendingWake(account: wake.account, call: call)
            let remaining = max(0, wake.deadline.timeIntervalSinceNow)
            pendingWakes[id]?.timeout = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(remaining)) } catch { return }
                self?.endWake(id)
            }
            pendingWakes[id]?.stateCheck = Task { [weak self] in
                while !Task.isCancelled {
                    if await self?.voipPush?.bindings.isTerminal(wake, credential: credential) == true {
                        if !Task.isCancelled { self?.endWake(id) }
                        return
                    }
                    do { try await Task.sleep(for: .seconds(2)) } catch { return }
                }
            }
        }
        callKit.reportWake(id: id, mustReport: mustReport, number: known?.remoteNumber ?? unknown, name: known?.remoteName ?? unknown) {
            [weak self] outcome in
            if outcome != .reported { self?.endWake(id) }
            completion()
        }
        if pendingWakes[id] != nil {
            let otherCalls = [activeCall, heldCall, incomingCall, consultationCall].compactMap { $0 }.count
            let decision = IncomingCallPolicy.decide(preferences(for: wake.account), otherCalls: otherCalls, roomForWaiting: roomForWaiting)
            if case .reject = decision { endWake(id) } else { register(wake.account) }
        }
    }

    @discardableResult private func takeWake(_ id: UUID) -> PendingWake? {
        let wake = pendingWakes.removeValue(forKey: id)
        wake?.timeout?.cancel()
        wake?.stateCheck?.cancel()
        return wake
    }

    private func endWake(_ id: UUID) {
        guard let wake = takeWake(id) else { return }
        wake.answer?(false)
        callKit?.reportEnded(id: id, answered: false)
        logHistory(wake.call)
    }

    private func attachWake(_ session: CallSession, autoAnswer: Bool = false) -> Bool {
        guard let wake = takeWake(session.id) else { return false }
        callKit?.reportIncoming(id: session.id, number: session.remoteNumber, name: session.remoteName) {
            [weak self] outcome in
            guard let self, incomingCall?.id == session.id else { wake.answer?(false); return }
            guard outcome == .reported else {
                wake.answer?(false)
                rejectIncoming(session)
                return
            }
            callKit?.updateCaller(id: session.id, number: session.remoteNumber, name: session.remoteName)
            if let answer = wake.answer { answerIncoming(id: session.id, completion: answer) }
            else if autoAnswer { acceptIncoming() }
        }
        return true
    }

    private func startEngine() {
        let engine = SipEngine(
            onSnapshot: { snapshot in
                Task { @MainActor [weak self] in self?.apply(snapshot) }
            },
            onStartFailure: { code in
                log.error("Engine failed to start: \(code)")
                Task { @MainActor [weak self] in
                    self?.engine = nil
                    self?.notice = String(localized: "The calling engine couldn't start (\(Int(code))).")
                }
            },
            onHandoff: { account, data in
                Task { @MainActor [weak self] in self?.receiveHandoff(account: account, data: data) }
            },
            onPeerMessage: { _, user, data in
                Task { @MainActor [weak self] in self?.receiveRoster(from: user, data: data) }
            }
        )
        self.engine = engine
        engine.start()
        let savedVolume = UserDefaults.standard.object(forKey: "speakerVolume") == nil
            ? 0.7 : UserDefaults.standard.double(forKey: "speakerVolume")
        engine.setCallReceiveGain(Float(0.5 + min(max(savedVolume, 0), 1)))
        applyCallWaiting()
        #if !targetEnvironment(simulator)
        // CallKit rings for incoming calls; the Simulator has no CallKit ringing, so keep the bridge's tone there.
        engine.setRingtone(false)
        #endif
        callKit = CallKitController(handlers: .init(
            answer: { [weak self] id, done in
                guard let self else { return done(false) }
                answerIncoming(id: id, completion: done)
            },
            end: { [weak self] id in self?.endFromSystem(id) },
            mute: { [weak self] id, muted in self?.applyMute(id: id, muted) },
            hold: { [weak self] id, held, done in
                guard let self else { return done(false) }
                applyHold(id: id, held, completion: done)
            },
            dtmf: { [weak self] _, digits in digits.forEach { self?.sendDtmf(String($0)) } },
            audioSession: { [weak self] active in
                log.info("CallKit audio session active: \(active)")
                self?.engine?.audioDevice(open: active) { [weak self] code in
                    guard code != 0 else { return }
                    log.error("Call audio device failed: \(code)")
                    self?.notice = String(localized: "Call audio could not start. Check your audio device.")
                }
                // A CallKit call (say a waiting call) ended while a call CallKit doesn't manage carries on:
                // iOS turned the audio session off, so turn it back on for that call.
                if !active, let self, let call = activeCall, callKit?.isManaged(call.id) != true {
                    try? AudioController.activateSession()
                    ownsAudioSession = true
                    self.engine?.audioDevice(open: true)
                }
                self?.refreshAudioRoutes()
            },
            timeoutWaitingForInvite: { [weak self] id in self?.endWake(id) },
            reset: { [weak self] in
                guard let self else { return }
                for id in Array(pendingWakes.keys) { endWake(id) }
                endAllCalls()
            }
        ))
        voipPush = VoIPPushClient(credentials: { [weak self] in
            guard let self else { return [:] }
            return Dictionary(uniqueKeysWithValues: accounts.filter(\.enabled).compactMap { account in
                self.relayCredential(for: account.id).map { (account.id, $0) }
            })
        }, receive: { [weak self] payload, mustReport, done in
            guard let self else { done(); return }
            receiveWake(payload, mustReport: mustReport, completion: done)
        })
        networkMonitor?.cancel()
        let monitor = NetworkChangeMonitor { Task { @MainActor [weak self] in self?.networkChanged() } }
        monitor.start()
        networkMonitor = monitor
        log.info("Engine started with \(self.accounts.count) account(s)")
        for account in accounts where account.enabled { addToEngine(account) }
    }

    /// The device moved to another network or address: PJSIP restarts its transports, re-registers
    /// each account and re-INVITEs active calls with their new addresses instead of dropping them.
    private func networkChanged() {
        guard let engine else { return }
        log.info("Network changed; handing the IP change to the engine")
        engine.handleIpChange { [weak self] code in
            guard code != 0 else { return }
            log.error("IP change handling failed: \(code)")
            if self?.activeCall != nil {
                self?.notice = String(localized: "The network changed and the call may not recover. Hang up and call again if you can't hear each other.")
            }
        }
    }

    func setSpeakerVolume(_ value: Double) {
        engine?.setCallReceiveGain(Float(0.5 + min(max(value, 0), 1)))
    }

    private func apply(_ snapshot: EngineSnapshot) {
        for (id, token) in accountTokens {
            guard let update = snapshot.registrations[token],
                  let account = accounts.first(where: { $0.id == id }) else { continue }
            let state = Self.registrationState(update, enabled: account.enabled)
            if registration[id] != state {
                // Ask the account's other devices for calls that could be continued here.
                if state == .registered, let body = CallHandoff.query(device: handoffDevice) {
                    engine?.sendHandoff(account: token, body: body)
                }
                log.info("Account \(token): \(String(describing: state)) (status \(update.status), SIP \(update.sipCode), expires \(update.expires)s, failure kind \(update.failureKind))")
                registration[id] = state
            }
            if !account.enabled, state == .notRegistered,
               !snapshot.calls.contains(where: { $0.accountToken == token && $0.state != InviteState.disconnected }) {
                removeFromEngine(id)
            }
            if state == .failed, account.enabled { scheduleRetry(id) }
        }
        engineCalls = Dictionary(snapshot.calls.map { ($0.token, $0) }, uniquingKeysWith: { $1 })
        for call in snapshot.calls { apply(call) }
        finishedCalls.formIntersection(snapshot.calls.map(\.token))
    }

    private func apply(_ call: EngineCall) {
        log.info("Call \(call.token): state \(call.state), SIP \(call.sipCode), incoming \(call.incoming), held \(call.held), media \(call.mediaActive), audio \(call.audioActive), audio error \(call.audioError), transfer pending \(call.transferPending) (\(call.transferCode))")
        if call.state == InviteState.disconnected {
            if !finishedCalls.contains(call.token) {
                finishedCalls.insert(call.token)
                callEnded(call)
            }
            engine?.release(token: call.token)
            return
        }
        let wakeID = systemID(for: call)
        if let wakeID, history.contains(where: { $0.id == wakeID }), !finishedCalls.contains(call.token),
           call.state == InviteState.incoming || call.state == InviteState.early {
            finishedCalls.insert(call.token)
            engine?.reject(token: call.token)
            return
        }
        if pendingTransfers.contains(call.token), !call.transferPending {
            pendingTransfers.remove(call.token)
            if (200..<300).contains(Int(call.transferCode)) {
                // The other party now has the call; end our leg.
                engine?.hangup(token: call.token)
            } else {
                notice = String(localized: "Transfer failed")
            }
        }
        if let current = activeCall, current.token == call.token {
            let updated = Self.merge(current, call)
            if updated != current { activeCall = updated }
            announce(call)
        } else if let current = consultationCall, current.token == call.token {
            let updated = Self.merge(current, call)
            if updated != current {
                consultationCall = updated
                if addingPerson, updated.state == .connected { mergeCalls() }
            }
        } else if let current = heldCall, current.token == call.token {
            let updated = Self.merge(current, call)
            if updated != current { heldCall = updated }
        } else if let current = incomingCall, current.token == call.token {
            let updated = Self.merge(current, call)
            if updated != current { incomingCall = updated }
        } else if call.incoming, incomingCall == nil, activeCall != nil, !finishedCalls.contains(call.token),
                  call.state == InviteState.incoming || call.state == InviteState.early,
                  !(inConference && conferenceLeft.contains { $0.ext == call.caller }) {
            // Call waiting (people rejoining my conference are handled below instead): ring through CallKit (Hold & Accept / End & Accept) when there is room for it.
            let number = call.caller.isEmpty ? String(localized: "Unknown caller") : call.caller
            if case .reject(let status) = incomingDecision(for: call) {
                if let wakeID { endWake(wakeID) }
                turnAway(call, number: number, status: status)
                return
            }
            let session = CallSession(id: wakeID ?? UUID(), token: call.token, accountToken: call.accountToken, remoteName: contactName(for: number) ?? number,
                                      remoteNumber: number, direction: .incoming, state: .ringing)
            incomingCall = session
            if attachWake(session) { return }
            callKit?.reportIncoming(id: session.id, number: number, name: session.remoteName) { [weak self] outcome in
                log.info("Waiting call \(call.token) reported to CallKit: \(String(describing: outcome))")
                guard let self, outcome == .declined, let current = incomingCall, current.id == session.id else { return }
                rejectIncoming(current)
            }
        } else if call.incoming, inConference, consultationCall == nil, !conferenceMerged, !finishedCalls.contains(call.token),
                  call.state == InviteState.incoming || call.state == InviteState.early,
                  conferenceLeft.contains(where: { $0.ext == call.caller }) {
            // Someone who left is calling back: answer and merge them into the conference straight away.
            let session = CallSession(id: wakeID ?? UUID(), token: call.token, accountToken: call.accountToken, remoteName: contactName(for: call.caller) ?? call.caller,
                                      remoteNumber: call.caller, direction: .incoming, state: .connecting)
            addingPerson = true
            consultationCall = session
            if let wake = takeWake(session.id) { wake.answer?(false); callKit?.reportEnded(id: session.id, answered: false) }
            engine?.answer(token: call.token, deferAudio: false) { [weak self] code in
                log.info("Call \(call.token) rejoin answer: \(code)")
                guard let self, code != 0, consultationCall?.token == call.token else { return }
                consultationCall = nil
            }
        } else if call.incoming, incomingCall == nil, activeCall == nil, !finishedCalls.contains(call.token),
                  call.state == InviteState.incoming || call.state == InviteState.early {
            let number = call.caller.isEmpty ? String(localized: "Unknown caller") : call.caller
            let decision = incomingDecision(for: call)
            if case .reject(let status) = decision {
                if let wakeID { endWake(wakeID) }
                turnAway(call, number: number, status: status)
                return
            }
            let session = CallSession(id: wakeID ?? UUID(), token: call.token, accountToken: call.accountToken, remoteName: contactName(for: number) ?? number,
                                      remoteNumber: number, direction: .incoming, state: .ringing)
            incomingCall = session
            if attachWake(session, autoAnswer: decision == .autoAnswer) { return }
            let answer = { [weak self] in
                guard let self, incomingCall?.id == session.id else { return }
                log.info("Call \(call.token) auto-answered")
                acceptIncoming()
            }
            guard let callKit else {
                if decision == .autoAnswer { answer() }
                return
            }
            callKit.reportIncoming(id: session.id, number: number, name: session.remoteName) { [weak self] outcome in
                log.info("Call \(call.token) reported to CallKit: \(String(describing: outcome))")
                guard let self, let current = incomingCall, current.id == session.id else { return }
                if outcome == .declined {
                    rejectIncoming(current)
                } else if decision == .autoAnswer {
                    // Through CallKit when it took the call, so it activates the audio session.
                    answer()
                }
            }
        }
    }

    private func callEnded(_ call: EngineCall) {
        if let id = systemID(for: call) { endWake(id) }
        pendingTransfers.remove(call.token)
        stopAnnouncing(call.token)
        if let held = heldCall, held.token == call.token {
            heldCall = nil
            callKit?.reportEnded(id: held.id, answered: held.connectedAt != nil)
            logHistory(held)
            return
        }
        if let session = activeCall, session.token == call.token, consultationCall == nil, let held = heldCall {
            // Call waiting: the current call ended, so the held call comes to the front (still on hold until resumed).
            callKit?.reportEnded(id: session.id, answered: session.connectedAt != nil)
            logHistory(session)
            heldCall = nil
            activeCall = held
            endingAllCalls = false
            callPage = .main
            return
        }
        if let consultation = consultationCall, consultation.token == call.token {
            // In a conference, someone who hangs up stays on the screen as "Left" and can rejoin.
            if conferenceMerged, !endingAllCalls { markLeft(consultation) }
            // The original caller stays on hold until the user returns to them.
            consultationCall = nil
            return
        }
        if let session = activeCall, session.token == call.token, conferenceMerged, !endingAllCalls,
           let consultation = consultationCall, consultation.state == .connected {
            // The first person left but the conference carries on with the second: they take over the
            // screen, keeping the system call's id so CallKit (and the call audio) isn't ended.
            markLeft(session)
            var promoted = consultation
            promoted.id = session.id
            promoted.muted = session.muted
            activeCall = promoted
            consultationCall = nil
            logHistory(session)
            return
        }
        if let session = activeCall, session.token == call.token {
            activeCall = nil
            callPage = .main
            if let consultation = consultationCall {
                engine?.hangup(token: consultation.token)
                consultationCall = nil
            }
            finish(session, elsewhere: call.endedElsewhere)
        } else if let session = incomingCall, session.token == call.token {
            incomingCall = nil
            finish(session, elsewhere: call.endedElsewhere)
        }
    }

    private static func merge(_ session: CallSession, _ call: EngineCall) -> CallSession {
        var session = session
        session.muted = call.muted
        session.held = call.held
        switch call.state {
        case InviteState.calling:
            session.state = .calling
        case InviteState.incoming, InviteState.early:
            session.state = .ringing
        case InviteState.connecting:
            session.state = .connecting
        case InviteState.confirmed:
            session.state = call.held ? .held : .connected
            if session.connectedAt == nil {
                session.connectedAt = Date().addingTimeInterval(-Double(call.connectedMilliseconds) / 1000)
            }
        default:
            break
        }
        return session
    }

    private static func registrationState(_ update: EngineRegistration, enabled: Bool) -> RegistrationState {
        switch update.phase {
        case 1:
            return update.renew ? .registering : .unregistering
        case 2:
            if update.status == 0, (200..<300).contains(Int(update.sipCode)) {
                return update.expires > 0 ? .registered : .notRegistered
            }
            return enabled ? .failed : .notRegistered
        default:
            return enabled ? .registering : .notRegistered
        }
    }

    private func save<Value: Encodable>(_ value: Value, to name: String) {
        if persists { LocalStore.save(value, to: name) }
    }

    #if DEBUG
    /// Opens a screen directly for screenshots; only used with the demo store.
    func openForDebugging(_ name: String) {
        switch name {
        case "keypad": screen = .dial(destination: "1001")
        case "contacts": screen = .contacts
        case "history": screen = .history
        case "messages": screen = .messages
        case "chat": screen = .chat
        case "settings": screen = .settings
        case "accounts": screen = .accounts
        case "account": screen = accounts.first.map { .accountDetail($0.id) } ?? .accounts
        case "editor": screen = .accountEditor(accounts.first?.id)
        case "audio": screen = .audioSettings
        case "video": screen = .videoSettings
        case "incomingSettings": screen = .incomingCallsSettings
        case "language": screen = .languageSettings
        case "recordings": screen = .recordings
        case "advanced": screen = .advancedSettings
        case "social": screen = .socialSettings
        case "about": screen = .about
        case "licenses": screen = .licenses
        case "appearance": screen = .appearanceSettings
        case "premium": screen = .premium
        case "enterprise": screen = .enterprise
        case "translate": screen = .translate
        case "room": teamRoomOpen = true
        case "handoff":
            handoffOffer = HandoffOffer(id: "demo", accountToken: 0, remote: "1002", remoteName: "Noah Anderson",
                                        deviceName: "Mac", connectedAt: Date().addingTimeInterval(-65),
                                        localTag: "a", remoteTag: "b", seen: Date())
        case "incoming":
            incomingCall = CallSession(remoteName: "Noah Anderson", remoteNumber: "1001", direction: .incoming, state: .ringing)
        case "call":
            activeCall = CallSession(remoteName: "Noah Anderson", remoteNumber: "1001", direction: .outgoing,
                                     state: .connected, connectedAt: Date().addingTimeInterval(-83))
        case "options": openForDebugging("call"); callPage = .options
        case "transfer": openForDebugging("call"); callPage = .transfer
        case "ended":
            endedSummary = CallSummary(callerName: "Noah Anderson", callerNumber: "1001", direction: .outgoing,
                                       wasAnswered: true, duration: 245, endedAt: Date())
        default: break
        }
    }
    #endif

    // MARK: Chat

    /// Opens (or reopens, keeping its messages) the conversation with `number`.
    func openChat(number: String, name: String) {
        let key = number.trimmingCharacters(in: .whitespaces)
        chatContactNumber = key
        chatContactName = name.isEmpty ? key : name
        chatContactOnline = false
        chatMessages = chatConversations[key] ?? []
        contactTyping = false
        screen = .chat
    }

    func sendChatMessage(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let time = Date().formatted(.dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits))
        chatMessages.append(ChatMessage(content: String(trimmed.prefix(2_000)), timestamp: time, isOutgoing: true))
        if !chatContactNumber.isEmpty { chatConversations[chatContactNumber] = chatMessages }
        contactTyping = false
    }
}

/// Sample content for SwiftUI previews and screenshots; the real app starts empty.
enum SampleData {
    static let accounts: [SipAccount] = [
        SipAccount(
            id: UUID(), displayName: "Pascal Kanyama", username: "1005", authenticationUsername: "1005",
            domain: "pbx.yeyofone.com", registrarUri: "sip:pbx.yeyofone.com", outboundProxyUri: "", port: 5060,
            transport: .udp, stunServer: "", turnServer: "", turnUsername: "", iceEnabled: false,
            srtpEnabled: false, registrationExpirySeconds: 300, voicemailNumber: "*97", callerId: "", enabled: true
        ),
    ]

    static let contacts: [Contact] = [
        Contact(id: UUID(), displayName: "Noah Anderson", number: "1001", favorite: true),
        Contact(id: UUID(), displayName: "Reception", number: "1000", favorite: true),
        Contact(id: UUID(), displayName: "Amina Diallo", number: "1002", favorite: true),
        Contact(id: UUID(), displayName: "Support Desk", number: "1010", favorite: false),
    ]

    static let history: [CallLog] = {
        let now = Date()
        return [
            CallLog(id: UUID(), contactName: "Noah Anderson", number: "1001", callType: .incoming,
                    timestamp: now.addingTimeInterval(-1_800), duration: 245),
            CallLog(id: UUID(), contactName: "Reception", number: "1000", callType: .missed,
                    timestamp: now.addingTimeInterval(-5_400), duration: nil, hasVoicemail: true),
            CallLog(id: UUID(), contactName: "Amina Diallo", number: "1002", callType: .outgoing,
                    timestamp: now.addingTimeInterval(-9_000), duration: 42),
        ]
    }()

}
