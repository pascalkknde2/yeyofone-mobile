//
//  MoreSettingsScreens.swift
//  Yeyofone
//
//  Settings › More: Advanced (diagnostics), Social (invite and share) and About (version and licenses).
//

import AVFoundation
import Network
import SwiftUI
import UIKit

// MARK: Advanced

struct AdvancedSettingsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var network = NetworkMonitor()
    @State private var microphone = AVAudioApplication.shared.recordPermission
    @State private var currentOutput = AdvancedSettingsScreen.outputName()
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage(EngineLog.settingKey) private var debugLog = false
    @State private var logSize: Int64 = 0

    var body: some View {
        VStack(spacing: 0) {
            BackHeader(title: "Advanced") { store.screen = .settings }
            ScrollView {
                VStack(spacing: 20) {
                    GroupSection(title: "Network") {
                        IconRow(icon: network.icon, tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                title: "Connection", subtitle: network.label) { EmptyView() }
                    }
                    GroupSection(title: "Microphone") {
                        microphoneRow
                    }
                    GroupSection(title: "Audio output") {
                        IconRow(icon: "speaker.wave.2.fill", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                title: LocalizedStringKey(currentOutput.isEmpty ? String(localized: "Chosen when a call starts") : currentOutput),
                                subtitle: String(localized: "Available: \(store.availableRoutes.map(\.label).joined(separator: ", "))")) { EmptyView() }
                    }
                    GroupSection(title: "Accounts") {
                        if store.accounts.isEmpty {
                            InfoRow(title: String(localized: "No accounts"), detail: String(localized: "Add a SIP account in Settings › Accounts"))
                        }
                        ForEach(Array(store.accounts.enumerated()), id: \.element.id) { index, account in
                            let (label, color) = account.status(store.registration[account.id] ?? .notRegistered)
                            if index > 0 { RowDivider(leading: 16) }
                            InfoRow(title: account.displayName, detail: "sip:\(account.username)@\(account.domain)") {
                                StatusBadge(label: label, color: color)
                            }
                            // Say why, and what to do, when the account isn't simply working.
                            let detail = store.registrationDetail[account.id]
                            let diagnosis = AccountDiagnosis.make(
                                enabled: account.enabled, online: network.isOnline,
                                state: store.registration[account.id] ?? .notRegistered,
                                failureKind: detail?.failureKind ?? 0, sipCode: detail?.sipCode ?? 0)
                            if ![.working, .connecting, .turnedOff].contains(diagnosis.cause) {
                                RowDivider(leading: 16)
                                InfoRow(title: diagnosis.cause.title + (diagnosis.code.map { " (\($0))" } ?? ""),
                                        detail: diagnosis.cause.fix ?? "")
                            }
                        }
                    }
                    GroupSection(title: "Audio codecs") {
                        ForEach(Array(Codec.supported.enumerated()), id: \.offset) { index, codec in
                            if index > 0 { RowDivider(leading: 16) }
                            InfoRow(title: codec.name, detail: codec.detail)
                        }
                    }
                    GroupSection(title: "Support") {
                        ShareLink(item: supportReport, subject: Text("YeyoFone diagnostics")) {
                            IconRow(icon: "square.and.arrow.up", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                    title: "Share diagnostics",
                                    subtitle: String(localized: "Your extension and server address, no passwords."))
                        }
                        .buttonStyle(.plain)
                    }
                    VStack(alignment: .leading, spacing: 8) {
                        GroupSection(title: "Debugging") {
                            ToggleRow(icon: "ladybug.fill", tint: Palette.accentOrange, tileBackground: Palette.orangeLight,
                                      title: "Debug log", subtitle: "Record calling engine activity", isOn: $debugLog)
                            if logSize > 0 {
                                RowDivider(leading: 72)
                                ShareLink(item: EngineLog.url) {
                                    IconRow(icon: "square.and.arrow.up", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                            title: "Share debug log",
                                            subtitle: logSize.formatted(.byteCount(style: .file)))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        Text("The log can contain phone numbers and server addresses. It stays on this device unless you share it.")
                            .appFont(size: 12)
                            .foregroundStyle(Palette.textSecondary)
                            .padding(.horizontal, 4)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
        .onChange(of: scenePhase) { _, phase in
            // Back from Settings, the answer may have changed.
            if phase == .active { microphone = AVAudioApplication.shared.recordPermission; currentOutput = Self.outputName() }
        }
        .onChange(of: debugLog) { _, on in
            if on { EngineLog.start() } else { EngineLog.stop() }
            refreshLogSize()
        }
        .task {
            // The log grows during calls; keep the size current while the page is open.
            while !Task.isCancelled {
                refreshLogSize()
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    /// The name of the output the system is using right now, such as "Speaker" or "AirPods".
    static func outputName() -> String {
        AVAudioSession.sharedInstance().currentRoute.outputs.map(\.portName).joined(separator: ", ")
    }

    /// The text shared with support: facts about this phone and each account, never a password.
    private var supportReport: String {
        var system = utsname()
        uname(&system)
        let model = withUnsafeBytes(of: &system.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        let info = Bundle.main.infoDictionary
        let accounts = store.accounts.map { account in
            let detail = store.registrationDetail[account.id]
            return ReportAccount(
                identity: "\(account.username)@\(account.domain)", transport: account.transport.rawValue.uppercased(),
                port: account.port, encryption: account.srtpEnabled ? "required" : "optional", srtp: account.srtpEnabled,
                ice: account.iceEnabled, enabled: account.enabled,
                diagnosis: AccountDiagnosis.make(
                    enabled: account.enabled, online: network.isOnline, state: store.registration[account.id] ?? .notRegistered,
                    failureKind: detail?.failureKind ?? 0, sipCode: detail?.sipCode ?? 0))
        }
        return DiagnosticsReport.build(
            generatedAt: Date(),
            app: "\(info?["CFBundleShortVersionString"] as? String ?? "?") (\(info?["CFBundleVersion"] as? String ?? "?"))",
            system: "\(UIDevice.current.systemName) \(UIDevice.current.systemVersion)", device: model,
            network: network.reportWord,
            microphone: { switch microphone { case .granted: "allowed"; case .denied: "not allowed"; default: "not asked" } }(),
            audioOutput: "\(currentOutput.isEmpty ? "not chosen" : currentOutput) (available: \(store.availableRoutes.map { $0.rawValue.lowercased() }.joined(separator: ", ")))",
            accounts: accounts, codecs: Codec.supported.map(\.reportName))
    }

    /// Whether the microphone is allowed, with a way to the system setting when it isn't.
    @ViewBuilder private var microphoneRow: some View {
        switch microphone {
        case .granted:
            IconRow(icon: "mic.fill", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                    title: "Allowed", subtitle: String(localized: "Other people can hear you on calls.")) { EmptyView() }
        case .denied:
            Button {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            } label: {
                IconRow(icon: "mic.slash.fill", tint: Palette.accentRed, tileBackground: Palette.orangeLight,
                        title: "Not allowed",
                        subtitle: String(localized: "Tap to open settings and allow the microphone, or people won't hear you.")) { EmptyView() }
            }
            .buttonStyle(.plain)
        default:
            IconRow(icon: "mic", tint: Palette.textSecondary, tileBackground: Palette.backgroundGray,
                    title: "Not asked yet",
                    subtitle: String(localized: "You'll be asked when you make or answer your first call.")) { EmptyView() }
        }
    }

    private func refreshLogSize() {
        let attributes = try? FileManager.default.attributesOfItem(atPath: EngineLog.url.path())
        logSize = attributes?[.size] as? Int64 ?? 0
    }
}

/// The audio codecs compiled into the calling engine (see tools/build-pjsip-ios.sh).
private struct Codec {
    let name: String
    let detail: String
    /// The name as the SDP uses it, for support summaries.
    let reportName: String

    static let supported = [
        Codec(name: "G.722", detail: String(localized: "Wideband, 16 kHz"), reportName: "G722/16000"),
        Codec(name: "G.711 μ-law (PCMU)", detail: String(localized: "Narrowband, 8 kHz"), reportName: "PCMU/8000"),
        Codec(name: "G.711 A-law (PCMA)", detail: String(localized: "Narrowband, 8 kHz"), reportName: "PCMA/8000"),
    ]
}

/// Current connection type, from the system's network path.
@Observable
private final class NetworkMonitor {
    private(set) var path: NWPath?
    @ObservationIgnored private let monitor = NWPathMonitor()

    init() {
        monitor.pathUpdateHandler = { [weak self] path in
            MainActor.assumeIsolated { self?.path = path }
        }
        monitor.start(queue: .main)
    }

    deinit { monitor.cancel() }

    var isOnline: Bool { path?.status == .satisfied }

    /// A fixed English word for support summaries.
    var reportWord: String {
        guard let path, path.status == .satisfied else { return "offline" }
        if path.usesInterfaceType(.wifi) { return "wifi" }
        if path.usesInterfaceType(.cellular) { return "mobile data" }
        if path.usesInterfaceType(.wiredEthernet) { return "ethernet" }
        return "connected"
    }

    var label: String {
        guard let path, path.status == .satisfied else { return String(localized: "Offline") }
        if path.usesInterfaceType(.wifi) { return String(localized: "Wi-Fi") }
        if path.usesInterfaceType(.cellular) { return String(localized: "Mobile data") }
        if path.usesInterfaceType(.wiredEthernet) { return String(localized: "Ethernet") }
        return String(localized: "Connected")
    }

    var icon: String {
        guard let path, path.status == .satisfied else { return "wifi.slash" }
        return path.usesInterfaceType(.cellular) ? "antenna.radiowaves.left.and.right" : "wifi"
    }
}

private struct StatusBadge: View {
    let label: String
    let color: Color

    var body: some View {
        HStack(spacing: 6) {
            Circle().fill(color).frame(width: 8, height: 8)
            Text(label)
                .appFont(size: 12, weight: .semibold)
                .foregroundStyle(color)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(Capsule().fill(color.opacity(0.12)))
    }
}

/// Title and detail text with an optional trailing view; for values that aren't localized keys.
private struct InfoRow<Trailing: View>: View {
    let title: String
    let detail: String
    @ViewBuilder var trailing: Trailing

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title)
                    .appFont(size: 15, weight: .semibold)
                    .foregroundStyle(Palette.textPrimary)
                Text(verbatim: detail)
                    .appFont(size: 13)
                    .foregroundStyle(Palette.textSecondary)
                    .lineLimit(1)
                    .truncationMode(.middle)
            }
            Spacer(minLength: 8)
            trailing
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
    }
}

extension InfoRow where Trailing == EmptyView {
    init(title: String, detail: String) {
        self.init(title: title, detail: detail) { EmptyView() }
    }
}

// MARK: Social

struct SocialScreen: View {
    @Environment(AppStore.self) private var store

    var body: some View {
        VStack(spacing: 0) {
            BackHeader(title: "Social") { store.screen = .settings }
            ScrollView {
                VStack(spacing: 20) {
                    GroupSection(title: "Share") {
                        ShareLink(item: inviteMessage) {
                            IconRow(icon: "person.badge.plus", tint: Palette.accentGreen, tileBackground: Palette.successLight,
                                    title: "Invite a friend", subtitle: String(localized: "Tell people how to reach you on YeyoFone"))
                        }
                        .buttonStyle(.plain)
                        RowDivider()
                        if let card = contactCard {
                            ShareLink(item: card) {
                                IconRow(icon: "person.crop.rectangle", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                        title: "Share my contact", subtitle: String(localized: "Your name, extension and SIP address"))
                            }
                            .buttonStyle(.plain)
                        } else {
                            IconRow(icon: "person.crop.rectangle", tint: Palette.inactiveGray, tileBackground: Palette.backgroundGray,
                                    title: "Share my contact", subtitle: String(localized: "Add a SIP account first")) { EmptyView() }
                        }
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
    }

    private var inviteMessage: String {
        if let account = store.primaryAccount {
            String(localized: "I'm using YeyoFone for calls. You can reach me on extension \(account.username).")
        } else {
            String(localized: "I'm using YeyoFone for calls.")
        }
    }

    private var contactCard: String? {
        store.primaryAccount.map { account in
            [account.displayName, String(localized: "Extension \(account.username)"), "sip:\(account.username)@\(account.domain)"]
                .joined(separator: "\n")
        }
    }
}

// MARK: About

struct AboutScreen: View {
    @Environment(AppStore.self) private var store

    var body: some View {
        VStack(spacing: 0) {
            BackHeader(title: "About") { store.screen = .settings }
            ScrollView {
                VStack(spacing: 20) {
                    VStack(spacing: 10) {
                        Image(systemName: "phone.fill")
                            .appFont(size: 34, weight: .semibold)
                            .foregroundStyle(.white)
                            .frame(width: 76, height: 76)
                            .background(RoundedRectangle(cornerRadius: 20).fill(Palette.accentBlue))
                        Text(verbatim: "YeyoFone")
                            .appFont(size: 22, weight: .bold)
                            .foregroundStyle(Palette.textPrimary)
                        Text("Version \(AppInfo.version) (\(AppInfo.build))")
                            .appFont(size: 14)
                            .foregroundStyle(Palette.textSecondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)

                    GroupSection(title: "App") {
                        ValueRow(title: "Version", value: AppInfo.version)
                        RowDivider(leading: 16)
                        ValueRow(title: "Build", value: AppInfo.build)
                        RowDivider(leading: 16)
                        ValueRow(title: "iOS", value: UIDevice.current.systemVersion)
                    }
                    GroupSection(title: "Legal") {
                        Button { store.screen = .licenses } label: {
                            IconRow(icon: "doc.text.fill", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                    title: "Open-source licenses", subtitle: String(localized: "Software YeyoFone is built with"))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
    }
}

private struct ValueRow: View {
    let title: LocalizedStringKey
    let value: String

    var body: some View {
        HStack {
            Text(title)
                .appFont(size: 15, weight: .medium)
                .foregroundStyle(Palette.textPrimary)
            Spacer()
            Text(verbatim: value)
                .appFont(size: 15)
                .foregroundStyle(Palette.textSecondary)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
    }
}

struct LicensesScreen: View {
    @Environment(AppStore.self) private var store

    var body: some View {
        VStack(spacing: 0) {
            BackHeader(title: "Open-source licenses") { store.screen = .about }
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    GroupSection(title: "Calling engine") {
                        Link(destination: URL(string: "https://www.pjsip.org")!) {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack {
                                    Text(verbatim: "PJSIP")
                                        .appFont(size: 15, weight: .semibold)
                                        .foregroundStyle(Palette.textPrimary)
                                    Spacer()
                                    Text(verbatim: "GNU GPL v2")
                                        .appFont(size: 13, weight: .medium)
                                        .foregroundStyle(Palette.accentBlue)
                                }
                                Text("SIP signalling and audio. Includes third-party components under their own licenses, listed at pjsip.org.")
                                    .appFont(size: 13)
                                    .foregroundStyle(Palette.textSecondary)
                                    .multilineTextAlignment(.leading)
                            }
                            .padding(16)
                        }
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
    }
}
