import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/TextChat.swift tests/ChatLogTests.swift -o /tmp/yf-chatlog-tests
@main enum ChatLogTests {
    static func main() throws {
        let t0 = Date(timeIntervalSince1970: 1_000)

        // A new text is trimmed and waits for the PBX; blank, no recipient or oversize is refused.
        var log = ChatLog()
        let first = log.addOutgoing(peer: " 1005 ", body: "  hello ", at: t0)
        precondition(first?.body == "hello" && first?.peer == "1005" && first?.status == .sending)
        precondition(log.addOutgoing(peer: "1005", body: "   ") == nil)
        precondition(log.addOutgoing(peer: "", body: "x") == nil)
        precondition(log.addOutgoing(peer: "1005", body: String(repeating: "x", count: 4_097)) == nil)

        // PBX accepts (202) -> sent; the other app's receipt -> delivered.
        precondition(log.answered(peer: "1005", body: "hello", accepted: true) == first?.id)
        precondition(log.text(first!.id)?.status == .sent)
        precondition(log.receipt(peer: "1005", body: "hello") == first?.id)
        precondition(log.text(first!.id)?.status == .delivered)
        // A late duplicate receipt changes nothing.
        precondition(log.receipt(peer: "1005", body: "hello") == nil)

        // A refusal fails it; a retry puts it back to sending and a later answer settles it.
        let second = log.addOutgoing(peer: "1005", body: "again", at: t0.addingTimeInterval(1))!
        precondition(log.answered(peer: "1005", body: "again", accepted: false) == second.id)
        precondition(log.text(second.id)?.status == .failed)
        log.setStatus(second.id, .sending)
        precondition(log.answered(peer: "1005", body: "again", accepted: true) == second.id)
        // The timer's rule: only a text still waiting at that stage fails.
        log.setStatus(second.id, .failed, onlyIf: .sending)
        precondition(log.text(second.id)?.status == .sent)
        log.setStatus(second.id, .failed, onlyIf: .sent)
        precondition(log.text(second.id)?.status == .failed)

        // Identical texts are matched to answers oldest first, and only for the right person.
        var twins = ChatLog()
        let a = twins.addOutgoing(peer: "1005", body: "ok", at: t0)!
        let b = twins.addOutgoing(peer: "1005", body: "ok", at: t0.addingTimeInterval(1))!
        twins.addOutgoing(peer: "1001", body: "ok", at: t0.addingTimeInterval(2))
        precondition(twins.answered(peer: "1005", body: "ok", accepted: true) == a.id)
        precondition(twins.text(b.id)?.status == .sending)
        precondition(twins.answered(peer: "1008", body: "ok", accepted: true) == nil)

        // Incoming texts are kept apart per person and in time order.
        var chat = ChatLog()
        chat.addIncoming(peer: "1001", body: "second", at: t0.addingTimeInterval(5))
        chat.addIncoming(peer: "1001", body: "first", at: t0)
        chat.addIncoming(peer: "1005", body: "other", at: t0)
        precondition(chat.conversation("1001").map(\.body) == ["first", "second"])
        precondition(Set(chat.peers.keys) == ["1001", "1005"])
        precondition(chat.conversation("1001").allSatisfy { $0.status == .received && !$0.outgoing })

        // History survives a relaunch (round trip), but a text still waiting then is shown as failed.
        var pending = ChatLog()
        let waiting = pending.addOutgoing(peer: "1005", body: "mid-flight", at: t0)!
        pending.addIncoming(peer: "1005", body: "reply", at: t0.addingTimeInterval(1))
        let data = try JSONEncoder().encode(pending.messages)
        let restored = ChatLog(saved: try JSONDecoder().decode([StoredText].self, from: data))
        precondition(restored.messages.count == 2)
        precondition(restored.text(waiting.id)?.status == .failed)
        precondition(restored.conversation("1005").map(\.body) == ["mid-flight", "reply"])

        // Only the newest 500 per person are kept; deleting removes one.
        var many = ChatLog()
        for index in 0..<(ChatLog.maxPerPeer + 5) {
            many.addIncoming(peer: "1001", body: "m\(index)", at: t0.addingTimeInterval(Double(index)))
        }
        precondition(many.conversation("1001").count == ChatLog.maxPerPeer)
        precondition(many.conversation("1001").first?.body == "m5")
        let doomed = many.conversation("1001").last!.id
        many.remove(doomed)
        precondition(many.text(doomed) == nil)

        print("ChatLogTests passed")
    }
}
