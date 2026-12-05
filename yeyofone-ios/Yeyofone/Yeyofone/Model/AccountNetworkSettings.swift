import Foundation
import Darwin

/// Canonical wire values shared by the editor and registration of previously saved accounts.
struct AccountNetworkSettings {
    let registrar: String
    let proxy: String
    let stun: String
    let turn: String
    let turnUser: String

    enum Invalid: LocalizedError {
        case host, registrar, proxy, stun, turn, expiry, ice, turnCredentials

        var errorDescription: String? {
            switch self {
            case .host: String(localized: "Enter a valid SIP domain.")
            case .registrar: String(localized: "Check the registrar host, port and transport.")
            case .proxy: String(localized: "Check the outbound proxy host, port and transport.")
            case .stun: String(localized: "Enter a STUN host with an optional port.")
            case .turn: String(localized: "Enter a TURN host with an optional port.")
            case .expiry: String(localized: "Registration expiry must be between 60 and 86400 seconds")
            case .ice: String(localized: "Enable ICE to use TURN. ICE needs a STUN or TURN server.")
            case .turnCredentials: String(localized: "Enter the TURN username and password.")
            }
        }
    }

    init(_ account: SipAccount) throws {
        let host = account.domain.contains(":") && !account.domain.hasPrefix("[") ? "[\(account.domain)]" : account.domain
        guard let domain = Self.endpoint(host), domain.port == nil, (1...65535).contains(account.port) else { throw Invalid.host }
        guard (60...86400).contains(account.registrationExpirySeconds) else { throw Invalid.expiry }
        let clean: (String) -> String = { $0.trimmingCharacters(in: .whitespaces) }
        stun = clean(account.stunServer).lowercased()
        turn = clean(account.turnServer).lowercased()
        turnUser = clean(account.turnUsername)
        guard stun.isEmpty || Self.endpoint(stun) != nil else { throw Invalid.stun }
        guard turn.isEmpty || Self.endpoint(turn) != nil else { throw Invalid.turn }
        guard (turn.isEmpty || account.iceEnabled), (!account.iceEnabled || !stun.isEmpty || !turn.isEmpty) else { throw Invalid.ice }
        guard turn.isEmpty || (!turnUser.isEmpty && turnUser.utf8.count <= 128 && !turnUser.contains("\0")) else { throw Invalid.turnCredentials }

        func route(_ input: String, isProxy: Bool) throws -> String {
            var address = clean(input).lowercased()
            if address.isEmpty { return "" }
            let error = isProxy ? Invalid.proxy : .registrar
            if address.hasPrefix("sips:") {
                guard account.transport == .tls else { throw error }
                address.removeFirst(5)
            } else if address.hasPrefix("sip:") {
                address.removeFirst(4)
            }
            let parts = address.components(separatedBy: ";")
            guard let target = Self.endpoint(parts[0]) else { throw error }
            let transport = account.transport.rawValue.lowercased()
            guard parts.dropFirst().allSatisfy({ $0 == "transport=" + transport || (isProxy && $0 == "lr") }) else { throw error }
            let sameDomain = target.host.caseInsensitiveCompare(domain.host) == .orderedSame
            let port = target.port ?? (sameDomain ? account.port : (account.transport == .tls ? 5061 : 5060))
            return (account.transport == .tls ? "sips:" : "sip:") + target.host + ":\(port);transport=" + transport + (isProxy ? ";lr" : "")
        }
        registrar = try route(account.registrarUri, isProxy: false)
        proxy = try route(account.outboundProxyUri, isProxy: true)
    }

    private static func endpoint(_ value: String) -> (host: String, port: Int?)? {
        guard !value.isEmpty, value.utf8.count <= 259 else { return nil }
        let host: String
        let suffix: Substring
        if value.hasPrefix("["), let close = value.firstIndex(of: "]") {
            var ip = in6_addr()
            guard inet_pton(AF_INET6, String(value[value.index(after: value.startIndex)..<close]), &ip) == 1 else { return nil }
            host = String(value[...close])
            suffix = value[value.index(after: close)...]
        } else {
            let end = value.firstIndex(of: ":") ?? value.endIndex
            host = String(value[..<end])
            let dns = host.hasSuffix(".") ? String(host.dropLast()) : host
            let label = #"^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\z"#
            guard !dns.isEmpty, dns.utf8.count <= 253,
                  dns.components(separatedBy: ".").allSatisfy({ $0.range(of: label, options: .regularExpression) != nil }) else { return nil }
            suffix = value[end...]
        }
        if suffix.isEmpty { return (host, nil) }
        let digits = suffix.dropFirst()
        guard suffix.first == ":", !digits.isEmpty, digits.utf8.allSatisfy({ (48...57).contains($0) }),
              let port = Int(digits), (1...65535).contains(port) else { return nil }
        return (host, port)
    }
}
