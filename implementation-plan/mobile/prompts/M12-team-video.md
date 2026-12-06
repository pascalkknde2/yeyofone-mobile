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

## Verification

**Decision (6 December 2026): real remote meetings stay deferred; the preview is not reachable from release builds.**

**Options considered**
1. *Hide the entry in release (chosen).* The chat header's video button was the only way into the Team Room besides a debug link. It is now compiled into debug builds only, on both platforms.
2. *Keep it, relabelled "Conference preview".* Still offers a screen with invented participants to someone who thinks they are starting a video call.
3. *Build real meetings.* Needs a shared room protocol with desktop, a signalling and media service, and a roster from real sessions; acceptance would be two devices joining, exchanging media and seeing the same roster and messages. Not funded.

**State today**
- Inside the room (debug builds) the existing labels stay: "Conference preview · Sample participants · Nothing you share is sent to anyone", "Preview chat · Messages stay on this device".
- The native voice conference (adding people to a call) is separate and unchanged.
- Checks: Android release compile and unit tests, iOS Release build. No device run, as nothing reachable in release changed beyond a button no longer showing.

**Outstanding product decision:** fund real meetings (option 3), or remove the Team Room code. Until then, a deferred feature stays deferred.
