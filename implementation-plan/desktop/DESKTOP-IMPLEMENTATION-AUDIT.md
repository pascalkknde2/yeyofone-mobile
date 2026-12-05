# YeyoFone desktop implementation audit and plan

**1 December 2026 · React, Tauri, Rust and PJSIP · Working tree based on `aff9699`**

**Fix two things first.** The default Overview shows sample people, recordings and business metrics in a release build, even when a real SIP account is connected. The SIP account editor also accepts STUN, TURN and ICE settings that never reach PJSIP. The first issue can mislead an operator. The second can leave a remote user with a registered account and one-way or missing audio. [Desktop navigation and Overview][ui] · [Account editor][accounts] · [Rust bridge inputs][ffi] · [Native account configuration][bridge]

This review covers the desktop client, its shared native bridge, the included FusionPBX add-on, the recording backup Worker and the desktop release workflow. It includes local bridge changes. The [mobile companion audit](../mobile/MOBILE-IMPLEMENTATION-AUDIT.md) covers Android and iOS. Priorities below assume the first deliverable is a dependable desktop telephone on macOS. Linux and Windows have separate release gates.

## What already has an implementation

- **Native voice calling.** With the `native-voip` build feature, the app has account storage, registration, incoming and outgoing calls, answer/decline, DTMF, mute, hold, blind and attended transfer, three-way audio merge and cross-device handoff. The incoming-call watcher brings the window forward. Plain browser preview and the default build without that feature cannot validate calling. [Tauri feature configuration][features] · [Tauri commands and watcher][shell] · [Native call implementation][calls]
- **Call history, recording and post-call notes.** The dedicated Call history screen reads native history. Recording, playback, cloud backup, local Whisper transcription and optional Claude-generated notes have implementation paths. The sample recording rows on Overview and Statistics have a different data source. [Call history][history] · [Recording service][cloud] · [AI pipeline][ai] · [Overview and Statistics][ui]
- **PBX integration.** Voicemail can dial a mailbox. With a configured FusionPBX add-on, the client can list voicemails, fetch WAV audio and list live calls. Manager monitoring has a client flow that depends on PBX permissions and dialplan configuration. These need interoperability tests. [Mailbox screen][mail] · [Live calls screen][live] · [PBX API][api] · [Desktop PBX client][pbx]

## Confirmed gaps and partial implementations

