import Foundation

/// Decides when the device is on a different network than before, from successive network
/// identities (nil while offline). The first network seen is the baseline; after that a different
/// identity, or the same one returning after a loss, is a change. Same rules as Android's
/// `networkChanges` (M08).
struct NetworkChangeDetector {
    private var baseline: String?
    private var seen = false
    private var lostSinceBaseline = false

    /// Returns true when `identity` is a change the SIP engine must be told about.
    mutating func observe(_ identity: String?) -> Bool {
        guard let identity else {
            if seen { lostSinceBaseline = true }
            return false
        }
        guard seen else {
            seen = true
            baseline = identity
            return false
        }
        guard identity != baseline || lostSinceBaseline else { return false }
        baseline = identity
        lostSinceBaseline = false
        return true
    }

    /// An identity for a set of interfaces and their addresses, independent of their order.
    static func identity(interfaces: [(name: String, address: String)]) -> String? {
        guard !interfaces.isEmpty else { return nil }
        return interfaces.map { "\($0.name)=\($0.address)" }.sorted().joined(separator: ",")
    }
}
