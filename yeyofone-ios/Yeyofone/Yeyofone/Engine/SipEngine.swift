//
//  SipEngine.swift
//  Yeyofone
//
//  Runs the shared YeyoFone C bridge (yeyofone-desktop/native/bridge.h) over PJSIP.
//  The bridge must be called from the thread that created it, and PJSIP runs without
//  worker threads, so one dedicated thread executes every command and pumps PJSIP's
//  event loop. The UI only ever sees immutable snapshots published from that thread.
//

import Foundation
import YeyofoneVoIP

nonisolated struct EngineRegistration: Equatable, Sendable {
    /// 0 not started, 1 request in progress, 2 final response received.
    var phase: Int32 = 0
    var renew = false
    var status: Int32 = 0
    var sipCode: Int32 = 0
    var expires: UInt32 = 0
    /// 0 none, 1 SIP, 2 DNS, 3 TLS, 4 offline, 5 transport.
    var failureKind: Int32 = 0
}

/// A call's SIP dialog as the PBX sees it, which another device needs to take the call over.
nonisolated struct EngineDialog: Equatable, Sendable {
    var callId: String
    var localTag: String
    var remoteTag: String
    var remoteUser: String
}

nonisolated struct EngineCall: Equatable, Sendable {
    var token: UInt64
    var accountToken: UInt64
    /// A pjsip_inv_state value; see InviteState.
    var state: Int32
    var sipCode: Int32
    var incoming: Bool
    var caller: String
    var connectedMilliseconds: UInt64
    var muted: Bool
    var held: Bool
    var mediaActive: Bool
    var audioActive: Bool
    /// The last PJSIP status from connecting the call's audio, 0 when none.
    var audioError: Int32
    var transferPending: Bool
    var transferCode: Int32
    /// Known once the call is connected.
    var dialog: EngineDialog?
    /// The PBX ended the call because another device of the account took it over or answered it.
    var endedElsewhere = false
}

nonisolated struct EngineSnapshot: Equatable, Sendable {
    var registrations: [UInt64: EngineRegistration] = [:]
    var calls: [EngineCall] = []
    /// Media quality of connected calls, refreshed every couple of seconds.
    var qualities: [UInt64: CallQuality] = [:]
}

/// pjsip_inv_state values reported in YvCall.state.
nonisolated enum InviteState {
    static let calling: Int32 = 1
    static let incoming: Int32 = 2
    static let early: Int32 = 3
    static let connecting: Int32 = 4
    static let confirmed: Int32 = 5
    static let disconnected: Int32 = 6
}

/// A text chat event from the bridge: a text (kind 1), a receipt (2), or the PBX's answer to a text sent (3, `code` is the SIP status).
struct TextEvent: Sendable {
    let account: UInt64
    let kind: Int32
    let code: Int32
    let user: String
    let body: String
}