| Area | What happens today | Suggested change and acceptance check |
|---|---|---|
| Overview, Statistics and search | The app opens on Overview. People, recording rows, team totals and chart trends come from constants. The period selector uses fixed dates and scales sample counts. Search filters sample records. The global design-preview banner is development-only. [Desktop navigation][ui] | For the next release, open on real Call history or show an explicit demo workspace. Populate personal metrics from native history and team metrics from an authorized PBX data source. A new profile should show an empty state. A completed call should appear once and affect the correct reporting period. |
| Contacts, operators and presence | The directory uses a fixed list with generated phone numbers, email addresses and group memberships. Operator status and queue counts are sample data. The notification bell displays an informational notice. Connecting a SIP account does not populate these views. [Directory and operator views][ui] · [PBX actions][api] | Choose local contacts or a PBX directory as the source of names and numbers. Add presence and queue events only when the server supplies them. Verify that a changed contact, offline operator and empty queue are represented accurately after reconnecting. |
| NAT traversal | The account editor accepts a STUN server, ICE toggle, TURN server, username and password. Storage retains account data and a credential reference. Rust’s native account call passes identity and transport fields. PJSIP applies address rewriting without consuming the saved NAT options. [Account editor][accounts] · [Account storage][storage] · [Rust FFI][ffi] · [Native bridge][bridge] | Carry the settings through the bridge and handle unsupported configurations explicitly. Test separate networks that require relay media, verify the selected candidate, and listen in both directions. Registration alone is insufficient. |
| Media encryption | TLS signaling is implemented. The native account configuration explicitly sets `PJMEDIA_SRTP_DISABLED`, including for TLS accounts. The native libraries include SRTP. [Native bridge][bridge] · [Native build profile][profile] | Add a per-account media policy, expose the negotiated state, and fail a call when required encryption cannot be negotiated. Verify both successful protected audio and rejection by a clear-RTP-only peer. Coordinate changes to the shared ABI with iOS. |
| Call waiting | The working-tree bridge has `yv_set_call_waiting`, disabled by default. I found no desktop Rust or UI caller that enables it. A normal second incoming call during an active call receives Busy. Outgoing consultation, conference merge and handoff are separate paths. [Native admission policy][bridge] · [Rust FFI][ffi] · [Call panel][panel] | Wire the preference through Rust and provide hold-and-answer, decline and swap actions. Call the desktop from two independent phones. Declining the waiting call must leave the first call connected. |
| Forwarding, ring groups and hosted audio rooms | Settings saves a routing preview into React state. Forwarding has no PBX read/write. “Call group” can dial an existing group extension, while membership edits stay local. “Join audio preview” simulates participants and host controls. Native three-way merge already mixes real calls. [Calling features][routing] · [Navigation state][ui] · [Native calls][calls] | Implement forwarding first using a permission-checked PBX contract. Confirm it persists across restart and still routes when the desktop is closed. Treat group administration and hosted rooms as separate work. Verify group dialing against a populated group. |
| Team Room, video and file sharing | The room can capture the local camera, mic and screen. Participants and initial chat are samples, messages remain local, and notes clear on leaving. No remote invitation, media publication or file-transfer path was found. Native SIP video is disabled. [Team Room][room] · [Native build profile][profile] | Keep the preview label. If remote meetings are wanted, choose a meeting transport and implement authenticated join/leave before chat or sharing. Use two desktops to verify remote audio, video, screen and participant state, then verify capture stops on leaving. |
| Desktop lifecycle and alerts | Incoming calls can unminimize and focus the running app. Closing the app ends registration. I found no tray lifecycle, OS-level actionable call notification, opt-in launch at login, or single-instance activation flow. [Incoming-call watcher][shell] · [Incoming-call lifecycle][incoming] · [Desktop integration roadmap][integration] | Define what closing the window means during a call. Test minimized, hidden, closed-window and deliberately quit states separately. If background ringing is promised, retain a visible tray/menu-bar process and handle answer/decline exactly once. |
| Audio devices, codecs and network transitions | Native calling opens OS-default input and output. A per-call device picker was not found. The documented build profile excludes Opus and software echo cancellation. The network check reports whether any interface is up, so switching between two live networks need not trigger a change. [Native audio and network checks][bridge] · [Registration polling][engine] · [Build profile][profile] | Test unplugging a headset mid-call, sleep/wake and Ethernet-to-Wi-Fi handover. Record whether registration and media each recover. Prioritize device selection, route-change detection or Opus according to the failures and provider requirements. |

## Integration and release work

| Area | Remaining work and definition of done |
|---|---|
| Voicemail and AI notes | The PBX can return WAV or MP3. The desktop client accepts RIFF audio and rejects MP3 for transcription. Notes are post-call. Local Whisper processes audio, and the optional summary service receives transcript text and call facts. For WAV, verify a real voicemail and a two-speaker recording through transcription, search and notes. Add MP3 decoding if the target PBX uses it. [PBX API][api] · [Desktop PBX client][pbx] · [AI notes design][ainotes] |
| Manager monitoring and provider interoperability | Live Calls, Listen/Whisper/Barge, transfers and audio merge have client code. Deployment, dialplan permissions and real audio behavior are external dependencies. Use consenting test participants to verify which parties hear each mode, both transfer outcomes and a three-party call after one participant leaves. Record the provider and build tested. [Live Calls][live] · [Existing test checklist][checklist] · [Desktop TODO](../../yeyofone-desktop/TODO.md) |
| Cloud recording recovery | R2 backup can restore a missing local recording while its local mapping exists. The service uses a private owner token, has a 100 MiB per-recording limit and lacks a cross-device history index. Define the recovery promise. For whole-device restore, add an authenticated metadata index and test on a fresh installation. For personal backup, document the local database and configuration needed for recovery. [Backup design and limits][r2] · [Recording service][cloud] |
| macOS release | The workflow builds Intel and Apple Silicon DMGs. It permits ad-hoc signing when a signing identity is absent and has no explicit unit-test step. The repository records native distribution licensing as an open decision. Establish the public-release signing and distribution decision, run tests before publishing, and verify installation, microphone permission, inbound ringing and two-way audio on clean Macs. [Release workflow][release] · [Native distribution notes][profile] |
| Linux and Windows | Linux has an x86-64 build recipe, ALSA integration and Secret Service support. A Linux runtime/package validation job is absent from the desktop release workflow. Windows lacks a supported credential-store path and a verified calling installer. Build the Debian package on Linux and test installation, credentials, audio, registration and upgrade. Before claiming Windows support, implement its secure storage and prove a native build and clean install. [Linux release gates][linux] · [Credential storage][storage] · [Release workflow][release] |

