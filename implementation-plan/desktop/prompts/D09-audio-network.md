# D09 Audio devices, codecs and network transitions

**Scope** — Desktop native audio. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Test device switching, sleep and network transitions first. Use the observed failure to decide whether to add device selection, route-change detection or codec work.

## Finding and acceptance criteria

Native calling opens OS-default input and output. A per-call device picker was not found. The documented build profile excludes Opus and software echo cancellation. The network check reports whether any interface is up, so switching between two live networks need not trigger a change. Test unplugging a headset mid-call, sleep/wake and Ethernet-to-Wi-Fi handover. Record whether registration and media each recover. Prioritize device selection, route-change detection or Opus according to the failures and provider requirements.

## Source entry points

- [bridge.cpp](../../../yeyofone-desktop/native/bridge.cpp)
- [lib.rs](../../../yeyofone-desktop/crates/voip/src/lib.rs)
- [pjsip-build.md](../../../yeyofone-desktop/docs/pjsip-build.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D09 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
