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
    @State private var player: AVAudioPlayer?
    @State private var deleting: PbxVoicemail?
    @State private var sharing: URL?
    @State private var reload = 0

    var body: some View {
        SettingsPageLayout(title: "Phone system", onBack: { stop(); store.screen = .settings }) {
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
            GroupSection(title: "PBX connection") {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Connected to \(me.domain.isEmpty ? PbxClient.savedURL : me.domain)")
                            .appFont(size: 15, weight: .semibold).foregroundStyle(Palette.textPrimary)
                        Text(verbatim: PbxClient.savedURL).appFont(size: 13).foregroundStyle(Palette.textSecondary).lineLimit(1)
                    }
                    Spacer()
                    Button("Disconnect") {
                        stop(); PbxClient.disconnect()
                        connected = false; me = PbxMe(); voicemails = []; groups = []; queues = []; faxes = []; desks = []
                    }
                    .appFont(size: 14, weight: .semibold)
                }
                .padding(16)
            }
            // A scrolling row, not a segmented control: five labels do not fit one line on a phone.
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(PhoneSystemTab.allCases) { t in
                        Button { tab = t } label: {
                            Text(t.title).appFont(size: 14, weight: t == tab ? .bold : .regular).lineLimit(1)
                                .foregroundStyle(t == tab ? Palette.accentBlue : Palette.textSecondary)
                                .padding(.horizontal, 14).padding(.vertical, 8)
                                .background(t == tab ? Palette.accentBlue.opacity(0.15) : Color.clear, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(t == tab ? .isSelected : [])
                    }
                }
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
        if voicemails.isEmpty { PageNote(text: "No voicemail messages.") } else {
            card {
                ForEach(Array(voicemails.enumerated()), id: \.element.id) { index, m in
                    if index > 0 { RowDivider(leading: 16) }
                    let who = m.callerName.isEmpty ? (m.callerNumber.isEmpty ? String(localized: "Unknown caller") : m.callerNumber) : m.callerName
                    VStack(alignment: .leading, spacing: 4) {
                        row(who, "\(when(m.epoch)) · \(m.seconds / 60):\(String(format: "%02d", m.seconds % 60)) · \(m.mailbox)", bold: !m.heard) { EmptyView() }
                        HStack(spacing: 14) {
                            Button(playing == m.id ? "Stop" : "Play") { Task { await play(m) } }
                            Button(m.heard ? "Mark unheard" : "Mark heard") { act("voicemail_mark", ["uuid": m.id, "status": m.heard ? "new" : "saved"]) }
                            if me.voicemailDelete { Button("Delete", role: .destructive) { deleting = m } }
                        }
                        .appFont(size: 14, weight: .semibold)
                        .padding(.horizontal, 16).padding(.bottom, 10)
                        .disabled(busy)
                    }
                }
            }
        }
    }

    private func play(_ m: PbxVoicemail) async {
        if playing == m.id { stop(); return }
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
            while player === audio, audio.isPlaying { try? await Task.sleep(for: .milliseconds(300)) }
            if player === audio { stop() }
        }
    }

    private func stop() {
        player?.stop(); player = nil; playing = nil
    }

    // MARK: Ring groups, queues, fax

    @ViewBuilder private var ringGroupList: some View {
        if groups.isEmpty { PageNote(text: "No ring groups on this PBX.") } else {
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
        if queues.isEmpty { PageNote(text: "No call queues on this PBX.") } else {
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
        if faxes.isEmpty { PageNote(text: "No fax boxes are linked to your user.") } else {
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
        if desks.isEmpty { PageNote(text: "No extensions are linked to your user.") } else {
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
