//
//  AccountScreens.swift
//  Yeyofone
//
//  Ports of yeyofone-android ui/accounts/AccountsScreen.kt, AccountDetailScreen.kt and
//  the AccountEditor in MainActivity.kt.
//

import SwiftUI

// MARK: Accounts list

struct AccountsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var scanning = false
    @State private var manualEntry = false
    @State private var draft: ScannedSipAccount?

    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 4) {
                // Only SIP accounts can be created and registered. IAX and WebRTC were listed as empty
                // choices; they come back only with a concrete provider and an interoperability test (M17).
                TabHeader(title: "SIP accounts") {
                    Button { scanning = true } label: {
                        Image(systemName: "qrcode.viewfinder")
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Scan SIP account QR code")
                    Button { store.screen = .accountEditor(nil) } label: {
                        Image(systemName: "plus")
                            .appFont(size: 20, weight: .medium)
                            .foregroundStyle(Palette.textPrimary)
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Add account")
                }
            }
            .padding(.top, 6)

            if !store.accounts.isEmpty {
                ScrollView {
                    LazyVStack(spacing: 12) {
                        ForEach(store.accounts) { account in
                            AccountCard(account: account) { store.setEnabled(account.id, $0) }
                                .onTapGesture { store.screen = .accountDetail(account.id) }
                        }
                    }
                    .padding(24)
                }
            } else {
                EmptyStateView(
                    title: "No SIP accounts found",
                    subtitle: "Tap + to enter account details or scan a SIP account QR code."
                )
            }
        }
        .sheet(isPresented: $scanning, onDismiss: {
            if let draft {
                self.draft = nil
                store.screen = .accountEditor(nil, scanned: draft)
            } else if manualEntry {
                manualEntry = false
                store.screen = .accountEditor(nil)
            }
        }) {
            AccountScanner(onManual: {
                manualEntry = true
                scanning = false
            }) { result in
                draft = result
                scanning = false
            }
        }
    }
}

private struct AccountCard: View {
    let account: SipAccount
    let onEnabledChange: (Bool) -> Void

    var body: some View {
        HStack(spacing: 14) {
            InitialsAvatar(
                name: account.displayName,
                background: account.enabled ? Palette.primaryLight : Palette.backgroundGray,
                foreground: account.enabled ? Palette.textPrimary : Palette.inactiveGray
            )
            VStack(alignment: .leading, spacing: 4) {
                Text(account.displayName)
                    .appFont(size: 16, weight: .semibold)
                    .foregroundStyle(account.enabled ? Palette.textPrimary : Palette.inactiveGray)
                    .strikethrough(!account.enabled)
                Text(account.sipIdentity)
                    .appFont(size: 12, design: .monospaced)
                    .foregroundStyle(Palette.textSecondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Toggle("", isOn: Binding(get: { account.enabled }, set: onEnabledChange))
                .labelsHidden()
                .tint(Palette.accentGreen)
        }
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 16).fill(Palette.glass))
        .shadow(color: .black.opacity(0.05), radius: 3, y: 1)
        .contentShape(Rectangle())
    }
}

// MARK: Account details

struct AccountDetailScreen: View {
    @Environment(AppStore.self) private var store
    let accountId: UUID
    @State private var confirmSignOut = false
    @State private var showForwarding = false
    @State private var importingCredential = false
    @State private var confirmRemoveCredential = false

    var body: some View {
        if let account = store.accounts.first(where: { $0.id == accountId }) {
            if showForwarding {
                CallForwardingPage(accountId: account.id, onClose: { showForwarding = false })
            } else if importingCredential {
                ImportRelayCredentialPage(accountId: account.id, onClose: { importingCredential = false })
            } else if confirmRemoveCredential {
                ConfirmPage(
                    title: "Remove Credential",
                    heading: String(localized: "Remove the relay credential?"),
                    message: String(localized: "This device will no longer be able to change call forwarding for this account. Forwarding already set on your phone system stays as it is."),
                    actionTitle: "Remove",
                    onConfirm: {
                        confirmRemoveCredential = false
                        store.removeRelayCredential(for: account.id)
                    },
                    onCancel: { confirmRemoveCredential = false }
                )
            } else if confirmSignOut {
                ConfirmPage(
                    title: "Sign Out",
                    heading: String(localized: "Sign out of \(account.displayName)?"),
                    message: String(localized: "The account stays on this device but goes offline: you won't receive calls on it until you sign in again."),
                    actionTitle: "Sign Out",
                    onConfirm: {
                        confirmSignOut = false
                        store.setEnabled(account.id, false)
                    },
                    onCancel: { confirmSignOut = false }
                )
            } else {
                content(account)
            }
        } else {
            Color.clear.onAppear { store.screen = .accounts }
        }
    }

