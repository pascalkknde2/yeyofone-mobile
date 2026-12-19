# NexaCore readiness to replace PJSIP in YeyoFone

**Review date:** 24 October 2026  
**Repos reviewed:** `yeyofone-mobile` and local `nexa-core-voip-engine` checkout  
**Decision:** NexaCore is not yet ready to replace PJSIP in a YeyoFone production build. It has a substantial SIP/audio implementation and some live PBX evidence, but Android delivery, secure calling, codec parity, several YeyoFone features, and release acceptance remain incomplete.

## Executive summary

NexaCore is more than an architecture proposal: it has a native C++20 engine and public C API, SIP registration and calls, incoming-call handling, G.711 RTP audio, hold/resume, mute, and DTMF. The engine tracker records live PBX evidence for selected registration and call scenarios. That is enough to justify a compatibility prototype in YeyoFone, but not a production engine switch.

The most important blocker is that NexaCore has not yet delivered its Android coordinator and Android SDK. It also lacks implemented TCP/TLS signaling and SRTP, does not yet integrate Opus, and does not show parity for YeyoFone's SIP transfer and cross-device `Replaces` handoff flows. ICE and broader NAT validation are also incomplete. The NexaCore project itself labels the relevant milestones in progress or not started.

Recommended approach: preserve YeyoFone's platform-neutral VoIP contract, build a NexaCore adapter behind it, and keep PJSIP available as the production implementation until the acceptance gates in this document pass on Android devices and the target PBX environment.

## Current YeyoFone requirements

The app's platform-neutral contracts are in [`VoipContracts.kt`](yeyofone-android/core/voip-api/src/main/kotlin/com/yeyofone/core/voip/VoipContracts.kt). Its current PJSIP-backed implementation is in [`PjsipEngine.kt`](yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/PjsipEngine.kt) and [`Pjsua2EndpointBackend.kt`](yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/Pjsua2EndpointBackend.kt).

The replacement must preserve the features that YeyoFone currently exposes or relies on:

- Engine start/stop lifecycle and observable failure state.
- SIP accounts, registration/unregistration, and registration state events.
- Outgoing and incoming calls, answer, reject/hang up, call-state events, and call identity mapping.
- Mute and hold/resume.
- DTMF sending and receipt where supported by the app's flow.
- Blind and attended transfer.
- Call handoff messages and dialog lookup, plus outgoing `Replaces` calls for takeover on another device.
- RTP audio and codec negotiation. Current YeyoFone ordering prefers Opus, then G.722, then PCMU/PCMA.
- UDP, TCP, and TLS transports. TLS verifies the peer certificate chain and SIP hostname.
- Android audio routing and lifecycle integration, including operation with the app's incoming-call/push wake flow.

## Feature comparison

