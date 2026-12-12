import Foundation
import Network

/// Watches the device's network and reports a change when it moves to another network or address
/// (Wi-Fi to cellular, or back after a loss), so the SIP engine can restart its transports,
/// re-register and re-INVITE active calls (M08).
final class NetworkChangeMonitor: @unchecked Sendable {
    private let monitor = NWPathMonitor()
    private let queue = DispatchQueue(label: "com.yeyofone.network-monitor")
    private var detector = NetworkChangeDetector()
    private let onChange: @Sendable () -> Void

    init(onChange: @escaping @Sendable () -> Void) {
        self.onChange = onChange
        monitor.pathUpdateHandler = { [weak self] path in self?.update(path) }
    }

    func start() { monitor.start(queue: queue) }
    func cancel() { monitor.cancel() }

    private func update(_ path: NWPath) {
        let names = Set(path.availableInterfaces.filter { $0.type != .loopback }.map(\.name))
        let identity = path.status == .satisfied
            ? NetworkChangeDetector.identity(interfaces: Self.addresses().filter { names.contains($0.name) })
            : nil
        if detector.observe(identity) { onChange() }
    }

    /// Routable IPv4/IPv6 addresses per interface (link-local IPv6 left out).
    private static func addresses() -> [(name: String, address: String)] {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return [] }
        defer { freeifaddrs(list) }
        var result: [(name: String, address: String)] = []
        for entry in sequence(first: first, next: { $0.pointee.ifa_next }) {
            guard let address = entry.pointee.ifa_addr else { continue }
            let family = Int32(address.pointee.sa_family)
            guard family == AF_INET || family == AF_INET6 else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            let length = socklen_t(family == AF_INET ? MemoryLayout<sockaddr_in>.size : MemoryLayout<sockaddr_in6>.size)
            guard getnameinfo(address, length, &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 else { continue }
            let text = String(cString: host)
            if text.lowercased().hasPrefix("fe80") { continue }
            result.append((String(cString: entry.pointee.ifa_name), text))
        }
        return result
    }
}
