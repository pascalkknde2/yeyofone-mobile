import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/SipDestination.swift tests/SipDestinationTests.swift -o /tmp/yf-dial-tests
@main enum SipDestinationTests {
    static func main() throws {
        func resolve(_ input: String, tcp: Bool = false, transfer: Bool = false) throws -> String {
            try SipDestination.resolve(input, host: "pbx.example", port: 5070, transport: tcp ? .tcp : .udp, forTransfer: transfer)
        }
        let examples = [
            ("400", "sip:400@pbx.example:5070"),
            ("+447700900010", "sip:+447700900010@pbx.example:5070"),
            ("*97", "sip:*97@pbx.example:5070"),
            ("400@pbx.example:5070", "sip:400@pbx.example:5070"),
            (" SIP:400@PBX.example:5070 ", "sip:400@PBX.example:5070"),
        ]
        for (input, expected) in examples {
            let actual = try resolve(input)
            precondition(actual == expected)
        }
        let tcpURI = try resolve("400", tcp: true)
        precondition(tcpURI == "sip:400@pbx.example:5070;transport=tcp")
        let crossServer = "sip:400@other.example:5080"
        let referred = try resolve(crossServer, transfer: true)
        precondition(referred == crossServer)
        for input in [crossServer, "sip:400@pbx.example", "sips:400@pbx.example:5070",
                      "sip:400@pbx.example:5070;transport=tcp", "400@@pbx.example", "sip:400@",
                      "sip:400@pbx.example:99999", "sip:400@pbx.example:5070?header=value", ""] {
            precondition((try? resolve(input)) == nil, input)
        }
        func tls(_ target: String) throws -> String {
            try SipDestination.resolve(target, host: "pbx.example", port: 5061, transport: .tls)
        }
        let protectedURI = try tls("400")
        precondition(protectedURI == "sip:400@pbx.example:5061;transport=tls")
        let secureAddress = try tls("sips:400@pbx.example")
        precondition(secureAddress == "sip:400@pbx.example;transport=tls")
        precondition((try? tls("sip:400@pbx.example:5061")) == nil)
        precondition((try? tls("sips:400@pbx.example;transport=udp")) == nil)
        print("SIP destination regression checks passed")
    }
}
