import Foundation

@MainActor final class VoIPRelayBindings {
    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        nonisolated func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
    private let session: URLSession
    private let base: URL
    private let environment: String
    private let credentials: () -> [UUID: RelayCredential]
    private var token: String?
    private var enrolled: [UUID: Binding] = [:]
    private var desired: [UUID: Binding] = [:]
    private var worker: Task<Void, Never>?
    private var invalidated = false

    private struct Binding: Equatable {
        let credential: RelayCredential
        let token: String
    }

    init(base: URL, environment: String, session: URLSession? = nil, credentials: @escaping () -> [UUID: RelayCredential]) {
        self.base = base
        self.environment = environment
        self.session = session ?? URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
        self.credentials = credentials
    }

    func updateToken(_ data: Data?) {
        token = data.map { $0.map { String(format: "%02x", $0) }.joined() }
        invalidated = data == nil
        refresh()
    }

    // A binding may already exist on the relay before PushKit supplies a token on cold start.
    func revoke(_ id: UUID, credential: RelayCredential) {
        if enrolled[id] == nil { enrolled[id] = Binding(credential: credential, token: "") }
        desired.removeValue(forKey: id)
        if worker == nil { worker = Task { await synchronize() } }
    }

    func refresh() {
        if !invalidated, token == nil { return }
        let current = credentials()
        desired = token.map { value in current.mapValues { Binding(credential: $0, token: value) } } ?? [:]
        // Invalidation can arrive in a freshly launched process.
        if invalidated {
            for (id, credential) in current where enrolled[id] == nil {
                enrolled[id] = Binding(credential: credential, token: "")
            }
        }
        if worker == nil { worker = Task { await synchronize() } }
    }

    func isTerminal(_ wake: VoIPCallWake, credential: RelayCredential) async -> Bool {
        let url = base.appendingPathComponent("v1/calls").appendingPathComponent(wake.wireID.uuidString.lowercased())
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 4)
        request.setValue("Bearer " + credential.token, forHTTPHeaderField: "Authorization")
        guard let (data, response) = try? await session.data(for: request),
              let http = response as? HTTPURLResponse else { return false }
        if [401, 403, 404].contains(http.statusCode) { return true }
        guard http.statusCode == 200, let state = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              (state["call_id"] as? String).flatMap(UUID.init(uuidString:)) == wake.wireID,
              let value = state["state"] as? String else { return false }
        return ["cancelled", "answered", "expired"].contains(value)
    }

    private func synchronize() async {
        defer { worker = nil }
        var delay: UInt64 = 1
        while enrolled != desired {
            var failed = false
            for id in Set(enrolled.keys).union(desired.keys) {
                let next = desired[id]
                guard let binding = enrolled[id] ?? next, enrolled[id] != next else { continue }
                let moving = next != nil && enrolled[id] != nil &&
                    (binding.credential.device != next?.credential.device || binding.credential.tenant != next?.credential.tenant ||
                     binding.credential.account != next?.credential.account)
                let put = moving ? nil : next
                let credential = put?.credential ?? binding.credential
                let url = base.appendingPathComponent("v1/devices").appendingPathComponent(credential.device)
                    .appendingPathComponent("voip-token")
                var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 8)
                request.httpMethod = put == nil ? "DELETE" : "PUT"
                request.setValue("Bearer " + credential.token, forHTTPHeaderField: "Authorization")
                if let put {
                    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
                    request.httpBody = try? JSONEncoder().encode(["token": put.token, "environment": environment,
                                                                 "account_id": id.uuidString])
                }
                do {
                    let (_, response) = try await session.data(for: request)
                    let code = (response as? HTTPURLResponse)?.statusCode
                    guard code == 204 || (put == nil && [401, 403, 404].contains(code ?? 0)) else {
                        failed = true
                        continue
                    }
                    enrolled[id] = put
                } catch { failed = true }
            }
            if failed && enrolled != desired {
                try? await Task.sleep(nanoseconds: delay * 1_000_000_000)
                delay = min(delay * 2, 60)
            }
        }
    }
}