nonisolated final class SipEngine: Thread, @unchecked Sendable {
    typealias Completion = @MainActor @Sendable (Int32) -> Void

    private let lock = NSLock()
    private var jobs: [(OpaquePointer) -> Void] = []
    private let onSnapshot: @Sendable (EngineSnapshot) -> Void
    private let onStartFailure: @Sendable (Int32) -> Void
    private let onHandoff: @Sendable (UInt64, Data) -> Void
    private let onPeerMessage: @Sendable (UInt64, String, Data) -> Void
    private let onText: @Sendable (TextEvent) -> Void

    // Owned by the engine thread only.
    private var accountTokens: Set<UInt64> = []
    private var published = EngineSnapshot()
    private var callBuffer = [YvCall](repeating: YvCall(), count: 16)
    private var qualities: [UInt64: CallQuality] = [:]
    private var lastQualityPoll = Date.distantPast

    init(onSnapshot: @escaping @Sendable (EngineSnapshot) -> Void, onStartFailure: @escaping @Sendable (Int32) -> Void,
         onHandoff: @escaping @Sendable (UInt64, Data) -> Void,
         onPeerMessage: @escaping @Sendable (UInt64, String, Data) -> Void = { _, _, _ in },
         onText: @escaping @Sendable (TextEvent) -> Void = { _ in }) {
        self.onSnapshot = onSnapshot
        self.onStartFailure = onStartFailure
        self.onHandoff = onHandoff
        self.onPeerMessage = onPeerMessage
        self.onText = onText
        super.init()
        name = "YeyoFone SIP"
        qualityOfService = .userInteractive
    }

    override func main() {
        var created: OpaquePointer?
        guard yv_create(&created) == 0, let handle = created else {
            onStartFailure(-1)
            return
        }
        let started = yv_start(handle, 0)
        guard started == 0 else {
            _ = yv_destroy(handle)
            onStartFailure(started)
            return
        }
        if EngineLog.isRequested { EngineLog.start() }
        var lastPoll = Date.distantPast
        var event = YvEvent()
        var message = YvHandoffMessage()
        var peer = YvPeerMessage()
        var text = YvTextEvent()
        while !isCancelled {
            let pending = lock.withLock {
                let current = jobs
                jobs.removeAll()
                return current
            }
            pending.forEach { $0(handle) }
            _ = yv_pump(handle)
            while yv_next_event(handle, &event) == 1 {}
            while yv_handoff_next(handle, &message) == 1 {
                let length = min(Int(message.len), 1024)
                onHandoff(message.account_token, withUnsafeBytes(of: message.body) { Data($0.prefix(length)) })
            }
            while yv_peer_next(handle, &peer) == 1 {
                let userLength = min(Int(peer.user_len), 32)
                let user = withUnsafeBytes(of: peer.user) { String(decoding: $0.prefix(userLength), as: UTF8.self) }
                let length = min(Int(peer.len), 1024)
                onPeerMessage(peer.account_token, user, withUnsafeBytes(of: peer.body) { Data($0.prefix(length)) })
            }
            while yv_text_next(handle, &text) == 1 {
                let userLength = min(Int(text.user_len), 32)
                let user = withUnsafeBytes(of: text.user) { String(decoding: $0.prefix(userLength), as: UTF8.self) }
                let length = min(Int(text.len), 4096)
                let body = withUnsafeBytes(of: text.body) { String(decoding: $0.prefix(length), as: UTF8.self) }
                onText(TextEvent(account: text.account_token, kind: text.kind, code: text.code, user: user, body: body))
            }
            if Date().timeIntervalSince(lastPoll) >= 0.1 || !pending.isEmpty {
                publish(handle)
                lastPoll = Date()
            }
            // PJSIP runs without its own threads, so RTP is only read when this loop pumps it:
            // poll every 2 ms during calls to keep packet timing even, and every 20 ms when idle.
            Thread.sleep(forTimeInterval: published.calls.isEmpty ? 0.02 : 0.002)
        }
        _ = yv_stop(handle)
        _ = yv_destroy(handle)
    }

    // MARK: Commands (any thread)

    func addAccount(token: UInt64, username: String, authenticationUsername: String, host: String, password: String, port: Int,
                    transport: TransportProtocol, requireSRTP: Bool, network: AccountNetworkSettings, expiry: Int,
                    ice: Bool, turnPassword: String, completion: Completion? = nil) {
        let nativeTransport: Int32 = switch transport {
        case .udp: 0
        case .tcp: 1
        case .tls: 2
        }
        run(completion) { [weak self] handle in
            var user = Array(username.utf8)
            var authUser = Array(authenticationUsername.utf8)
            var server = Array(host.utf8)
            var secret = Array(password.utf8)
            defer {
                // Don't leave the password in this buffer after PJSUA has copied it.
                for index in secret.indices { secret[index] = 0 }
            }
            let registrar = network.registrar as NSString, proxy = network.proxy as NSString
            let stun = network.stun as NSString, turn = network.turn as NSString, turnUser = network.turnUser as NSString
            defer { withExtendedLifetime((registrar, proxy, stun, turn, turnUser)) {} }
            let code = user.withUnsafeBufferPointer { userBytes in
                authUser.withUnsafeBufferPointer { authUserBytes in
                    server.withUnsafeBufferPointer { serverBytes in
                        secret.withUnsafeBufferPointer { secretBytes in
                            var config = YvAccountConfig(
                                token: token,
                                username: userBytes.baseAddress, username_len: UInt32(userBytes.count),
                                authentication_username: authUserBytes.baseAddress,
                                authentication_username_len: UInt32(authUserBytes.count),
                                host: serverBytes.baseAddress, host_len: UInt32(serverBytes.count),
                                password: secretBytes.baseAddress, password_len: UInt32(secretBytes.count),
                                port: UInt32(port), transport: nativeTransport
                            )
                            return turnPassword.withCString { turnSecret in
                                var options = YvAccountNetwork(registrar: registrar.utf8String, proxy: proxy.utf8String,
                                    stun: stun.utf8String, turn: turn.utf8String, turn_user: turnUser.utf8String,
                                    turn_password: turnSecret, expiry: UInt32(expiry), ice: ice ? 1 : 0)
                                return yv_account_add_configured(handle, &config, requireSRTP ? 1 : 0, &options)
                            }
                        }
                    }
                }
            }
            user.removeAll()
            authUser.removeAll()
            server.removeAll()
            if code == 0 { self?.accountTokens.insert(token) }
            return code
        }
    }

    func removeAccount(token: UInt64, completion: Completion? = nil) {
        run(completion) { [weak self] handle in
            let code = yv_account_remove(handle, token)
            if code == 0 { self?.accountTokens.remove(token) }
            return code
        }
    }

    /// `renew` true sends REGISTER; false unregisters.
    func register(token: UInt64, renew: Bool, completion: Completion? = nil) {
        run(completion) { yv_account_register($0, token, renew ? 1 : 0) }
    }

    /// `keepingCallLive` dials someone into a conference without putting the call in progress on hold.
    func startCall(account: UInt64, token: UInt64, uri: String, keepingCallLive: Bool = false, completion: Completion? = nil) {
        run(completion) { handle in
            Array(uri.utf8).withUnsafeBufferPointer { bytes in
                keepingCallLive
                    ? yv_call_start_live(handle, account, token, bytes.baseAddress, UInt32(bytes.count), 1)
                    : yv_call_start(handle, account, token, bytes.baseAddress, UInt32(bytes.count), 1)
            }
        }
    }

    /// Places a call that takes over another device's call: the INVITE carries Replaces for that
    /// device's dialog (its call id, the PBX's tag as to-tag and its own tag as from-tag).
    func startCallReplacing(account: UInt64, token: UInt64, uri: String, callId: String, toTag: String, fromTag: String,
                            completion: Completion? = nil) {
        run(completion) { handle in
            let parts = [uri, callId, toTag, fromTag].map { Array($0.utf8) }
            return parts[0].withUnsafeBufferPointer { u in
                parts[1].withUnsafeBufferPointer { c in
                    parts[2].withUnsafeBufferPointer { t in
                        parts[3].withUnsafeBufferPointer { f in
                            yv_call_start_replacing(handle, account, token, u.baseAddress, UInt32(u.count),
                                                    c.baseAddress, UInt32(c.count), t.baseAddress, UInt32(t.count),
                                                    f.baseAddress, UInt32(f.count))
                        }
                    }
                }
            }
        }
    }

    func answer(token: UInt64, deferAudio: Bool = false, completion: Completion? = nil) {
        run(completion) { deferAudio ? yv_call_answer_deferred($0, token) : yv_call_answer($0, token) }
    }

    /// 603 Decline, 486 Busy Here, or 480 Temporarily Unavailable.
    func reject(token: UInt64, status: Int32 = 603, completion: Completion? = nil) {
        run(completion) { yv_call_reject($0, token, status) }
    }

    func hangup(token: UInt64, completion: Completion? = nil) {
        run(completion) { yv_call_hangup($0, token) }
    }

    func hold(token: UInt64, held: Bool, completion: Completion? = nil) {
        run(completion) { yv_call_hold($0, token, held ? 1 : 0) }
    }

    func mute(token: UInt64, muted: Bool, completion: Completion? = nil) {
        run(completion) { yv_call_mute($0, token, muted ? 1 : 0) }
    }

    func sendDtmf(token: UInt64, digit: Character, completion: Completion? = nil) {
        run(completion) { handle in
            Array(String(digit).utf8).withUnsafeBufferPointer { bytes in
                yv_call_dtmf(handle, token, bytes.baseAddress, UInt32(bytes.count))
            }
        }
    }

    /// Blind transfer to `uri`, or attended transfer onto the connected `consultation` call.
    func transfer(token: UInt64, uri: String?, consultation: UInt64 = 0, completion: Completion? = nil) {
        run(completion) { handle in
            Array((uri ?? "").utf8).withUnsafeBufferPointer { bytes in
                yv_call_transfer(handle, token, bytes.count > 0 ? bytes.baseAddress : nil, UInt32(bytes.count), consultation)
            }
        }
    }

    /// How loud a call's incoming voice (or, with token 0, the microphone) is right now, 0-255; negative on error.
    func level(token: UInt64) async -> Int32 {
        await withCheckedContinuation { continuation in
            run({ continuation.resume(returning: $0) }) { yv_call_level($0, token) }
        }
    }

    /// Joins two connected calls into one three-way conference, resuming whichever is on hold.
    func merge(first: UInt64, second: UInt64, completion: Completion? = nil) {
        run(completion) { yv_call_merge($0, first, second) }
    }

    /// Records both sides of the call to a WAV file at `path` until `recordStop`.
    func recordStart(token: UInt64, path: String, completion: Completion? = nil) {
        run(completion) { handle in
            Array(path.utf8).withUnsafeBufferPointer { bytes in
                yv_call_record_start(handle, token, bytes.baseAddress, UInt32(bytes.count))
            }
        }
    }

    func recordStop(token: UInt64, completion: Completion? = nil) {
        run(completion) { yv_call_record_stop($0, token) }
    }

    /// Sends a handoff message to every device registered with this account (see CallHandoff).
    func sendHandoff(account: UInt64, body: Data) {
        run(nil) { handle in
            body.withUnsafeBytes { bytes in
                yv_handoff_send(handle, account, bytes.bindMemory(to: UInt8.self).baseAddress, UInt32(bytes.count))
            }
        }
    }

    /// Sends a conference roster to another extension of the account's domain.
    func sendPeerMessage(account: UInt64, user: String, body: Data) {
        let userBytes = Array(user.utf8)
        run(nil) { handle in
            userBytes.withUnsafeBufferPointer { u in
                body.withUnsafeBytes { bytes in
                    yv_peer_send(handle, account, u.baseAddress, UInt32(u.count), bytes.bindMemory(to: UInt8.self).baseAddress, UInt32(bytes.count))
                }
            }
        }
    }

    /// Sends a text to another extension of the account's domain. `completion` gets the bridge's status (0 on success).
    func sendText(account: UInt64, user: String, body: String, receipt: Bool = false, completion: Completion? = nil) {
        let userBytes = Array(user.utf8), bodyBytes = Array(body.utf8)
        run(completion) { handle in
            userBytes.withUnsafeBufferPointer { u in
                bodyBytes.withUnsafeBufferPointer { b in
                    (receipt ? yv_text_receipt : yv_text_send)(handle, account, u.baseAddress, UInt32(u.count), b.baseAddress, UInt32(b.count))
                }
            }
        }
    }

    /// Whether incoming calls play the bridge's own ringtone; off when CallKit rings instead.
    func setRingtone(_ enabled: Bool) {
        run(nil) { yv_set_ringtone($0, enabled ? 1 : 0) }
    }

    /// Call waiting: lets one more incoming call ring while a call is active.
    func setCallWaiting(_ enabled: Bool) {
        run(nil) { yv_set_call_waiting($0, enabled ? 1 : 0) }
    }

    /// The local SIP port for an account added afterwards with this token (0 clears it).
    func setAccountPort(token: UInt64, port: UInt16) {
        run(nil) { yv_set_account_port($0, token, UInt32(port)) }
    }

    /// The device changed network or address: restart transports, re-register and re-INVITE calls.
    func handleIpChange(completion: Completion? = nil) {
        run(completion) { yv_handle_ip_change($0) }
    }

    /// Callers (extensions) who may still ring while another call is active; everyone else gets 486 Busy.
    func setBusyCallers(_ users: [String]) {
        let bytes = Array(users.joined(separator: "\n").utf8)
        run(nil) { handle in bytes.withUnsafeBufferPointer { yv_set_busy_callers(handle, $0.baseAddress, UInt32($0.count)) } }
    }

    /// Opens or closes the sound device for active calls, following CallKit's audio session activation.
    func audioDevice(open: Bool, completion: Completion? = nil) {
        run(completion) { yv_audio_device($0, open ? 1 : 0) }
    }

    /// Sets remote audio playback gain for active and future calls.
    func setCallReceiveGain(_ gain: Float) {
        run(nil) { yv_set_call_receive_gain($0, gain) }
    }

    /// Frees an ended call once the UI has recorded it.
    func release(token: UInt64) {
        run(nil) { yv_call_release($0, token) }
    }

    // MARK: Engine thread

    private func run(_ completion: Completion?, _ body: @escaping (OpaquePointer) -> Int32) {
        lock.withLock {
            jobs.append { handle in
                let code = body(handle)
                if let completion {
                    Task { @MainActor in completion(code) }
                }
            }
        }
    }

    private static func quality(of raw: YvCallQuality) -> CallQuality {
        let codec = withUnsafeBytes(of: raw.codec) { bytes in
            String(decoding: bytes.prefix { $0 != 0 }, as: UTF8.self)
        }
        return CallQuality(
            roundTripMs: raw.rtt_ms >= 0 ? Int(raw.rtt_ms) : nil,
            jitterMs: raw.jitter_ms >= 0 ? Int(raw.jitter_ms) : nil,
            lossPercent: raw.loss_tenths >= 0 ? Double(raw.loss_tenths) / 10 : nil,
            codec: codec.isEmpty ? nil : codec,
            srtpActive: raw.srtp_active >= 0 ? raw.srtp_active != 0 : nil
        )
    }

    private func publish(_ handle: OpaquePointer) {
        var snapshot = EngineSnapshot()
        for token in accountTokens {
            var registration = YvRegistration()
            guard yv_registration(handle, token, &registration) == 0 else { continue }
            snapshot.registrations[token] = EngineRegistration(
                phase: registration.phase,
                renew: registration.renew != 0,
                status: registration.status,
                sipCode: registration.sip_code,
                expires: registration.expires,
                failureKind: registration.failure_kind
            )
        }
        var count: UInt32 = 0
        let listed = callBuffer.withUnsafeMutableBufferPointer { buffer in
            yv_call_list(handle, buffer.baseAddress, UInt32(buffer.count), &count)
        }
        if listed == 0 {
            // RTCP numbers change slowly; reading them every 2 s is plenty.
            let pollQuality = Date().timeIntervalSince(lastQualityPoll) >= 2
            if pollQuality { lastQualityPoll = Date() }
            let live = Set(callBuffer.prefix(Int(count)).map(\.token))
            qualities = qualities.filter { live.contains($0.key) }
            for call in callBuffer.prefix(Int(count)) {
                if pollQuality, call.media_active != 0 {
                    var raw = YvCallQuality()
                    if yv_call_quality(handle, call.token, &raw) == 0 { qualities[call.token] = Self.quality(of: raw) }
                }
                var controls = YvCallControls()
                _ = yv_call_controls(handle, call.token, &controls)
                var dialog = YvCallDialog()
                let hasDialog = yv_call_dialog(handle, call.token, &dialog) == 0
                snapshot.calls.append(EngineCall(
                    token: call.token,
                    accountToken: call.account_token,
                    state: call.state,
                    sipCode: call.sip_code,
                    incoming: call.incoming != 0,
                    caller: Self.caller(of: call),
                    connectedMilliseconds: call.connected_ms,
                    muted: call.muted != 0,
                    held: controls.held != 0,
                    mediaActive: call.media_active != 0,
                    audioActive: call.audio_active != 0,
                    audioError: call.audio_error,
                    transferPending: controls.transfer_pending != 0,
                    transferCode: controls.transfer_code,
                    dialog: hasDialog ? Self.dialog(of: dialog) : nil,
                    endedElsewhere: hasDialog && dialog.ended_elsewhere != 0
                ))
            }
        }
        snapshot.qualities = qualities
        guard snapshot != published else { return }
        published = snapshot
        onSnapshot(snapshot)
    }

    private static func dialog(of dialog: YvCallDialog) -> EngineDialog? {
        func text<T>(_ tuple: T, _ length: UInt32) -> String {
            withUnsafeBytes(of: tuple) { String(decoding: $0.prefix(Int(length)), as: UTF8.self) }
        }
        guard dialog.call_id_len > 0, dialog.local_tag_len > 0, dialog.remote_tag_len > 0 else { return nil }
        return EngineDialog(
            callId: text(dialog.call_id, min(dialog.call_id_len, 128)),
            localTag: text(dialog.local_tag, min(dialog.local_tag_len, 64)),
            remoteTag: text(dialog.remote_tag, min(dialog.remote_tag_len, 64)),
            remoteUser: text(dialog.remote_user, min(dialog.remote_user_len, 64))
        )
    }

    private static func caller(of call: YvCall) -> String {
        let length = max(0, min(Int(call.caller_len), 64))
        return withUnsafeBytes(of: call.caller) { bytes in
            String(decoding: bytes.prefix(length), as: UTF8.self)
        }
    }
}

