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

## Outcome (2026-12-21)

The decision this task waited for was made and built: remote video meetings are **in**, on **LiveKit** running on the customer's own PBX. The finding above (sample participants, local-only chat, no remote path) described the old preview and no longer holds.

**Options considered:** (1) keep the preview only; (2) SIP video through the native stack (still disabled, no work done); (3) a meeting server with its own media transport. Option 3 was chosen: LiveKit 1.14.1 beside FreeSWITCH (`pbx/install-livekit.sh`, undone with `--rollback`), reached at `wss://<pbx>:7443`.

**Membership is authenticated.** The app asks the PBX add-on for a 10-minute pass (`meeting_token`). The add-on checks the user's FusionPBX API key and that an extension is assigned to them, and scopes rooms to the user's own domain. No pass, no join.

**Built and merged** (PRs #237 to #256; `git log` lists each):

- Remote audio and video on Mac, Android and iOS, with names announced over the data channel
- Chat, raise hand, reactions (Mac), private notes, and screen share (native macOS capture on the Mac; phones view, Android can share)
- Recording on the Mac, with a "someone is recording" notice on the phones
- A set-up window on all three: choose colleagues from the PBX, invite by email, schedule for later, copy or share a link, an Upcoming list, and a Meetings card on the home page
- The sample-people preview is gone from the meeting flow: the meetings screen no longer uses `ConferenceRoom.tsx` except for its room icons

**Evidence:** on 2026-12-20 the Mac, a Samsung and an iPhone joined the same room on the real PBX; video and two-way sound were confirmed by the product owner on the Mac and Samsung, and the recording notice was confirmed on the Samsung and iPhone on 2026-12-21. Unit and build checks ran in CI for each PR. The scheduling add-on actions are checked against stand-ins (`pbx/check-meetings.py`, 27 checks), not yet on the real PBX.

**Still open:**

- **File sharing: not built** (no decision yet on where files would be stored or how long they live).
- Reinstall the add-on on the PBX (`pbx/install-yeyofone-api.sh`) and run the scheduling flow end to end; nothing in colleagues, scheduling or Upcoming has been seen against the real PBX.
- Windows meetings not tried; tappable links were built on 2026-12-22 (#260: an `https://` page on the PBX plus `yeyofone://` on all three apps), but the page is not on the real PBX yet and no link has been tapped in a browser or chat app.
- No camera preview before joining on the phones; the AI button in meetings is a disabled "coming soon"; "Send invites" saves and copies or shares the text but sends no email.
- The hosting provider's firewall must allow TCP 7443 and 7881 and UDP 7882 for meetings to connect.
- The acceptance check of two desktops verifying remote audio, video, screen and participant state and that capture stops on leaving was done with a Mac, an Android phone and an iPhone, not two desktops.
