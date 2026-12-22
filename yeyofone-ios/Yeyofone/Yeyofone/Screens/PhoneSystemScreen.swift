//
//  PhoneSystemScreen.swift
//  Yeyofone
//
//  Settings › Phone system: connect the FusionPBX add-on, then voicemail, ring groups, queues and fax.
//

import AVFoundation
import SwiftUI
import UIKit

private enum PhoneSystemTab: String, CaseIterable, Identifiable {
    case voicemail, ringGroups, queues, fax, hotDesk
    var id: String { rawValue }
    var title: LocalizedStringKey {
        switch self {
        case .voicemail: "Voicemail"
        case .ringGroups: "Ring groups"
        case .queues: "Queues"
        case .fax: "Fax"
        case .hotDesk: "Hot desk"
        }
    }
}

struct PhoneSystemScreen: View {
    @Environment(AppStore.self) private var store
    @State private var connected = PbxClient.configured
    @State private var me = PbxMe()
    @State private var address = PbxClient.savedURL
    @State private var key = ""
    @State private var busy = false
    @State private var error: PbxError?
    @State private var tab = PhoneSystemTab.voicemail
    @State private var voicemails: [PbxVoicemail] = []
    @State private var groups: [PbxRingGroup] = []
    @State private var queues: [PbxQueue] = []
    @State private var faxes: [PbxFaxBox] = []
    @State private var desks: [PbxHotDesk] = []
    @State private var deskInput: [String: String] = [:]
    @State private var playing: String?
    @State private var paused = false
    @State private var copied = false
    @State private var player: AVAudioPlayer?
    @State private var deleting: PbxVoicemail?
    @State private var sharing: URL?
    @State private var reload = 0

