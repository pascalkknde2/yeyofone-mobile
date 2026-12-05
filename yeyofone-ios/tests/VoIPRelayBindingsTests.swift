// Run with swiftc Yeyofone/Yeyofone/Model/CallForwarding.swift Yeyofone/Yeyofone/Model/VoIPCallWake.swift Yeyofone/Yeyofone/Model/VoIPRelayBindings.swift tests/VoIPRelayBindingsTests.swift -o /tmp/yeyo-bindings-tests
import Foundation

private final class Relay: URLProtocol, @unchecked Sendable {
    struct Event { let method: String; let path: String; let body: [String: String] }
    private static let lock = NSLock()
    private static var requests: [Event] = []
    static var events: [Event] { lock.withLock { requests } }
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        let url = request.url!
        precondition(request.value(forHTTPHeaderField: "Authorization") == "Bearer fixture-device-credential")
        var data = request.httpBody ?? Data()
        if let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buf = [UInt8](repeating: 0, count: 512)
            while stream.hasBytesAvailable {
                let n = stream.read(&buf, maxLength: buf.count)
                if n <= 0 { break }
                data.append(contentsOf: buf.prefix(n))
            }
        }
        let body = (try? JSONDecoder().decode([String: String].self, from: data)) ?? [:]
        Self.lock.withLock { Self.requests.append(Event(method: request.httpMethod!, path: url.path, body: body)) }
        let read = request.httpMethod == "GET"
        client!.urlProtocol(self, didReceive: HTTPURLResponse(url: url, statusCode: read ? 200 : 204, httpVersion: "HTTP/1.1", headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        if read {
            client!.urlProtocol(self, didLoad: try! JSONEncoder().encode(["call_id": url.lastPathComponent, "state": "cancelled"]))
        }
        client!.urlProtocolDidFinishLoading(self)
    }
}

@main enum VoIPRelayBindingsTests {
    @MainActor static func main() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [Relay.self]
        let local = UUID(), wire = UUID()
        let credential = RelayCredential(id: "device-key", token: "fixture-device-credential", tenant: "office", account: "1001", device: "iphone")
        let client = VoIPRelayBindings(base: URL(string: "https://relay.example")!, environment: "development",
                                       session: URLSession(configuration: config)) { [local: credential] }
        func waitFor(_ count: Int) async throws {
            for _ in 0..<200 {
                if Relay.events.count >= count { return }
                try await Task.sleep(for: .milliseconds(10))
            }
            preconditionFailure("Missing relay request")
        }
        client.updateToken(Data([1, 255]))
        try await waitFor(1)
        client.updateToken(Data([2, 127]))
        try await waitFor(2)
        client.updateToken(nil)
        try await waitFor(3)
        let events = Relay.events
        precondition(events.map(\.method) == ["PUT", "PUT", "DELETE"])
        precondition(events.allSatisfy { $0.path == "/v1/devices/iphone/voip-token" })
        precondition(events[0].body == ["account_id": local.uuidString, "token": "01ff", "environment": "development"])
        precondition(events[1].body["token"] == "027f")
        let wake = VoIPCallWake(["schema":"1", "type":"incoming_call_wake", "account_id":local.uuidString,
                                 "call_id": wire.uuidString, "expires_at":String(Date().timeIntervalSince1970 + 30)])!
        let ended = await client.isTerminal(wake, credential: credential)
        precondition(ended && Relay.events.last?.path == "/v1/calls/" + wire.uuidString.lowercased())
        print("VoIP binding rotation, invalidation and cancellation checks passed")
    }
}
