//
//  SetupTestScreen.swift
//  Yeyofone
//
//  "Test your setup": the account is registered, the microphone is allowed, and then a call to an
//  echo number that plays your voice back, so one call shows whether audio works in both directions.
//  Port of Android's SetupTestScreen.kt.
//

import AVFoundation
import Network
import SwiftUI
import UIKit

struct SetupTestScreen: View {
    @Environment(AppStore.self) private var store
    @Environment(\.scenePhase) private var scenePhase
    let accountId: UUID
    @State private var microphone = AVAudioApplication.shared.recordPermission
    @State private var online = true
    @State private var echoNumber = "*9196"
    @State private var monitor = NWPathMonitor()

    var body: some View {
        let account = store.accounts.first { $0.id == accountId }
        let detail = store.registrationDetail[accountId]
        let checks = SetupChecks.make(
            enabled: account?.enabled ?? false, online: online, state: store.registration[accountId] ?? .notRegistered,
            failureKind: detail?.failureKind ?? 0, sipCode: detail?.sipCode ?? 0, micAllowed: microphone == .granted)
        let ready = SetupChecks.readyForEchoCall(checks)
        SettingsPageLayout(title: "Test your setup", onBack: { store.screen = .accountDetail(accountId) }) {
            PageNote(text: "Check that this account can make and receive calls with sound in both directions.")
            GroupSection(title: "Checks") {
                ForEach(Array(checks.enumerated()), id: \.offset) { index, check in
                    if index > 0 { RowDivider(leading: 72) }
                    row(check, account: account)
                }
            }
            PageNote(text: "The echo test plays your own voice back a moment after you speak. If you hear yourself, sound works both ways.")
            VStack(alignment: .leading, spacing: 6) {
                Text("Echo test number").appFont(size: 13).foregroundStyle(Palette.textSecondary)
                TextField("*9196", text: $echoNumber)
                    .keyboardType(.numbersAndPunctuation)
                    .autocorrectionDisabled()
                    .padding(14)
                    .background(RoundedRectangle(cornerRadius: 14).fill(Palette.glass))
            }
            PageButton(title: "Call the echo test", enabled: ready && !echoNumber.trimmingCharacters(in: .whitespaces).isEmpty) {
                store.startCall(to: echoNumber.trimmingCharacters(in: .whitespaces))
            }
            if !ready { PageNote(text: "Fix the checks above to enable the call.") }
        }
        .onAppear {
            monitor.pathUpdateHandler = { path in
                Task { @MainActor in online = path.status == .satisfied }
            }
            monitor.start(queue: .main)
        }
        .onDisappear { monitor.cancel() }
        .onChange(of: scenePhase) { _, phase in
            // Back from Settings, the answer may have changed.
            if phase == .active { microphone = AVAudioApplication.shared.recordPermission }
        }
    }

    @ViewBuilder
    private func row(_ check: SetupCheck, account: SipAccount?) -> some View {
        switch check.kind {
        case .registration:
            switch check.state {
            case .pass:
                IconRow(icon: "checkmark.circle.fill", tint: Palette.accentGreen, tileBackground: Palette.primaryLight,
                        title: "Account registered",
                        subtitle: String(localized: "Connected to \(account?.domain ?? "")")) { EmptyView() }
            case .waiting:
                IconRow(icon: "hourglass", tint: Palette.accentOrange, tileBackground: Palette.orangeLight,
                        title: "Connecting…", subtitle: "") { EmptyView() }
            case .fail:
                IconRow(icon: "exclamationmark.triangle.fill", tint: Palette.accentRed, tileBackground: Palette.orangeLight,
                        title: LocalizedStringKey(check.cause?.title ?? ""), subtitle: check.cause?.fix ?? "") { EmptyView() }
            }
        case .microphone:
            if check.state == .pass {
                IconRow(icon: "checkmark.circle.fill", tint: Palette.accentGreen, tileBackground: Palette.primaryLight,
                        title: "Allowed", subtitle: String(localized: "Other people can hear you on calls.")) { EmptyView() }
            } else {
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                } label: {
                    IconRow(icon: "mic.slash.fill", tint: Palette.accentRed, tileBackground: Palette.orangeLight,
                            title: "Not allowed",
                            subtitle: String(localized: "Tap to open settings and allow the microphone, or people won't hear you.")) { EmptyView() }
                }
                .buttonStyle(.plain)
            }
        }
    }
}
