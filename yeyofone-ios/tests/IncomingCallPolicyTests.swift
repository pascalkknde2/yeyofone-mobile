import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/AccountPreferences.swift tests/IncomingCallPolicyTests.swift -o /tmp/yf-incoming-tests
@main enum IncomingCallPolicyTests {
    static func main() {
        func prefs(_ change: (inout AccountPreferences) -> Void = { _ in }) -> AccountPreferences {
            var value = AccountPreferences()
            change(&value)
            return value
        }
        func decide(_ p: AccountPreferences, others: Int = 0, room: Bool = true) -> IncomingCallDecision {
            IncomingCallPolicy.decide(p, otherCalls: others, roomForWaiting: room)
        }
        let busy = IncomingCallDecision.reject(status: 486)

        // Defaults ring when idle and let one waiting call through.
        precondition(decide(prefs()) == .ring)
        precondition(decide(prefs(), others: 1) == .ring)
        precondition(decide(prefs(), others: 1, room: false) == busy)

        // Allow Incoming off and Do Not Disturb turn calls away, idle or not, and win over Auto Answer.
        precondition(decide(prefs { $0.allowIncoming = false }) == busy)
        precondition(decide(prefs { $0.doNotDisturb = true }) == busy)
        precondition(decide(prefs { $0.doNotDisturb = true; $0.autoAnswer = true }) == busy)
        precondition(decide(prefs { $0.doNotDisturb = true }, others: 1) == busy)

        // Call Waiting off: a second call is busy, a first call still rings.
        precondition(decide(prefs { $0.callWaiting = false }, others: 1) == busy)
        precondition(decide(prefs { $0.callWaiting = false }) == .ring)

        // Auto Answer only when nothing else is in progress; otherwise it waits like any other call.
        precondition(decide(prefs { $0.autoAnswer = true }) == .autoAnswer)
        precondition(decide(prefs { $0.autoAnswer = true }, others: 1) == .ring)

        // The decision survives the JSON round trip the app uses to persist preferences.
        let saved = try! JSONEncoder().encode(prefs { $0.doNotDisturb = true; $0.autoAnswer = true })
        let restored = try! JSONDecoder().decode(AccountPreferences.self, from: saved)
        precondition(decide(restored) == busy)
        print("IncomingCallPolicyTests passed")
    }
}
