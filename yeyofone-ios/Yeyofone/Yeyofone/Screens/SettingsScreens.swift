//
//  SettingsScreens.swift
//  Yeyofone
//
//  Ports of yeyofone-android ui/settings: SettingsScreen, AudioSettingsScreen, VideoSettingsScreen,
//  IncomingCallsSettingsScreen, LanguageSettingsScreen and RecordingsScreen.
//

import AVFoundation
import SwiftUI

// MARK: Settings

private struct SettingEntry: Identifiable {
    let icon: String
    let color: Color
    let title: String
    let subtitle: String
    var badge: String?
    var action: (() -> Void)?
    var id: String { title }
}

struct SettingsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var searching = false
    @State private var query = ""
    @AppStorage("appearance") private var appearance = Appearance.system

    private var sections: [(String, [SettingEntry])] {
        let accountCount = store.accounts.filter(\.enabled).count
        let sections: [(String, [SettingEntry])] = [
            (String(localized: "Account"), [
                SettingEntry(icon: "person.crop.circle.fill", color: Palette.accentBlue, title: String(localized: "Accounts"),
                             subtitle: String(localized: "\(accountCount) accounts connected")) { store.screen = .accounts },
                SettingEntry(icon: "building.2.fill", color: Palette.textPrimary, title: String(localized: "Enterprise Sign In"),
                             subtitle: String(localized: "Connect with your work account"), badge: String(localized: "New")) { store.screen = .enterprise },
            ]),
            (String(localized: "Audio & Video"), [
                SettingEntry(icon: "music.note", color: Palette.accentOrange, title: String(localized: "Audio"),
                             subtitle: String(localized: "Speaker, Microphone, Ringtones")) { store.screen = .audioSettings },
                // Video isn't implemented; debug builds only, as on Android.
                SettingEntry(icon: "video.fill", color: Palette.accentRed, title: String(localized: "Video"), subtitle: String(localized: "Camera, Resolution, Layout"),
                             action: debugOnly(String(localized: "Video")) { store.screen = .videoSettings }),
                SettingEntry(icon: "character.bubble.fill", color: Palette.accentRed, title: String(localized: "Translate"),
                             subtitle: String(localized: "Real-time language translation")) { store.screen = .translate },
            ]),
            (String(localized: "Call Settings"), [
                SettingEntry(icon: "phone.arrow.down.left.fill", color: Palette.accentGreen, title: String(localized: "Incoming Calls"),
                             subtitle: String(localized: "Do Not Disturb, Call Waiting, Forwarding")) { store.screen = .incomingCallsSettings },
                // Recording ships in release: the in-call Record action and this library go together.
                SettingEntry(icon: "record.circle", color: Palette.accentBlue, title: String(localized: "Recording Calls"),
                             subtitle: String(localized: "Saved recordings, Storage")) { store.screen = .recordings },
            ]),
            (String(localized: "More"), [
                SettingEntry(icon: "circle.lefthalf.filled", color: Palette.purple, title: String(localized: "Appearance"),
                             subtitle: appearance.title) { store.screen = .appearanceSettings },
                SettingEntry(icon: "globe", color: Palette.accentBlue, title: String(localized: "Language"),
                             subtitle: String(localized: "App language and voice preferences")) { store.screen = .languageSettings },
                SettingEntry(icon: "gearshape.fill", color: Palette.accentBlue, title: String(localized: "Advanced"),
                             subtitle: String(localized: "Network, Codecs, Debugging")) { store.screen = .advancedSettings },
                SettingEntry(icon: "square.and.arrow.up", color: Palette.accentGreen, title: String(localized: "Social"),
                             subtitle: String(localized: "Invite friends, share your contact")) { store.screen = .socialSettings },
                SettingEntry(icon: "info.circle.fill", color: Palette.inactiveGray, title: String(localized: "About"),
                             subtitle: String(localized: "Version \(AppInfo.version) • Licenses")) { store.screen = .about },
            ]),
        ]
        let trimmed = query.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return sections }
        return sections.compactMap { title, entries in
            let visible = entries.filter {
                $0.title.localizedCaseInsensitiveContains(trimmed) || $0.subtitle.localizedCaseInsensitiveContains(trimmed)
            }
            return visible.isEmpty ? nil : (title, visible)
        }
    }

    /// Keeps an entry's action in debug builds only; release builds open a "not available yet" page.
    private func debugOnly(_ title: String, _ action: @escaping () -> Void) -> (() -> Void)? {
        #if DEBUG
        action
        #else
        { store.screen = .unavailable(title) }
        #endif
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                if searching {
                    TextField("Search settings", text: $query)
                        .appFont(size: 17)
                        .autocorrectionDisabled()
                } else {
                    Text("Settings")
                        .appFont(size: 24, weight: .bold)
                        .tracking(-0.5)
                        .foregroundStyle(Palette.textPrimary)
                }
                Spacer()
                Button {
                    searching.toggle()
                    if !searching { query = "" }
                } label: {
                    Image(systemName: searching ? "xmark" : "magnifyingglass")
                        .appFont(size: 18, weight: .medium)
                        .foregroundStyle(Palette.textPrimary)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(searching ? "Cancel" : "Search settings")
            }
            .padding(.leading, 24)
            .padding(.trailing, 12)
            .padding(.vertical, 10)

            ScrollView {
                VStack(spacing: 20) {
                    if query.isEmpty {
                        premiumBanner
                    }
                    let visible = sections
                    ForEach(visible, id: \.0) { title, entries in
                        VStack(alignment: .leading, spacing: 8) {
                            Text(title)
                                .sectionLabelStyle(color: Palette.textSecondary, size: 13, tracking: 0.5)
                                .padding(.leading, 4)
                            VStack(spacing: 0) {
                                ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
                                    Button { entry.action?() } label: { row(entry) }
                                        .buttonStyle(.plain)
                                    if index < entries.count - 1 { RowDivider(leading: 66) }
                                }
                            }
                            .background(RoundedRectangle(cornerRadius: 16).fill(Palette.glass))
                        }
                    }
                    if visible.isEmpty {
                        Text("No matching settings")
                            .foregroundStyle(Palette.textSecondary)
                            .padding(.vertical, 48)
                    }
                    Text("YeyoFone • Version \(AppInfo.version)")
                        .appFont(size: 12)
                        .foregroundStyle(Palette.inactiveGray)
                        .padding(.vertical, 10)
                }
                .padding(.horizontal, 24)
                .padding(.top, 16)
                .padding(.bottom, 32)
            }
        }
    }

    private var premiumBanner: some View {
        Button { store.screen = .premium } label: {
            HStack(spacing: 14) {
                Image(systemName: "star.fill")
                    .appFont(size: 20)
                    .foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(.white.opacity(0.3)))
                VStack(alignment: .leading, spacing: 2) {
                    Text("Premium Features")
                        .appFont(size: 16, weight: .bold)
                    Text("Unlock HD calls, unlimited recording & more")
                        .appFont(size: 12)
                        .opacity(0.9)
                }
                .foregroundStyle(.white)
                Spacer()
                Image("PremiumBird")
                    .resizable()
                    .scaledToFit()
                    .frame(width: 52, height: 52)
            }
            .padding(.leading, 18).padding(.vertical, 18).padding(.trailing, 12)
            .background(
                RoundedRectangle(cornerRadius: 20)
                    .fill(LinearGradient(colors: [Palette.premiumGradientStart, Palette.premiumGradientEnd], startPoint: .topLeading, endPoint: .bottomTrailing))
            )
            .shadow(color: Palette.accentBlue.opacity(0.2), radius: 8, y: 4)
        }
        .buttonStyle(PressScaleStyle(scale: 0.98))
    }

    private func row(_ entry: SettingEntry) -> some View {
        HStack(spacing: 14) {
            IconTile(icon: entry.icon, tint: entry.color, size: 36, corner: 10)
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.title)
                    .appFont(size: 15, weight: .medium)
                    .foregroundStyle(Palette.textPrimary)
                Text(entry.subtitle)
                    .appFont(size: 13)
                    .foregroundStyle(Palette.textSecondary)
            }
            Spacer(minLength: 8)
            if let badge = entry.badge {
                Text(badge.uppercased())
                    .appFont(size: 10, weight: .bold)
                    .foregroundStyle(Palette.accentGreen)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(RoundedRectangle(cornerRadius: 8).fill(Palette.successLight))
            }
            Chevron()
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }
}