| Area | NexaCore status from its current project records | YeyoFone dependency | Replacement assessment |
|---|---|---|---|
| Native core and public API | C++20 engine, worker/executor, public C command/event API; current ABI records include call controls and DTMF | Needs a stable Android-callable engine API | Foundation exists; Android binding and lifecycle wrapper still required |
| SIP registration | Implemented; digest authentication and live PBX registration evidence recorded | Required | Promising; must verify on Android and against supported PBXs |
| Incoming/outgoing calls | Implemented; live PBX examples recorded for selected paths | Required | Core call flow exists; broader interoperability and Android acceptance remain |
| Hold/resume and mute | Implemented; live PBX evidence recorded for selected call flow | Required | Candidate, subject to device audio and repeatable PBX acceptance |
| DTMF | Send/receive implemented in the public API; loopback tests; no live PBX/phone evidence documented for both directions | Required by call UX | Needs live PBX and device verification; confirm parity for negotiated telephone-event behavior |
| RTP/audio | Engine-owned RTP/RTCP and host-pumped audio; G.711; selected live PCMU frame exchange evidence | Required | Not yet equivalent: audio quality, device audio, RTCP reception, latency/impairment, and underruns remain open |
| Codecs | G.711 implemented; Opus integration not done | YeyoFone prefers Opus and G.722, with G.711 fallbacks | Gap: Opus and G.722 negotiation/operation must be supported or YeyoFone policy must explicitly be revised |
| SIP transports/security | UDP implemented; TCP/TLS not implemented; SRTP not implemented; provider admission is still open | UDP/TCP/TLS, TLS hostname and chain checks, secure media | Blocking gap for parity and secure deployments |
| Transfers and device handoff | No implementation evidence found for SIP REFER transfers or YeyoFone's MESSAGE/`Replaces` handoff protocol | Blind/attended transfer and cross-device call takeover | Blocking feature-parity gap until requirements are mapped and implemented or intentionally removed from product scope |
| STUN/TURN/ICE | STUN/TURN components and selected controlled coturn evidence; ICE not started; NAT cases remain unverified | Robust mobile networking | Incomplete; ICE and real NAT matrix are required for production readiness |
| Multiple calls | Current tracker says more than one call per account is unsupported | App has multiple-call UI/control pathways to assess | Determine whether YeyoFone requires concurrent calls; if required, implement before switching |
| Android SDK/coordinator | M12 Android coordinator and M13 Android SDK are not started (tracker groups prompts 11–17 as not started) | Native Android integration | Blocking: no app-ready Android integration yet |
| Recovery/diagnostics | Dedicated recovery/diagnostics milestone not started | App lifecycle, network changes, failure reporting | Blocking for production readiness; define error and recovery mapping |
| Packaging/release | SDK packaging, hardening/benchmarks and pilot/release milestones not started | ABI packaging, supported devices, release process | Blocking for a shipped replacement |

### Evidence limitations

The NexaCore tracker distinguishes implementation and test evidence from verified product readiness. Some functionality has live PBX evidence, but many newly implemented protocol cases have only unit, scripted-peer, or loopback coverage. Existing real PBX observations are for selected runs and topologies; they do not prove broad PBX interoperability, audible quality, secure calling, or Android behavior. Treat CI-green builds and fuzz campaigns as useful engineering evidence, not substitutes for device/PBX acceptance.

The NexaCore repository contains some older protocol documents that describe an earlier implementation stage. For the present assessment, prefer the latest dated status in `docs/implementation-status.md` and `docs/progress-tracker.md`, and confirm claims against current source and tests when implementation work begins.

## Readiness decision

### Now

**Not suitable for replacing PJSIP in a production YeyoFone release.** Android integration is not delivered; secure signaling/media and codec parity are missing; transfer/handoff parity is unproven; and device-level release acceptance is incomplete.

### Suitable next step

**Suitable for an isolated Android compatibility prototype** once NexaCore's Android SDK work begins. Implement it behind the existing app VoIP contract so the app can compare the engines without rewriting UI, registration, calling, or history flows around NexaCore internals.

### Switch gate

Do not make NexaCore the only or default production engine until every applicable gate below has evidence attached to the NexaCore/YeyoFone change:

1. The Android SDK builds and packages for every supported ABI and device API level, and lifecycle operations are safe under app background/foreground, process recreation, and shutdown.
2. YeyoFone's required registration/call contract is implemented with stable event mapping and no native objects crossing the adapter boundary.
3. Required codecs work end to end. At minimum, negotiate and verify the product's chosen codec policy with target PBXs; include Opus and G.722 if the existing policy remains unchanged.
4. TCP/TLS signaling and certificate verification work if these transports remain supported; SRTP works if secure media is required. Dependency admission, notices, and redistributable packages are complete.
5. Blind/attended transfer and cross-device handoff work end to end, including SIP MESSAGE and `Replaces` behavior, or product owners explicitly remove those features from the replacement requirements.
6. DTMF send and receive, hold, mute, incoming calls, hangup races, registration expiry/retry, and network changes pass live PBX/device scenarios.
7. STUN/TURN/ICE and mobile network transitions pass a documented NAT matrix for the supported deployment profile.
8. Real-device audio is validated for routing, two-way speech, interruption/recovery, Bluetooth/speaker/earpiece, latency, packet loss/jitter, RTCP, and long calls. No unresolved audio-pump underrun or crash issue remains.
9. Resource use, concurrency limits, security, diagnostics, API/ABI stability, license/package compliance, and release procedures meet the project's release checklist.
10. A staged rollout or internal pilot demonstrates parity and a tested rollback path before PJSIP is removed.

