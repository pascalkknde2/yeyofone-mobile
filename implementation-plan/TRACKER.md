# Implementation tracker

Initial triage from the 1 December 2026 audits. Each ID links to one assignment. Priorities are suggested for a voice-first release. P0 addresses immediate correctness or reliability, P1 covers release work, and P2 covers later product or platform scope.

**Status** — Ready means implementation can start. Verify means an existing path needs evidence. Decision means scope or service ownership needs agreement. During execution use In progress, Blocked, Deferred or Done. Add the owner when work starts. In the last column record the date, change or decision, test result and any outstanding prerequisite.

## Mobile

| Task | Priority | Status | Scope | Owner | Evidence or blocker |
|---|---|---|---|---|---|
| [M01 iOS destination and account selection](mobile/prompts/M01-ios-dialing.md) | P0 | Done | iOS | Codex | 2026-12-03 · [Simulator wire trace and regression checks](mobile/prompts/M01-ios-dialing.md#verification) |
| [M02 iOS TLS and required SRTP](mobile/prompts/M02-ios-secure-calls.md) | P0 | Done | iOS + shared bridge | Codex | 2026-12-03 · [TLS trust, identity and SRTP media checks](mobile/prompts/M02-ios-secure-calls.md#verification) |
| [M03 iOS advanced account settings and NAT traversal](mobile/prompts/M03-ios-account-network-settings.md) | P0 | Done | iOS + shared bridge | Codex | 2026-12-03 · [Registrar, proxy and relay-only audio checks](mobile/prompts/M03-ios-account-network-settings.md#verification) |
| [M04 iOS incoming calls after suspension or process reclamation](mobile/prompts/M04-ios-push.md) | P0 | Blocked | iOS + relay | Codex | 2026-12-05 · Opt-in iOS client implemented. APNs signing, relay delivery and PBX retry are required for locked-device acceptance. [Contract and checks](mobile/prompts/M04-ios-push.md#verification-and-outstanding-gates) |
| [M05 Android incoming calls after process reclamation](mobile/prompts/M05-android-push.md) | P0 | Blocked | Android + relay | Claude | 2026-12-05 · Baseline: after an unexpected process death the sticky service restarts and re-registers in ~6 s, and an inbound call rings and connects. Push path blocked: relay not deployed, FreeSWITCH wake adapter not built, no release relay URL. [Baseline and prerequisites](mobile/prompts/M05-android-push.md#verification) |
| [M06 iOS incoming-call preferences](mobile/prompts/M06-incoming-policy.md) | P0 | Done | iOS + Android | Claude | 2026-12-05 · Real calls after restart on the Samsung (Android 17) and iPhone (iOS 26.6.2): Allow off, DND, Auto Answer, Call Waiting off (busy), and on Android Vibrate, Call Announce and Flip to Mute all behave as set. iOS switches now have accessibility labels. [Details](mobile/prompts/M06-incoming-policy.md#verification) |
| [M07 Call forwarding](mobile/prompts/M07-forwarding.md) | P1 | In progress | iOS + Android | Claude | 2026-12-05 · iOS now uses the relay contract and shows only relay-confirmed state per account; unit tests and builds pass. [Staging relay and app-closed call test outstanding](mobile/prompts/M07-forwarding.md#verification) |
| [M08 Network changes during a call](mobile/prompts/M08-network-recovery.md) | P1 | In progress | iOS + Android | Claude | 2026-12-05 · Baseline: neither app re-registered or re-INVITEd on a network change. Both now hand the change to PJSIP (`handleIpChange`). Android verified on the Moto: Wi-Fi return re-registers in 3 s and an active call re-INVITEs and stays up. Cellular SIP blocked on the test SIM; iOS device check pending. [Details](mobile/prompts/M08-network-recovery.md#verification) |
| [M09 Opus](mobile/prompts/M09-opus.md) | P2 | Decision | Both mobile clients | — | — |
| [M10 Recording library](mobile/prompts/M10-recording-library.md) | P1 | Done | Both mobile clients | Claude | 2026-12-05 · Release builds on the Samsung (Android 17) and iPhone (iOS 26.6.2): record, hang up, relaunch, find and play with both voices confirmed by ear. Fixed a row-layout wrap (Android) and side-track files listed as extra recordings (iOS). [Details](mobile/prompts/M10-recording-library.md#verification) |
| [M11 Text chat and attachments](mobile/prompts/M11-chat.md) | P2 | Decision | Both mobile clients | — | — |
| [M12 Team Room and video calls](mobile/prompts/M12-team-video.md) | P2 | Decision | Both mobile clients | — | — |
| [M13 Voicemail](mobile/prompts/M13-voicemail.md) | P1 | Decision | Both mobile clients | — | — |
| [M14 Enterprise sign-in and provisioning](mobile/prompts/M14-enterprise-sign-in.md) | P2 | Decision | Both mobile clients + identity service | — | — |
| [M15 Premium purchase and restore](mobile/prompts/M15-premium.md) | P2 | Decision | Both mobile clients | — | — |
| [M16 Live translation and multilingual notes](mobile/prompts/M16-translation.md) | P2 | Decision | Both mobile clients | — | — |
| [M17 IAX and WebRTC accounts](mobile/prompts/M17-account-types.md) | P1 | Done | Both mobile clients | Claude | 2026-12-05 · IAX/WebRTC choices removed from both account lists; SIP add and QR scan unchanged. [Builds, tests and iOS screenshot](mobile/prompts/M17-account-types.md#verification) |
| [M18 Mobile CI](mobile/prompts/M18-mobile-ci.md) | P1 | Done | Android + iOS | Claude | 2026-12-05 · `mobile-ci.yml` passes on GitHub-hosted runners (Android ubuntu-24.04, iOS macos-26) for #121, #122 and #125. Making it a required check on `main` is a repository setting. [Details](mobile/prompts/M18-mobile-ci.md#verification) |
| [M19 Mobile voice release checks](mobile/prompts/M19-voice-release.md) | P1 | In progress | Android + iOS | Claude | 2026-12-05 · Android release-variant matrix: incoming via notification, decline, caller cancel, locked-screen ring/answer and remote hangup pass. Fixed: app usable over a secure lock screen after a call; no restart after an app update. Call waiting (hold & accept, swap, remote hangup of one leg, decline waiting) passes on the Samsung with the iPhone as second caller. Headset and iOS pending. [Matrix](mobile/prompts/M19-voice-release.md#verification) |
| [M20 Product roadmap decisions](mobile/prompts/M20-product-discovery.md) | P2 | Decision | Mobile product | — | — |

## Desktop

| Task | Priority | Status | Scope | Owner | Evidence or blocker |
|---|---|---|---|---|---|
| [D01 Overview, Statistics and search](desktop/prompts/D01-workspace.md) | P0 | Ready | Desktop UI | — | — |
| [D02 Contacts, operators and presence](desktop/prompts/D02-directory.md) | P1 | Decision | Desktop + PBX | — | — |
| [D03 NAT traversal](desktop/prompts/D03-nat.md) | P0 | Ready | Desktop + shared bridge | — | — |
| [D04 Media encryption](desktop/prompts/D04-srtp.md) | P0 | Ready | Desktop + shared bridge | — | — |
| [D05 Call waiting](desktop/prompts/D05-call-waiting.md) | P1 | Ready | Desktop calling | — | — |
| [D06 Forwarding, ring groups and hosted audio rooms](desktop/prompts/D06-pbx-routing.md) | P1 | Ready | Desktop + PBX | — | — |
| [D07 Team Room, video and file sharing](desktop/prompts/D07-team-room.md) | P2 | Decision | Desktop + meeting service | — | — |
| [D08 Desktop lifecycle and alerts](desktop/prompts/D08-lifecycle.md) | P1 | Decision | Desktop OS integration | — | — |
| [D09 Audio devices, codecs and network transitions](desktop/prompts/D09-audio-network.md) | P1 | Verify | Desktop native audio | — | — |
| [D10 Voicemail and AI notes](desktop/prompts/D10-voicemail-ai.md) | P1 | Verify | Desktop + PBX | — | — |
| [D11 Manager monitoring and provider interoperability](desktop/prompts/D11-provider-calls.md) | P1 | Verify | Desktop + PBX | — | — |
| [D12 Cloud recording recovery](desktop/prompts/D12-cloud-recovery.md) | P2 | Decision | Desktop + recording service | — | — |
| [D13 macOS release](desktop/prompts/D13-macos-release.md) | P1 | Verify | macOS + CI | — | — |
| [D14 Linux release](desktop/prompts/D14-linux-release.md) | P2 | Verify | Linux | — | — |
| [D15 Windows release](desktop/prompts/D15-windows-release.md) | P2 | Decision | Windows | — | — |
| [D16 Product roadmap decisions](desktop/prompts/D16-product-discovery.md) | P2 | Decision | Desktop product | — | — |
