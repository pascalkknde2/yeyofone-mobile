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
