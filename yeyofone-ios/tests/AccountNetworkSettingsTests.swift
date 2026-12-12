import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/Models.swift Yeyofone/Yeyofone/Model/AccountNetworkSettings.swift Yeyofone/Yeyofone/Model/SipDestination.swift tests/AccountNetworkSettingsTests.swift -o /tmp/yf-network-tests
@main enum AccountNetworkSettingsTests {
    static func main() throws {
        var account = SipAccount(id: UUID(), displayName: "test", username: "test", authenticationUsername: "test",
                                 domain: "pbx.example", registrarUri: "", outboundProxyUri: "", port: 5081, transport: .tls,
                                 stunServer: "", turnServer: "", turnUsername: "", iceEnabled: false, srtpEnabled: true,
                                 registrationExpirySeconds: 360, voicemailNumber: "", callerId: "", enabled: true)
        let defaults = try AccountNetworkSettings(account)
        precondition(defaults.registrar.isEmpty && defaults.proxy.isEmpty)
        account.registrarUri = "sip:pbx.example"
        account.outboundProxyUri = "sips:[::1]:5071;lr"
        let routes = try AccountNetworkSettings(account)
        precondition(routes.registrar == "sips:pbx.example:5081;transport=tls")
        precondition(routes.proxy == "sips:[::1]:5071;transport=tls;lr")
        for invalid in ["sip:pbx.example:0", "sip:pbx.example;transport=udp", "sip:user:pass@pbx.example",
                        "sip:pbx.example?Route=x", "bad..host", "[:::]"] {
            account.outboundProxyUri = invalid
            precondition((try? AccountNetworkSettings(account)) == nil, invalid)
        }
        account.outboundProxyUri = ""
        account.iceEnabled = true
        precondition((try? AccountNetworkSettings(account)) == nil)
        account.stunServer = "stun.example:3478"
        _ = try AccountNetworkSettings(account)
        account.turnServer = "relay.example:3478"
        precondition((try? AccountNetworkSettings(account)) == nil)
        account.turnUsername = "relay-user"
        account.stunServer = ""
        _ = try AccountNetworkSettings(account)
        account.iceEnabled = false
        precondition((try? AccountNetworkSettings(account)) == nil)
        print("Account network settings regression checks passed")
    }
}
