# M12 Team Room and video calls

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Make preview entry points explicit. For a funded remote meeting feature, agree on a shared room protocol with desktop and replace the sample roster with real sessions.

## Finding and acceptance criteria

Both room screens have local camera/mic handling, sample participants, sample chat and local presentation state. A video-call action can open this room without inviting the contact. The native voice conference is a separate implemented feature. Label the room as a preview wherever reachable. For a real meeting, require two devices to join, exchange media and see the same roster and messages.

## Source entry points

- [TeamRoomScreen.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/room/TeamRoomScreen.kt)
- [TeamRoomScreen.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/TeamRoomScreen.swift)
- [pjsip-build.md](../../../yeyofone-ios/docs/pjsip-build.md)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M12 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
