import Foundation

// Run with swiftc Yeyofone/Yeyofone/Model/AccountDiagnosis.swift Yeyofone/Yeyofone/Model/DiagnosticsReport.swift tests/DiagnosticsReportTests.swift -o /tmp/yf-report-tests

/// Stands in for the app's `RegistrationState` (Models.swift pulls in SwiftUI); keep the cases in step.
enum RegistrationState: Equatable { case notRegistered, registering, registered, failed, unregistering }

@main enum DiagnosticsReportTests {
    static func main() {
        let working = ReportAccount(identity: "1008@sysinfos.co.uk", transport: "UDP", port: 5060, encryption: "optional",
                                    srtp: false, ice: false, enabled: true, diagnosis: AccountDiagnosis(cause: .working))
        let date = Date(timeIntervalSince1970: 1_796_581_800) // 2026-12-06T18:30:00Z
        func report(_ accounts: [ReportAccount], codecs: [String] = ["G722/16000", "PCMU/8000"]) -> String {
            DiagnosticsReport.build(generatedAt: date, app: "1.0 (7)", system: "iOS 26.6", device: "iPhone14,3",
                                    network: "wifi", microphone: "allowed",
                                    audioOutput: "speaker (available: earpiece, speaker)", accounts: accounts, codecs: codecs)
        }

        precondition(report([working]) == """
        YeyoFone diagnostics
        Contains your extension and server address, no passwords.
        Generated: 2026-12-06T18:30:00Z
        App: 1.0 (7)
        System: iOS 26.6
        Device: iPhone14,3
        Network: wifi
        Microphone: allowed
        Audio output: speaker (available: earpiece, speaker)
        Accounts: 1
        - 1008@sysinfos.co.uk | UDP port 5060 | encryption optional | srtp off | ice off | enabled | registration: working
        Audio codecs: G722/16000, PCMU/8000
        """, report([working]))

        // A failing account carries its cause and SIP code in fixed words.
        var failing = working
        failing.diagnosis = AccountDiagnosis(cause: .wrongCredentials, code: 403)
        failing.enabled = false
        let text = report([failing])
        precondition(text.contains("registration: wrong_credentials (SIP 403)") && text.contains("| disabled |"))

        // No accounts or codecs still reads cleanly, and never mentions a password value.
        let empty = report([], codecs: [])
        precondition(empty.contains("Accounts: 0") && empty.hasSuffix("Audio codecs: not available"))
        precondition(!empty.lowercased().contains("password:"))

        print("DiagnosticsReportTests passed")
    }
}