    private func content(_ account: SipAccount) -> some View {
        let state = store.registration[account.id] ?? .notRegistered
        let preferences = Binding(
            get: { store.preferences(for: account.id) },
            set: { store.setPreferences($0, for: account.id) }
        )
        return VStack(spacing: 0) {
            HStack {
                Button { store.screen = .accounts } label: {
                    Image(systemName: "arrow.left").frame(width: 44, height: 44)
                }
                .accessibilityLabel("Back")
                Spacer()
                Text("Account Details").appFont(size: 20, weight: .bold)
                Spacer()
                Button { store.screen = .accountEditor(account.id) } label: {
                    Image(systemName: "pencil").frame(width: 44, height: 44)
                }
                .accessibilityLabel("Edit account")
            }
            .appFont(size: 18, weight: .semibold)
            .foregroundStyle(Palette.textPrimary)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)

            ScrollView {
                VStack(spacing: 20) {
                    profileHeader(account, state: state)
                    DetailSection(title: "Connection") {
                        InfoRow(label: "SIP Server", value: account.domain, mono: true)
                        HairlineDivider()
                        InfoRow(label: "Username", value: account.username, mono: true)
                        HairlineDivider()
                        InfoRow(label: "Password", value: "••••••••••••", mono: true)
                        HairlineDivider()
                        InfoRow(label: "Transport", value: account.transport.rawValue)
                    }
                    DetailSection(title: "Preferences") {
                        SwitchRow(label: "Auto Answer", isOn: preferences.autoAnswer)
                        HairlineDivider()
                        SwitchRow(label: "Call Waiting", isOn: preferences.callWaiting)
                        HairlineDivider()
                        SwitchRow(label: "Voicemail", isOn: preferences.voicemail)
                        HairlineDivider()
                        SwitchRow(label: "Do Not Disturb", isOn: preferences.doNotDisturb)
                    }
                    if store.forwardingAvailable {
                        forwardingSection(account)
                    }
                    actionButtons(account, state: state)
                }
                .padding(.horizontal, 24)
                .padding(.bottom, 40)
            }
        }
    }

    private func forwardingSection(_ account: SipAccount) -> some View {
        let hasCredential = store.hasRelayCredential(account.id)
        return DetailSection(title: "Call Forwarding") {
            Button { showForwarding = true } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Call Forwarding")
                            .appFont(size: 15, weight: .medium)
                            .foregroundStyle(Palette.textPrimary)
                        Text(verbatim: hasCredential ? store.forwardingState(for: account.id).forwardingSummary
                             : String(localized: "Not set up"))
                            .appFont(size: 13)
                            .foregroundStyle(Palette.textSecondary)
                    }
                    Spacer()
                    Image(systemName: "chevron.right").foregroundStyle(Palette.inactiveGray)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            HairlineDivider()
            VStack(alignment: .leading, spacing: 4) {
                Text("Relay credential")
                    .appFont(size: 15, weight: .medium)
                    .foregroundStyle(Palette.textPrimary)
                if let scope = store.relayCredentialScope(for: account.id) {
                    Text(verbatim: String(localized: "Tenant \(scope.tenant) · device \(scope.device)"))
                        .appFont(size: 13)
                        .foregroundStyle(Palette.textSecondary)
                } else {
                    Text("Not set up. Import the credential from your administrator.")
                        .appFont(size: 13)
                        .foregroundStyle(Palette.textSecondary)
                }
                HStack(spacing: 20) {
                    Button(hasCredential ? "Replace" : "Import") { importingCredential = true }
                    if hasCredential {
                        Button("Remove", role: .destructive) { confirmRemoveCredential = true }
                            .foregroundStyle(Palette.accentRed)
                    }
                }
                .appFont(size: 15, weight: .semibold)
                .padding(.top, 6)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .task(id: account.id) {
            if hasCredential { await store.refreshForwarding(account.id) }
        }
    }

    private func profileHeader(_ account: SipAccount, state: RegistrationState) -> some View {
        let (label, color) = status(account, state)
        return VStack(spacing: 0) {
            Text(account.displayName.initials)
                .appFont(size: 30, weight: .semibold)
                .foregroundStyle(Palette.textOnPrimary)
                .frame(width: 84, height: 84)
                .background(Circle().fill(Palette.textPrimary))
                .overlay(Circle().stroke(.white.opacity(0.12), lineWidth: 1).padding(4))
                .overlay(Circle().stroke(Palette.cardWhite, lineWidth: 3))
                .frame(width: 96, height: 96)
                .background(Circle().fill(Palette.primaryLight))
            Text(account.displayName)
                .appFont(size: 24, weight: .bold)
                .tracking(-0.3)
                .foregroundStyle(Palette.textPrimary)
                .padding(.top, 16)
            Text("Ext. \(account.username)")
                .appFont(size: 14, weight: .medium)
                .foregroundStyle(Palette.textSecondary)
                .padding(.top, 4)
            HStack(spacing: 6) {
                Circle().fill(color).frame(width: 8, height: 8)
                    .frame(width: 12, height: 12)
                    .background(Circle().fill(color.opacity(0.2)))
                Text(label)
                    .appFont(size: 12, weight: .semibold)
                    .foregroundStyle(color)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(Capsule().fill(color.opacity(0.1)))
            .padding(.top, 12)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 12)
        .padding(.bottom, 8)
    }

    private func actionButtons(_ account: SipAccount, state: RegistrationState) -> some View {
        VStack(spacing: 12) {
            Button {
                store.register(account.id)
                if !account.enabled { store.setEnabled(account.id, true) }
            } label: {
                HStack(spacing: 8) {
                    if account.enabled { Image(systemName: "arrow.clockwise") }
                    account.enabled ? Text("Re-register Account") : Text("Sign In")
                }
                .appFont(size: 16, weight: .semibold)
                .foregroundStyle(Palette.textOnPrimary)
                .frame(maxWidth: .infinity, minHeight: 56)
                .background(RoundedRectangle(cornerRadius: 16).fill(Palette.textPrimary))
            }
            .disabled(state == .registering)
            .opacity(state == .registering ? 0.6 : 1)

            Button { store.screen = .setupTest(account.id) } label: {
                Text("Test your setup")
                    .appFont(size: 16, weight: .semibold)
                    .foregroundStyle(Palette.textPrimary)
                    .frame(maxWidth: .infinity, minHeight: 56)
                    .background(RoundedRectangle(cornerRadius: 16).fill(Palette.textPrimary.opacity(0.08)))
            }

            if account.enabled {
                Button { confirmSignOut = true } label: {
                    Text("Sign Out")
                        .appFont(size: 16, weight: .semibold)
                        .foregroundStyle(Palette.accentRed)
                        .frame(maxWidth: .infinity, minHeight: 56)
                        .background(RoundedRectangle(cornerRadius: 16).fill(Palette.accentRed.opacity(0.1)))
                }
            }
        }
        .buttonStyle(PressScaleStyle(scale: 0.98))
    }

    private func status(_ account: SipAccount, _ state: RegistrationState) -> (String, Color) {
        account.status(state)
    }
}

extension SipAccount {
    /// Registration label and color, shared by the account page and Settings › Advanced.
    func status(_ state: RegistrationState) -> (String, Color) {
        guard enabled else { return (String(localized: "Disabled"), Palette.inactiveGray) }
        switch state {
        case .registered: return (String(localized: "Registered"), Palette.accentGreen)
        case .registering: return (String(localized: "Registering…"), Palette.accentOrange)
        case .failed: return (String(localized: "Registration failed"), Palette.accentRed)
        case .unregistering: return (String(localized: "Unregistering…"), Palette.inactiveGray)
        case .notRegistered: return (String(localized: "Not registered"), Palette.inactiveGray)
        }
    }
}

private struct DetailSection<Content: View>: View {
    let title: LocalizedStringKey
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .appFont(size: 13, weight: .semibold)
                .tracking(0.5)
                .foregroundStyle(Palette.textSecondary)
                .padding(.leading, 4)
            VStack(spacing: 0) { content }
                .padding(.vertical, 8)
                .background(RoundedRectangle(cornerRadius: 16).fill(Palette.glass))
                .shadow(color: .black.opacity(0.05), radius: 3, y: 1)
        }
    }
}

