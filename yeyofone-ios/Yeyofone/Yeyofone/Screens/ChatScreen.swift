//
//  ChatScreen.swift
//  Yeyofone
//
//  Port of yeyofone-android ui/chat/ChatScreen.kt and components/ChatComponents.kt.
//  Text goes through the PBX (see TextChat.swift); the screen starts empty until a conversation is opened.
//

import SwiftUI

struct ChatScreen: View {
    @Environment(AppStore.self) private var store
    @State private var input = ""
    @State private var toast: String?

    var body: some View {
        VStack(spacing: 0) {
            header
            Divider().overlay(Palette.borderLight)
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 4) {
                        if !isEmpty {
                            Text("TODAY")
                                .appFont(size: 11, weight: .semibold)
                                .foregroundStyle(Palette.textSecondary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 4)
                                .background(Capsule().fill(Palette.borderLight))
                                .padding(.vertical, 8)
                        }
                        ForEach(store.chatMessages) { message in
                            MessageBubble(message: message, onPlayVoice: { toast = String(localized: "Coming soon") },
                                          onRetry: { store.retryChat(message.id) })
                                .id(message.id)
                        }
                        if store.contactTyping {
                            TypingIndicator().id("typing")
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 18)
                }
                .defaultScrollAnchor(.bottom)
                .scrollDismissesKeyboard(.interactively)
                .onChange(of: store.chatMessages.count) {
                    withAnimation { proxy.scrollTo(store.chatMessages.last?.id, anchor: .bottom) }
                }
            }
            .overlay {
                if isEmpty {
                    Text("No messages yet")
                        .appFont(size: 14)
                        .foregroundStyle(Palette.textSecondary)
                }
            }
            Divider().overlay(Palette.borderLight)
            inputBar
        }
        .toast($toast)
    }

    private var isEmpty: Bool { store.chatMessages.isEmpty && !store.contactTyping }

    private var header: some View {
        HStack(spacing: 10) {
            Button { store.screen = .messages } label: {
                Image(systemName: "arrow.left").frame(width: 40, height: 40)
            }
            .accessibilityLabel("Back")
            if !store.chatContactName.isEmpty {
                InitialsAvatar(name: store.chatContactName, size: 40, fontSize: 14)
                    .overlay(alignment: .bottomTrailing) {
                        if store.chatContactOnline {
                            Circle().fill(Palette.accentGreen).frame(width: 12, height: 12)
                                .overlay(Circle().stroke(Palette.cardWhite, lineWidth: 2))
                        }
                    }
            }
            VStack(alignment: .leading, spacing: 1) {
                if store.chatContactName.isEmpty {
                    Text("Chat")
                        .appFont(size: 16, weight: .semibold)
                } else {
                    Text(store.chatContactName)
                        .appFont(size: 16, weight: .semibold)
                        .lineLimit(1)
                    (store.chatContactOnline ? Text("Online") : Text("Offline"))
                        .appFont(size: 12)
                        .foregroundStyle(store.chatContactOnline ? Palette.accentGreen : Palette.textSecondary)
                }
            }
            Spacer()
            Button { store.startCall(to: store.chatContactNumber.isEmpty ? store.chatContactName : store.chatContactNumber) } label: {
                Image(systemName: "phone.fill").frame(width: 40, height: 40)
            }
            .accessibilityLabel("Voice call")
            #if DEBUG
            // The Team room is a preview with sample participants (M12): reachable in debug builds only.
            Button { store.teamRoomOpen = true } label: {
                Image(systemName: "video.fill").frame(width: 40, height: 40)
            }
            .accessibilityLabel("Video call")
            #endif
        }
        .appFont(size: 17, weight: .medium)
        .foregroundStyle(Palette.textPrimary)
        .padding(.horizontal, 8)
        .padding(.vertical, 8)
    }

    private var inputBar: some View {
        let canSend = !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return HStack(alignment: .bottom, spacing: 4) {
            Button { toast = String(localized: "Coming soon") } label: {
                Image(systemName: "plus")
                    .appFont(size: 22, weight: .medium)
                    .foregroundStyle(Palette.accentBlue)
                    .frame(width: 40, height: 40)
            }
            .accessibilityLabel("Attach file")
            TextField("Type a message…", text: $input, axis: .vertical)
                .appFont(size: 15)
                .lineLimit(1...5)
                .tint(Palette.accentBlue)
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(RoundedRectangle(cornerRadius: 20).fill(Palette.backgroundGray))
                .padding(.vertical, 2)
                .onSubmit { if canSend { send() } }
            if canSend {
                Button(action: send) {
                    Image(systemName: "paperplane.fill")
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(Circle().fill(Palette.accentBlue))
                }
                .padding(.leading, 4)
                .accessibilityLabel("Send message")
                .transition(.scale.combined(with: .opacity))
            } else {
                Group {
                    Button { toast = String(localized: "Coming soon") } label: {
                        Image(systemName: "camera").frame(width: 40, height: 40)
                    }
                    .accessibilityLabel("Camera")
                    Button { toast = String(localized: "Coming soon") } label: {
                        Image(systemName: "mic").frame(width: 40, height: 40)
                    }
                    .accessibilityLabel("Record voice message")
                }
                .appFont(size: 19)
                .foregroundStyle(Palette.textSecondary)
                .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.15), value: canSend)
        .padding(.horizontal, 8)
        .padding(.vertical, 8)
        .background(Palette.glass.ignoresSafeArea(edges: .bottom))
    }

    private func send() {
        store.sendChatMessage(input)
        input = ""
    }
}

