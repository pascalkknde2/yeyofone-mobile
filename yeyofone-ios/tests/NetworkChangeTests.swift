import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/NetworkChange.swift tests/NetworkChangeTests.swift -o /tmp/yf-network-change-tests
@main enum NetworkChangeTests {
    static func main() {
        func changes(_ identities: [String?]) -> Int {
            var detector = NetworkChangeDetector()
            return identities.filter { detector.observe($0) }.count
        }
        // The first network is the baseline; repeats are not changes.
        precondition(changes(["wifi", "wifi"]) == 0)
        precondition(changes([nil, "wifi", "wifi"]) == 0)
        // Wi-Fi to cellular and back.
        precondition(changes(["wifi", "cell", "wifi"]) == 2)
        // The same network returning after a loss is a change (the old transport is gone).
        precondition(changes(["wifi", nil, "wifi"]) == 1)
        precondition(changes(["wifi", nil, nil, "wifi", "wifi"]) == 1)
        // A loss alone is not reported; the return is.
        precondition(changes(["wifi", nil]) == 0)

        // Identities ignore interface order and need at least one interface.
        let a = NetworkChangeDetector.identity(interfaces: [("en0", "192.168.1.20"), ("pdp_ip0", "10.0.0.2")])
        let b = NetworkChangeDetector.identity(interfaces: [("pdp_ip0", "10.0.0.2"), ("en0", "192.168.1.20")])
        precondition(a == b && a != nil)
        precondition(NetworkChangeDetector.identity(interfaces: []) == nil)
        precondition(a != NetworkChangeDetector.identity(interfaces: [("en0", "192.168.1.21")]))
        print("NetworkChangeTests passed")
    }
}
