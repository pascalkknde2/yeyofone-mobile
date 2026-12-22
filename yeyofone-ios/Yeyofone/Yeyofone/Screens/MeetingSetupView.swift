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

/// Two choices in a pill, the chosen one filled. With `fill` the choices share the full width.
private struct Segment: View {
    let labels: [LocalizedStringKey]
    @Binding var selected: Int
    var fill = false

    var body: some View {
        HStack(spacing: 4) {
            ForEach(labels.indices, id: \.self) { index in
                Button { selected = index } label: {
                    Text(labels[index])
                        .appFont(size: 14, weight: .semibold)
                        .foregroundStyle(selected == index ? Color.white : Palette.textSecondary)
                        .frame(maxWidth: fill ? .infinity : nil)
                        .padding(.horizontal, 24)
                        .padding(.vertical, 10)
                        .background(selected == index ? Palette.accentBlue : Color.clear, in: Capsule())
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected == index ? .isSelected : [])
            }
        }
        .padding(4)
        .background(Palette.borderLight.opacity(0.7), in: Capsule())
    }
}

/// A white card with a small capitals label over its content.
private struct SetupCard<Content: View>: View {
    let label: LocalizedStringKey
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(label)
                .appFont(size: 11.5, weight: .bold)
                .textCase(.uppercase)
                .kerning(0.6)
                .foregroundStyle(Palette.textSecondary)
            content
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.cardWhite, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .shadow(color: .black.opacity(0.06), radius: 2, y: 1)
    }
}