// MARK: Audio

struct AudioSettingsScreen: View {
    @Environment(AppStore.self) private var store
    @AppStorage("speakerVolume") private var volume = 0.7
    @State private var showDevices = false

    var body: some View {
        if showDevices {
            SettingsPageLayout(title: "Output device", onBack: { showDevices = false }) {
                GroupSection(title: "Available devices") {
                    ForEach(Array(store.availableRoutes.enumerated()), id: \.element.id) { index, route in
                        if index > 0 { RowDivider(leading: 20) }
                        ChoiceRow(title: route.label, selected: route == store.selectedRoute) { store.selectedRoute = route }
                    }
                }
                PageNote(text: "Calls play through the device you choose. Connect headphones or a Bluetooth headset to see them here.")
            }
        } else {
            main
        }
    }

    private var main: some View {
        VStack(spacing: 0) {
            BackHeader(title: "Audio") { store.screen = .settings }
            ScrollView {
                VStack(spacing: 20) {
                    GroupSection(title: "Output") {
                        HStack(spacing: 16) {
                            IconTile(icon: "speaker.wave.2.fill", tint: Palette.accentBlue, background: Palette.primaryLight)
                            VStack(alignment: .leading, spacing: 4) {
                                Text("Speaker volume")
                                    .appFont(size: 15, weight: .semibold)
                                    .foregroundStyle(Palette.textPrimary)
                                HStack(spacing: 8) {
                                    Image(systemName: "speaker.fill").appFont(size: 13)
                                    Slider(value: $volume)
                                        .tint(Palette.accentBlue)
                                        .onChange(of: volume) { _, value in store.setSpeakerVolume(value) }
                                    Image(systemName: "speaker.wave.3.fill").appFont(size: 13)
                                }
                                .foregroundStyle(Palette.textSecondary)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                        if store.availableRoutes.count > 1 {
                            RowDivider(leading: 76)
                            Button { showDevices = true } label: {
                                IconRow(icon: "music.note", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                        title: "Output device", subtitle: store.selectedRoute.label)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    PageNote(text: "Calls ring with the ringtone chosen in your iPhone’s Settings › Sounds & Haptics.")
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
    }
}

// MARK: Video

struct VideoSettingsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var frontCamera = true
    @State private var resolution = 1
    @State private var layout = 0
    private let resolutions = ["480p", "720p HD", "1080p Full HD", "4K Ultra HD"]
    private let layouts = [
        (String(localized: "Speaker view"), String(localized: "Active speaker fills screen")),
        (String(localized: "Grid view"), String(localized: "All participants equal size")),
        (String(localized: "Gallery view"), String(localized: "Horizontal scrolling")),
    ]

    var body: some View {
        VStack(spacing: 0) {
            BackHeader(title: "Video") { store.screen = .settings }
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Camera preview").sectionLabelStyle().padding(.leading, 4)
                        ZStack {
                            LinearGradient(colors: [Palette.cardGradientStart, Palette.cardGradientEnd], startPoint: .topLeading, endPoint: .bottomTrailing)
                            RadialGradient(colors: [.white.opacity(0.1), .clear], center: .center, startRadius: 0, endRadius: 180)
                            Image(systemName: "video.fill")
                                .appFont(size: 40)
                                .foregroundStyle(.white.opacity(0.2))
                        }
                        .frame(height: 200)
                        .clipShape(RoundedRectangle(cornerRadius: 20))
                        .overlay(alignment: .bottomTrailing) {
                            Button { frontCamera.toggle() } label: {
                                Image(systemName: "arrow.triangle.2.circlepath.camera.fill")
                                    .foregroundStyle(.white)
                                    .frame(width: 40, height: 40)
                                    .background(Circle().fill(.white.opacity(0.2)))
                            }
                            .padding(12)
                            .accessibilityLabel("Flip camera")
                        }
                    }
                    GroupSection(title: "Camera") {
                        Button { frontCamera.toggle() } label: {
                            IconRow(icon: "video.fill", tint: Palette.accentOrange, tileBackground: Palette.orangeLight,
                                    title: "Camera device", subtitle: frontCamera ? String(localized: "Front camera") : String(localized: "Rear camera")) {
                                Image(systemName: "arrow.triangle.2.circlepath.camera").foregroundStyle(Palette.inactiveGray)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                    GroupSection(title: "Resolution") {
                        FlowLayout(spacing: 8) {
                            ForEach(resolutions.indices, id: \.self) { index in
                                let active = resolution == index
                                Button { resolution = index } label: {
                                    Text(resolutions[index])
                                        .appFont(size: 13, weight: .semibold)
                                        .foregroundStyle(active ? Palette.accentBlue : Palette.textSecondary)
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 9)
                                        .background(Capsule().fill(active ? Palette.primaryLight : Palette.backgroundGray))
                                        .overlay(Capsule().stroke(active ? Palette.accentBlue : Palette.borderLight, lineWidth: 1))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(16)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    GroupSection(title: "Layout") {
                        ForEach(layouts.indices, id: \.self) { index in
                            if index > 0 { RowDivider(leading: 20) }
                            Button { layout = index } label: {
                                HStack(spacing: 12) {
                                    RadioDot(selected: layout == index)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(layouts[index].0)
                                            .appFont(size: 15, weight: .medium)
                                            .foregroundStyle(Palette.textPrimary)
                                        Text(layouts[index].1)
                                            .appFont(size: 12)
                                            .foregroundStyle(Palette.inactiveGray)
                                    }
                                    Spacer()
                                }
                                .padding(.horizontal, 20)
                                .padding(.vertical, 14)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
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

private struct RadioDot: View {
    let selected: Bool

    var body: some View {
        Circle()
            .fill(selected ? Palette.accentBlue : .clear)
            .overlay(Circle().stroke(selected ? Palette.accentBlue : Palette.radioBorder, lineWidth: 2))
            .overlay { if selected { Circle().fill(.white).frame(width: 8, height: 8) } }
            .frame(width: 20, height: 20)
    }
}

/// Wrapping row layout, standing in for Compose's FlowRow.
private struct FlowLayout: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(subviews, width: proposal.width ?? .infinity)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        return CGSize(width: proposal.width ?? rows.map(\.width).max() ?? 0, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(subviews, width: bounds.width) {
            var x = bounds.minX
            for index in row.indices {
                let size = subviews[index].sizeThatFits(.unspecified)
                subviews[index].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    private func arrange(_ subviews: Subviews, width: CGFloat) -> [(indices: [Int], width: CGFloat, height: CGFloat)] {
        var rows: [(indices: [Int], width: CGFloat, height: CGFloat)] = []
        var current: (indices: [Int], width: CGFloat, height: CGFloat) = ([], 0, 0)
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(.unspecified)
            let needed = current.indices.isEmpty ? size.width : current.width + spacing + size.width
            if needed > width, !current.indices.isEmpty {
                rows.append(current)
                current = ([index], size.width, size.height)
            } else {
                current = (current.indices + [index], needed, max(current.height, size.height))
            }
        }
        if !current.indices.isEmpty { rows.append(current) }
        return rows
    }
}

// MARK: Incoming calls

struct IncomingCallsSettingsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var showForwarding = false

    var body: some View {
        if showForwarding {
            if let accountId = store.primaryAccount?.id {
                CallForwardingPage(accountId: accountId, onClose: { showForwarding = false })
            } else {
                Color.clear.onAppear { showForwarding = false }
            }
        } else {
            main
        }
    }

    @ViewBuilder private var main: some View {
        let accountId = store.primaryAccount?.id
        let prefs = Binding(
            get: { accountId.map(store.preferences(for:)) ?? AccountPreferences() },
            set: { value in if let accountId { store.setPreferences(value, for: accountId) } }
        )
        VStack(spacing: 0) {
            BackHeader(title: "Incoming Calls") { store.screen = .settings }
            ScrollView {
                VStack(spacing: 20) {
                    GroupSection(title: "General") {
                        ToggleRow(icon: "bell.fill", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                  title: "Allow Incoming Calls", subtitle: "Receive calls on this device", isOn: prefs.allowIncoming)
                        RowDivider()
                        ToggleRow(icon: "phone.arrow.down.left.fill", tint: Palette.accentGreen, tileBackground: Palette.successLight,
                                  title: "Auto Answer", subtitle: "Answer calls when no other call is in progress", isOn: prefs.autoAnswer)
                    }
                    GroupSection(title: "Call Handling") {
                        ToggleRow(icon: "phone.badge.waveform.fill", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                  title: "Call Waiting", subtitle: "Notify when another call comes in", isOn: prefs.callWaiting)
                        RowDivider()
                        Button { showForwarding = true } label: {
                            IconRow(icon: "phone.arrow.right.fill", tint: Palette.accentBlue, tileBackground: Palette.primaryLight,
                                    title: "Call Forwarding",
                                    subtitle: store.primaryAccount.flatMap { store.forwardingState(for: $0.id) }.forwardingSummary)
                        }
                        .buttonStyle(.plain)
                        RowDivider()
                        ToggleRow(icon: "moon.fill", tint: Palette.pink, tileBackground: Palette.pinkLight,
                                  title: "Do Not Disturb", subtitle: "Turn calls away as busy", isOn: prefs.doNotDisturb)
                    }
                    PageNote(text: "Your iPhone rings and vibrates for calls using Settings › Sounds & Haptics. To hear who’s calling, turn on Announce Calls in your iPhone’s Siri settings.")
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
    }
}

/// Call forwarding for one account, read from and saved through the relay. Opened from
/// Settings › Incoming Calls (first account) and from Account Details.
struct CallForwardingPage: View {
    @Environment(AppStore.self) private var store
    let accountId: UUID
    let onClose: () -> Void
    @State private var enabled = false
    @State private var number = ""
    @State private var loading = false
    @State private var saving = false
    @State private var error: String?

    var body: some View {
        SettingsPageLayout(title: "Call Forwarding", onBack: { if !saving { onClose() } }) {
            if !store.forwardingAvailable {
                status("Not available", "Call forwarding isn’t available in this build.")
            } else if !store.hasRelayCredential(accountId) {
                status("Not set up", ForwardingResult.notConfigured.message ?? "")
                PageButton(title: "Open Account Details") { store.screen = .accountDetail(accountId) }
            } else {
                form
            }
        }
        .task {
            guard store.forwardingAvailable, store.hasRelayCredential(accountId) else { return }
            show(store.forwardingState(for: accountId))
            loading = true
            let result = await store.refreshForwarding(accountId)
            loading = false
            if case let .success(state) = result { show(state) } else { error = result.message }
        }
    }

    @ViewBuilder private var form: some View {
        GroupSection(title: "Call Forwarding") {
            Toggle("Enable call forwarding", isOn: $enabled)
                .tint(Palette.accentGreen)
                .appFont(size: 15, weight: .medium)
                .foregroundStyle(Palette.textPrimary)
                .padding(.horizontal, 20)
                .padding(.vertical, 12)
                .disabled(busy)
            RowDivider(leading: 20)
            TextField("Forward to number", text: $number)
                .keyboardType(.phonePad)
                .disabled(!enabled || busy)
                .appFont(size: 16)
                .padding(.horizontal, 20)
                .padding(.vertical, 14)
                .opacity(enabled ? 1 : 0.5)
        }
        HStack(spacing: 8) {
            if loading { ProgressView().controlSize(.small) }
            Text(verbatim: loading ? String(localized: "Checking with your phone system…")
                 : store.forwardingState(for: accountId).confirmedSummary)
                .appFont(size: 13)
                .foregroundStyle(Palette.textSecondary)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 4)
        if let error {
            Text(verbatim: error)
                .appFont(size: 13)
                .foregroundStyle(Palette.accentRed)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
        }
        PageNote(text: "Your phone system forwards the calls, so forwarding works even when this app is closed.")
        PageButton(title: saving ? "Saving…" : "Save", enabled: !busy) { save() }
    }

    private var busy: Bool { loading || saving }

    private func status(_ title: LocalizedStringKey, _ detail: String) -> some View {
        GroupSection(title: "Status") {
            IconRow(icon: "phone.arrow.right.fill", tint: Palette.inactiveGray, tileBackground: Palette.backgroundGray,
                    title: title, subtitle: detail) { EmptyView() }
        }
    }

    private func show(_ state: ForwardingState?) {
        enabled = state?.enabled ?? false
        number = state?.destination ?? ""
    }

    private func save() {
        let trimmed = number.trimmingCharacters(in: .whitespaces)
        if enabled && !ForwardingRelay.isValidDestination(trimmed) {
            error = String(localized: "Enter a valid phone number or extension")
            return
        }
        error = nil
        saving = true
        Task {
            let result = await store.setForwarding(ForwardingState(enabled: enabled, destination: enabled ? trimmed : nil), for: accountId)
            saving = false
            if case .success = result { onClose() } else { error = result.message }
        }
    }
}

extension Optional where Wrapped == ForwardingState {
    /// One-line summary for settings rows.
    var forwardingSummary: String {
        if let state = self, state.enabled, let destination = state.destination {
            return String(localized: "Forwarding to \(destination)")
        }
        return String(localized: "Forward calls to another number")
    }

    /// What the phone system last confirmed, for the forwarding page.
    var confirmedSummary: String {
        guard let state = self else { return String(localized: "Your phone system hasn’t confirmed a setting yet.") }
        if state.enabled, let destination = state.destination {
            return String(localized: "Your phone system confirmed: forwarding to \(destination).")
        }
        return String(localized: "Your phone system confirmed: forwarding is off.")
    }
}

// MARK: Language

private struct AppLanguage: Identifiable {
    let tag: String
    let label: String
    let flag: String
    var id: String { tag }
}

private var appLanguages: [AppLanguage] {
    [
        AppLanguage(tag: "en-US", label: String(localized: "English (US)"), flag: "🇺🇸"),
        AppLanguage(tag: "en-GB", label: String(localized: "English (UK)"), flag: "🇬🇧"),
        AppLanguage(tag: "es", label: String(localized: "Español"), flag: "🇪🇸"),
        AppLanguage(tag: "fr", label: String(localized: "Français"), flag: "🇫🇷"),
        AppLanguage(tag: "de", label: String(localized: "Deutsch"), flag: "🇩🇪"),
    ]
}

/// The app's language, matching the localization iOS chose for this launch.
private enum AppLanguagePreference {
    static var current: String {
        let preferred = Bundle.main.preferredLocalizations.first ?? "en"
        return preferred == "en" ? "en-US" : preferred
    }

    /// iOS reads this when the app starts, so the new language shows on the next launch.
    static func set(_ tag: String) {
        UserDefaults.standard.set([tag], forKey: "AppleLanguages")
    }
}

struct LanguageSettingsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var languageTag = AppLanguagePreference.current
    @State private var restartNeeded = false
    @AppStorage("autoTranslate") private var autoTranslate = true
    @AppStorage("voiceAccent") private var accentTag = "en-US"
    @State private var expanded = false
    @State private var showAccents = false

    var body: some View {
        if showAccents {
            SettingsPageLayout(title: "Voice Accent", onBack: { showAccents = false }) {
                GroupSection(title: "Voice Accent") {
                    ForEach(Array(appLanguages.enumerated()), id: \.element.id) { index, language in
                        if index > 0 { RowDivider(leading: 20) }
                        ChoiceRow(title: "\(language.flag)  \(language.label)", selected: language.tag == accentTag) {
                            accentTag = language.tag
                        }
                    }
                }
                PageNote(text: "The accent used for spoken announcements, such as the caller's name.")
            }
        } else {
            main
        }
    }

    @ViewBuilder private var main: some View {
        let selected = appLanguages.first { $0.tag == languageTag } ?? appLanguages[0]
        VStack(spacing: 0) {
            BackHeader(title: "Language") { store.screen = .settings }
            ScrollView {
                VStack(spacing: 22) {
                    GroupSection(title: "App Language", bordered: true) {
                        Button { withAnimation { expanded.toggle() } } label: {
                            languageRow(selected, trailing: expanded ? "chevron.up" : "chevron.down", tint: Palette.inactiveGray)
                                .padding(.vertical, 2)
                        }
                        .buttonStyle(.plain)
                        if expanded {
                            ForEach(appLanguages) { language in
                                RowDivider(leading: 20)
                                Button {
                                    if language.tag != languageTag {
                                        languageTag = language.tag
                                        AppLanguagePreference.set(language.tag)
                                        restartNeeded = language.tag != AppLanguagePreference.current
                                    }
                                    withAnimation { expanded = false }
                                } label: {
                                    languageRow(language, trailing: language.tag == languageTag ? "checkmark" : nil, tint: Color(hex: 0x22C55E))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    if restartNeeded {
                        Text("Restart YeyoFone to use the new language.")
                            .appFont(size: 13)
                            .foregroundStyle(Palette.textSecondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 4)
                            .padding(.top, -12)
                    }
                    GroupSection(title: "Voice & Translation", bordered: true) {
                        ToggleRow(icon: "globe", tint: Palette.purple, tileBackground: Palette.purpleLight,
                                  title: "Auto-Translate", subtitle: "Translate incoming messages", isOn: $autoTranslate)
                        RowDivider(leading: 20)
                        Button { showAccents = true } label: {
                            IconRow(icon: "mic.fill", tint: Palette.pink, tileBackground: Palette.pinkLight,
                                    title: "Voice Accent", subtitle: accentLabel)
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

    private var accentLabel: String {
        let american = String(localized: "American English")
        return accentTag == "en-US" ? american : appLanguages.first { $0.tag == accentTag }?.label ?? american
    }

    private func languageRow(_ language: AppLanguage, trailing: String?, tint: Color) -> some View {
        HStack(spacing: 12) {
            Text(language.flag).appFont(size: 20)
            Text(language.label)
                .appFont(size: 15, weight: .medium)
                .foregroundStyle(Palette.textPrimary)
            Spacer()
            if let trailing {
                Image(systemName: trailing)
                    .appFont(size: 14, weight: .semibold)
                    .foregroundStyle(tint)
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }
}

// MARK: Recordings

struct RecordingsScreen: View {
    @Environment(AppStore.self) private var store
    @State private var query = ""
    @State private var recordings: [SavedRecording] = []
    @State private var player: AVAudioPlayer?
    @State private var playingID: URL?
    @State private var pendingDelete: SavedRecording?
    @State private var problem: String?

    /// Playing a file would take over the call's audio, and deleting could hit the file being recorded.
    private var inCall: Bool { store.activeCall != nil || store.incomingCall != nil }

    private var filtered: [SavedRecording] {
        let trimmed = query.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty ? recordings : recordings.filter { $0.title.localizedCaseInsensitiveContains(trimmed) }
    }

    var body: some View {
        VStack(spacing: 0) {
            BackHeader(title: "Recordings") { stopPlayback(); store.screen = .settings }
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    if inCall {
                        banner(String(localized: "Recordings can be played after the call ends."), color: Palette.accentBlue)
                    }
                    if let problem {
                        banner(problem, color: Palette.accentRed).onTapGesture { self.problem = nil }
                    }
                    storage
                    PageNote(text: "Recordings are saved only on this phone. The other person isn’t told when you record, so check the rules where you and they are before recording.")
                    SearchField(placeholder: "Search recordings…", text: $query, background: Palette.glass)
                        .clipShape(Capsule())
                    Text("Recent Recordings").sectionLabelStyle().padding(.leading, 4)
                    if filtered.isEmpty {
                        emptyState
                    } else {
                        VStack(spacing: 8) {
                            ForEach(filtered) { recording in row(recording) }
                        }
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 24)
                .padding(.bottom, 32)
            }
        }
        .onAppear(perform: load)
        .onDisappear(perform: stopPlayback)
        .onChange(of: inCall) { _, calling in if calling { stopPlayback() } }
        .confirmationDialog("Delete recording?", isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
                            titleVisibility: .visible, presenting: pendingDelete) { recording in
            Button("Delete", role: .destructive) { delete(recording) }
        } message: { recording in
            Text("Delete the recording of \(recording.title)? This can’t be undone.")
        }
    }

    private var storage: some View {
        let used = recordings.reduce(0) { $0 + $1.bytes }
        let total = totalCapacity
        return GroupSection(title: "Storage") {
            VStack(alignment: .leading, spacing: 0) {
                HStack {
                    Text("Storage Used")
                        .appFont(size: 14, weight: .semibold)
                        .foregroundStyle(Palette.textPrimary)
                    Spacer()
                    Text(verbatim: "\(ByteCountFormatter.string(fromByteCount: used, countStyle: .file)) / \(ByteCountFormatter.string(fromByteCount: total, countStyle: .file))")
                        .appFont(size: 13)
                        .foregroundStyle(Palette.textSecondary)
                }
                GeometryReader { geometry in
                    let fraction = total > 0 ? min(max(Double(used) / Double(total), 0), 1) : 0
                    Capsule().fill(Palette.borderLight)
                        .overlay(alignment: .leading) {
                            Capsule().fill(Palette.accentBlue).frame(width: geometry.size.width * fraction)
                        }
                }
                .frame(height: 8)
                .padding(.top, 12)
                Text("\(recordings.count) recordings saved")
                    .appFont(size: 12)
                    .foregroundStyle(Palette.inactiveGray)
                    .padding(.top, 8)
            }
            .padding(20)
        }
    }

    private func banner(_ text: String, color: Color) -> some View {
        Text(verbatim: text)
            .appFont(size: 14)
            .foregroundStyle(color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(RoundedRectangle(cornerRadius: 14).fill(color.opacity(0.12)))
    }

    private var emptyState: some View {
        VStack(spacing: 8) {
            Image(systemName: "mic.fill")
                .appFont(size: 28)
                .foregroundStyle(Palette.inactiveGray)
            (query.isEmpty ? Text("No recordings yet") : Text("No matches"))
                .appFont(size: 16, weight: .semibold)
                .foregroundStyle(Palette.textPrimary)
            (query.isEmpty ? Text("Saved recordings on this device will appear here.") : Text("Try another name."))
                .appFont(size: 13)
                .foregroundStyle(Palette.textSecondary)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 36)
        .background(RoundedRectangle(cornerRadius: 20).fill(Palette.glass))
    }

    private func row(_ recording: SavedRecording) -> some View {
        let playing = playingID == recording.url
        return HStack(spacing: 14) {
            Button { toggle(recording) } label: {
                HStack(spacing: 14) {
                    IconTile(icon: playing ? "pause.fill" : "play.fill", tint: inCall ? Palette.inactiveGray : Palette.accentBlue,
                             background: Palette.primaryLight)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: recording.title)
                            .appFont(size: 15, weight: .semibold)
                            .foregroundStyle(Palette.textPrimary)
                            .lineLimit(1)
                        Text(verbatim: "\(recording.durationText) · \(recording.date.formatted(date: .abbreviated, time: .shortened)) · \(ByteCountFormatter.string(fromByteCount: recording.bytes, countStyle: .file))")
                            .appFont(size: 13)
                            .foregroundStyle(Palette.textSecondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 8)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(playing ? Text("Pause \(recording.title)") : Text("Play \(recording.title)"))
            Button { pendingDelete = recording } label: {
                Image(systemName: "trash")
                    .appFont(size: 16)
                    .foregroundStyle(inCall ? Palette.inactiveGray : Palette.textSecondary)
                    .frame(width: 36, height: 36)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Delete \(recording.title)"))
        }
        .disabled(inCall)
        .padding(.horizontal, 18)
        .padding(.vertical, 14)
        .background(RoundedRectangle(cornerRadius: 20).fill(Palette.glass))
    }

    private func load() { recordings = SavedRecording.all() }

    private func toggle(_ recording: SavedRecording) {
        if playingID == recording.url { stopPlayback(); return }
        stopPlayback()
        guard !inCall else { return }
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback)
            try AVAudioSession.sharedInstance().setActive(true)
            let next = try AVAudioPlayer(contentsOf: recording.url)
            guard next.play() else { throw CocoaError(.fileReadCorruptFile) }
            player = next
            playingID = recording.url
            problem = nil
        } catch {
            problem = String(localized: "This recording could not be played.")
        }
    }

    private func delete(_ recording: SavedRecording) {
        if playingID == recording.url { stopPlayback() }
        if !recording.delete() { problem = String(localized: "This recording could not be deleted.") }
        load()
    }

    private func stopPlayback() {
        player?.stop()
        player = nil
        playingID = nil
    }

    private var totalCapacity: Int64 {
        Int64((try? URL.documentsDirectory.resourceValues(forKeys: [.volumeTotalCapacityKey]).volumeTotalCapacity) ?? 0)
    }
}
