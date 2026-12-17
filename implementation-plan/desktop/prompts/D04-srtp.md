# D04 Media encryption

**Scope** — Desktop + shared bridge. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Add a per-account encryption policy, enforce it in the native bridge and report the negotiated media state. Coordinate ABI changes with mobile.

## Finding and acceptance criteria

TLS signaling is implemented. The native account configuration explicitly sets `PJMEDIA_SRTP_DISABLED`, including for TLS accounts. The native libraries include SRTP. Add a per-account media policy, expose the negotiated state, and fail a call when required encryption cannot be negotiated. Verify both successful protected audio and rejection by a clear-RTP-only peer. Coordinate changes to the shared ABI with iOS.

## Source entry points

- [bridge.cpp](../../../yeyofone-desktop/native/bridge.cpp)
- [pjsip-build.md](../../../yeyofone-desktop/docs/pjsip-build.md)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update D04 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Completed 17 December 2026. Each desktop account has a media policy. A TLS account can require SRTP, and a required call fails instead of sending clear audio. The bridge already had the policy entry point the mobile apps use (`yv_account_add_with_media_policy`), so no ABI change was needed. The desktop now calls it with the account's setting, and reads `yv_call_quality` to report the negotiated state.

| Check | Observed result |
|---|---|
| Account policy | New `requireSrtp` field on the account (default off). Validation rejects it unless the transport is TLS, because the SRTP keys travel in the call setup. Accounts stored before this change load with it off. Unit tests in the platform crate cover both. |
| Call state | `CallStatus.mediaEncrypted` is true, false, or null until the media stream exists, and keeps its last value so the ended call still says how it was protected. The call screen shows Encrypted, Call setup encrypted but not audio, or Not encrypted. |
| Account editor | A checkbox under Transport, enabled only for TLS and ticked when TLS is chosen (the same default as iOS and Android). Strings are translated to French, Spanish and German. |
| Protected call | Real PBX over TLS (port 5061), required SRTP: the echo call connected in about 0.9 s with `mediaEncrypted` true. |
| Not required | Same account without the requirement: connected with `mediaEncrypted` false, so the indicator reflects what was negotiated rather than the setting. |
| Incoming, clear audio | The PBX called the same TLS account with plain audio. The PBX recorded `INCOMPATIBLE_DESTINATION`, refused by the desktop, and the desktop never rang. |
| Incoming, protected audio | The PBX called with `rtp_secure_media` on. The call connected with `mediaEncrypted` true. |
| Regression checks | Frontend: 46 tests and the type check pass. Rust: application, platform and voip tests pass, and clippy with warnings as errors is clean. The native build and both CTest checks passed. |

The live checks used `crates/voip/examples/tls_call_fixture.rs` (password from the environment, never on the command line). Not covered here: a physical desktop audio-routing check and production provider interoperability.
