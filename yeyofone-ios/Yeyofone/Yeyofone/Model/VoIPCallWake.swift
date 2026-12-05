import Foundation
import CryptoKit

/// The retry INVITE carries the same UUID in its SIP Call-ID as the wake.
struct VoIPCallWake {
    let account: UUID
    let wireID: UUID
    let deadline: Date

    init?(_ payload: [AnyHashable: Any], now: Date = Date()) {
        guard payload["schema"] as? String == "1", payload["type"] as? String == "incoming_call_wake",
              let account = (payload["account_id"] as? String).flatMap(UUID.init(uuidString:)),
              let call = (payload["call_id"] as? String).flatMap(UUID.init(uuidString:)),
              let expiry = payload["expires_at"] as? String, let seconds = Double(expiry), seconds.isFinite else { return nil }
        let deadline = Date(timeIntervalSince1970: seconds)
        guard deadline > now, deadline.timeIntervalSince(now) <= 120 else { return nil }
        self.account = account
        wireID = call
        self.deadline = deadline
    }

    static func systemID(account: UUID, wireID: UUID) -> UUID {
        let name = account.uuidString + "/" + wireID.uuidString
        var digest = Array(SHA256.hash(data: Data(name.utf8)).prefix(16))
        digest[6] = (digest[6] & 0x0f) | 0x80
        digest[8] = (digest[8] & 0x3f) | 0x80
        return digest.withUnsafeBytes { UUID(uuid: $0.loadUnaligned(as: uuid_t.self)) }
    }

    static func identity(in payload: [AnyHashable: Any]) -> UUID? {
        guard let account = (payload["account_id"] as? String).flatMap(UUID.init(uuidString:)),
              let wire = (payload["call_id"] as? String).flatMap(UUID.init(uuidString:)) else { return nil }
        return systemID(account: account, wireID: wire)
    }

    var id: UUID { Self.systemID(account: account, wireID: wireID) }
}
