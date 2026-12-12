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

**Outstanding**

On a physical iPhone and an Android phone, restart the app, then place a real call for each setting and record the result:
- Allow Incoming off
- Do Not Disturb on
- Call Waiting off during a call on another account
- Auto Answer
- Vibrate off
- Flip to Mute
- Call Announce