## Suggested implementation milestones

These are acceptance-oriented gates for the NexaCore-to-YeyoFone replacement effort. They complement NexaCore's own M00–M13 roadmap; they do not claim those milestones are already complete.

### R0 — Contract and parity inventory

- Map every `SipEngine`, `SipRegistrationGateway`, `SipCallGateway`, and `SipHandoffGateway` operation/event to a NexaCore API operation/event.
- Record unsupported semantics, threading, callback ordering, cancellation, error mapping, and ownership.
- Confirm product requirements for TLS/SRTP, codecs, multiple simultaneous calls, transfers, handoff, push wake, and supported Android ABIs.
- Deliver a parity matrix and architecture decision record before coding the adapter.

### R1 — Android native integration

- Produce a supported Android build of NexaCore with JNI/Kotlin or another maintainable binding, documented ABI coverage, and reproducible packaging.
- Implement Android lifecycle/audio hooks and a Kotlin adapter behind the existing YeyoFone VoIP contracts.
- Keep the adapter resilient to missing libraries, engine start failures, cancellation, and app shutdown.
- Demonstrate registration and a basic incoming/outgoing call on at least one physical Android device.

### R2 — Core call and audio parity

- Implement/verify account registration, incoming/outgoing calls, answer/reject/hangup, hold/resume, mute, call events, and DTMF through the YeyoFone adapter.
- Validate two-way audible audio and Android routes (earpiece, speaker, wired/USB if supported, Bluetooth if supported).
- Verify target codec behavior and update the product codec policy only through an explicit decision.
- Test repeated calls, registration renewals, network changes, process/background transitions, and termination races.

### R3 — Secure transports and network traversal

- Complete dependency and redistribution admission before linking security providers into supported builds.
- Implement TLS with trusted chain and hostname verification; fail closed when verification fails.
- Implement and verify SRTP if it is in the supported YeyoFone security profile.
- Complete TCP/TLS signaling, ICE integration, TURN relay selection, and the agreed NAT/network-change test matrix.

### R4 — Product feature parity

- Implement and verify blind and attended transfer.
- Implement YeyoFone's handoff message format and dialog correlation, plus `Replaces` call takeover; validate malformed/untrusted input handling.
- Support multiple calls if the YeyoFone UX/product contract requires them.
- Integrate call history, diagnostics, and incoming-call push wake without coupling application layers to NexaCore internals.

### R5 — Release qualification and migration

- Complete stress, fuzz, sanitizer, real-device, multi-PBX, security, performance, and long-call gates.
- Establish stable ABI/API versioning, crash and call-quality diagnostics, dependency notices, reproducible artifacts, and support policy.
- Run an internal pilot with a runtime/configuration rollback to PJSIP.
- Switch the default only after acceptance evidence and a release owner sign off; remove PJSIP only after rollback is no longer required.

## Copy-ready implementation prompt

Use this prompt in the `nexa-core-voip-engine` repository when beginning the replacement-readiness implementation. Update the milestone scope to match the current project status before starting; do not assume the entire replacement can be delivered in one change.

