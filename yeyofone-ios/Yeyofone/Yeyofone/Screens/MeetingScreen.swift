import Combine
import LiveKit
import SwiftUI

/// A video meeting room: the pass comes from the PBX add-on, the media goes through LiveKit.
struct MeetingScreen: View {
    /// This person's own name (the account name), announced to the others in the room.
    var myName = ""
    /// Which tab to show first.
    var start = MeetingStart()
    @Environment(\.dismiss) private var dismiss
    @StateObject private var room = Room()
    @StateObject private var chat = MeetingChat()
    @State private var chatOpen = false
    // Private notes for this room: kept on this phone, never sent to anyone.
    @State private var notes = ""
    @State private var notesOpen = false
    @State private var name = ""
    // Whether the camera and microphone start on, as chosen before joining.
    @State private var startCamera = true
    @State private var startMic = true
    @State private var joining = false
    @State private var error: LocalizedStringKey?
    @State private var pinned: ObjectIdentifier?
    @State private var lastSpeaker: ObjectIdentifier?
    @State private var seconds = 0
    private let tick = Timer.publish(every: 1, on: .main, in: .common).autoconnect()

    private var joined: Bool { room.connectionState == .connected || room.connectionState == .reconnecting }

    var body: some View {
        VStack(spacing: 10) {
            if joined { topBar(title: Text(verbatim: name), subtitle: Text("\(room.remoteParticipants.count + 1) participants") + Text(verbatim: " · " + PbxParse.meetingClock(seconds))) }
            else { setupHeader }
            if let error { Text(error).font(.footnote).foregroundStyle(Palette.accentRed) }
            if joined && !chat.recorders.isEmpty {
                Label("Someone is recording this meeting", systemImage: "record.circle")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Palette.accentRed)
            }
            if joined { stage } else { form }
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(Palette.backgroundGray.ignoresSafeArea())
        .foregroundStyle(Palette.textPrimary)
        .sheet(isPresented: $chatOpen) { MeetingChatSheet(chat: chat, room: room) }
        .sheet(isPresented: $notesOpen) { MeetingNotesSheet(notes: $notes, key: PbxParse.notesKey(name)) }
        .onChange(of: chatOpen) { _, open in chat.open = open; if open { chat.unread = 0 } }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true; room.add(delegate: chat) }
        // A tapped invitation link: enter that room at once, camera and microphone on, unless already in one.
        .task(id: start.join) {
            guard let linkRoom = start.join, !joined, !joining else { return }
            name = linkRoom
            startCamera = true
            startMic = true
            await join()
        }
        .onReceive(tick) { _ in
            guard joined else { seconds = 0; return }
            seconds += 1
            // The stage follows the last other person who spoke.
            if let speaker = room.remoteParticipants.values.first(where: { $0.isSpeaking }) { lastSpeaker = ObjectIdentifier(speaker) }
        }
        // Leaving the screen, for any reason, releases the camera and microphone.
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            Task { await room.disconnect() }
        }
    }

    /// The set-up screen's header: a round back button and the title, straight on the background.
    private var setupHeader: some View {
        HStack(spacing: 12) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .frame(width: 44, height: 44)
                    .background(Palette.cardWhite, in: Circle())
                    .shadow(color: .black.opacity(0.06), radius: 2, y: 1)
            }
            .accessibilityLabel(Text("Leave"))
            Text("Video meeting").font(.system(size: 19, weight: .bold))
            Spacer()
        }
        .padding(.horizontal, 4)
    }

    /// The rounded bar at the top: a back button, the room name and who is in it.
    private func topBar(title: Text, subtitle: Text?) -> some View {
        HStack(spacing: 12) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .frame(width: 44, height: 44)
                    .background(Palette.backgroundGray, in: Circle())
            }
            .accessibilityLabel(Text("Leave"))
            VStack(alignment: .leading, spacing: 2) {
                title.font(.system(size: 17, weight: .bold)).lineLimit(1)
                if let subtitle { subtitle.font(.system(size: 13)).foregroundStyle(Palette.textSecondary).lineLimit(1) }
            }
            Spacer()
        }
        .padding(10)
        .background(Palette.cardWhite, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
    }

    private var form: some View {
        MeetingSetupView(myName: myName, start: start, joining: joining, error: error) { room, camera, mic in
            name = room
            startCamera = camera
            startMic = mic
            Task { await join() }
        }
    }

    /// The big picture, a row of small tiles under it, and the bar of buttons.
    private var stage: some View {
        let me = room.localParticipant
        let people: [Participant] = [me] + Array(room.remoteParticipants.values)
        let others = people.filter { $0 !== me }
        // On the stage: the person you picked, else whoever spoke last, else the first other person.
        let focus = people.first { ObjectIdentifier($0) == pinned }
            ?? others.first { $0.screenTrack != nil }
            ?? others.first { ObjectIdentifier($0) == lastSpeaker }
            ?? others.first
            ?? me
        let below = people.filter { $0 !== focus }
        return VStack(spacing: 10) {
            MeetingStage(participant: focus, isSelf: focus === me, announced: announced(focus, me), hand: chat.hands.contains(focus.identity?.stringValue ?? ""))
            if !below.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(below, id: \.objectIdentifier) { person in
                            MeetingThumb(participant: person, isSelf: person === me, announced: announced(person, me), hand: chat.hands.contains(person.identity?.stringValue ?? ""), tileWidth: (UIScreen.main.bounds.width - 24 - 20) / 3)
                                .onTapGesture { pinned = pinned == ObjectIdentifier(person) ? nil : ObjectIdentifier(person) }
                        }
                    }
                }
                .frame(height: 116)
            }
            MeetingControls(me: me, onNotes: { notesOpen = true }, handUp: chat.hands.contains(me.identity?.stringValue ?? ""), onHand: { Task { await chat.toggleHand(in: room) } }, unread: chat.unread, onChat: { chatOpen = true; chat.unread = 0 }) { dismiss() }
        }
    }

    /// The name a person announced over the data channel; for yourself, your own account name.
    private func announced(_ person: Participant, _ me: Participant) -> String? {
        person === me ? PbxParse.nameText(myName) : chat.names[person.identity?.stringValue ?? ""]
    }

    private var deviceId: String {
        let key = "yeyofone.meeting.device"
        if let saved = UserDefaults.standard.string(forKey: key) { return saved }
        let id = UUID().uuidString
        UserDefaults.standard.set(id, forKey: key)
        return id
    }

    private func join() async {
        joining = true
        error = nil
        defer { joining = false }
        let reply = await PbxClient.call("meeting_token", ["room": name.trimmingCharacters(in: .whitespaces), "device": deviceId])
        guard case .success(let data) = reply, let pass = PbxParse.meetingPass(data) else {
            if case .failure(let failure) = reply {
                switch failure {
                case .meetingsOff: error = "Video meetings aren't set up on your PBX yet."
                case .notConfigured, .keyRejected: error = "Connect your phone system in Settings first."
                default: error = "Couldn't join the meeting."
                }
            } else {
                error = "Couldn't join the meeting."
            }
            return
        }
        chat.recorders = []
        do {
            try await room.connect(url: pass.url, token: pass.token)
        } catch {
            self.error = "Couldn't join the meeting."
            return
        }
        notes = PbxParse.clipNotes(UserDefaults.standard.string(forKey: PbxParse.notesKey(name)) ?? "")
        // Join even without a camera or microphone, and say so.
        do {
            if startMic { try await room.localParticipant.setMicrophone(enabled: true) }
            if startCamera { try await room.localParticipant.setCamera(enabled: true) }
        } catch {
            self.error = "Allow camera and microphone access to be seen and heard."
        }
        // Tell the others who this is; they send theirs when they see us join.
        if let mine = PbxParse.nameText(myName) {
            chat.myName = mine
            try? await room.localParticipant.publish(data: Data(mine.utf8), options: DataPublishOptions(topic: "name", reliable: true))
        }
    }
}

