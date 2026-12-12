//
//  TextChat.swift
//  Yeyofone
//
//  Text chat between extensions (a SIP MESSAGE through the PBX) and its on-device history.
//  The PBX answers 202 even when the recipient is offline, so a text only counts as delivered
//  once the other app sends a receipt; without one it is shown as not delivered, with a retry.
//

import Foundation

enum TextStatus: String, Codable {
    case sending
    /// The PBX accepted it; not yet confirmed by the other app.
    case sent
    case delivered
    case failed
    case received
}

struct StoredText: Codable, Identifiable, Equatable {
    var id = UUID()
    var peer: String
    var body: String
    var at: Date
    var outgoing: Bool
    var status: TextStatus
}

/// The history and its status rules. Pure value logic; `AppStore` owns timing and sending.
struct ChatLog: Equatable {
    static let maxPerPeer = 500
    static let maxBytes = 4_096

    private(set) var messages: [StoredText] = []

    /// Loads saved history. A send that was still waiting when the app stopped can't be known to have arrived.
    init(saved: [StoredText] = []) {
        messages = saved.map { text in
            var text = text
            if text.status == .sending { text.status = .failed }
            return text
        }
    }

    func conversation(_ peer: String) -> [StoredText] {
        messages.filter { $0.peer == peer }.sorted { $0.at < $1.at }
    }

    var peers: [String: [StoredText]] { Dictionary(grouping: messages, by: \.peer).mapValues { $0.sorted { $0.at < $1.at } } }

    @discardableResult
    mutating func addOutgoing(peer: String, body: String, at: Date = Date()) -> StoredText? {
        let text = body.trimmingCharacters(in: .whitespacesAndNewlines)
        let to = peer.trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty, !to.isEmpty, text.utf8.count <= Self.maxBytes else { return nil }
        let stored = StoredText(peer: to, body: text, at: at, outgoing: true, status: .sending)
        append(stored)
        return stored
    }

    mutating func addIncoming(peer: String, body: String, at: Date = Date()) {
        append(StoredText(peer: peer, body: body, at: at, outgoing: false, status: .received))
    }

    mutating func setStatus(_ id: UUID, _ status: TextStatus, onlyIf current: TextStatus? = nil) {
        guard let index = messages.firstIndex(where: { $0.id == id }) else { return }
        if let current, messages[index].status != current { return }
        messages[index].status = status
    }

    /// The PBX answered a text sent to `peer`. Returns the text it settles, oldest first when several match.
    @discardableResult
    mutating func answered(peer: String, body: String, accepted: Bool) -> UUID? {
        guard let id = oldest(peer: peer, body: body, status: .sending) else { return nil }
        setStatus(id, accepted ? .sent : .failed)
        return id
    }

    /// The other app confirmed arrival of `body`.
    @discardableResult
    mutating func receipt(peer: String, body: String) -> UUID? {
        guard let id = oldest(peer: peer, body: body, status: .sent) else { return nil }
        setStatus(id, .delivered)
        return id
    }

    mutating func remove(_ id: UUID) { messages.removeAll { $0.id == id } }

    func text(_ id: UUID) -> StoredText? { messages.first { $0.id == id } }

    private func oldest(peer: String, body: String, status: TextStatus) -> UUID? {
        messages.filter { $0.outgoing && $0.status == status && $0.peer == peer && $0.body == body }
            .min { $0.at < $1.at }?.id
    }

    private mutating func append(_ text: StoredText) {
        messages.append(text)
        let sameSender = messages.filter { $0.peer == text.peer }
        if sameSender.count > Self.maxPerPeer {
            let drop = Set(sameSender.sorted { $0.at < $1.at }.prefix(sameSender.count - Self.maxPerPeer).map(\.id))
            messages.removeAll { drop.contains($0.id) }
        }
    }
}