private struct MessageBubble: View {
    let message: ChatMessage
    let onPlayVoice: () -> Void
    let onRetry: () -> Void

    var body: some View {
        let outgoing = message.isOutgoing
        let foreground: Color = outgoing ? .white : Palette.textPrimary
        let meta: Color = outgoing ? .white.opacity(0.78) : Palette.inactiveGray
        let shape = UnevenRoundedRectangle(
            topLeadingRadius: 18,
            bottomLeadingRadius: outgoing ? 18 : 4,
            bottomTrailingRadius: outgoing ? 4 : 18,
            topTrailingRadius: 18
        )
        HStack {
            if outgoing { Spacer(minLength: 60) }
            VStack(alignment: .trailing, spacing: 4) {
                if message.isVoice {
                    voiceMessage(foreground: foreground)
                } else {
                    Text(message.content)
                        .appFont(size: 15)
                        .foregroundStyle(foreground)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                HStack(spacing: 3) {
                    Text(message.timestamp).appFont(size: 10)
                    if outgoing { statusMark }
                }
                .foregroundStyle(meta)
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(shape.fill(outgoing ? Palette.accentBlue : Palette.glass))
            .shadow(color: .black.opacity(outgoing ? 0.12 : 0.06), radius: outgoing ? 4 : 2, y: 1)
            .frame(maxWidth: 280, alignment: outgoing ? .trailing : .leading)
            if !outgoing { Spacer(minLength: 60) }
        }
        .padding(.vertical, 2)
    }

    @ViewBuilder
    private var statusMark: some View {
        switch message.status {
        case .sending:
            Text("Sending…").appFont(size: 10).accessibilityLabel("Sending")
        case .failed:
            Button(action: onRetry) {
                Text("Not delivered · Tap to retry").appFont(size: 10, weight: .bold).foregroundStyle(.white)
            }
            .accessibilityLabel("Not delivered, retry")
        case .sent:
            Image(systemName: "checkmark").appFont(size: 10, weight: .semibold).accessibilityLabel("Sent")
        default:
            Image(systemName: "checkmark.circle.fill").appFont(size: 10, weight: .semibold).accessibilityLabel("Delivered")
        }
    }

    private func voiceMessage(foreground: Color) -> some View {
        HStack(spacing: 10) {
            Button(action: onPlayVoice) {
                Image(systemName: "play.fill")
                    .appFont(size: 12)
                    .foregroundStyle(message.isOutgoing ? .white : Palette.accentBlue)
                    .frame(width: 32, height: 32)
                    .background(Circle().fill(message.isOutgoing ? .white.opacity(0.22) : Palette.accentBlue.opacity(0.14)))
            }
            .accessibilityLabel("Play voice message")
            HStack(spacing: 2) {
                ForEach(Array(message.waveformHeights.enumerated()), id: \.offset) { _, height in
                    RoundedRectangle(cornerRadius: 2)
                        .fill(message.isOutgoing ? .white.opacity(0.55) : Palette.accentBlue.opacity(0.45))
                        .frame(width: 3, height: height)
                }
            }
            .frame(height: 20)
            Text(message.content)
                .appFont(size: 12, weight: .medium)
                .foregroundStyle(foreground)
        }
        .frame(minWidth: 190)
    }
}

private struct TypingIndicator: View {
    var body: some View {
        HStack {
            TimelineView(.animation) { context in
                let time = context.date.timeIntervalSinceReferenceDate
                HStack(spacing: 4) {
                    ForEach(0..<3) { index in
                        Circle()
                            .fill(Palette.inactiveGray)
                            .frame(width: 7, height: 7)
                            .offset(y: offset(time: time, delay: Double(index) * 0.18))
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(UnevenRoundedRectangle(topLeadingRadius: 18, bottomLeadingRadius: 4, bottomTrailingRadius: 18, topTrailingRadius: 18).fill(Palette.glass))
            .shadow(color: .black.opacity(0.06), radius: 2, y: 1)
            Spacer()
        }
        .padding(.vertical, 4)
    }

    /// Each dot hops up 5pt over the first 0.5s of a 1.2s cycle, like Android's keyframes.
    private func offset(time: Double, delay: Double) -> CGFloat {
        let phase = (time - delay).truncatingRemainder(dividingBy: 1.2)
        let t = phase < 0 ? phase + 1.2 : phase
        guard t < 0.5 else { return 0 }
        return t < 0.25 ? -5 * (t / 0.25) : -5 * (1 - (t - 0.25) / 0.25)
    }
}