private extension Participant {
    var objectIdentifier: ObjectIdentifier { ObjectIdentifier(self) }

    /// What this person shares from their screen, if anything.
    var screenTrack: VideoTrack? {
        videoTracks.first { $0.source == .screenShareVideo && !$0.isMuted }?.track as? VideoTrack
    }
}

/// A soft red for hang-up, like the design, rather than the alarm red used for errors.
private let hangUpRed = Color(red: 0.85, green: 0.41, blue: 0.37)

private let avatarColors: [Color] = [
    Color(red: 0.34, green: 0.48, blue: 0.62), Color(red: 0.42, green: 0.44, blue: 0.62), Color(red: 0.58, green: 0.43, blue: 0.47),
    Color(red: 0.35, green: 0.52, blue: 0.49), Color(red: 0.55, green: 0.50, blue: 0.39), Color(red: 0.41, green: 0.49, blue: 0.60),
]

private func displayName(_ participant: Participant, announced: String?) -> String {
    let name = PbxParse.shownName(announced, own: participant.name ?? "")
    return name.isEmpty ? String(localized: "Guest") : name
}

/// The label under a tile: "You" for yourself, or "Name (You)" once your name is known.
private func tileLabel(name: String, isSelf: Bool, announced: String?) -> String {
    guard isSelf else { return name }
    return announced == nil ? String(localized: "You") : "\(name) (\(String(localized: "You")))"
}

