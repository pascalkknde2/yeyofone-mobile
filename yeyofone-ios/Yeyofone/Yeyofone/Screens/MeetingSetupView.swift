import SwiftUI
import UIKit

/// Lays its children out in rows, starting a new row when one is full.
private struct FlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        arrange(width: proposal.width ?? 300, subviews: subviews).size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let result = arrange(width: bounds.width, subviews: subviews)
        for (index, origin) in result.origins.enumerated() {
            subviews[index].place(at: CGPoint(x: bounds.minX + origin.x, y: bounds.minY + origin.y), proposal: .unspecified)
        }
    }

    private func arrange(width: CGFloat, subviews: Subviews) -> (size: CGSize, origins: [CGPoint]) {
        var origins: [CGPoint] = []
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, widest: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width { x = 0; y += rowHeight + spacing; rowHeight = 0 }
            origins.append(CGPoint(x: x, y: y))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
            widest = max(widest, x - spacing)
        }
        return (CGSize(width: widest, height: y + rowHeight), origins)
    }
}

private let setupAvatarColors: [Color] = [
    Color(red: 0.34, green: 0.48, blue: 0.62), Color(red: 0.42, green: 0.44, blue: 0.62), Color(red: 0.58, green: 0.43, blue: 0.47),
    Color(red: 0.35, green: 0.52, blue: 0.49), Color(red: 0.55, green: 0.50, blue: 0.39), Color(red: 0.41, green: 0.49, blue: 0.60),
]

private struct SetupAvatar: View {
    let id: String
    let name: String
    var size: CGFloat = 44

