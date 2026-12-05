// Run with swiftc Yeyofone/Yeyofone/Model/VoIPCallWake.swift tests/VoIPCallWakeTests.swift -o /tmp/yeyo-wake-tests
import Foundation

@main enum VoIPCallWakeTests {
    static func main() {
        let start = Date(timeIntervalSince1970: 10_000)
        let account = UUID(), wire = UUID()
        let payload = ["type": "incoming_call_wake", "schema": "1", "account_id": account.uuidString,
                       "call_id": wire.uuidString.lowercased(), "expires_at": "10030"]
        let first = VoIPCallWake(payload, now: start)!
        precondition(first.id == VoIPCallWake(payload, now: start)!.id)
        precondition(first.id == VoIPCallWake.systemID(account: account, wireID: wire))
        precondition(first.id != VoIPCallWake.systemID(account: UUID(), wireID: wire))
        for (key, value) in [("expires_at", "10000"), ("expires_at", "10121"), ("expires_at", "nan"),
                             ("schema", "2"), ("type", "incoming_call_cancel"), ("call_id", "bad"), ("account_id", "")] {
            var altered = payload
            altered[key] = value
            precondition(VoIPCallWake(altered, now: start) == nil)
        }
    }
}