/// A round badge with the person's initials, for when their camera is off.
private struct MeetingAvatar: View {
    let name: String
    let size: CGFloat

    var body: some View {
        Text(verbatim: PbxParse.meetingInitials(name))
            .font(.system(size: size * 0.38, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(avatarColors[abs(name.hashValue) % avatarColors.count], in: Circle())
    }
}

/// A raised hand: an amber circle, easy to spot on a tile.
private struct HandBadge: View {
    let size: CGFloat
    var body: some View {
        Text(verbatim: "✋")
            .font(.system(size: size * 0.55))
            .frame(width: size, height: size)
            .background(Color(red: 0.98, green: 0.75, blue: 0.14), in: Circle())
            .accessibilityLabel(Text("Hand raised"))
    }
}

private struct MutedBadge: View {
    let size: CGFloat
    var body: some View {
        Image(systemName: "mic.slash.fill")
            .font(.system(size: size * 0.5))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(.black.opacity(0.6), in: Circle())
    }
}

/// A person's camera picture, or their initials when it is off.
private struct MeetingPicture: View {
    @ObservedObject var participant: Participant
    let isSelf: Bool
    let announced: String?
    let avatar: CGFloat

    var body: some View {
        let publication = participant.videoTracks.first { $0.source == .camera }
        ZStack {
            if let publication, !publication.isMuted, let track = publication.track as? VideoTrack {
                SwiftUIVideoView(track, layoutMode: .fill, mirrorMode: isSelf ? .mirror : .off)
            } else {
                MeetingAvatar(name: displayName(participant, announced: announced), size: avatar)
            }
        }
    }
}

/// The big picture: the person in focus.
private struct MeetingStage: View {
    @ObservedObject var participant: Participant
    let isSelf: Bool
    let announced: String?
    let hand: Bool

    var body: some View {
        let name = displayName(participant, announced: announced)
        ZStack(alignment: .topLeading) {
            Color(red: 0.11, green: 0.12, blue: 0.15)
            if let screen = isSelf ? nil : participant.screenTrack {
                // A shared screen is shown whole, never cropped.
                SwiftUIVideoView(screen, layoutMode: .fit, mirrorMode: .off)
            } else {
                MeetingPicture(participant: participant, isSelf: isSelf, announced: announced, avatar: 96)
            }
            HStack(spacing: 8) {
                Text(verbatim: String(PbxParse.meetingInitials(name).prefix(1)))
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(Color(red: 0.06, green: 0.09, blue: 0.16))
                    .frame(width: 26, height: 26)
                    .background(Color(white: 0.95), in: Circle())
                Text(verbatim: tileLabel(name: name, isSelf: isSelf, announced: announced))
            }
            .font(.system(size: 14, weight: .medium))
            .foregroundStyle(.white)
            .lineLimit(1)
            .padding(.vertical, 4)
            .padding(.leading, 4)
            .padding(.trailing, 12)
            .background(.black.opacity(0.4), in: Capsule())
            .padding(12)
            if !participant.isMicrophoneEnabled() {
                MutedBadge(size: 28).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(12)
            }
            if hand {
                HandBadge(size: 32).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading).padding(12)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
    }
}

/// A small tile under the stage; tap it to bring that person to the stage.
private struct MeetingThumb: View {
    @ObservedObject var participant: Participant
    let isSelf: Bool
    let announced: String?
    let hand: Bool
    let tileWidth: CGFloat

    var body: some View {
        let name = displayName(participant, announced: announced)
        ZStack(alignment: .bottom) {
            Color(red: 0.15, green: 0.16, blue: 0.19)
            MeetingPicture(participant: participant, isSelf: isSelf, announced: announced, avatar: 48)
            if !participant.isMicrophoneEnabled() {
                MutedBadge(size: 24).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(6)
            }
            if hand {
                HandBadge(size: 24).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading).padding(6)
            }
            Text(verbatim: tileLabel(name: name, isSelf: isSelf, announced: announced))
                .font(.system(size: 11))
                .foregroundStyle(Color(red: 0.06, green: 0.09, blue: 0.16))
                .lineLimit(1)
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(.white.opacity(0.8), in: Capsule())
                .padding(6)
        }
        .frame(width: tileWidth, height: 116)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Palette.accentGreen, lineWidth: participant.isSpeaking ? 2 : 0))
        .contentShape(Rectangle())
    }
}