    var body: some View {
        Text(verbatim: PbxParse.meetingInitials(name.isEmpty ? id : name))
            .font(.system(size: size * 0.38, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(setupAvatarColors[abs(id.hashValue) % setupAvatarColors.count], in: Circle())
    }
}

/// Two choices in a pill, the chosen one filled.
private struct Segment: View {
    let labels: [LocalizedStringKey]
    @Binding var selected: Int

    var body: some View {
        HStack(spacing: 0) {
            ForEach(labels.indices, id: \.self) { index in
                Button { selected = index } label: {
                    Text(labels[index])
                        .appFont(size: 14, weight: selected == index ? .semibold : .regular)
                        .foregroundStyle(selected == index ? Color.white : Palette.textPrimary)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 8)
                        .background(selected == index ? Palette.accentBlue : Color.clear, in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(3)
        .background(Palette.backgroundGray, in: Capsule())
        .overlay(Capsule().stroke(Palette.borderLight, lineWidth: 1))
    }
}

/// Before a meeting: pick colleagues and a time, copy or share the link, or join one that is coming up.
struct MeetingSetupView: View {
    let myName: String
    let start: MeetingStart
    let joining: Bool
    let error: LocalizedStringKey?
    /// The room, and whether the camera and microphone should start on.
    let onJoin: (String, Bool, Bool) -> Void

    @State private var upcomingTab: Bool
    @State private var title = ""
    // The room is chosen once, so a link that was copied keeps working.
    @State private var room = PbxParse.newRoom("meeting")
    @State private var camera = true
    @State private var mic = true
    @State private var later: Bool
    @State private var at = MeetingSetupView.nextFullHour()
    @State private var colleagues: [PbxColleague]?
    @State private var colleaguesFailed = false
    @State private var filter = ""
    @State private var picked: [String] = []
    @State private var guests: [String] = []
    @State private var email = ""
    @State private var emailBad = false
    @State private var meetings: [PbxScheduledMeeting]?
    @State private var meetingsFailed = false
    @State private var joinText = ""
    @State private var busy = false
    @State private var message: LocalizedStringKey?
    @State private var problem: LocalizedStringKey?

    init(myName: String, start: MeetingStart, joining: Bool, error: LocalizedStringKey?, onJoin: @escaping (String, Bool, Bool) -> Void) {
        self.myName = myName
        self.start = start
        self.joining = joining
        self.error = error
        self.onJoin = onJoin
        _upcomingTab = State(initialValue: start.upcoming)
        _later = State(initialValue: start.later)
    }

    private static func nextFullHour() -> Date {
        let calendar = Calendar.current
        let hour = calendar.dateInterval(of: .hour, for: Date())?.end ?? Date().addingTimeInterval(3600)
        return hour
    }

    private var effectiveTitle: String { title.trimmingCharacters(in: .whitespaces).isEmpty ? String(localized: "Meeting") : title.trimmingCharacters(in: .whitespaces) }
    private var startSeconds: Double { later ? at.timeIntervalSince1970 : 0 }
    private var laterOK: Bool { !later || at > Date().addingTimeInterval(-60) }
    private var invitedCount: Int { picked.count + guests.count }
    private var canSend: Bool { !busy && laterOK && (later || invitedCount > 0) }
    private var whenText: String { startSeconds > 0 ? at.formatted(date: .abbreviated, time: .shortened) : "" }
    private var invitation: String { PbxParse.invitationText(title: effectiveTitle, room: room, start: startSeconds, host: myName, when: whenText) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Segment(labels: ["New meeting", "Upcoming"], selected: Binding(get: { upcomingTab ? 1 : 0 }, set: { upcomingTab = $0 == 1 }))
                    .padding(.top, 4)
                if let text = error ?? problem {
                    Text(text).font(.footnote).foregroundStyle(Palette.accentRed).padding(.top, 8)
                } else if let message {
                    Text(message).font(.footnote).foregroundStyle(Palette.textSecondary).padding(.top, 8)
                }
                if upcomingTab { upcomingContent } else { newContent }
            }
            .padding(.bottom, 24)
        }
        .scrollDismissesKeyboard(.interactively)
        .task { await loadColleagues() }
        .task { await loadMeetings() }
    }

    private func heading(_ key: LocalizedStringKey) -> some View {
        Text(key).appFont(size: 15, weight: .bold).foregroundStyle(Palette.textPrimary).padding(.top, 18).padding(.bottom, 8)
    }

    private func loadColleagues() async {
        if case .success(let data) = await PbxClient.call("colleagues") { colleagues = PbxParse.colleagues(data) } else { colleaguesFailed = true }
    }

    private func loadMeetings() async {
        meetingsFailed = false
        if case .success(let data) = await PbxClient.call("meetings") { meetings = PbxParse.meetings(data) } else { meetingsFailed = true }
    }

    /// Saves the meeting on the PBX so invited colleagues see it; true when it worked.
    private func save() async -> Bool {
        problem = nil
        let reply = await PbxClient.call("meeting_save", [
            "title": effectiveTitle, "room": room, "start": String(Int(startSeconds)),
            "invited": picked.joined(separator: ","), "guests": guests.joined(separator: ","),
        ])
        if case .success = reply { return true }
        problem = "Couldn't save the meeting. Your phone system's add-on may need to be updated."
        return false
    }

    private func nameOf(_ extension_: String) -> String {
        let name = colleagues?.first { $0.extension_ == extension_ }?.name ?? ""
        return name.isEmpty ? extension_ : name
    }

    private func addEmail() {
        let value = email.trimmingCharacters(in: .whitespaces)
        guard !value.isEmpty else { return }
        guard PbxParse.validEmail(value) else { emailBad = true; return }
        emailBad = false
        if !guests.contains(value), guests.count < 20 { guests.append(value) }
        email = ""
    }

    private var newContent: some View {
        VStack(alignment: .leading, spacing: 0) {
            heading("Meeting title")
            TextField("Weekly sync", text: $title)
                .textFieldStyle(.roundedBorder)
                .onChange(of: title) { _, value in if value.count > 60 { title = String(value.prefix(60)) } }
            heading("When")
            Segment(labels: ["Now", "Later"], selected: Binding(get: { later ? 1 : 0 }, set: { later = $0 == 1 }))
            if later {
                DatePicker("Date and time", selection: $at, in: Date()..., displayedComponents: [.date, .hourAndMinute])
                    .padding(.top, 10)
                if !laterOK { Text("Pick a time that has not passed.").font(.footnote).foregroundStyle(Palette.accentRed) }
            }
            heading("Camera and microphone when you join")
            HStack(spacing: 12) {
                toggle(on: camera, onSymbol: "video", offSymbol: "video.slash", label: camera ? "Camera off" : "Camera on") { camera.toggle() }
                toggle(on: mic, onSymbol: "mic", offSymbol: "mic.slash", label: mic ? "Mute" : "Unmute") { mic.toggle() }
            }
            heading("Invite your colleagues")
            colleaguesGrid
            heading("Invite by email")
            HStack(spacing: 8) {
                TextField("teammate's email", text: $email)
                    .textFieldStyle(.roundedBorder)
                    .keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .onSubmit(addEmail)
                    .onChange(of: email) { _, _ in emailBad = false }
                Button("Add", action: addEmail).buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            }
            if emailBad { Text("That does not look like an email address.").font(.footnote).foregroundStyle(Palette.accentRed).padding(.top, 4) }
            Text("Invited (\(invitedCount))").appFont(size: 15, weight: .bold).foregroundStyle(Palette.textPrimary).padding(.top, 18).padding(.bottom, 8)
            invitedChips
            actions
        }
    }

    private func toggle(on: Bool, onSymbol: String, offSymbol: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: on ? onSymbol : offSymbol)
                .font(.system(size: 18))
                .foregroundStyle(on ? Palette.textPrimary : Palette.accentRed)
                .frame(width: 52, height: 52)
                .background(on ? Palette.backgroundGray : Palette.accentRed.opacity(0.15), in: Circle())
                .overlay(Circle().stroke(Palette.borderLight, lineWidth: 1))
        }
        .accessibilityLabel(Text(label))
    }

    @ViewBuilder private var colleaguesGrid: some View {
        if colleaguesFailed {
            Text("Your colleagues appear here once the phone system's add-on is updated.").font(.footnote).foregroundStyle(Palette.textSecondary)
        } else if let colleagues {
            if colleagues.isEmpty {
                Text("No other extensions on your phone system yet.").font(.footnote).foregroundStyle(Palette.textSecondary)
            } else {
                if colleagues.count > 10 { TextField("Search colleagues", text: $filter).textFieldStyle(.roundedBorder).padding(.bottom, 8) }
                let needle = filter.trimmingCharacters(in: .whitespaces).lowercased()
                let shown = colleagues.filter { needle.isEmpty || "\($0.name) \($0.extension_)".lowercased().contains(needle) }
                FlowLayout(spacing: 8) {
                    ForEach(shown) { person in
                        let on = picked.contains(person.extension_)
                        Button { if on { picked.removeAll { $0 == person.extension_ } } else { picked.append(person.extension_) } } label: {
                            HStack(spacing: 8) {
                                SetupAvatar(id: person.extension_, name: person.name, size: 32)
                                VStack(alignment: .leading, spacing: 0) {
                                    Text(verbatim: person.name.isEmpty ? person.extension_ : person.name).appFont(size: 14, weight: .medium).lineLimit(1)
                                    Text(verbatim: person.extension_).font(.system(size: 11)).foregroundStyle(Palette.textSecondary)
                                }
                                if on { Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)).foregroundStyle(Palette.accentGreen) }
                            }
                            .foregroundStyle(Palette.textPrimary)
                            .padding(.leading, 6).padding(.trailing, 14).padding(.vertical, 6)
                            .background(Palette.cardWhite, in: Capsule())
                            .overlay(Capsule().stroke(on ? Palette.accentGreen : Palette.borderLight, lineWidth: 2))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        } else {
            Text("Loading…").font(.footnote).foregroundStyle(Palette.textSecondary)
        }
    }

    @ViewBuilder private var invitedChips: some View {
        if invitedCount == 0 {
            Text("Nobody invited yet.").font(.footnote).foregroundStyle(Palette.textSecondary)
        } else {
            FlowLayout(spacing: 8) {
                ForEach(picked, id: \.self) { extension_ in chip(nameOf(extension_)) { picked.removeAll { $0 == extension_ } } }
                ForEach(guests, id: \.self) { guest in chip(guest) { guests.removeAll { $0 == guest } } }
            }
        }
    }

    private func chip(_ label: String, remove: @escaping () -> Void) -> some View {
        HStack(spacing: 6) {
            Text(verbatim: label).appFont(size: 14).lineLimit(1)
            Button(action: remove) { Image(systemName: "xmark.circle.fill").foregroundStyle(Palette.textSecondary) }
                .accessibilityLabel(Text("Remove"))
        }
        .foregroundStyle(Palette.textPrimary)
        .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 7)
        .background(Palette.accentBlue.opacity(0.12), in: Capsule())
    }

    private var actions: some View {
        VStack(spacing: 8) {
            HStack(spacing: 8) {
                Button {
                    UIPasteboard.general.string = PbxParse.meetingLink(room)
                    message = "Invitation link copied."
                } label: { Text("Copy invitation link").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered).buttonBorderShape(.capsule)
                ShareLink(item: invitation) { Image(systemName: "square.and.arrow.up") }
                    .buttonStyle(.bordered).buttonBorderShape(.capsule)
                    .accessibilityLabel(Text("Share link"))
            }
            HStack(spacing: 8) {
                Button {
                    Task {
                        busy = true; message = nil
                        if await save() {
                            let keep = !guests.isEmpty
                            if keep { UIPasteboard.general.string = invitation }
                            message = keep ? "Saved. Colleagues see it under Upcoming. The invitation is copied: paste it into an email to the others." : "Saved. Colleagues see it under Upcoming."
                            await loadMeetings()
                        }
                        busy = false
                    }
                } label: { Text(later ? "Schedule and invite" : "Send invites").frame(maxWidth: .infinity) }
                    .buttonStyle(.bordered).buttonBorderShape(.capsule).disabled(!canSend)
                Button {
                    Task {
                        busy = true
                        // Colleagues you picked see a meeting that is happening now.
                        if invitedCount == 0 { onJoin(room, camera, mic) } else if await save() { onJoin(room, camera, mic) }
                        busy = false
                    }
                } label: { Text(joining ? "Joining…" : "Start a meeting").frame(maxWidth: .infinity) }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).disabled(busy || joining || later)
            }
        }
        .padding(.top, 20)
    }

    @ViewBuilder private var upcomingContent: some View {
        heading("Join with a link or room name")
        let target = PbxParse.roomFromLink(joinText)
        HStack(spacing: 8) {
            TextField("yeyofone://meeting/…", text: $joinText)
                .textFieldStyle(.roundedBorder)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Button("Join") { if let target { onJoin(target, camera, mic) } }
                .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).disabled(target == nil || joining)
        }
        heading("Upcoming meetings")
        if meetingsFailed {
            HStack {
                Text("Couldn't load meetings. Your phone system's add-on may need to be updated.").font(.footnote).foregroundStyle(Palette.textSecondary)
                Spacer()
                Button("Try again") { Task { await loadMeetings() } }.buttonStyle(.bordered).buttonBorderShape(.capsule)
            }
        } else if let meetings {
            let list = PbxParse.upcoming(meetings, now: Date().timeIntervalSince1970)
            if list.isEmpty {
                Text("No meetings coming up.").font(.footnote).foregroundStyle(Palette.textSecondary)
            } else {
                VStack(spacing: 10) { ForEach(list) { meetingCard($0) } }
            }
        } else {
            Text("Loading…").font(.footnote).foregroundStyle(Palette.textSecondary)
        }
    }

