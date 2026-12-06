# YeyoFone implementation gap assessment

**Date:** 6 December 2026  
**Baseline:** `origin/main` commit `6f4bd09`  
**Compared against:** [feature-list.md](feature-list.md)

## Summary

YeyoFone has a working SIP voice foundation across Android, iOS, and desktop, with call controls, transfers, local contacts on mobile, and call recording/notes on multiple platforms. It does not yet implement the full Free/PRO matrix. The largest gaps are plan entitlements, IAX, SIP chat and presence, real SIP video, cross-platform call behavior, external integrations, and desktop support verification on Windows and Linux.

The matrix is adapted from a desktop softphone comparison. Treat its checkmarks as target requirements only if YeyoFone intends to promise them. The project’s [product scope](../MAIN-IDEA.md) describes an excellent SIP client as the first release, so the team should decide which rows are launch requirements and which belong in later releases.

## Status by feature area

| Area | Current state | Remaining implementation |
|---|---|---|
| **Plans and limits** | No Free/PRO entitlement or billing flow was found. The plan document still lists app licensing and billing as open work. | Define shared entitlements and enforce the matrix limits: Free account and line caps, PRO unlimited limits, and PRO-only feature access. Decide purchase and restore flows for each app platform. |
| **Protocols and platforms** | SIP is the implemented signaling path. The PJSIP source manifests do not show IAX support. Desktop macOS is the only verified package; Windows packaging and Linux runtime verification remain open. | Decide whether IAX is a requirement. Build and verify the desktop Windows and Linux packages before claiming all three desktop platforms. |
| **Voice and call handling** | Android and iOS have real SIP registration and calls. Desktop has real foreground incoming and outgoing calls; transfers and hold controls are present. Android has call recording through PJSIP’s audio recorder. | Map account and simultaneous-call limits to Free/PRO. Android stores auto-answer preference but the incoming-call path does not enforce it. iOS currently answers a second incoming call with 486 Busy Here. Desktop incoming calls require the process to remain open. |
| **Call forwarding and automation** | Android sends forwarding settings to a YeyoFone relay and displays relay-confirmed state. The relay service and PBX-side routing are outside this repository. Desktop forwarding is explicitly a preview; iOS stores a local setting. | Complete and verify one server-side forwarding path across platforms. Implement or omit `callto:`/`sip:`/`tel:` operating-system handlers, command-line dialing, and URL actions on call events. |
| **Conference** | Android can bridge multiple SIP calls locally; desktop has call merge/transfer work. The desktop Calling Features conference and Team room screens include preview behavior. | Verify real multi-party call behavior with supported PBXs and distinguish SIP audio conferencing from the Team room preview. |
| **Video, messaging, and presence** | SIP video is not implemented in the native call stacks. The desktop PJSIP profile disables video; Android and iOS profiles also disable it. The apps use SIP MESSAGE for internal device coordination, not as user chat. No user-facing SIP presence subscription was found. | Add SIP video with H.264/VP8 and camera/media handling; add user-to-user SIP IM/SMS and presence subscriptions, or remove these from the committed product promise. |
| **Contacts** | Android has a persisted local contact repository and favorites. iOS has a local contacts list. | Add the matrix’s Outlook, macOS Address Book, LDAP, and CSV integrations. Desktop contact management and source sync also need implementation. |
| **Security, NAT, and codecs** | Android builds TLS/SRTP and supports STUN; its documented audio profile includes G.711/G.722 and audio processing. Desktop builds TLS/SRTP but provider verification remains incomplete, and its audio profile is limited to G.711/G.722 with video and several codecs disabled. iOS has no TLS backend; saved SRTP and STUN/TURN/ICE settings are not applied by its bridge. | Complete iOS TLS/SRTP/NAT support. Wire and verify desktop NAT settings. Decide supported codecs per platform, then align native builds and user-facing claims. Custom TLS certificate paths and full codec parity are not present. |
| **API, provisioning, CRM, and SDK** | No customer-facing API, complete SDK, browser click-to-dial, or named CRM integrations were found in the pulled code. Tauri IPC is internal app IPC. Local untracked provisioning files are drafts, not part of the pulled baseline. | Implement verified provisioning over the promised transports, administration rules, public API/SDK, browser integration, and the listed CRM connectors if these remain in scope. |
| **Banafo AI** | Desktop has local Whisper transcription, speaker-separated call audio, AI notes through Claude, and transcript search. Android uses on-device transcription and heuristic summaries; iOS uses on-device English speech recognition and heuristic summaries. | This is partial parity, not a Banafo integration. Missing matrix items include meeting capture, broad language coverage, the 1,200-minute plan, speaker identification across platforms, export/search parity, Banafo API access, and on-premise integration. |
| **Devices and OEM** | Generic platform audio routing exists. Specific HID/Jabra/Plantronics/Sennheiser support, a third-party plugin system, and OEM branding/build controls were not found. | Implement and test the device integrations and OEM customization pipeline if these enterprise rows are required. |

## Recommended order

1. **Set the product boundary and tier policy.** Confirm target platforms, whether the whole matrix is a parity commitment, and which features Free and PRO unlock. Add shared entitlements before advertising tier differences.
2. **Close core call gaps.** Enforce auto-answer, complete PBX-confirmed forwarding, align call waiting and line limits across platforms, and bring iOS security/NAT behavior up to the intended baseline.
3. **Choose major protocol work.** IAX, SIP presence, SIP messaging, and SIP video are separate native-engine efforts. Prioritize them explicitly; video requires a new native PJSIP media profile and platform camera integration.
4. **Add integrations.** Provisioning, customer-facing API/SDK, browser click-to-dial, CRM, Banafo, device controls, and OEM branding can follow the stable call baseline.
5. **Update platform qualification and release evidence.** Verify desktop Windows/Linux builds and provider interoperability for transfers, TLS/SRTP, NAT, and multi-party calls.

## Documentation corrections

- `yeyofone-android/CALL-FEATURES-AUDIT.md` is stale in places: it still describes contacts as absent and recordings as UI-only, while the current code contains a Room contact repository and PJSIP recording methods. Refresh its findings against the current branch before using it as an implementation plan.
- `yeyofone-desktop/README.md` says incoming calls remain for a later phase, while `docs/PHASE-09-REPORT.md` documents foreground incoming-call support. Reconcile the README and report the foreground-only/background limitation clearly.
- `MONETIZATION-PLAN.md` still describes forwarding as preview-only and leaves billing/entitlements open. Update it to distinguish Android’s relay integration, desktop’s preview, and iOS’s local setting.

## Evidence reviewed

- Android: `YeyoFoneViewModel.kt`, `ForwardingClient.kt`, `ForwardingCoordinator.kt`, `Pjsua2EndpointBackend.kt`, `RoomContactRepository.kt`, `CallNotesProcessor.kt`, and `core/voip-pjsip/third_party/pjproject/SOURCE.md`.
- iOS: `AppStore.swift`, `SipEngine.swift`, `AccountScreens.swift`, and `docs/pjsip-build.md`.
- Desktop: `README.md`, `docs/pjsip-build.md`, `docs/PHASE-08-REPORT.md`, `docs/PHASE-09-REPORT.md`, `docs/ai-notes.md`, and `frontend/src/CallingFeatures.tsx`.
- Product documents: `MAIN-IDEA.md` and `MONETIZATION-PLAN.md`.

No tests were run for this assessment.