private struct HairlineDivider: View {
    var body: some View {
        Rectangle().fill(Palette.borderLight).frame(height: 1).padding(.horizontal, 20)
    }
}

private struct InfoRow: View {
    let label: LocalizedStringKey
    let value: String
    var mono = false

    var body: some View {
        HStack {
            Text(label)
                .appFont(size: 15, weight: .medium)
                .foregroundStyle(Palette.textPrimary)
            Spacer()
            Text(value)
                .appFont(size: mono ? 14 : 15, design: mono ? .monospaced : .default)
                .foregroundStyle(Palette.textSecondary)
                .lineLimit(1)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 14)
    }
}

private struct SwitchRow: View {
    let label: LocalizedStringKey
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            Text(label)
                .appFont(size: 15, weight: .medium)
                .foregroundStyle(Palette.textPrimary)
        }
        .tint(Palette.accentGreen)
        .padding(.horizontal, 20)
        .padding(.vertical, 10)
    }
}

// MARK: Add / edit account

struct AccountEditorScreen: View {
    @Environment(AppStore.self) private var store
    let existing: SipAccount?
    var scanned: ScannedSipAccount? = nil

    @State private var displayName = ""
    @State private var username = ""
    @State private var authUsername = ""
    @State private var password = ""
    @State private var domain = ""
    @State private var registrar = ""
    @State private var proxy = ""
    @State private var port = "5060"
    @State private var transport: TransportProtocol = .udp
    @State private var stun = ""
    @State private var turn = ""
    @State private var turnUsername = ""
    @State private var turnPassword = ""
    @State private var ice = false
    @State private var srtp = false
    @State private var expiry = "300"
    @State private var voicemail = ""
    @State private var callerId = ""
    @State private var error: String?
    @State private var confirmDelete = false
    @State private var loaded = false

