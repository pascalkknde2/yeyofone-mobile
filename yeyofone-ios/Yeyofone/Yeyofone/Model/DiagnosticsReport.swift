//
//  DiagnosticsReport.swift
//  Yeyofone
//
//  A plain-text summary a person can send to whoever supports them (Settings › Advanced › Share
//  diagnostics). Always English with fixed words, so it reads the same whatever language the app is
//  shown in. It names the extension and server, which support needs, but never a password.
//  The same layout as Android's DiagnosticsReport.kt.
//

import Foundation

struct ReportAccount: Equatable {
    var identity: String
    var transport: String
    var port: Int
    var encryption: String
    var srtp: Bool
    var ice: Bool
    var enabled: Bool
    var diagnosis: AccountDiagnosis
}

enum DiagnosticsReport {
    static func build(generatedAt: Date, app: String, system: String, device: String, network: String,
                      microphone: String, audioOutput: String, accounts: [ReportAccount], codecs: [String]) -> String {
        var lines = [
            "YeyoFone diagnostics",
            "Contains your extension and server address, no passwords.",
            "Generated: \(generatedAt.formatted(.iso8601))",
            "App: \(app)",
            "System: \(system)",
            "Device: \(device)",
            "Network: \(network)",
            "Microphone: \(microphone)",
            "Audio output: \(audioOutput)",
            "Accounts: \(accounts.count)",
        ]
        for account in accounts {
            let status = account.diagnosis.cause.code + (account.diagnosis.code.map { " (SIP \($0))" } ?? "")
            lines.append("- \(account.identity) | \(account.transport) port \(account.port) | encryption \(account.encryption)"
                + " | srtp \(account.srtp ? "on" : "off") | ice \(account.ice ? "on" : "off")"
                + " | \(account.enabled ? "enabled" : "disabled") | registration: \(status)")
        }
        lines.append("Audio codecs: \(codecs.isEmpty ? "not available" : codecs.joined(separator: ", "))")
        return lines.joined(separator: "\n")
    }
}