    var body: some View {
        SettingsPageLayout(title: "Phone system", glassBack: true, onBack: { stop(); store.screen = .settings }) {
            if let error { PageNote(text: LocalizedStringKey(String(localized: error.message))) }
            if connected { connectedBody } else { connectBody }
        }
        .confirmationDialog("Delete this voicemail from the PBX?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                if let message = deleting { act("voicemail_delete", ["uuid": message.id]) }
                deleting = nil
            }
        }
        .sheet(isPresented: Binding(get: { sharing != nil }, set: { if !$0 { sharing = nil } })) {
            if let sharing { ShareSheet(url: sharing) }
        }
        .task(id: connected) {
            guard connected else { return }
            switch await PbxClient.call("me") {
            case let .success(data): me = PbxParse.me(data); error = nil
            case let .failure(e): error = e
            }
        }
        .task(id: "\(connected)-\(tab.rawValue)-\(reload)-\(me.voicemail)\(me.ringGroups)\(me.queues)\(me.fax)") {
            guard connected else { return }
            // Queues refresh every few seconds, the rest once a minute; cancelled when the tab changes.
            while !Task.isCancelled {
                await refresh()
                try? await Task.sleep(for: .seconds(tab == .queues ? 5 : 60))
            }
        }
        .onDisappear { stop() }
    }

    // MARK: Connect

    private var connectBody: some View {
        VStack(spacing: 20) {
            GroupSection(title: "PBX connection") {
                VStack(spacing: 12) {
                    field("PBX address (https://…)", text: $address, secure: false)
                    field("FusionPBX API key", text: $key, secure: true)
                }
                .padding(16)
            }
            PageNote(text: "Connect the PBX add-on to manage voicemail, ring groups, call queues and fax from here. Your API key is stored in the Keychain on this phone.")
            PageButton(title: "Connect", enabled: !busy && !address.isEmpty && !key.isEmpty) {
                Task {
                    busy = true
                    switch await PbxClient.connect(address: address, key: key) {
                    case .success: key = ""; error = nil; connected = true
                    case let .failure(e): error = e
                    }
                    busy = false
                }
            }
        }
    }

    private func field(_ label: LocalizedStringKey, text: Binding<String>, secure: Bool) -> some View {
        Group {
            if secure { SecureField(label, text: text) } else { TextField(label, text: text).keyboardType(.URL) }
        }
        .appFont(size: 15)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 14).fill(Palette.backgroundGray))
        .disabled(busy)
    }

    // MARK: Connected

    private var connectedBody: some View {
        VStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 8) {
                Text("PBX connection").appFont(size: 11.5, weight: .bold).textCase(.uppercase).kerning(0.9)
                    .foregroundStyle(Palette.textSecondary).padding(.leading, 6)
                connectionCard
            }
            // A scrolling row, not a segmented control: five labels do not fit one line on a phone.
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(PhoneSystemTab.allCases) { t in tabPill(t) }
                }
                .padding(.vertical, 4)
            }
            .onChange(of: tab) { _, _ in stop() }

            if !allowed {
                PageNote(text: "Your FusionPBX user doesn't have permission for this.")
            } else {
                switch tab {
                case .voicemail: voicemailList
                case .ringGroups: ringGroupList
                case .queues: queueList
                case .fax: faxList
                case .hotDesk: hotDeskList
                }
            }
        }
    }

    private var connectionCard: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    Circle().fill(Palette.accentGreen).frame(width: 9, height: 9)
                    Text("Connected to \(me.domain.isEmpty ? PbxClient.savedURL : me.domain)")
                        .appFont(size: 15.5, weight: .bold).foregroundStyle(Palette.textPrimary).lineLimit(2)
                }
                HStack(spacing: 4) {
                    Text(verbatim: PbxClient.savedURL).font(.system(size: 12.5, design: .monospaced))
                        .foregroundStyle(Palette.textSecondary).lineLimit(1).truncationMode(.middle)
                    Button {
                        UIPasteboard.general.string = PbxClient.savedURL
                        copied = true
                        Task { try? await Task.sleep(for: .milliseconds(1400)); copied = false }
                    } label: {
                        Image(systemName: copied ? "checkmark" : "doc.on.doc").font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(copied ? Palette.accentGreen : Palette.textSecondary)
                            .frame(width: 28, height: 28).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Copy PBX address"))
                }
            }
            Spacer(minLength: 0)
            pill("Disconnect") {
                stop(); PbxClient.disconnect()
                connected = false; me = PbxMe(); voicemails = []; groups = []; queues = []; faxes = []; desks = []
            }
        }
        .padding(.leading, 18).padding(.trailing, 16).padding(.vertical, 16)
        .background(Palette.glass, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .shadow(color: .black.opacity(0.06), radius: 8, y: 3)
    }

    private func tabPill(_ t: PhoneSystemTab) -> some View {
        let on = t == tab
        return Button { tab = t } label: {
            HStack(spacing: 7) {
                Text(t.title).appFont(size: 14.5, weight: .semibold).lineLimit(1)
                if t == .voicemail && !voicemails.isEmpty {
                    Text(verbatim: "\(voicemails.count)").appFont(size: 11.5, weight: .bold)
                        .padding(.horizontal, 6).padding(.vertical, 1)
                        .background(on ? Color.white.opacity(0.24) : Palette.textPrimary.opacity(0.08), in: Capsule())
                }
            }
            .foregroundStyle(on ? Color.white : Palette.textPrimary)
            .padding(.horizontal, 16).padding(.vertical, 9)
            .background(on ? Palette.accentBlue : Palette.glass.opacity(0.45), in: Capsule())
            .overlay(Capsule().stroke(on ? Palette.accentBlue : Color.white.opacity(0.4), lineWidth: 1))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    /// A small rounded button, outlined unless given other colors.
    private func pill(_ title: LocalizedStringKey, icon: String? = nil, fill: Color = Palette.keypadBackground,
                      text: Color = Palette.textPrimary, outline: Color = Palette.borderLight, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let icon { Image(systemName: icon).font(.system(size: 11)).accessibilityHidden(true) }
                Text(title).appFont(size: 13.5, weight: .semibold).lineLimit(1)
            }
            .foregroundStyle(text)
            .padding(.horizontal, 12).padding(.vertical, 8)
            .background(fill, in: Capsule())
            .overlay(Capsule().stroke(outline, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func emptyCard(_ title: LocalizedStringKey, _ detail: LocalizedStringKey) -> some View {
        VStack(spacing: 8) {
            Image(systemName: "phone").font(.system(size: 18)).foregroundStyle(Palette.textSecondary)
                .frame(width: 44, height: 44)
                .background(Palette.backgroundGray, in: Circle())
                .overlay(Circle().stroke(Palette.borderLight, lineWidth: 1))
            Text(title).appFont(size: 15, weight: .bold).foregroundStyle(Palette.textPrimary)
            Text(detail).appFont(size: 13.5).foregroundStyle(Palette.textSecondary)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24).padding(.vertical, 40)
        .background(Palette.glass, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    private var allowed: Bool {
        switch tab {
        case .voicemail: me.voicemail
        case .ringGroups: me.ringGroups
        case .queues: me.queues
        case .fax: me.fax
        case .hotDesk: me.hotDesk
        }
    }

    private func card<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        VStack(spacing: 0) { content() }.background(RoundedRectangle(cornerRadius: 16).fill(Palette.glass))
    }

    private func row(_ title: String, _ detail: String, bold: Bool = false, @ViewBuilder trailing: () -> some View) -> some View {
        HStack(alignment: .center, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title).appFont(size: 15, weight: bold ? .bold : .semibold).foregroundStyle(Palette.textPrimary)
                Text(verbatim: detail).appFont(size: 13).foregroundStyle(Palette.textSecondary)
            }
            Spacer(minLength: 8)
            trailing()
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
    }

    private func when(_ epoch: Double) -> String {
        Date(timeIntervalSince1970: epoch).formatted(.relative(presentation: .named))
    }

    // MARK: Voicemail

    @ViewBuilder private var voicemailList: some View {
        if voicemails.isEmpty { emptyCard("All caught up", "No voicemail messages.") } else {
            VStack(spacing: 0) {
                ForEach(Array(voicemails.enumerated()), id: \.element.id) { index, m in
                    if index > 0 { RowDivider(leading: 18) }
                    voicemailRow(m)
                }
            }
            .background(Palette.glass)
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        }
    }

    private func voicemailRow(_ m: PbxVoicemail) -> some View {
        let who = m.callerName.isEmpty ? (m.callerNumber.isEmpty ? String(localized: "Unknown caller") : m.callerNumber) : m.callerName
        let current = playing == m.id
        let sounding = current && !paused
        return VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                if !m.heard { Circle().fill(Palette.accentBlue).frame(width: 8, height: 8).accessibilityHidden(true) }
                Text(verbatim: who).appFont(size: 16, weight: .bold).foregroundStyle(Palette.textPrimary).lineLimit(1)
                Spacer(minLength: 8)
                Text(m.heard ? "Heard" : "New").appFont(size: 11.5, weight: .semibold)
                    .foregroundStyle(m.heard ? Palette.textSecondary : Palette.accentBlue)
                    .padding(.horizontal, 8).padding(.vertical, 2)
                    .background(m.heard ? Palette.backgroundGray : Palette.accentBlue.opacity(0.1), in: Capsule())
            }
            (Text(verbatim: "\(when(m.epoch)) · \(clock(m.seconds)) · ") + Text("Ext. \(m.mailbox)"))
                .appFont(size: 13.5).foregroundStyle(Palette.textSecondary)
            HStack(spacing: 8) {
                pill(sounding ? "Pause" : "Play", icon: sounding ? "pause.fill" : "play.fill",
                     fill: sounding ? Palette.accentBlue : Palette.accentBlue.opacity(0.1),
                     text: sounding ? .white : Palette.accentBlue,
                     outline: sounding ? Palette.accentBlue : Palette.accentBlue.opacity(0.2)) { Task { await play(m) } }
                pill(m.heard ? "Mark unheard" : "Mark heard") { act("voicemail_mark", ["uuid": m.id, "status": m.heard ? "new" : "saved"]) }
                Spacer(minLength: 0)
                if me.voicemailDelete {
                    // Icon only, so the row fits in the longer languages; the label is read aloud.
                    Button { deleting = m } label: {
                        Image(systemName: "trash").foregroundStyle(Palette.accentRed).frame(width: 36, height: 36).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Delete"))
                }
            }
            .disabled(busy)
            if current, let player {
                TimelineView(.periodic(from: .now, by: 0.25)) { _ in
                    HStack(spacing: 10) {
                        ProgressView(value: player.duration > 0 ? min(player.currentTime / player.duration, 1) : 0)
                        Text(verbatim: clock(Int(player.currentTime))).appFont(size: 12, weight: .semibold).monospacedDigit()
                            .foregroundStyle(Palette.textSecondary)
                    }
                }
                .padding(.horizontal, 10).padding(.vertical, 8)
                .background(Palette.keypadBackground, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Palette.borderLight, lineWidth: 1))
            }
        }
        .padding(.horizontal, 18).padding(.vertical, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
        // A new message is tinted from its leading edge.
        .background(LinearGradient(colors: [m.heard ? .clear : Palette.accentBlue.opacity(0.08), .clear], startPoint: .leading, endPoint: .center))
    }

    private func clock(_ seconds: Int) -> String { "\(seconds / 60):\(String(format: "%02d", seconds % 60))" }

    private func play(_ m: PbxVoicemail) async {
        if playing == m.id, let player {
            if paused { player.play() } else { player.pause() }
            paused.toggle()
            return
        }
        stop(); busy = true
        let file = await PbxClient.voicemailAudio(m.id)
        busy = false
        guard let file, let audio = try? AVAudioPlayer(contentsOf: file) else { error = .notFound; return }
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        try? AVAudioSession.sharedInstance().setActive(true)
        player = audio; playing = m.id
        audio.play()
        if !m.heard { act("voicemail_mark", ["uuid": m.id, "status": "saved"]) }
        // Stop the button state when the message ends.
        Task {
            while player === audio, audio.isPlaying || paused { try? await Task.sleep(for: .milliseconds(300)) }
            if player === audio { stop() }
        }
    }

    private func stop() {
        player?.stop(); player = nil; playing = nil; paused = false
    }

    // MARK: Ring groups, queues, fax

    @ViewBuilder private var ringGroupList: some View {
        if groups.isEmpty { emptyCard("No ring groups", "No ring groups on this PBX.") } else {
            card {
                ForEach(Array(groups.enumerated()), id: \.element.id) { index, g in
                    if index > 0 { RowDivider(leading: 16) }
                    let numbers = g.destinations.filter(\.enabled).map(\.number).joined(separator: ", ")
                    row("\(g.name) · \(g.ext)", "\(g.strategy) · \(numbers.isEmpty ? String(localized: "No destinations") : numbers)") {
                        if me.ringGroupEdit {
                            Button(g.enabled ? "Disable" : "Enable") { act("ring_group_toggle", ["uuid": g.id, "enabled": g.enabled ? "false" : "true"]) }
                                .appFont(size: 14, weight: .semibold).disabled(busy)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder private var queueList: some View {
        if queues.isEmpty { emptyCard("No call queues", "No call queues on this PBX.") } else {
            ForEach(queues) { q in
                GroupSection(title: LocalizedStringKey("\(q.name) · \(q.ext)")) {
                    row(String(localized: "Waiting: \(q.waiting.map(String.init) ?? "—")"), q.strategy) { EmptyView() }
                    if q.agents.isEmpty { PageNote(text: "No agents in this queue.").padding(16) }
                    ForEach(q.agents) { a in
                        RowDivider(leading: 16)
                        row(a.name.isEmpty ? a.number : a.name, "\(a.number) · \(a.status.isEmpty ? "Logged Out" : a.status)") {
                            if a.mine {
                                Menu("My status") {
                                    ForEach(pbxAgentStatuses, id: \.self) { s in
                                        Button(LocalizedStringKey(s)) { act("agent_status", ["uuid": a.id, "status": s]) }.disabled(s == a.status)
                                    }
                                }
                                .appFont(size: 14, weight: .semibold).disabled(busy)
                            }
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder private var faxList: some View {
        if faxes.isEmpty { emptyCard("No faxes", "No fax boxes are linked to your user.") } else {
            ForEach(faxes) { f in
                GroupSection(title: LocalizedStringKey("\(f.name) · \(f.ext)")) {
                    ForEach(Array(f.files.enumerated()), id: \.element.id) { index, file in
                        if index > 0 { RowDivider(leading: 16) }
                        let title = file.sent ? String(localized: "Sent to \(file.remote)") : String(localized: "From \(file.remote.isEmpty ? String(localized: "Unknown caller") : file.remote)")
                        row(title, "\(when(file.epoch)) · \(file.type.uppercased())") {
                            Button("Open") {
                                Task {
                                    busy = true
                                    let saved = await PbxClient.faxFile(file.id)
                                    busy = false
                                    if let saved { sharing = saved } else { error = .notFound }
                                }
                            }
                            .appFont(size: 14, weight: .semibold).disabled(busy)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder private var hotDeskList: some View {
        if desks.isEmpty { emptyCard("No extensions", "No extensions are linked to your user.") } else {
            PageNote(text: "Sign in at a desk to ring it as well as your extension. Sign out to stop.")
            card {
                ForEach(Array(desks.enumerated()), id: \.element.id) { index, d in
                    if index > 0 { RowDivider(leading: 16) }
                    let input = deskInput[d.extension_] ?? ""
                    VStack(alignment: .leading, spacing: 8) {
                        row(String(localized: "Extension \(d.extension_)"),
                            d.signedIn ? String(localized: "Also ringing \(d.desks.joined(separator: ", "))") : String(localized: "Not signed in at a desk")) { EmptyView() }
                        if !d.signedIn {
                            TextField("Desk number", text: Binding(get: { input }, set: { deskInput[d.extension_] = $0.filter { $0.isNumber || $0 == "*" } }))
                                .keyboardType(.phonePad).appFont(size: 15)
                                .padding(12).background(RoundedRectangle(cornerRadius: 14).fill(Palette.backgroundGray))
                                .padding(.horizontal, 16).disabled(busy)
                        }
                        Button(d.signedIn ? "Sign out" : "Sign in") {
                            if d.signedIn { act("hot_desk_sign_out", ["extension": d.extension_]) }
                            else { act("hot_desk_sign_in", ["extension": d.extension_, "desk": input]) }
                        }
                        .appFont(size: 14, weight: .semibold)
                        .padding(.horizontal, 16).padding(.bottom, 10)
                        .disabled(busy || (!d.signedIn && !PbxParse.validDesk(input, own: d.extension_)))
                    }
                }
            }
        }
    }

    // MARK: Actions

    private func refresh() async {
        guard allowed else { return }
        let action: String
        switch tab {
        case .voicemail: action = "voicemails"
        case .ringGroups: action = "ring_groups"
        case .queues: action = "queues"
        case .fax: action = "faxes"
        case .hotDesk: action = "hot_desk"
        }
        switch await PbxClient.call(action) {
        case let .success(data):
            error = nil
            switch tab {
            case .voicemail: voicemails = PbxParse.voicemails(data)
            case .ringGroups: groups = PbxParse.ringGroups(data)
            case .queues: queues = PbxParse.queues(data)
            case .fax: faxes = PbxParse.faxes(data)
            case .hotDesk: desks = PbxParse.hotDesk(data)
            }
        case let .failure(e): error = e
        }
    }

    private func act(_ action: String, _ params: [String: String]) {
        Task {
            busy = true
            switch await PbxClient.call(action, params) {
            case .success: error = nil; reload += 1
            case let .failure(e): error = e
            }
            busy = false
        }
    }
}

private struct ShareSheet: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: [url], applicationActivities: nil) }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