## Product decisions beyond the voice release

The [desktop feature list](../../yeyofone-desktop/FEATURES.md) also names voicemail-to-email, virtual fax, hot desking, music on hold and basic IVR. I found no desktop setup or management flow for these in the navigation or included PBX API. A customer’s PBX may already provide them. Decide per feature whether the desktop needs a control, a status display or just documentation. Likewise, QR provisioning, deep links and signed in-app updates appear in the [desktop integration roadmap][integration]. Estimate them separately from fixing visible controls.

## Suggested delivery order

1. **Make the production workspace accurate.** Fix the launch destination or demo labeling, replace sample recording actions with real history links, and distinguish dialing an existing ring group from editing it. Verify the installed release with zero accounts, then with an account and one completed call.
2. **Close the native voice gaps.** Wire NAT settings, required SRTP and call waiting. Verify with two networks, two remote phones and a provider that supports the chosen policies. Include both desktop and iOS bridge consumers in the regression run.
3. **Qualify the macOS telephone.** Exercise real microphone and speaker audio, device changes, background ringing, transfer, merge and handoff. Run release checks on both architectures. Document a reproducible pass or an explicit limitation for each scenario.
4. **Connect the PBX workflows in order of user impact.** Start with forwarding and directory lookup, then queue reporting and administration. Exercise existing voicemail, manager monitoring and AI code against staging before scheduling new implementation.
5. **Expand by product commitment.** Give Linux and Windows separate milestones. Treat remote team meetings, shared cloud recovery and PBX administration as independent investments, each with its own service owner and end-to-end acceptance test.

## Verification performed for this audit

| Check | Result |
|---|---|
| Frontend TypeScript check, `bun run typecheck` in `yeyofone-desktop/frontend` | Passed |
| Frontend and recording Worker tests, `bun test frontend/tests cloudflare/recordings-worker/worker.test.js` in `yeyofone-desktop` | 47 passed across 13 files |
| Rust domain and application tests, `cargo test --offline --locked -p yeyofone-domain -p yeyofone-application` in `yeyofone-desktop` | 22 passed |
| Native SIP/media, PBX, cloud and installer scenarios | Source-reviewed. No live calls, external service requests, native rebuilds or installer tests were performed for this audit. |

[ui]: ../../yeyofone-desktop/frontend/src/main.tsx
[accounts]: ../../yeyofone-desktop/frontend/src/Accounts.tsx
[ffi]: ../../yeyofone-desktop/crates/voip/src/ffi.rs
[bridge]: ../../yeyofone-desktop/native/bridge.cpp
[features]: ../../yeyofone-desktop/src-tauri/Cargo.toml
[shell]: ../../yeyofone-desktop/src-tauri/src/main.rs
[calls]: ../../yeyofone-desktop/crates/voip/src/calls.rs
[history]: ../../yeyofone-desktop/frontend/src/CallHistory.tsx
[cloud]: ../../yeyofone-desktop/src-tauri/src/recording_cloud.rs
[ai]: ../../yeyofone-desktop/src-tauri/src/ai.rs
[mail]: ../../yeyofone-desktop/frontend/src/Voicemail.tsx
[live]: ../../yeyofone-desktop/frontend/src/LiveCalls.tsx
[api]: ../../yeyofone-desktop/pbx/yeyofone/api.php
[pbx]: ../../yeyofone-desktop/src-tauri/src/pbx.rs
[storage]: ../../yeyofone-desktop/crates/platform/src/accounts.rs
[profile]: ../../yeyofone-desktop/docs/pjsip-build.md
[panel]: ../../yeyofone-desktop/frontend/src/CallPanel.tsx
[routing]: ../../yeyofone-desktop/frontend/src/CallingFeatures.tsx
[room]: ../../yeyofone-desktop/frontend/src/ConferenceRoom.tsx
[incoming]: ../../yeyofone-desktop/docs/PHASE-09-REPORT.md
[integration]: ../../yeyofone-desktop/prompt/07-DESKTOP-INTEGRATION.md
[engine]: ../../yeyofone-desktop/crates/voip/src/lib.rs
[ainotes]: ../../yeyofone-desktop/docs/ai-notes.md
[checklist]: ../../yeyofone-desktop/docs/SETUP-AND-TEST-AI-PBX.md
[r2]: ../../yeyofone-desktop/docs/R2-SETUP.md
[release]: ../../.github/workflows/desktop-macos-release.yml
[linux]: ../../yeyofone-desktop/docs/linux-desktop.md