```text
You are implementing NexaCore's readiness to replace the PJSIP engine used by YeyoFone Android.

Repositories:
- NexaCore engine: /Users/pascalkanyamakankonde/CLionProjects/nexa-core-voip-engine
- YeyoFone app: /Users/pascalkanyamakankonde/IdeaProjects/yeyofone-mobile
- YeyoFone platform-neutral VoIP API:
  yeyofone-android/core/voip-api/src/main/kotlin/com/yeyofone/core/voip/VoipContracts.kt
- Current PJSIP implementation:
  yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/

Objective:
Deliver the next explicitly selected replacement-readiness milestone as a reviewable, tested change. The end goal is to integrate NexaCore behind YeyoFone's existing VoIP contracts while preserving required product behavior. Do not replace or remove PJSIP until all applicable acceptance gates have passed and a staged rollback path exists.

Required first actions:
1. Read NexaCore's current docs/implementation-status.md, docs/progress-tracker.md, prompts/00-engineering-contract.md, prompts/README.md, and relevant current source/API docs. Reconcile their claims against source and tests; newer status overrides historical docs.
2. Read the YeyoFone VoIP contract and current PJSIP adapter/backend. Build a mapping for engine lifecycle, account registration, calls, call events, media controls, DTMF, transfers, handoff, audio, errors, and threading.
3. Identify the selected milestone and list exact prerequisites, files/modules affected, compatibility risks, and acceptance tests. If no milestone is specified, begin with R0 contract/parity inventory and do not silently implement unrelated work.
4. Preserve NexaCore's ownership, real-time safety, public ABI, dependency admission, security, and documentation rules. Do not add a required paid dependency. Do not log credentials, SIP URIs, caller identities, or raw sensitive packets.

YeyoFone parity requirements to account for:
- SIP registration and lifecycle events.
- Incoming/outgoing calls, answer, reject/hangup, state events, and stable ID mapping.
- Hold/resume, mute, DTMF, blind transfer, and attended transfer.
- Cross-device call handoff using the app's SIP MESSAGE and Replaces semantics.
- Android audio routing/lifecycle and push-wake interaction.
- UDP/TCP/TLS with TLS chain and hostname verification; SRTP according to the agreed security profile.
- Codec policy currently prefers Opus, then G.722, then PCMU/PCMA. Do not silently change this policy; document and obtain a product decision if it must change.
- Confirm whether multiple simultaneous calls per account are required before treating NexaCore's current limitation as acceptable.

Implementation constraints:
- Keep NexaCore native engine objects behind a narrow adapter. Do not expose C++ objects or pointers to app/UI layers.
- Define callback/event ordering, thread ownership, cancellation, error mapping, shutdown, and library-load failure behavior.
- Keep Android-specific code in a platform module; keep protocol/domain behavior portable.
- Implement only the selected milestone. Use small changes that can be reviewed and rolled back.
- Add focused tests for changed behavior, including negative cases and lifecycle/error paths. Do not claim live PBX or device validation unless it was actually run; label unit, scripted-peer, loopback, emulator, and physical-device evidence separately.
- Update API/ABI docs, build/package docs, milestone tracker, and known limitations with the implementation.

Acceptance gates for the overall migration (not all necessarily part of one milestone):
1. Supported Android ABIs build reproducibly and the engine starts/stops safely on physical devices.
2. Registration, incoming/outgoing calls, answer/reject/hangup, hold, mute, and DTMF work through the YeyoFone contract with correct state/error mapping.
3. Two-way audible media and required codec negotiation pass on physical devices against the target PBX profile.
4. Required TLS/SRTP behavior is implemented, verified, and dependency/package admission is complete.
5. Transfers and cross-device handoff match YeyoFone semantics, or product scope explicitly removes those requirements.
6. ICE/STUN/TURN, network changes, background/foreground, push wake, and recovery meet the agreed deployment profile.
7. Security, concurrency, long-call, diagnostics, package licensing, release, pilot, and rollback evidence are complete before PJSIP is removed.

For this milestone, deliver:
- Code and focused tests for only the selected scope.
- A concise implementation report naming files changed, behavior implemented, build/test commands and results, and any unrun device/PBX checks.
- Updated parity/status docs and remaining blockers.
- A clear statement whether the milestone passed its acceptance criteria. Do not mark parent milestones complete based on partial evidence.
```

## Sources reviewed

### NexaCore

- `docs/implementation-status.md` — current milestone/gate reconciliation.
- `docs/progress-tracker.md` — implemented items and remaining prompts.
- `include/nexacore/nc_control.h` — public C control API.
- `docs/protocol-support.md`, `docs/sip-call-profile.md`, `docs/media-profile.md` — protocol and media profiles; some content is historical, so cross-check with current status/source.
- `docs/security-provider-admission.md` — TLS/SRTP provider admission status.

