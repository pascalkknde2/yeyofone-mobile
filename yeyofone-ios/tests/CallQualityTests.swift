import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/CallQuality.swift tests/CallQualityTests.swift -o /tmp/yf-quality-tests
@main enum CallQualityTests {
    static func main() {
        // A clean call is good.
        precondition(CallQuality(roundTripMs: 31, jitterMs: 4, lossPercent: 0.1).rating == .good)

        // Each number can pull the verdict down.
        precondition(CallQuality(roundTripMs: 300, jitterMs: 4, lossPercent: 0).rating == .fair)
        precondition(CallQuality(roundTripMs: 30, jitterMs: 45, lossPercent: 0).rating == .fair)
        precondition(CallQuality(roundTripMs: 30, jitterMs: 4, lossPercent: 2).rating == .fair)
        precondition(CallQuality(roundTripMs: 500, jitterMs: 4, lossPercent: 0).rating == .poor)
        precondition(CallQuality(roundTripMs: 30, jitterMs: 100, lossPercent: 0).rating == .poor)
        precondition(CallQuality(roundTripMs: 30, jitterMs: 4, lossPercent: 8).rating == .poor)

        // Unknown numbers are not held against the call; nothing known means no verdict.
        precondition(CallQuality(jitterMs: 5, lossPercent: 0).rating == .good)
        precondition(CallQuality(codec: "G722/16000").rating == nil)

        print("CallQualityTests passed")
    }
}
