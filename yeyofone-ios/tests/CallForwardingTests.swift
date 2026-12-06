import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/CallForwarding.swift tests/CallForwardingTests.swift -o /tmp/yf-forwarding-tests
@main enum CallForwardingTests {
    static func main() throws {
        // Credentials: same rules as Android's PushCredential.
        let valid = #"{"role":"device","id":"cred-1","token":"abcdefghijklmnopqrstuvwxyz","tenant":"acme","account":"1008","device":"iphone-1"}"#
        let credential = try RelayCredential.parse("  \(valid)\n", sipUsername: "1008")
        precondition(credential.account == "1008" && credential.device == "iphone-1" && credential.tenant == "acme")
        func problem(_ json: String, user: String = "1008") -> RelayCredential.Problem? {
            do { _ = try RelayCredential.parse(json, sipUsername: user); return nil } catch { return error as? RelayCredential.Problem }
        }
        precondition(problem(valid, user: "1001") == .otherAccount)
        precondition(problem("not json") == .notJSON)
        precondition(problem(valid.replacingOccurrences(of: #""role":"device""#, with: #""role":"operator""#)) == .notDeviceCredential)
        precondition(problem(valid.replacingOccurrences(of: "abcdefghijklmnopqrstuvwxyz", with: "short")) == .noToken)
        precondition(problem(valid.replacingOccurrences(of: "abcdefghijklmnopqrstuvwxyz", with: "abcdefgh ijklmnopqrstu")) == .noToken)
        precondition(problem(valid.replacingOccurrences(of: "iphone-1", with: "iphone/1")) == .invalidField("device"))

        // Endpoint: HTTPS only, account path-encoded, trailing slashes dropped.
        precondition(ForwardingRelay.endpoint(base: "https://relay.example/", account: "1008")?.absoluteString
                     == "https://relay.example/v1/accounts/1008/forwarding")
        precondition(ForwardingRelay.endpoint(base: "https://relay.example", account: "a+b@c")?.absoluteString
                     == "https://relay.example/v1/accounts/a%2Bb%40c/forwarding")
        precondition(ForwardingRelay.endpoint(base: "http://relay.example", account: "1008") == nil)
        precondition(ForwardingRelay.endpoint(base: "", account: "1008") == nil)
        precondition(ForwardingRelay.endpoint(base: "$(PUSH_RELAY_URL)", account: "1008") == nil)

        // PUT body: both keys always present; destination null when off.
        precondition(String(decoding: ForwardingRelay.body(ForwardingState(enabled: true, destination: "+447700900010")), as: UTF8.self)
                     == #"{"destination":"+447700900010","enabled":true}"#)
        precondition(String(decoding: ForwardingRelay.body(ForwardingState(enabled: false, destination: "400")), as: UTF8.self)
                     == #"{"destination":null,"enabled":false}"#)

        // Responses: the confirmed state comes from the relay's body, not the request.
        func result(_ code: Int?, _ body: String? = nil, retry: String? = nil) -> ForwardingResult {
            ForwardingRelay.result(code: code, body: body.map { Data($0.utf8) }, retryAfter: retry)
        }
        precondition(result(200, #"{"enabled":true,"destination":"400"}"#) == .success(ForwardingState(enabled: true, destination: "400")))
        precondition(result(200, #"{"enabled":false,"destination":null}"#) == .success(ForwardingState(enabled: false, destination: nil)))
        precondition(result(200, "garbage") == .failed(retryAfterSeconds: nil))
        precondition(result(400) == .invalid)
        precondition(result(401) == .rejected && result(403) == .rejected)
        precondition(result(404) == .notFound)
        precondition(result(429, retry: "30") == .failed(retryAfterSeconds: 30))
        precondition(result(503, retry: "Wed, 21 Oct 2026 07:28:00 GMT") == .failed(retryAfterSeconds: nil))
        precondition(result(nil) == .failed(retryAfterSeconds: nil))

        // Destinations: same rule as Android's AccountValidator.
        for good in ["400", "+447700900010", "*72", "#21#"] { precondition(ForwardingRelay.isValidDestination(good), good) }
        for bad in ["", "40 0", "12A", "d99", "sip:400@pbx", String(repeating: "1", count: 33)] { precondition(!ForwardingRelay.isValidDestination(bad), bad) }

        // Without a credential nothing is sent.
        let semaphore = DispatchSemaphore(value: 0)
        Task.detached {
            let outcome = await ForwardingRelay.get(nil, base: "https://relay.example")
            precondition(outcome == .notConfigured)
            semaphore.signal()
        }
        semaphore.wait()
        print("CallForwardingTests passed")
    }
}