/// The bottom bar: microphone, camera, record (coming soon), more, and hang up.
/// Observes the local participant, so the buttons follow the microphone and camera.
private struct MeetingControls: View {
    @ObservedObject var me: LocalParticipant
    let onNotes: () -> Void
    let handUp: Bool
    let onHand: () -> Void
    let unread: Int
    let onChat: () -> Void
    let leave: () -> Void

    var body: some View {
        let microphoneOn = me.isMicrophoneEnabled()
        let cameraOn = me.isCameraEnabled()
        HStack(spacing: 10) {
            round(microphoneOn ? "mic" : "mic.slash", label: microphoneOn ? "Mute" : "Unmute", tint: microphoneOn ? Palette.textPrimary : Palette.accentRed) {
                Task { try? await me.setMicrophone(enabled: !me.isMicrophoneEnabled()) }
            }
            round(cameraOn ? "video" : "video.slash", label: cameraOn ? "Camera off" : "Camera on", tint: cameraOn ? Palette.textPrimary : Palette.accentRed) {
                Task { try? await me.setCamera(enabled: !me.isCameraEnabled()) }
            }
            round("bubble.left", label: "Chat", tint: Palette.textPrimary, action: onChat)
                .overlay(alignment: .topTrailing) {
                    if unread > 0 {
                        Text(verbatim: unread > 9 ? "9+" : "\(unread)")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(minWidth: 20, minHeight: 20)
                            .background(hangUpRed, in: Circle())
                    }
                }
            Menu {
                Button("Notes", action: onNotes)
                Button(handUp ? "Lower hand" : "Raise hand", action: onHand)
                Button("Switch camera") {
                    let track = me.firstCameraVideoTrack as? LocalVideoTrack
                    Task { try? await (track?.capturer as? CameraCapturer)?.switchCameraPosition() }
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 52, height: 52)
                    .background(Color(red: 0.06, green: 0.09, blue: 0.16), in: Circle())
            }
            .accessibilityLabel(Text("More"))
            Button(action: leave) {
                Image(systemName: "phone.down.fill")
                    .font(.system(size: 20))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 52)
                    .background(hangUpRed, in: Capsule())
            }
            .accessibilityLabel(Text("Leave"))
        }
        .padding(10)
        .background(Palette.cardWhite, in: RoundedRectangle(cornerRadius: 32, style: .continuous))
    }

    private func round(_ symbol: String, label: LocalizedStringKey, tint: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 18))
                .foregroundStyle(tint)
                .frame(width: 52, height: 52)
                .background(Palette.backgroundGray, in: Circle())
        }
        .accessibilityLabel(Text(label))
    }
}

