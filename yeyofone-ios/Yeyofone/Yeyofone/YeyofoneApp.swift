//
//  YeyofoneApp.swift
//  Yeyofone
//
//  Created by Pascal Kanyama Kankonde on 05/10/2026.
//

import SwiftUI

@main
struct YeyofoneApp: App {
    @State private var store: AppStore
    @AppStorage("appearance") private var appearance = Appearance.system

    init() {
        #if DEBUG
        // `-YFScreen <name>` opens a screen directly on sample data, for screenshots and UI checks.
        if let name = UserDefaults.standard.string(forKey: "YFScreen") {
            let demo = AppStore(demo: true)
            demo.openForDebugging(name)
            _store = State(initialValue: demo)
            return
        }
        if CommandLine.arguments.contains("-YFResetData") { LocalStore.resetForTesting() }
        #endif
        _store = State(initialValue: AppStore())
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(store)
                .tint(Palette.accentBlue)
                // A tapped yeyofone://meeting/<room> link opens the meeting screen and joins that room.
                .onOpenURL { url in
                    guard url.scheme?.lowercased() == "yeyofone", url.host?.lowercased() == "meeting",
                          let room = PbxParse.roomFromLink(url.absoluteString) else { return }
                    store.meetingStart = MeetingStart(join: room)
                    store.teamRoomOpen = true
                }
                // System follows the device setting; Light/Dark are picked in Settings › Appearance.
                .preferredColorScheme(appearance.colorScheme)
        }
    }
}
