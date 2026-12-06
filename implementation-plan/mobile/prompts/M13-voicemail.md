# M13 Voicemail

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Choose mailbox dialing or message playback according to PBX support. Wire the selected action and remove dead playback controls.

## Finding and acceptance criteria

Call history has a voicemail filter and conditional playback control. The Android callback and iOS playback button are empty. A configured mailbox number alone cannot populate or play individual messages. Choose mailbox dialing or a PBX-backed message list and expose only the supported action. Verify using a message left from another extension.

## Source entry points

- [CallHistoryScreen.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/callhistory/CallHistoryScreen.kt)
- [CallHistoryScreen.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/CallHistoryScreen.swift)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M13 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

**Decision (6 December 2026): dial the mailbox; no message list or playback.**

**Options considered**
1. *Dial the mailbox (chosen).* Works with the PBX as it is. The Recents screen shows a "Voicemail · Call <number>" row when an enabled account has a voicemail number set (Account settings › Voicemail number; blank by default on Android, `*97` in iOS sample data only).
2. *PBX-backed list and player.* Needs the FusionPBX add-on (`pbx/yeyofone/api.php`) installed, an API key and user linking (run by the user), plus a new client and player. Not funded.
3. *Remove the voicemail UI and add nothing.*

**What changed**
- Removed the "Voicemail" filter tab and the per-call play button on both platforms. Nothing ever set the voicemail flag on a real call (only iOS sample data did), so the tab was always empty and the button did nothing.
- Added the mailbox row. Android opens the keypad with the number filled in, as call-back from Recents does; iOS calls directly.
- Android: removed `CallLog.hasVoicemail`, the unused `play_voicemail` string in five locales, and `VOICEMAIL_TAB`.

**Evidence (6 December 2026)**
- Samsung (1001), debug build: set the voicemail number to `*97` in the account editor → "Voicemail · Call *97" appears above the history, filter is All / Missed only → tapped it, pressed Call → connected to `*97` (7 s at the capture).
- Android `:app:testDebugUnitTest` and release compile pass; iOS Release build passes. The iOS row was not run on the iPhone.

**Not verified:** leaving a message from another extension and hearing it. That needs voicemail enabled for the extension with a no-answer route, and someone listening. Per the plan the task stays open for that check.