    var body: some View {
        if confirmDelete, let existing {
            ConfirmPage(
                title: "Delete",
                heading: String(localized: "Delete this account and its stored secret?"),
                message: String(localized: "\(existing.displayName) and its saved password are removed from this device. Its call history stays."),
                actionTitle: "Delete",
                onConfirm: {
                    confirmDelete = false
                    store.deleteAccount(existing.id)
                },
                onCancel: { confirmDelete = false }
            )
        } else {
            form
        }
    }

    private var form: some View {
        VStack(spacing: 0) {
            BackHeader(title: existing == nil ? "Add account" : "Edit account") { done() }
                .background(Palette.backgroundGray)
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    EditorLabel("Account identity")
                    EditorCard {
                        EditorField(label: "Display name", text: $displayName)
                        EditorField(label: "SIP username", text: $username)
                            .onChange(of: username) { old, new in
                                if authUsername.isEmpty || authUsername == old { authUsername = new }
                            }
                        EditorField(label: "Authentication username", text: $authUsername)
                        EditorField(label: existing == nil ? "Password" : "New password (optional)", text: $password, secure: true)
                    }
                    EditorLabel("Connection")
                    EditorCard {
                        EditorField(label: "Domain", text: $domain, keyboard: .URL)
                        EditorField(label: "Registrar URI", text: $registrar, keyboard: .URL)
                        EditorField(label: "Outbound proxy URI (optional)", text: $proxy, keyboard: .URL)
                        EditorField(label: "Port", text: $port, keyboard: .numberPad)
                        Picker("Transport", selection: Binding(get: { transport }, set: { next in
                            if port == (transport == .tls ? "5061" : "5060") {
                                port = next == .tls ? "5061" : "5060"
                            }
                            transport = next
                            srtp = next == .tls
                        })) {
                            ForEach(TransportProtocol.allCases) { Text($0.rawValue).tag($0) }
                        }
                        .pickerStyle(.segmented)
                        EditorField(label: "Registration expiry seconds", text: $expiry, keyboard: .numberPad)
                    }
                    EditorLabel("Network & security")
                    EditorCard {
                        EditorField(label: "STUN server (optional)", text: $stun, keyboard: .URL)
                        EditorField(label: "TURN server (optional)", text: $turn, keyboard: .URL)
                        EditorField(label: "TURN username (optional)", text: $turnUsername)
                        if !turn.isEmpty {
                            EditorField(label: "TURN password", text: $turnPassword, secure: true)
                        }
                        CheckRow(label: "Enable ICE", isOn: $ice)
                        CheckRow(label: "Require SRTP media (TLS only)", isOn: $srtp, enabled: transport == .tls)
                    }
                    EditorLabel("Optional details")
                    EditorCard {
                        EditorField(label: "Voicemail number (optional)", text: $voicemail, keyboard: .phonePad)
                        EditorField(label: "Caller ID (optional)", text: $callerId)
                    }
                    if let error {
                        Text(error).foregroundStyle(Palette.accentRed).appFont(size: 14)
                    }
                    Button(action: save) {
                        Text("Save")
                            .appFont(size: 16, weight: .semibold)
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 16)
                            .background(RoundedRectangle(cornerRadius: 16).fill(Palette.accentBlue))
                    }
                    .buttonStyle(PressScaleStyle(scale: 0.98))
                    .padding(.top, 8)
                    Button("Cancel") { done() }
                        .foregroundStyle(Palette.textSecondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                    if existing != nil {
                        Button("Delete", role: .destructive) { confirmDelete = true }
                            .foregroundStyle(Palette.accentRed)
                            .frame(maxWidth: .infinity)
                    }
                }
                .padding(20)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        // Load once: coming back from the Delete page mustn't reset unsaved edits.
        .onAppear { if !loaded { loaded = true; load() } }
    }

