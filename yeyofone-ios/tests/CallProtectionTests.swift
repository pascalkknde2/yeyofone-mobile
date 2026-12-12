import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/CallQuality.swift tests/CallProtectionTests.swift -o /tmp/yf-protection-tests
@main enum CallProtectionTests {
    static func main() {
        // Only TLS plus SRTP counts as encrypted.
        precondition(CallProtection.of(tls: true, srtp: true) == .encrypted)
        precondition(CallProtection.of(tls: true, srtp: false) == .setupOnly)
        precondition(CallProtection.of(tls: false, srtp: false) == CallProtection.none)

        // SRTP keyed over an unprotected connection is not called encrypted: SDES sends the key in the
        // call setup, so without TLS anyone on the path can read it.
        precondition(CallProtection.of(tls: false, srtp: true) == .audioKeysExposed)

        // Nothing is claimed before the stream is known.
        precondition(CallProtection.of(tls: true, srtp: nil) == nil)

        print("CallProtectionTests passed")
    }
}
