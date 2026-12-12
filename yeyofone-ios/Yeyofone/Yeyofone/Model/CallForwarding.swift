import Foundation

/// Call forwarding through yeyofone-push-relay (`GET/PUT /v1/accounts/{account}/forwarding`).
/// It uses the same contract as Android's `ForwardingClient`. The PBX applies the setting, so it
/// works while the app is closed. The app only shows a state the relay has confirmed.

/// Forwarding as the relay reports it.
struct ForwardingState: Equatable, Codable {
    var enabled: Bool
    var destination: String?
}

/// A relay device credential an operator issued for one account and device
/// (relay `issue-credential --role device`). The token is never logged or shown.
struct RelayCredential: Equatable {
    let id: String
    let token: String
    let tenant: String
    let account: String
    let device: String

    enum Problem: Error, Equatable {
        case notJSON, notDeviceCredential, noToken, invalidField(String), otherAccount
    }

    /// Parses the relay CLI's credential JSON and checks it belongs to `sipUsername`.
    static func parse(_ json: String, sipUsername: String) throws -> RelayCredential {
        guard let data = json.trimmingCharacters(in: .whitespacesAndNewlines).data(using: .utf8),
              let object = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { throw Problem.notJSON }
        guard object["role"] as? String == "device" else { throw Problem.notDeviceCredential }
        guard let token = object["token"] as? String, token.count >= 16,
              !token.contains(where: { $0.isWhitespace }) else { throw Problem.noToken }
        func identifier(_ field: String) throws -> String {
            // Relay identifier rules: 1-128 of A-Z a-z 0-9 _ . @ + -
            guard let value = object[field] as? String, (1...128).contains(value.count),
                  value.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || "_.@+-".contains($0)) })
            else { throw Problem.invalidField(field) }
            return value
        }
        let credential = RelayCredential(id: try identifier("id"), token: token, tenant: try identifier("tenant"),
                                         account: try identifier("account"), device: try identifier("device"))
        guard credential.account == sipUsername else { throw Problem.otherAccount }
        return credential
    }
}

extension RelayCredential.Problem {
    var message: String {
        switch self {
        case .notJSON: String(localized: "This isn’t a credential. Paste the whole text your administrator sent.")
        case .notDeviceCredential: String(localized: "This isn’t a device credential.")
        case .noToken: String(localized: "This credential has no usable token.")
        case .invalidField: String(localized: "This credential is damaged. Ask your administrator for a new one.")
        case .otherAccount: String(localized: "This credential was issued for a different account.")
        }
    }
}

enum ForwardingResult: Equatable {
    case success(ForwardingState)
    /// No relay URL in this build, or no credential imported for the account.
    case notConfigured
    /// 401/403: the credential expired, was revoked or doesn't cover this account.
    case rejected
    /// 404: the relay doesn't know this account.
    case notFound
    /// 400: the relay refused the destination.
    case invalid
    /// No response, rate limit or relay error.
    case failed(retryAfterSeconds: Int?)

    /// For logs: the outcome without the forwarding number.
    var kind: String {
        switch self {
        case .success: "confirmed"
        case .notConfigured: "not configured"
        case .rejected: "credential rejected"
        case .notFound: "account unknown to relay"
        case .invalid: "destination refused"
        case .failed: "relay unreachable"
        }
    }

    var message: String? {
        switch self {
        case .success: nil
        case .notConfigured: String(localized: "Call forwarding isn’t set up for this account. Import the relay credential from your administrator in Account Details.")
        case .rejected: String(localized: "The relay credential has expired or isn’t allowed for this account. Import a new one in Account Details.")
        case .notFound: String(localized: "Your phone system doesn’t have forwarding for this account. Contact your administrator.")
        case .invalid: String(localized: "Your phone system didn’t accept this number.")
        case let .failed(retryAfter):
            retryAfter.map { String(localized: "Couldn’t reach your phone system. Try again in \($0) seconds.") }
                ?? String(localized: "Couldn’t reach your phone system. Try again.")
        }
    }
}

