//
//  HeldCallBanner.swift
//  Yeyofone
//
//  Call waiting: while one call is on hold behind the current one, this bar shows who is waiting
//  and lets you swap to them or end their call.
//

import SwiftUI

struct HeldCallBanner: View {
    @Environment(AppStore.self) private var store
    let held: CallSession

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "pause.fill")
                .appFont(size: 14, weight: .semibold)
                .foregroundStyle(Color(hex: 0xFCD34D))
                .frame(width: 36, height: 36)
                .background(Circle().fill(Color(hex: 0x3F3A1E)))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text("On hold")
                    .appFont(size: 12, weight: .semibold)
                    .foregroundStyle(Color(hex: 0xCBD5E1))
                Text(verbatim: store.contactName(for: held.remoteNumber) ?? held.remoteName)
                    .appFont(size: 15, weight: .semibold)
                    .foregroundStyle(.white)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            Button { store.swapCalls() } label: {
                Label("Swap", systemImage: "arrow.left.arrow.right")
                    .labelStyle(.titleAndIcon)
                    .padding(.horizontal, 14).frame(minHeight: 36)
                    .foregroundStyle(.white)
                    .background(Capsule().fill(Color(hex: 0x10B981)))
            }
            Button { store.endHeldCall() } label: {
                Image(systemName: "phone.down.fill")
                    .frame(width: 36, height: 36)
                    .foregroundStyle(.white)
                    .background(Circle().fill(Palette.accentRed))
            }
            .accessibilityLabel("End the call on hold")
        }
        .appFont(size: 14, weight: .semibold)
        .buttonStyle(PressScaleStyle())
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 20).fill(Color(hex: 0x18191D)))
        .shadow(color: .black.opacity(0.3), radius: 16, y: 8)
        .padding(.horizontal, 16)
        .accessibilityElement(children: .contain)
    }
}
