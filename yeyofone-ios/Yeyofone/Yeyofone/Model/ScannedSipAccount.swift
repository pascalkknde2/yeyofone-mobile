import Foundation

struct ScannedSipAccount: Equatable {
    let displayName, username, domain, registrar: String
    let port: Int
    let transport: TransportProtocol
    let requiredSRTP: Bool

    private struct Payload: Decodable {
        var version: Int
        var username, domain: String
        var displayName, registrar, transport, srtp: String?
        var port: Int?
    }

    static func parse(_ raw: String) -> Self? {
        guard raw.utf8.count <= 4096 else { return nil }
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        func groups(_ pattern: String, _ value: String) -> [String]? {
            guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
                  let match = regex.firstMatch(in: value, range: NSRange(value.startIndex..., in: value)),
                  match.range == NSRange(value.startIndex..., in: value) else { return nil }
            return (1..<match.numberOfRanges).map { Range(match.range(at: $0), in: value).map { String(value[$0]) } ?? "" }
        }
        func validHost(_ host: String) -> Bool {
            host.utf8.count <= 253 && host.components(separatedBy: ".").allSatisfy {
                groups("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?", $0) != nil
            }
        }

        let payload: Payload
        if text.hasPrefix("{") {
            guard let decoded = try? JSONDecoder().decode(Payload.self, from: Data(text.utf8)) else { return nil }
            payload = decoded
        } else {
            guard let g = groups("(sips?):([^@;:]+)@([^:;]+)(?::([0-9]{1,5}))?(?:;transport=(udp|tcp|tls))?", text) else { return nil }
            let tls = g[0].lowercased() == "sips"
            guard !tls || g[4].isEmpty || g[4].lowercased() == "tls" else { return nil }
            payload = Payload(version: 1, username: g[1], domain: g[2],
                              transport: g[4].isEmpty ? (tls ? "TLS" : "UDP") : g[4], port: Int(g[3]))
        }
        let name = payload.displayName ?? payload.username
        guard payload.version == 1, validHost(payload.domain), groups("[A-Za-z0-9_.+~-]{1,128}", payload.username) != nil,
              !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, name.count <= 128,
              name.rangeOfCharacter(from: .controlCharacters) == nil,
              let transport = TransportProtocol(rawValue: (payload.transport ?? "UDP").uppercased()) else { return nil }
        let port = payload.port ?? (transport == .tls ? 5061 : 5060)
        let registrar = payload.registrar ?? ""
        if !registrar.isEmpty {
            guard let g = groups("(sips?):([^:;]+)(?::([0-9]{1,5}))?(?:;transport=(udp|tcp|tls))?", registrar),
                  validHost(g[1]), g[2].isEmpty || (1...65535).contains(Int(g[2]) ?? 0),
                  g[0].lowercased() != "sips" || transport == .tls,
                  g[3].isEmpty || g[3].uppercased() == transport.rawValue else { return nil }
        }
        let policy = payload.srtp ?? (transport == .tls ? "REQUIRED" : "DISABLED")
        guard (1...65535).contains(port), policy == "DISABLED" || (policy == "REQUIRED" && transport == .tls) else { return nil }
        return Self(displayName: name, username: payload.username, domain: payload.domain, registrar: registrar,
                    port: port, transport: transport, requiredSRTP: policy == "REQUIRED")
    }
}
