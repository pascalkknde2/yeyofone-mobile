//
//  RootView.swift
//  Yeyofone
//
//  Screen switching, the iOS counterpart of Android's AccountsApp in MainActivity.kt.
//  Like Android, an incoming call takes over the whole screen, then the active call,
//  then the call-ended summary; otherwise the selected screen shows.
//

import SwiftUI

struct RootView: View {
    @Environment(AppStore.self) private var store
    @Environment(\.scenePhase) private var scenePhase
    /// The opening animation plays once per launch, and not when a call is already ringing.
    @State private var showSplash = true

    var body: some View {
        Group {
            if store.incomingCall != nil {
                IncomingCallScreen()
            } else if let call = store.activeCall {
                switch store.callPage {
                case .main:
                    if store.inConference || store.addingPerson || store.remoteRoster?.host == call.remoteNumber { ConferenceScreen(session: call) } else { OutgoingCallScreen(session: call) }
                case .addPerson: ContactPickerScreen()
                case .options: CallOptionsScreen()
                case .transfer: TransferCallScreen(callerName: call.remoteName)
                case .keypad: InCallKeypadScreen(session: call)
                }
            } else if let summary = store.endedSummary {
                CallEndedScreen(summary: summary)
            } else {
                mainScreen
            }
        }
        .background(AppBackdrop())
        .overlay {
            if showSplash {
                AnimatedSplashView { showSplash = false }
                    .transition(.opacity)
                    .zIndex(1)
            }
        }
        .onAppear { if store.incomingCall != nil { showSplash = false } }
        .animation(.easeInOut(duration: 0.2), value: store.incomingCall?.id)
        .animation(.easeInOut(duration: 0.2), value: store.activeCall?.id)
        .animation(.easeInOut(duration: 0.2), value: store.endedSummary)
        .overlay(alignment: .top) {
            if let offer = store.handoffOffer, store.activeCall == nil, store.incomingCall == nil {
                HandoffBanner(offer: offer)
                    .padding(.top, 8)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: store.handoffOffer?.id)
        .overlay(alignment: .top) {
            if let held = store.heldCall, store.incomingCall == nil, store.activeCall != nil {
                HeldCallBanner(held: held)
                    .padding(.top, 8)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: store.heldCall?.id)
        .toast(Bindable(store).notice)
        .fullScreenCover(isPresented: Bindable(store).teamRoomOpen) { MeetingScreen(myName: store.accounts.first?.displayName ?? "", start: store.meetingStart) }
        // A call takes over the screen, so the room closes (and releases the camera and mic).
        .onChange(of: store.incomingCall?.id) { _, id in if id != nil { store.teamRoomOpen = false } }
        .onChange(of: store.activeCall?.id) { _, id in if id != nil { store.teamRoomOpen = false } }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { store.refreshRegistrations() }
        }
    }

    private var mainScreen: some View {
        VStack(spacing: 0) {
            Group {
                switch store.screen {
                case .home: HomeScreen()
                case .dial(let destination): DialPadScreen(initialNumber: destination).id(destination)
                case .contacts: ContactsScreen()
                case .history: CallHistoryScreen()
                case .messages: MessagesScreen()
                case .chat: ChatScreen()
                case .settings: SettingsScreen()
                case .accounts: AccountsScreen()
                case .accountDetail(let id): AccountDetailScreen(accountId: id)
                case .setupTest(let id): SetupTestScreen(accountId: id)
                case .accountEditor(let id, let scanned): AccountEditorScreen(existing: store.accounts.first { $0.id == id }, scanned: scanned)
                case .audioSettings: AudioSettingsScreen()
                case .videoSettings: VideoSettingsScreen()
                case .incomingCallsSettings: IncomingCallsSettingsScreen()
                case .languageSettings: LanguageSettingsScreen()
                case .recordings: RecordingsScreen()
                case .phoneSystem: PhoneSystemScreen()
                case .advancedSettings: AdvancedSettingsScreen()
                case .socialSettings: SocialScreen()
                case .about: AboutScreen()
                case .licenses: LicensesScreen()
                case .appearanceSettings: AppearanceScreen()
                case .premium: PremiumScreen()
                case .enterprise: EnterpriseScreen()
                case .translate: TranslateScreen()
                case .unavailable(let title): FeatureUnavailableScreen(title: title)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            if showsTabBar {
                BottomNavigationBar(selected: store.selectedTab) { store.select($0) }
                    .background(tabBarBackground.ignoresSafeArea(edges: .bottom))
            }
        }
    }

    /// The keypad, chat, account pages and settings sub-pages are full-screen on Android too.
    private var showsTabBar: Bool {
        switch store.screen {
        case .home, .contacts, .history, .messages, .settings, .accounts: true
        default: false
        }
    }

    private var tabBarBackground: Color {
        Color.clear
    }
}