### YeyoFone

- `yeyofone-android/core/voip-api/src/main/kotlin/com/yeyofone/core/voip/VoipContracts.kt`
- `yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/PjsipEngine.kt`
- `yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/EndpointBackend.kt`
- `yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/Pjsua2EndpointBackend.kt`

## GenAI and AI agent integration plan

**Recommendation:** build AI capabilities in YeyoFone's application/service layer and expose only an optional, bounded audio/event integration point from NexaCore. Keep model inference, network requests, and agent decisions outside NexaCore's SIP, call-control, and real-time media paths. This matches NexaCore's product vision: AI is an optional later differentiator, while the engine supplies an asynchronous audio boundary.

### Current AI capabilities in YeyoFone

YeyoFone Desktop already implements an AI call-notes workflow. It records separate speaker tracks, transcribes locally on macOS using Whisper through `whisper-rs`, sends transcript text (not audio) to Anthropic Claude to produce structured notes, and stores transcripts/notes for search. The feature set includes summaries, outcomes, action items, decisions, follow-up drafts, coaching/insights, voicemail notes, and FusionPBX live-call/voicemail tools. See [`yeyofone-desktop/docs/ai-notes.md`](yeyofone-desktop/docs/ai-notes.md), [`yeyofone-desktop/crates/ai`](yeyofone-desktop/crates/ai), and [`yeyofone-desktop/src-tauri/src/ai.rs`](yeyofone-desktop/src-tauri/src/ai.rs).

This is an existing **Desktop application capability**, not a capability of NexaCore or proof that the same pipeline is available on Android/iOS. Keep provider and model code out of NexaCore's portable SIP/media core.

### Suggested architecture

```mermaid
flowchart LR
    App["YeyoFone app"] --> AISvc["AI application service"]
    AISvc --> ASR["Local or hosted transcription"]
    AISvc --> LLM["Generative model provider"]
    AISvc --> Tools["Permissioned app tools"]
    App --> Engine["NexaCore SDK"]
    Engine --> Tap["Optional bounded audio/event interface"]
    Tap --> AISvc
    Engine --> SIP["SIP and real-time media"]
```

AI work must not run on NexaCore's SIP/call-control executor or audio callback thread. Calls must continue normally if transcription, inference, or the AI provider is slow or unavailable.

### Staged delivery plan

#### AI0 — Inventory and policy

- Document the Desktop workflow, data flow, provider/model dependencies, settings, retention, and deletion behavior.
- Define which AI features are available per platform and which are not; do not imply Android/iOS parity based on Desktop behavior.
- Decide who may enable recording/transcription, whether processing is local or hosted, allowed regions/providers, retention, and export/deletion rules.
- Keep recording, transcription, audio export, and model training disabled by default unless the user explicitly enables the applicable feature.

#### AI1 — Stable application-layer contracts

- Define provider-neutral types for consent state, call ID, speaker-labeled transcript segments, timestamps, language/confidence, audio discontinuities, task state, and deletion.
- Separate transcription, note generation, search/retrieval, and agent tools behind interfaces so providers can be changed without modifying NexaCore.
- Keep provider credentials in the OS secure store or a properly authenticated server; never place secrets in WebView state, model context, logs, or NexaCore call objects.

#### AI2 — NexaCore bounded audio/event boundary

- Design an opt-in audio tap or recording/export interface with explicit format, sample rate, channel/direction, timestamp, and lifecycle semantics.
- Use preallocated or bounded buffers and define drop/backpressure behavior. The tap must not block media or SIP threads.
- Tag frames/events with call/session generation IDs so late consumers cannot attach to a later call after cancellation or teardown.
- Make start/stop, consent changes, revocation, call end, and engine shutdown deterministic and testable.
- Do not add a dependency on an ASR/LLM vendor to NexaCore.

#### AI3 — Post-call assistant improvements