    private func load() {
        if let scanned {
            displayName = scanned.displayName
            username = scanned.username
            authUsername = scanned.username
            domain = scanned.domain
            registrar = scanned.registrar
            port = String(scanned.port)
            transport = scanned.transport
            srtp = scanned.requiredSRTP
            return
        }
        guard let existing else { return }
        displayName = existing.displayName
        username = existing.username
        authUsername = existing.authenticationUsername
        domain = existing.domain
        registrar = existing.registrarUri
        proxy = existing.outboundProxyUri
        port = String(existing.port)
        transport = existing.transport
        stun = existing.stunServer
        turn = existing.turnServer
        turnUsername = existing.turnUsername
        ice = existing.iceEnabled
        srtp = existing.srtpEnabled
        expiry = String(existing.registrationExpirySeconds)
        voicemail = existing.voicemailNumber
        callerId = existing.callerId
    }

    private func done() {
        password = ""
        if let existing { store.screen = .accountDetail(existing.id) } else { store.screen = .accounts }
    }

    /// Same rules as Android's AccountValidator for the fields the UI can check locally.
    private func save() {
        let name = displayName.trimmingCharacters(in: .whitespaces)
        let user = username.trimmingCharacters(in: .whitespaces)
        let host = domain.trimmingCharacters(in: .whitespaces)
        guard !name.isEmpty, !user.isEmpty, !host.isEmpty else {
            error = String(localized: "Display name, SIP username and domain are required")
            return
        }
        guard existing != nil || !password.isEmpty else {
            error = String(localized: "A password is required for a new account")
            return
        }
        guard let portValue = Int(port), (1...65_535).contains(portValue) else {
            error = String(localized: "Port must be between 1 and 65535")
            return
        }
        guard let expiryValue = Int(expiry), (60...86_400).contains(expiryValue) else {
            error = String(localized: "Registration expiry must be between 60 and 86400 seconds")
            return
        }
        let account = SipAccount(
            id: existing?.id ?? UUID(),
            displayName: name,
            username: user,
            authenticationUsername: authUsername.isEmpty ? user : authUsername,
            domain: host,
            registrarUri: registrar.trimmingCharacters(in: .whitespaces),
            outboundProxyUri: proxy.trimmingCharacters(in: .whitespaces),
            port: portValue,
            transport: transport,
            stunServer: stun.trimmingCharacters(in: .whitespaces).lowercased(),
            turnServer: turn.trimmingCharacters(in: .whitespaces).lowercased(),
            turnUsername: turnUsername.trimmingCharacters(in: .whitespaces),
            iceEnabled: ice,
            srtpEnabled: srtp,
            registrationExpirySeconds: expiryValue,
            voicemailNumber: voicemail,
            callerId: callerId,
            enabled: existing?.enabled ?? true
        )
        guard store.save(account, password: password, turnPassword: turnPassword) else {
            error = store.notice
            return
        }
        password = ""
        turnPassword = ""
        store.screen = existing == nil ? .accounts : .accountDetail(account.id)
    }
}

