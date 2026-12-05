# D05 Call waiting

**Scope** — Desktop calling. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Connect the existing native waiting capability to Rust and the call panel. Implement hold-and-answer, decline and swap with stable call IDs.

## Finding and acceptance criteria

The working-tree bridge has `yv_set_call_waiting`, disabled by default. I found no desktop Rust or UI caller that enables it. A normal second incoming call during an active call receives Busy. Outgoing consultation, conference merge and handoff are separate paths. Wire the preference through Rust and provide hold-and-answer, decline and swap actions. Call the desktop from two independent phones. Declining the waiting call must leave the first call connected.

## Source entry points

- [bridge.cpp](../../../yeyofone-desktop/native/bridge.cpp)
- [ffi.rs](../../../yeyofone-desktop/crates/voip/src/ffi.rs)
- [CallPanel.tsx](../../../yeyofone-desktop/frontend/src/CallPanel.tsx)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update D05 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