/// What people wrote in the meeting, kept only while the meeting lasts.
@MainActor
final class MeetingChat: NSObject, ObservableObject, RoomDelegate {
    struct Line: Identifiable {
        let id = UUID()
        let from: String
        let text: String
        let mine: Bool
    }

    @Published var lines: [Line] = []
    @Published var unread = 0
    @Published var failed = false
    /// Who has a hand up, by identity. Hands travel over the data channel, like chat.
    @Published var hands: Set<String> = []
    /// Who is recording the meeting, by identity; desktops say so over the data channel.
    @Published var recorders: Set<String> = []
    /// Names people announced over the data channel, by identity; the PBX name is the fallback.
    @Published var names: [String: String] = [:]
    /// This person's own announced name, kept to re-send when someone joins.
    var myName: String?
    var open = false

    private func add(_ line: Line) {
        lines.append(line)
        if lines.count > 200 { lines.removeFirst() }
    }

    nonisolated func room(_ room: Room, participantDidDisconnect participant: RemoteParticipant) {
        let who = participant.identity?.stringValue
        Task { @MainActor in if let who { hands.remove(who); names[who] = nil; recorders.remove(who) } }
    }

    // Someone who joins late learns about a hand that is already up.
    nonisolated func room(_ room: Room, participantDidConnect participant: RemoteParticipant) {
        Task { @MainActor in
            if let myName { try? await room.localParticipant.publish(data: Data(myName.utf8), options: DataPublishOptions(topic: "name", reliable: true)) }
            guard let me = room.localParticipant.identity?.stringValue, hands.contains(me) else { return }
            try? await room.localParticipant.publish(data: Data("1".utf8), options: DataPublishOptions(topic: "hand", reliable: true))
        }
    }

    func toggleHand(in room: Room) async {
        guard let me = room.localParticipant.identity?.stringValue else { return }
        let up = !hands.contains(me)
        do {
            try await room.localParticipant.publish(data: Data((up ? "1" : "0").utf8), options: DataPublishOptions(topic: "hand", reliable: true))
            if up { hands.insert(me) } else { hands.remove(me) }
            failed = false
        } catch {
            failed = true
        }
    }

    nonisolated func room(_ room: Room, participant: RemoteParticipant?, didReceiveData data: Data, forTopic topic: String, encryptionType: EncryptionType) {
        if topic == "name" {
            guard let announced = PbxParse.nameReceived(data), let who = participant?.identity?.stringValue else { return }
            Task { @MainActor in
                // A name from someone new gets ours back, in case our first one arrived before they knew us.
                let firstTime = names[who] == nil
                names[who] = announced
                if firstTime, let myName { try? await room.localParticipant.publish(data: Data(myName.utf8), options: DataPublishOptions(topic: "name", reliable: true)) }
            }
            return
        }
        if topic == "hand" {
            guard let up = PbxParse.handReceived(data), let who = participant?.identity?.stringValue else { return }
            Task { @MainActor in if up { hands.insert(who) } else { hands.remove(who) } }
            return
        }
        if topic == "rec" {
            // The same "1" or "0" as a raised hand.
            guard let on = PbxParse.handReceived(data), let who = participant?.identity?.stringValue else { return }
            Task { @MainActor in if on { recorders.insert(who) } else { recorders.remove(who) } }
            return
        }
        guard topic == "chat", let text = PbxParse.chatReceived(data) else { return }
        let who = participant?.identity?.stringValue ?? ""
        let own = participant?.name ?? ""
        Task { @MainActor in
            let from = PbxParse.shownName(names[who], own: own)
            add(Line(from: from, text: text, mine: false))
            if !open { unread += 1 }
        }
    }

