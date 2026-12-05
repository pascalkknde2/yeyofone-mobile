# D07 Team Room, video and file sharing

**Scope** — Desktop + meeting service. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Retain explicit preview labeling. If remote meetings are approved, implement authenticated membership and remote media before screen or file sharing.

## Finding and acceptance criteria

The room can capture the local camera, mic and screen. Participants and initial chat are samples, messages remain local, and notes clear on leaving. No remote invitation, media publication or file-transfer path was found. Native SIP video is disabled. Keep the preview label. If remote meetings are wanted, choose a meeting transport and implement authenticated join/leave before chat or sharing. Use two desktops to verify remote audio, video, screen and participant state, then verify capture stops on leaving.

## Source entry points

- [ConferenceRoom.tsx](../../../yeyofone-desktop/frontend/src/ConferenceRoom.tsx)
- [pjsip-build.md](../../../yeyofone-desktop/docs/pjsip-build.md)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update D07 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