enum ForwardingRelay {
    /// The relay base URL this build was configured with (`PUSH_RELAY_URL` build setting).
    static var configuredBaseURL: String {
        (Bundle.main.object(forInfoDictionaryKey: "YFPushRelayURL") as? String ?? "").trimmingCharacters(in: .whitespaces)
    }

    static var isConfigured: Bool { endpoint(base: configuredBaseURL, account: "account") != nil }

    /// `{base}/v1/accounts/{account}/forwarding`, HTTPS only so the bearer token never travels in clear text.
    static func endpoint(base: String, account: String) -> URL? {
        var base = base.trimmingCharacters(in: .whitespaces)
        while base.hasSuffix("/") { base.removeLast() }
        guard base.lowercased().hasPrefix("https://"),
              let encoded = account.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(.init(charactersIn: "-._~"))),
              let url = URL(string: "\(base)/v1/accounts/\(encoded)/forwarding"), url.host() != nil else { return nil }
        return url
    }

    /// Same rule as Android's `AccountValidator.isValidPhoneDestination` and the relay's
    /// `forwarding_destination` (digits, `+`, `*`, `#`; the DTMF letters A–D are refused with a 400).
    static func isValidDestination(_ value: String) -> Bool {
        (1...32).contains(value.count) && value.allSatisfy { "+*#0123456789".contains($0) }
    }

    /// The relay needs both keys on every PUT, with `destination` as JSON null when forwarding is off.
    static func body(_ state: ForwardingState) -> Data {
        let destination: Any = state.enabled ? (state.destination.map { $0 as Any } ?? NSNull()) : NSNull()
        return try! JSONSerialization.data(withJSONObject: ["enabled": state.enabled, "destination": destination], options: [.sortedKeys])
    }

    static func result(code: Int?, body: Data?, retryAfter: String?) -> ForwardingResult {
        let retry = retryAfter.flatMap { Int($0.trimmingCharacters(in: .whitespaces)) }.flatMap { $0 >= 0 ? $0 : nil }
        guard let code else { return .failed(retryAfterSeconds: retry) }
        switch code {
        case 200..<300:
            guard let body, let object = (try? JSONSerialization.jsonObject(with: body)) as? [String: Any] else {
                return .failed(retryAfterSeconds: nil)
            }
            let destination = (object["destination"] as? String).flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 }
            return .success(ForwardingState(enabled: object["enabled"] as? Bool ?? false, destination: destination))
        case 400: return .invalid
        case 401, 403: return .rejected
        case 404: return .notFound
        default: return .failed(retryAfterSeconds: retry)
        }
    }

    static func get(_ credential: RelayCredential?, base: String = configuredBaseURL) async -> ForwardingResult {
        await send("GET", credential, base: base, body: nil)
    }

    static func set(_ state: ForwardingState, _ credential: RelayCredential?, base: String = configuredBaseURL) async -> ForwardingResult {
        await send("PUT", credential, base: base, body: body(state))
    }

    private static func send(_ method: String, _ credential: RelayCredential?, base: String, body: Data?) async -> ForwardingResult {
        guard let credential, let url = endpoint(base: base, account: credential.account) else { return .notConfigured }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 10)
        request.httpMethod = method
        request.setValue("Bearer \(credential.token)", forHTTPHeaderField: "Authorization")
        if let body {
            request.httpBody = body
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        do {
            let (data, response) = try await session.data(for: request)
            let http = response as? HTTPURLResponse
            return result(code: http?.statusCode, body: data, retryAfter: http?.value(forHTTPHeaderField: "Retry-After"))
        } catch {
            return .failed(retryAfterSeconds: nil)
        }
    }

    /// No redirects: the bearer token must only go to the configured relay.
    private static let session = URLSession(configuration: .ephemeral, delegate: NoRedirects(), delegateQueue: nil)

    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}
