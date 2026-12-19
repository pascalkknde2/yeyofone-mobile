import Foundation

enum TransportProtocol: String, CaseIterable, Identifiable, Codable {
    case udp = "UDP", tcp = "TCP", tls = "TLS"
    var id: String { rawValue }
}

/// Resolves a dial string before it reaches PJSIP. Authenticated INVITEs are restricted
/// to the account's registrar by the native bridge. REFER supplies a target to the PBX.
enum SipDestination {
    enum Failure: Error {
        case invalid, differentServer
    }

    static func resolve(_ input: String, host: String, port: Int, transport: TransportProtocol, forTransfer: Bool = false) throws -> String {
        let value = input.trimmingCharacters(in: .whitespaces)
        let lower = value.lowercased()
        let hasScheme = lower.hasPrefix("sip:") || lower.hasPrefix("sips:")
        let secure = hasScheme ? lower.hasPrefix("sips:") : transport == .tls
        let address = hasScheme ? String(value.dropFirst(secure ? 5 : 4)) : value
        let parts = address.components(separatedBy: "@")
        guard parts.count <= 2, !parts[0].isEmpty,
              parts[0].utf8.allSatisfy({ byte in
                  (65...90).contains(byte) || (97...122).contains(byte) || (48...57).contains(byte)
                      || "-_.!~*'+#".utf8.contains(byte)
              }) else { throw Failure.invalid }

        let accountHost = host.trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        let bracketed = accountHost.contains(":") ? "[\(accountHost)]" : accountHost
        guard parts.count == 2 else {
            guard !hasScheme else { throw Failure.invalid }
            // Never "sips:": PJSIP then insists on sips in the PBX's Contact/Record-Route, which
            // FreeSWITCH doesn't send, and ends the call. TLS is pinned by transport=tls instead.
            let scheme = "sip:"
            let suffix = transport == .udp ? "" : ";transport=" + transport.rawValue.lowercased()
            let uri = scheme + "\(address)@\(bracketed):\(port)" + suffix
            guard uri.utf8.count <= 512 else { throw Failure.invalid }
            return uri
        }

        // Only a host and optional numeric port are accepted in the authority.
        let suffix = parts[1].components(separatedBy: ";")
        guard suffix.count <= 2 else { throw Failure.invalid }
        if suffix.count == 2 {
            let parameter = suffix[1].lowercased()
            guard ["transport=udp", "transport=tcp", "transport=tls"].contains(parameter) else { throw Failure.invalid }
            if secure && parameter == "transport=udp" { throw Failure.differentServer }
            if !forTransfer && parameter != "transport=" + transport.rawValue.lowercased() { throw Failure.differentServer }
        }
        let authority = suffix[0]
        let pattern = #"^(?:\[[0-9a-fA-F:.]+\]|[a-zA-Z0-9.-]+)(?::[0-9]{1,5})?\z"#
        guard value.utf8.count <= 512, authority.range(of: pattern, options: .regularExpression) != nil,
              let parsed = URLComponents(string: "sip://" + authority), let target = parsed.host,
              !target.isEmpty, (1...65535).contains(parsed.port ?? 5060) else { throw Failure.invalid }
        let targetHost = target.trimmingCharacters(in: CharacterSet(charactersIn: "[]"))
        guard transport != .tls || secure else { throw Failure.differentServer }
        guard forTransfer || (secure == (transport == .tls) && targetHost.caseInsensitiveCompare(accountHost) == .orderedSame
                              && (parsed.port ?? (secure ? 5061 : 5060)) == port) else { throw Failure.differentServer }
        let uri = "sip:" + address + (secure && suffix.count == 1 ? ";transport=tls" : "")
        guard uri.utf8.count <= 512 else { throw Failure.invalid }
        return uri
    }
}
