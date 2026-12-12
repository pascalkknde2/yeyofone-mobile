# M06 iOS incoming-call preferences

**Scope** — iOS + Android. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Apply the receiving account’s settings before ringing or answering. Cover DND, Allow Incoming, auto-answer and waiting interactions. Connect or disable the remaining alert controls on each platform.

## Finding and acceptance criteria

Preferences persist and call waiting reaches the engine. The incoming-call branches do not apply Allow Incoming, DND or Auto Answer before reporting a normal call. Flip-to-mute, announcement, vibration and ringtone controls also lack an identified call-delivery consumer. Android enforces allow/DND/auto-answer, but flip-to-mute and caller announcement are saved without enforcement. Enforce policy against the receiving account, including when another account has an active call. Define which alerts the OS controls. Hide or disable unsupported controls. Place a real call for each setting after restart and verify the observable result.

## Source entry points

- [SettingsScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsScreens.swift)
- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)
- [CallCoordinator.kt](../../../yeyofone-android/core/calling/src/main/kotlin/com/yeyofone/core/calling/CallCoordinator.kt)
- [AccountPreferences.kt](../../../yeyofone-android/core/model/src/main/kotlin/com/yeyofone/core/model/AccountPreferences.kt)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M06 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Implemented 5 December 2026. Real-call device checks are still outstanding.

**Policy.** Both clients apply the receiving account's preferences before a call rings, including when another account has the active call.

- Allow Incoming off or Do Not Disturb on: the call is turned away and recorded in history as missed (iOS sends 486 Busy Here).
- Call Waiting off: a second call is turned away.
- Auto Answer: answers only when no other call is in progress.

**iOS.** `IncomingCallPolicy` in [AccountPreferences.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AccountPreferences.swift) makes the decision, and `AppStore.incomingDecision` applies it in both incoming branches.
- Auto-answer goes through CallKit (`CXAnswerCallAction`) so CallKit activates the audio session.
- The bridge's call-waiting switch is global, so it stays on while any enabled account wants call waiting. The app then applies the receiving account's setting.
- iOS controls the ringtone, vibration and caller announcement for CallKit calls. The Vibrate, Flip to Mute and Call Announce toggles and the ringtone picker had no effect, so they are removed. Settings now points to Settings › Sounds & Haptics and to Announce Calls in the Siri settings. Auto Answer is now on the Incoming Calls page.

**Android.** `CallCoordinator` already applied Allow Incoming, Do Not Disturb, Call Waiting and Auto Answer against the receiving account. `IncomingCallService` now also applies the alert preferences, using [RingAlerts.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/RingAlerts.kt):
- Vibrate: the app vibrates while the call rings. The incoming-call notification channel no longer vibrates (new channel `incoming_calls_v3`).
- Flip to Mute: turning the phone face down silences the ring. The call keeps ringing silently.
- Call Announce: text-to-speech says "Call from …" with the ringtone turned down. It only plays when the ringer is on normal.
- Vibration stops in silent mode.

**Checks run**

- `swiftc Yeyofone/Yeyofone/Model/AccountPreferences.swift tests/IncomingCallPolicyTests.swift` passed (see [IncomingCallPolicyTests.swift](../../../yeyofone-ios/tests/IncomingCallPolicyTests.swift)).
- `xcodebuild` for the Yeyofone scheme succeeded on the iPhone 15 Pro simulator (iOS 17.0).
- `./gradlew :core:calling:testDebugUnitTest :app:testDebugUnitTest --tests com.yeyofone.app.RingAlertsTest` passed: 39 `CallCoordinatorTest` tests, including two new cross-account cases, and 6 `RingAlertsTest` tests.

**Real-call checks (5 December 2026)**

Each setting was changed in the app's own Settings, the app was force-stopped and relaunched, the setting was read back, and then a real call was placed. PBX: sysinfos.co.uk FreeSWITCH.

*Android:* Samsung A17 (1001, Android 17), debug build of `719a646`, driven over adb. Your iPhone (1008) placed the calls.

| Setting | Observed | Result |
|---|---|---|
| Allow Incoming off | Declined with 603, 50 ms after the INVITE. No ringtone, vibration or call screen. | Pass |
| Do Not Disturb on | Declined with 603 after 70 ms. No alert. | Pass |
| Auto Answer on | Answered by itself 0.8 s after the INVITE, with no ringing first. "Call in progress" notification shown. | Pass |
| Call Waiting off, while on an echo call | Second call declined with 603 after 20 ms. No waiting banner; the echo call continued. | Pass |
| Vibrate + Call Announce on | `RingAlerts(vibrate=true, announce=true…)`. A ringtone-usage vibration was recorded and TTS spoke "Call from …"; you confirmed both by ear and feel. Samsung's own TTS engine refused the app, so Google TTS was used. | Pass |
| Vibrate off | `vibrate=false`, ringtone only, no app vibration recorded. You confirmed no vibration. | Pass |
| Flip to Mute | `Phone turned face down: ringing muted` when you flipped the phone; the call kept ringing silently until you hung up (487). | Pass |

*iOS:* iPhone 13 Pro Max (1008, iOS 26.6.2), Release build of `719a646`. Driven by the new device test `YeyofoneUITests/IncomingPolicyDeviceTests` (Personal Team signing). It sets the switches, relaunches the app, reads them back, watches for the CallKit UI or the app's call screen, and reports Recents. The Samsung placed the calls.

| Setting | Observed | Result |
|---|---|---|
| Allow Incoming off (switched by you) | No ringing. Recents: Missed at 22:40. You confirmed. | Pass |
| Do Not Disturb on | No CallKit UI or call screen for 40 s. Recents: Missed 22:47. | Pass |
| Auto Answer on | The app's call screen appeared 0.5 s after the 180 with no ringing. Recents: Incoming 22:48, 7 s. | Pass |
| Control: defaults | CallKit incoming UI appeared 1 s after the 180, so the watcher detects rings. Declining it sent the caller to voicemail. | Pass |
| Call Waiting off, while on `*9196` | No waiting UI. The engine answered 486 with no 180, and the echo call continued. | Pass |

**Fixed during the iOS checks:** the Incoming Calls switches were `Toggle("")` and had no accessibility label, so VoiceOver read them as unnamed switches. `ToggleRow` now labels each switch with its row title, still visually hidden.

**Observations (not M06 failures)**
- **Different rejection codes.** Android rejects all policy-blocked calls with 603 Decline. iOS uses 486 Busy. For call waiting off, 486 is the clearer code on Android too.
- **Stale contacts.** After an iOS force-quit, the old registration stays on the PBX, which allows several per extension. A blocked call then keeps ringing back to the caller until the PBX's 30 s timeout, and goes to voicemail. This links to the M05 and M08 registration work. Fixed by stable SIP ports; see M19 finding S1.
- **Busy calls missing from iOS Recents.** On iOS, a call turned away as busy by the engine (call waiting off) isn't recorded in Recents.
- **Declined shown as missed.** Declined calls are listed as "Missed" on both platforms.

**Outstanding:** none for M06.
