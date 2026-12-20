import LiveKit
import SwiftUI

/// A video meeting room: the pass comes from the PBX add-on, the media goes through LiveKit.
struct MeetingScreen: View {
    @Environment(\.dismiss) private var dismiss
    @StateObject private var room = Room()
    @State private var name = ""
    @State private var joining = false
    @State private var error: LocalizedStringKey?

    private var joined: Bool { room.connectionState == .connected || room.connectionState == .reconnecting }

    var body: some View {
        VStack(spacing: 12) {
            HStack {
                if joined { Text(verbatim: name) } else { Text("Video meeting") }
                Spacer()
                Button("Leave") { dismiss() }
            }
            if let error { Text(error).foregroundStyle(.red) }
            if joined { grid; MeetingControls(me: room.localParticipant) } else { form }
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(Color(red: 0.08, green: 0.09, blue: 0.11))
        .foregroundStyle(.white)
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        // Leaving the screen, for any reason, releases the camera and microphone.
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            Task { await room.disconnect() }
        }
    }

    private var form: some View {
        VStack(spacing: 12) {
            TextField("Room name", text: $name)
                .textFieldStyle(.roundedBorder)
                .foregroundStyle(.primary)
                .autocorrectionDisabled()
            Text("Everyone on your phone system who types the same name joins the same room.")
                .font(.footnote)
                .foregroundStyle(.secondary)
            Button("Join") { Task { await join() } }
                .buttonStyle(.borderedProminent)
                .disabled(!PbxParse.validRoom(name) || joining)
        }
    }

    private var grid: some View {
        let people: [Participant] = [room.localParticipant] + Array(room.remoteParticipants.values)
        return ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 160), spacing: 8)], spacing: 8) {
                ForEach(people, id: \.objectIdentifier) { person in
                    MeetingTile(participant: person, isSelf: person === room.localParticipant)
                }
            }
        }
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
        do {
            try await room.connect(url: pass.url, token: pass.token)
        } catch {
            self.error = "Couldn't join the meeting."
            return
        }
        // Join even without a camera or microphone, and say so.
        do {
            try await room.localParticipant.setMicrophone(enabled: true)
            try await room.localParticipant.setCamera(enabled: true)
        } catch {
            self.error = "Allow camera and microphone access to be seen and heard."
        }
    }
}

private extension Participant {
    var objectIdentifier: ObjectIdentifier { ObjectIdentifier(self) }
}

/// Observes the local participant, so the labels follow the microphone and camera.
private struct MeetingControls: View {
    @ObservedObject var me: LocalParticipant

    var body: some View {
        HStack(spacing: 12) {
            Button(me.isMicrophoneEnabled() ? "Mute" : "Unmute") {
                Task { try? await me.setMicrophone(enabled: !me.isMicrophoneEnabled()) }
            }
            Button(me.isCameraEnabled() ? "Camera off" : "Camera on") {
                Task { try? await me.setCamera(enabled: !me.isCameraEnabled()) }
            }
            Button("Switch camera") {
                let track = me.firstCameraVideoTrack as? LocalVideoTrack
                Task { try? await (track?.capturer as? CameraCapturer)?.switchCameraPosition() }
            }
        }
        .buttonStyle(.bordered)
    }
}

private struct MeetingTile: View {
    @ObservedObject var participant: Participant
    let isSelf: Bool

    var body: some View {
        let publication = participant.videoTracks.first { $0.source == .camera }
        let name = participant.name.flatMap { $0.isEmpty ? nil : $0 } ?? String(localized: "Guest")
        ZStack(alignment: .bottomLeading) {
            Color(red: 0.13, green: 0.15, blue: 0.19)
            if let publication, !publication.isMuted, let track = publication.track as? VideoTrack {
                SwiftUIVideoView(track, layoutMode: .fill, mirrorMode: isSelf ? .mirror : .off)
            } else {
                Text(verbatim: String(name.prefix(1)).uppercased())
                    .font(.largeTitle)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            Text(verbatim: isSelf ? "\(name) (\(String(localized: "You")))" : name)
                .font(.caption)
                .padding(4)
                .background(.black.opacity(0.55))
                .padding(6)
        }
        .aspectRatio(3 / 4, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}