    private func meetingCard(_ m: PbxScheduledMeeting) -> some View {
        let when = m.start > 0 ? Date(timeIntervalSince1970: m.start).formatted(date: .abbreviated, time: .shortened) : ""
        return VStack(alignment: .leading, spacing: 6) {
            Text(verbatim: m.title).appFont(size: 16, weight: .bold).foregroundStyle(Palette.textPrimary).lineLimit(1)
            Group {
                (m.start == 0 ? Text("Happening now") : Text(verbatim: when))
                    + Text(verbatim: " · ")
                    + (m.mine ? Text("You host") : Text(verbatim: m.host.isEmpty ? m.hostExtension : m.host))
                    + Text(verbatim: " · ")
                    + Text("\(m.invited.count + m.guests.count + 1) people")
            }
            .font(.footnote).foregroundStyle(Palette.textSecondary)
            HStack(spacing: 8) {
                Button("Join") { onJoin(m.room, camera, mic) }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule).disabled(joining)
                Button("Copy link") { UIPasteboard.general.string = PbxParse.meetingLink(m.room); message = "Invitation link copied." }
                    .buttonStyle(.bordered).buttonBorderShape(.capsule)
                ShareLink(item: PbxParse.invitationText(title: m.title, room: m.room, start: m.start, host: m.host, when: when)) { Image(systemName: "square.and.arrow.up") }
                    .buttonStyle(.bordered).buttonBorderShape(.capsule)
                    .accessibilityLabel(Text("Share link"))
                if m.mine {
                    Button("Delete", role: .destructive) {
                        Task {
                            if case .success = await PbxClient.call("meeting_delete", ["id": m.id]) { meetings?.removeAll { $0.id == m.id } } else { problem = "Couldn't delete the meeting." }
                        }
                    }
                    .buttonStyle(.bordered).buttonBorderShape(.capsule)
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.cardWhite, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Palette.borderLight, lineWidth: 1))
    }
}
