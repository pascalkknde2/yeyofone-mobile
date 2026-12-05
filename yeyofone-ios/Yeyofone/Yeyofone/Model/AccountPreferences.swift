import Foundation

/// Per-account incoming-call preferences. Ringtone, vibration and caller announcement are iOS
/// settings for CallKit calls, so `vibrate`, `flipToMute` and `announceCaller` are kept only so
/// saved preferences still decode; nothing on iOS reads them.
struct AccountPreferences: Equatable, Codable {
    var autoAnswer = false
    var callWaiting = true
    var voicemail = true
    var doNotDisturb = false
    var allowIncoming = true
    var vibrate = true
    var flipToMute = false
    var announceCaller = false
}

/// What to do with a call arriving on an account, decided from that account's own preferences
/// before CallKit rings. The same rules as Android's `CallCoordinator.applyIncomingPreferences`.
enum IncomingCallDecision: Equatable {
    /// Ring (CallKit, or the in-app screen when CallKit isn't available).
    case ring
    /// Ring, then answer straight away.
    case autoAnswer
    /// Turn the call away with this SIP status, without ringing. It goes in the history as missed.
    case reject(status: Int32)
}

enum IncomingCallPolicy {
    /// 486 Busy Here: the PBX treats it like a busy line (voicemail or its busy route).
    static let busy: Int32 = 486

    /// - Parameters:
    ///   - preferences: the preferences of the account the call arrived on (not the one in use).
    ///   - otherCalls: calls already in progress or ringing on any account.
    ///   - roomForWaiting: whether the call screen can take a waiting call (no held call, second call
    ///     or conference already).
    static func decide(_ preferences: AccountPreferences, otherCalls: Int, roomForWaiting: Bool) -> IncomingCallDecision {
        if !preferences.allowIncoming || preferences.doNotDisturb { return .reject(status: busy) }
        if otherCalls > 0 {
            return preferences.callWaiting && roomForWaiting ? .ring : .reject(status: busy)
        }
        // Auto-answering a second call would connect it without holding the first, so only when idle.
        return preferences.autoAnswer ? .autoAnswer : .ring
    }
}
