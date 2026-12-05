import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/SipDestination.swift Yeyofone/Yeyofone/Model/ScannedSipAccount.swift tests/ScannedSipAccountTests.swift -o /tmp/yf-scan-tests
@main enum ScannedSipAccountTests {
    static func main() {
        let json = #"{"version":1,"username":"1001","domain":"pbx.example","displayName":"Office","registrar":"sips:reg.example:5071","transport":"TLS","port":5071,"srtp":"REQUIRED"}"#
        let office = ScannedSipAccount.parse(json)
        precondition(office?.displayName == "Office" && office?.port == 5071 && office?.requiredSRTP == true)
        precondition(ScannedSipAccount.parse("sips:1001@pbx.example")?.port == 5061)
        precondition(ScannedSipAccount.parse("sip:1001@pbx.example:5070;transport=tcp")?.transport == .tcp)
        for invalid in ["https://pbx.example", "sip:1001:password@pbx.example", "sips:1001@pbx.example;transport=udp",
                        "sip:1001@pbx.example:65536", "sip:1001@bad..host", json.replacingOccurrences(of: "TLS", with: "UDP"),
                        json.replacingOccurrences(of: "version\":1", with: "version\":2")] {
            precondition(ScannedSipAccount.parse(invalid) == nil)
        }
    }
}