private struct EditorLabel: View {
    let text: LocalizedStringKey
    init(_ text: LocalizedStringKey) { self.text = text }

    var body: some View {
        Text(text)
            .sectionLabelStyle(color: Palette.textSecondary, tracking: 0.7)
            .padding(.leading, 4)
            .padding(.top, 4)
    }
}

private struct EditorCard<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        VStack(spacing: 12) { content }
            .padding(16)
            .background(RoundedRectangle(cornerRadius: 20).fill(Palette.glass))
    }
}

private struct EditorField: View {
    let label: LocalizedStringKey
    @Binding var text: String
    var secure = false
    var keyboard: UIKeyboardType = .default
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .appFont(size: 12, weight: .medium)
                .foregroundStyle(focused ? Palette.accentBlue : Palette.textSecondary)
            Group {
                if secure {
                    SecureField("", text: $text)
                } else {
                    TextField("", text: $text)
                        .keyboardType(keyboard)
                }
            }
            .appFont(size: 15)
            .foregroundStyle(Palette.textPrimary)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .focused($focused)
            .accessibilityLabel(Text(label))
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 14).fill(Palette.backgroundGray))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(focused ? Palette.accentBlue : Palette.borderLight, lineWidth: 1))
        .contentShape(Rectangle())
        .onTapGesture { focused = true }
    }
}

private struct CheckRow: View {
    let label: LocalizedStringKey
    @Binding var isOn: Bool
    var enabled = true

    var body: some View {
        Button { isOn.toggle() } label: {
            HStack(spacing: 12) {
                Image(systemName: isOn ? "checkmark.square.fill" : "square")
                    .appFont(size: 20)
                    .foregroundStyle(isOn ? Palette.accentBlue : Palette.inactiveGray)
                Text(label)
                    .appFont(size: 15, weight: .medium)
                    .foregroundStyle(enabled ? Palette.textPrimary : Palette.textSecondary)
                Spacer()
            }
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.6)
    }
}

/// A destructive action confirmed on its own page instead of an alert.
/// Paste the relay device credential an administrator issued for this account.
private struct ImportRelayCredentialPage: View {
    @Environment(AppStore.self) private var store
    let accountId: UUID
    let onClose: () -> Void
    @State private var json = ""
    @State private var error: String?

    var body: some View {
        SettingsPageLayout(title: "Relay Credential", onBack: onClose) {
            PageNote(text: "Paste the device credential your administrator issued for this account. It lets this device change call forwarding on your phone system.")
            TextEditor(text: $json)
                .appFont(size: 13, design: .monospaced)
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .frame(minHeight: 160)
                .padding(12)
                .background(RoundedRectangle(cornerRadius: 16).fill(Palette.glass))
                .onChange(of: json) { error = nil }
            if let error {
                Text(verbatim: error)
                    .appFont(size: 13)
                    .foregroundStyle(Palette.accentRed)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 4)
            }
            PageButton(title: "Import", enabled: !json.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) {
                if let message = store.importRelayCredential(json, for: accountId) {
                    error = message
                } else {
                    onClose()
                }
            }
        }
    }
}

private struct ConfirmPage: View {
    let title: LocalizedStringKey
    let heading: String
    let message: String
    let actionTitle: LocalizedStringKey
    let onConfirm: () -> Void
    let onCancel: () -> Void

    var body: some View {
        SettingsPageLayout(title: title, onBack: onCancel) {
            VStack(alignment: .leading, spacing: 10) {
                Text(verbatim: heading)
                    .appFont(size: 20, weight: .bold)
                    .foregroundStyle(Palette.textPrimary)
                Text(verbatim: message)
                    .appFont(size: 15)
                    .foregroundStyle(Palette.textSecondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(22)
            .background(RoundedRectangle(cornerRadius: 20).fill(Palette.glass))
            PageButton(title: actionTitle, color: Palette.accentRed, action: onConfirm)
            Button("Cancel", action: onCancel)
                .appFont(size: 16, weight: .medium)
                .foregroundStyle(Palette.textSecondary)
                .frame(maxWidth: .infinity, minHeight: 44)
        }
    }
}