// PJSIP's logging API, from the linked static library. The bridge turns PJSIP logging off;
// the debug log in Settings › Advanced turns it back on to diagnose call problems.
@_silgen_name("pj_log_set_level")
nonisolated private func pj_log_set_level(_ level: Int32)
@_silgen_name("pj_log_set_log_func")
nonisolated private func pj_log_set_log_func(_ function: @convention(c) (Int32, UnsafePointer<CChar>?, Int32) -> Void)

/// Writes PJSIP's log (level 4, without SIP messages) and app notes to Documents/pjsip.log while
/// Settings › Advanced › Debug log is on, or with the -YFEngineLog launch argument. The file can
/// hold phone numbers and server addresses, so it only leaves the device when the user shares it.
nonisolated enum EngineLog {
    /// UserDefaults key for the Settings switch.
    static let settingKey = "debugLog"
    static var url: URL { URL.documentsDirectory.appending(path: "pjsip.log") }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var file: FileHandle?

    static var isRequested: Bool {
        UserDefaults.standard.bool(forKey: settingKey) || CommandLine.arguments.contains("-YFEngineLog")
    }

    /// Starts a new log, replacing the previous one. Safe to call while the engine is running.
    static func start() {
        lock.withLock {
            try? file?.close()
            FileManager.default.createFile(atPath: url.path(), contents: nil)
            file = try? FileHandle(forWritingTo: url)
        }
        pj_log_set_log_func { _, data, length in
            guard let data, length > 0 else { return }
            EngineLog.write(Data(UnsafeRawBufferPointer(start: data, count: Int(length))))
        }
        // PJSIP logs negotiated SRTP master keys at level 5.
        pj_log_set_level(4)
        note("Debug log started, YeyoFone \(AppInfo.version)")
    }

    /// Stops writing; the file stays so it can still be shared.
    static func stop() {
        pj_log_set_level(0)
        lock.withLock {
            try? file?.close()
            file = nil
        }
    }

    /// Adds an app-level line (CallKit, audio session) to the same log, for ordering against PJSIP's lines.
    static func note(_ message: String) {
        let time = Date().formatted(.dateTime.hour(.twoDigits(amPM: .omitted)).minute(.twoDigits).second(.twoDigits).secondFraction(.fractional(3)))
        write(Data("\(time)  app  \(message)\n".utf8))
    }

    private static func write(_ data: Data) {
        lock.withLock { file?.write(data) }
    }
}
