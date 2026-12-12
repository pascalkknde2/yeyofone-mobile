//
//  CallQuality.swift
//  Yeyofone
//
//  What a live call's audio stream is doing (round trip, jitter, loss) and a plain verdict from it.
//  The same thresholds as Android's CallQualityRating.kt.
//

import Foundation

nonisolated struct CallQuality: Equatable, Sendable {
    /// From RTCP; needs the other end to send reports, so it can be unknown for a while.
    var roundTripMs: Int?
    var jitterMs: Int?
    /// Packets lost since the call began, as a percentage of those expected.
    var lossPercent: Double?
    var codec: String?
    /// Whether the audio is carried over SRTP (encrypted); nil until the stream is known.
    var srtpActive: Bool?

    enum Rating { case good, fair, poor }

    /// Under about 150 ms one way is comfortable; jitter above 30 ms and loss above 1% start to be
    /// heard; loss above 5% or a round trip above 400 ms makes conversation hard. Unknown numbers
    /// don't count against the call, and nil means there is nothing to judge yet.
    var rating: Rating? {
        if roundTripMs == nil, jitterMs == nil, lossPercent == nil { return nil }
        let rtt = roundTripMs ?? 0, jitter = jitterMs ?? 0, loss = lossPercent ?? 0
        if loss > 5 || rtt > 400 || jitter > 80 { return .poor }
        if loss > 1 || rtt > 250 || jitter > 30 { return .fair }
        return .good
    }
}

/// How much of a call is protected from someone on the network.
nonisolated enum CallProtection: Equatable {
    /// Call setup over TLS and the audio over SRTP.
    case encrypted
    /// TLS for call setup only; the audio travels in the clear.
    case setupOnly
    /// SRTP, but its keys were sent over an unprotected connection, so anyone watching could decrypt it.
    case audioKeysExposed
    case none

    /// `tls` is the account's transport; `srtp` is whether the call's audio is SRTP, nil until known.
    static func of(tls: Bool, srtp: Bool?) -> CallProtection? {
        guard let srtp else { return nil }
        switch (tls, srtp) {
        case (true, true): return .encrypted
        case (true, false): return .setupOnly
        case (false, true): return .audioKeysExposed
        case (false, false): return CallProtection.none
        }
    }
}
