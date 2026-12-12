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