private extension View {
    /// The design's bordered, lightly filled text field.
    func setupField(bad: Bool = false) -> some View {
        padding(.horizontal, 14).padding(.vertical, 12)
            .background(Palette.keypadBackground, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(bad ? Palette.accentRed : Palette.borderLight, lineWidth: 1.5))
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
    private var canSchedule: Bool { !busy && laterOK }
    private var whenText: String { startSeconds > 0 ? at.formatted(date: .abbreviated, time: .shortened) : "" }
    private var invitation: String { PbxParse.invitationText(title: effectiveTitle, room: room, start: startSeconds, host: myName, when: whenText) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Segment(labels: ["New meeting", "Upcoming"], selected: Binding(get: { upcomingTab ? 1 : 0 }, set: { upcomingTab = $0 == 1 }), fill: true)
                    .padding(.top, 4)
                if let text = error ?? problem {
                    Text(text).font(.footnote).foregroundStyle(Palette.accentRed)
                } else if let message {
                    Text(message).font(.footnote).foregroundStyle(Palette.textSecondary)
                }
                if upcomingTab { upcomingContent } else { newContent }
            }
            .padding(.bottom, 16)
        }
        // The actions stay at the bottom while the cards scroll.
        .safeAreaInset(edge: .bottom, spacing: 0) { if !upcomingTab { actions } }
        .scrollDismissesKeyboard(.interactively)
        .task { await loadColleagues() }
        .task { await loadMeetings() }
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
        VStack(spacing: 14) {
            SetupCard(label: "Meeting title") {
                TextField("e.g. Weekly sync", text: $title)
                    .setupField()
                    .onChange(of: title) { _, value in if value.count > 60 { title = String(value.prefix(60)) } }
            }
            SetupCard(label: "When") {
                Segment(labels: ["Now", "Later"], selected: Binding(get: { later ? 1 : 0 }, set: { later = $0 == 1 }))
                if later {
                    DatePicker("Date and time", selection: $at, in: Date()..., displayedComponents: [.date, .hourAndMinute])
                        .appFont(size: 14, weight: .semibold)
                    if !laterOK { Text("Pick a time that has not passed.").font(.footnote).foregroundStyle(Palette.accentRed) }
                }
            }
            SetupCard(label: "Camera and microphone when you join") {
                HStack(spacing: 12) {
                    toggle(on: camera, symbol: camera ? "video" : "video.slash", label: camera ? "Camera on" : "Camera off") { camera.toggle() }
                    toggle(on: mic, symbol: mic ? "mic" : "mic.slash", label: mic ? "Mic on" : "Mic off") { mic.toggle() }
                }
            }
            SetupCard(label: "Invite your colleagues") { colleaguesGrid }
            SetupCard(label: "Invite by email") {
                HStack(spacing: 8) {
                    TextField(text: $email, prompt: Text(verbatim: "teammate@company.com")) { Text("Invite by email") }
                        .keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .onSubmit(addEmail)
                        .onChange(of: email) { _, _ in emailBad = false }
                        .setupField(bad: emailBad)
                    Button(action: addEmail) {
                        Text("Add").appFont(size: 14, weight: .semibold).foregroundStyle(Palette.textPrimary)
                            .padding(.horizontal, 18).padding(.vertical, 13)
                            .background(Palette.keypadBackground, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Palette.borderLight, lineWidth: 1.5))
                    }
                    .buttonStyle(.plain)
                }
                if emailBad { Text("That does not look like an email address.").font(.footnote).foregroundStyle(Palette.accentRed) }
                invitedChips
            }
        }
    }

    private func toggle(on: Bool, symbol: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        let tint = on ? Palette.accentBlue : Palette.accentRed
        return Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: symbol).font(.system(size: 18))
                Text(label).appFont(size: 14, weight: .semibold)
            }
            .foregroundStyle(tint)
            .frame(maxWidth: .infinity)
            .frame(height: 50)
            .background(tint.opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(tint.opacity(0.3), lineWidth: 1.5))
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder private var colleaguesGrid: some View {
        if colleaguesFailed {
            Text("Your colleagues appear here once the phone system's add-on is updated.").font(.footnote).foregroundStyle(Palette.textSecondary)
        } else if let colleagues {
            if colleagues.isEmpty {
                Text("No other extensions on your phone system yet.").font(.footnote).foregroundStyle(Palette.textSecondary)
            } else {
                if colleagues.count > 10 { TextField("Search colleagues", text: $filter).setupField() }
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
            Text("Nobody invited yet.").font(.footnote).italic().foregroundStyle(Palette.textSecondary)
        } else {
            FlowLayout(spacing: 8) {
                ForEach(picked, id: \.self) { extension_ in chip(nameOf(extension_)) { picked.removeAll { $0 == extension_ } } }
                ForEach(guests, id: \.self) { guest in chip(guest) { guests.removeAll { $0 == guest } } }
            }
        }
    }

    private func chip(_ label: String, remove: @escaping () -> Void) -> some View {
        HStack(spacing: 6) {
            Text(verbatim: label).appFont(size: 13, weight: .semibold).lineLimit(1)
            Button(action: remove) { Image(systemName: "xmark") .font(.system(size: 11, weight: .bold)) }
                .accessibilityLabel(Text("Remove"))
        }
        .foregroundStyle(Palette.accentBlue)
        .padding(.leading, 12).padding(.trailing, 10).padding(.vertical, 7)
        .background(Palette.accentBlue.opacity(0.1), in: Capsule())
    }

    private var actions: some View {
        VStack(spacing: 10) {
            HStack(spacing: 8) {
                Button {
                    UIPasteboard.general.string = PbxParse.meetingLink(room)
                    message = "Invitation link copied."
                } label: {
                    Label("Copy invitation link", systemImage: "link")
                        .appFont(size: 14, weight: .semibold)
                        .foregroundStyle(Palette.textPrimary)
                        .frame(maxWidth: .infinity, minHeight: 46)
                        .background(Palette.cardWhite, in: Capsule())
                        .overlay(Capsule().stroke(Palette.borderLight, lineWidth: 1.5))
                }
                .buttonStyle(.plain)
                ShareLink(item: invitation) {
                    Image(systemName: "square.and.arrow.up")
                        .foregroundStyle(Palette.textPrimary)
                        .frame(width: 46, height: 46)
                        .background(Palette.cardWhite, in: Circle())
                        .overlay(Circle().stroke(Palette.borderLight, lineWidth: 1.5))
                }
                .accessibilityLabel(Text("Share link"))
            }
            HStack(spacing: 10) {
                if later {
                    mainButton("Schedule and invite", fill: Palette.accentBlue.opacity(0.1), text: Palette.accentBlue, enabled: canSchedule) {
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
                    }
                }
                let canStart = !(busy || joining || later)
                mainButton(joining ? "Joining…" : "Start a meeting", fill: canStart ? Palette.accentBlue : Palette.borderLight,
                           text: canStart ? Color.white : Palette.textSecondary, enabled: canStart) {
                    Task {
                        busy = true
                        // Colleagues you picked see a meeting that is happening now.
                        if invitedCount == 0 { onJoin(room, camera, mic) } else if await save() { onJoin(room, camera, mic) }
                        busy = false
                    }
                }
            }
        }
        .padding(.top, 12)
        .background(Palette.backgroundGray)
        .overlay(alignment: .top) { Rectangle().fill(Palette.borderLight).frame(height: 1) }
    }

    private func mainButton(_ title: LocalizedStringKey, fill: Color, text: Color, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .appFont(size: 15, weight: .bold)
                .multilineTextAlignment(.center)
                .foregroundStyle(text)
                .frame(maxWidth: .infinity, minHeight: 50)
                .background(fill, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }

    @ViewBuilder private var upcomingContent: some View {
        SetupCard(label: "Join with a link or room name") {
            let target = PbxParse.roomFromLink(joinText)
            HStack(spacing: 8) {
                TextField("yeyofone://meeting/…", text: $joinText)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .setupField()
                let ready = target != nil && !joining
                Button { if let target { onJoin(target, camera, mic) } } label: {
                    Text("Join").appFont(size: 14.5, weight: .semibold)
                        .foregroundStyle(ready ? Color.white : Palette.textSecondary)
                        .padding(.horizontal, 18).padding(.vertical, 14)
                        .background(ready ? Palette.accentBlue : Palette.borderLight, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(!ready)
            }
        }
        Text("Upcoming meetings").appFont(size: 15, weight: .bold).foregroundStyle(Palette.textPrimary).padding(.horizontal, 2)
        if meetingsFailed {
            HStack(spacing: 12) {
                Image(systemName: "exclamationmark.circle")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(Palette.accentOrange)
                    .frame(width: 36, height: 36)
                    .background(Palette.accentOrange.opacity(0.15), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                Text("Couldn't load meetings. Your phone system's add-on may need to be updated.")
                    .appFont(size: 14).foregroundStyle(Palette.textSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button { Task { await loadMeetings() } } label: {
                    Text("Try again").appFont(size: 14, weight: .bold).foregroundStyle(Palette.accentBlue)
                        .padding(.horizontal, 14).padding(.vertical, 10)
                        .background(Palette.accentBlue.opacity(0.1), in: Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(16)
            .background(Palette.cardWhite, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(Palette.borderLight, lineWidth: 1))
        } else if let meetings {
            let list = PbxParse.upcoming(meetings, now: Date().timeIntervalSince1970)
            if list.isEmpty {
                Text("No meetings coming up.").font(.footnote).foregroundStyle(Palette.textSecondary)
            } else {
                VStack(spacing: 14) { ForEach(list) { meetingCard($0) } }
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
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.cardWhite, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .shadow(color: .black.opacity(0.06), radius: 2, y: 1)
    }
}