    func send(_ raw: String, in room: Room) async {
        guard let text = PbxParse.chatText(raw) else { return }
        do {
            try await room.localParticipant.publish(data: Data(text.utf8), options: DataPublishOptions(topic: "chat", reliable: true))
            failed = false
            add(Line(from: "", text: text, mine: true))
        } catch {
            failed = true
        }
    }
}

/// The chat: what people wrote so far, and a box to write more.
private struct MeetingChatSheet: View {
    @ObservedObject var chat: MeetingChat
    let room: Room
    @State private var draft = ""

    var body: some View {
        VStack(spacing: 8) {
            Text("Chat").font(.system(size: 17, weight: .bold)).padding(.top, 16)
            if chat.lines.isEmpty {
                Text("Nobody has written yet. Messages last only as long as the meeting.")
                    .font(.footnote)
                    .foregroundStyle(Palette.textSecondary)
                    .multilineTextAlignment(.center)
                    .padding(.top, 32)
                    .padding(.horizontal, 24)
                Spacer()
            } else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(chat.lines) { line in
                                VStack(alignment: line.mine ? .trailing : .leading, spacing: 2) {
                                    Group { if line.mine { Text("You") } else if line.from.isEmpty { Text("Guest") } else { Text(verbatim: line.from) } }
                                        .font(.system(size: 11))
                                        .foregroundStyle(Palette.textSecondary)
                                    Text(verbatim: line.text)
                                        .font(.system(size: 15))
                                        .foregroundStyle(line.mine ? Color.white : Palette.textPrimary)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 8)
                                        .background(line.mine ? Color(red: 0.15, green: 0.39, blue: 0.92) : Palette.backgroundGray, in: RoundedRectangle(cornerRadius: 16))
                                }
                                .frame(maxWidth: .infinity, alignment: line.mine ? .trailing : .leading)
                                .id(line.id)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                    .onChange(of: chat.lines.count) { _, _ in
                        if let last = chat.lines.last { withAnimation { proxy.scrollTo(last.id, anchor: .bottom) } }
                    }
                }
            }
            if chat.failed { Text("Couldn't send the message.").font(.footnote).foregroundStyle(Palette.accentRed) }
            HStack(spacing: 8) {
                TextField("Write a message", text: $draft, axis: .vertical)
                    .lineLimit(1...3)
                    .textFieldStyle(.roundedBorder)
                    .onSubmit(send)
                    .onChange(of: draft) { _, value in if value.count > PbxParse.chatMax { draft = String(value.prefix(PbxParse.chatMax)) } }
                Button("Send", action: send)
                    .buttonStyle(.borderedProminent)
                    .disabled(PbxParse.chatText(draft) == nil)
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 12)
        }
        .presentationDetents([.medium, .large])
    }

    private func send() {
        let text = draft
        guard PbxParse.chatText(text) != nil else { return }
        draft = ""
        Task { await chat.send(text, in: room) }
    }
}

/// A private notepad for this meeting, saved on this phone as you type.
private struct MeetingNotesSheet: View {
    @Binding var notes: String
    let key: String

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Notes").font(.system(size: 17, weight: .bold)).padding(.top, 16)
            Text("Only you can see your notes. They stay on this device.")
                .font(.footnote)
                .foregroundStyle(Palette.textSecondary)
            TextEditor(text: $notes)
                .scrollContentBackground(.hidden)
                .padding(8)
                .background(Palette.backgroundGray, in: RoundedRectangle(cornerRadius: 12))
                .overlay(alignment: .topLeading) {
                    if notes.isEmpty {
                        Text("Write your notes here")
                            .foregroundStyle(Palette.textSecondary)
                            .padding(.horizontal, 13)
                            .padding(.vertical, 16)
                            .allowsHitTesting(false)
                    }
                }
                .onChange(of: notes) { _, value in
                    let clipped = PbxParse.clipNotes(value)
                    if clipped != value { notes = clipped }
                    UserDefaults.standard.set(clipped, forKey: key)
                }
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
        .presentationDetents([.medium, .large])
    }
}
