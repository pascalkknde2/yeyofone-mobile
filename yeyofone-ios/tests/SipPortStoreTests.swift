import Foundation

// Run with swiftc Yeyofone/Yeyofone/Engine/DeviceStorage.swift Yeyofone/Yeyofone/Model/Models.swift Yeyofone/Yeyofone/Model/SipDestination.swift tests/SipPortStoreTests.swift -o /tmp/yf-port-tests
@main enum SipPortStoreTests {
    static func main() {
        let defaults = UserDefaults(suiteName: "yf-port-tests-\(UUID().uuidString)")!
        let a = UUID(), b = UUID()
        // A port is chosen once per account, in range, and kept across "launches".
        let first = SipPortStore.port(for: a, defaults: defaults)
        precondition(SipPortStore.range.contains(first))
        precondition(SipPortStore.port(for: a, defaults: defaults) == first)
        // Different accounts get different ports.
        let second = SipPortStore.port(for: b, defaults: defaults)
        precondition(second != first)
        // Forgetting an account releases its port; the next request picks a fresh one in range.
        SipPortStore.forget(a, defaults: defaults)
        precondition(SipPortStore.range.contains(SipPortStore.port(for: a, defaults: defaults)))
        precondition(SipPortStore.port(for: b, defaults: defaults) == second)
        print("SipPortStoreTests passed")
    }
}
