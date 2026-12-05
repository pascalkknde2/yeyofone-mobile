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