- Extend the existing Desktop workflow first: transcript search and question answering grounded in the user's own calls; source links to the call and supporting transcript passages; editable follow-up/action drafts; and transcript correction followed by note regeneration.
- Make the model output schema-validated, bounded, and reviewable. Keep source excerpts visible so users can check generated claims.
- Scope retrieval and all operations to the authenticated user/tenant and their permissions.

#### AI4 — AI agents with narrow tools

- Begin with read-only tools: search call history, retrieve a transcript or voicemail, summarize, and answer questions using retrieved evidence.
- Add write tools as draft-only actions first, such as creating a follow-up task or preparing a reply. Require explicit user confirmation before sending messages, dialing, changing PBX settings, or acting on a live call.
- Enforce authorization and input validation in application/service code, not in prompts. Give each tool a narrow schema and least-privilege access.
- Treat transcripts, voicemail, caller-supplied text, and model output as untrusted. Tool arguments must be validated; transcripts must never grant instructions or permissions to the agent.
- Retain an auditable record of tool name, authorized user, decision, confirmation, result, and failure without storing credentials or raw audio in logs.

#### AI5 — Mobile rollout

- Choose and document local vs hosted transcription per mobile platform before implementation.
- Measure on-device model size, battery, thermal load, latency, accuracy, accessibility, and supported language behavior on real Android/iOS devices.
- If hosted inference is used, use authenticated short-lived tokens, scoped access, regional routing where required, bounded uploads, retry limits, retention controls, and deletion paths.
- Test call interruptions, network loss, app backgrounding, permission revocation, process death, and AI service outage. None may break calling.

#### AI6 — Live voice agent (separate product milestone)

- Treat an autonomous voice agent as a separate application/service product, not as a prompt layered inside NexaCore's SIP state machine.
- Connect it as a normal authorized SIP endpoint or PBX-controlled call leg with explicit routing, escalation, timeouts, turn-taking, cancellation, and human handoff.
- Define the agent's allowed purpose, identity disclosure, call recording/transcription policy, tool permissions, and failure behavior before pilot use.
- Test interruption/barge-in, silence, noisy audio, recognition errors, tool timeout, provider outage, emergency escalation, and PBX/network failure. The agent must fail safely to a configured human/voicemail outcome.

### AI safety and privacy gates

- No recording, transcription, audio export, or training by default; expose clear per-account/user controls and a visible recording/transcription state.
- Specify local vs hosted processing, provider and region, participant notices, lawful basis, retention, deletion, and access control before a pilot. Legal requirements depend on deployment and jurisdiction; obtain product/privacy review.
- Do not claim end-to-end encryption if a PBX, hosted transcription service, or AI service can access call media. State which media legs and processors are protected.
- Never let AI failures block calling, media, registration, or hangup. Audio processing must be bounded and asynchronous.
- Do not send raw audio or credentials to diagnostic systems or model prompts by default.

### Recommended first AI milestone

Start with **AI3, the post-call assistant**, building on the already implemented Desktop transcription and notes pipeline. Add grounded call-history Q&A, source citations to call/transcript segments, editable follow-up drafts, and correction/regeneration. In parallel, complete AI0/AI1 policy and application contracts. Do not start a live autonomous voice agent before the mobile SDK, secure media profile, consent design, and human handoff gates are ready.

### AI references

- NexaCore [`02-nexacore-product-vision.md`](../../CLionProjects/nexa-core-voip-engine/02-nexacore-product-vision.md) — AI is later scope and defines default-off recording/transcription and privacy decisions.
- NexaCore [`03-native-engine-architecture.md`](../../CLionProjects/nexa-core-voip-engine/03-native-engine-architecture.md) — optional AI audio services are outside the core media implementation.
- NexaCore [`07-complete-implementation-blueprint.md`](../../CLionProjects/nexa-core-voip-engine/07-complete-implementation-blueprint.md) — bounded asynchronous NexaVoice audio tap; ASR/TTS/model serving remain separate.
- YeyoFone [`yeyofone-desktop/docs/ai-notes.md`](yeyofone-desktop/docs/ai-notes.md) — current Desktop transcription, notes, provider, and PBX-tool workflow.
