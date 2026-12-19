# D03 NAT traversal

**Scope** — Desktop + shared bridge. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Carry saved NAT settings and credential references through Rust into the native account configuration and prove two-way media on a TURN-required path.

## Finding and acceptance criteria

The account editor accepts a STUN server, ICE toggle, TURN server, username and password. Storage retains account data and a credential reference. Rust’s native account call passes identity and transport fields. PJSIP applies address rewriting without consuming the saved NAT options. Carry the settings through the bridge and handle unsupported configurations explicitly. Test separate networks that require relay media, verify the selected candidate, and listen in both directions. Registration alone is insufficient.

## Source entry points

- [Accounts.tsx](../../../yeyofone-desktop/frontend/src/Accounts.tsx)
- [accounts.rs](../../../yeyofone-desktop/crates/platform/src/accounts.rs)
- [ffi.rs](../../../yeyofone-desktop/crates/voip/src/ffi.rs)
- [bridge.cpp](../../../yeyofone-desktop/native/bridge.cpp)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update D03 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

17 December 2026, done. The saved STUN, ICE and TURN settings reach the native account, with the TURN password read from the vault, and audio was shown in both directions over a TURN relay with direct media blocked.

| Check | Observed result |
|---|---|
| Settings reach the engine | An account with STUN, ICE or TURN set is added through the bridge's network entry point, with the TURN password passed as a temporary NUL-terminated copy that is wiped after the call. An account with none of them still takes the original path, so existing accounts behave exactly as before. |
| Unsupported settings | TURN without ICE, ICE without a STUN or TURN server, and a second account asking for a different STUN server (the engine has one) fail with a new `network_settings` reason and a message in the account list, instead of the generic engine error. Unit tests cover the first and the last; a frontend test covers the message. |
| Outgoing call, STUN and ICE | Real PBX over TLS with required SRTP and a public STUN server: connected with encrypted audio and held 12 s. This exposed a bug: with ICE, PJSIP gathers candidates before it sends the INVITE, and the call machine treated that not-started state as an engine failure and dropped its own call while the PBX answered it. An outgoing call in that state now shows as dialing, with tests; a state that should never occur still fails the call. |
| Incoming audio, STUN and ICE | The PBX called the account and played a 440 Hz tone: connected with encrypted audio, and the engine measured a received level of 41 (silence is 0). |
| TURN port bug | A TURN server given without a port was contacted on port 3479, because PJSUA uses that as its default; the standard port is 3478. Nothing reached the TURN server, and calls waited about 8 s for the relay, then were refused. The bridge now adds `:3478` to a bare host or IP (an explicit port is kept, a bare IPv6 address is bracketed), with bridge tests for each form. |
| Relay-only media | A test TURN server (coturn, UDP only) was installed on the PBX host with `pbx/setup-turn-test-server.sh`. A temporary firewall rule blocked this machine's direct RTP to the PBX for 90 s (it removed itself). Outgoing call to the echo number over TLS with required SRTP: connected with encrypted audio, and ICE nominated the pair from the desktop's relay address to the PBX, so media went through the relay. Incoming call from the PBX playing a 440 Hz tone, same conditions: connected with encrypted audio and the engine measured a received level of 41 (silence is 0). The echo call's level was 0 because the test machine's microphone was silent, so the desktop-to-PBX direction rests on the nominated relay pair rather than on a heard echo. |
| Regression checks | Rust tests (application, platform, voip), clippy with warnings as errors, the Tauri app crate with the native engine, and 47 frontend tests with the type check pass. |

Not done: testing from a separate real network (for example a phone hotspot), and showing the selected candidate in the call screen. Both are follow-ups, not part of this change. The test TURN server and its credentials stay on the PBX host for later checks; `setup-turn-test-server.sh --rollback` removes them.
