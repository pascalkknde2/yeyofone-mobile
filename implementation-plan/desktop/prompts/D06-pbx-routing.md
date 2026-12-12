# D06 Forwarding, ring groups and hosted audio rooms

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Deliver a confirmed forwarding read/write path first. Keep group administration and hosted conference controls visibly scoped until their PBX contracts and permissions exist.

## Finding and acceptance criteria

Settings saves a routing preview into React state. Forwarding has no PBX read/write. “Call group” can dial an existing group extension, while membership edits stay local. “Join audio preview” simulates participants and host controls. Native three-way merge already mixes real calls. Implement forwarding first using a permission-checked PBX contract. Confirm it persists across restart and still routes when the desktop is closed. Treat group administration and hosted rooms as separate work. Verify group dialing against a populated group.

## Source entry points

- [CallingFeatures.tsx](../../../yeyofone-desktop/frontend/src/CallingFeatures.tsx)
- [main.tsx](../../../yeyofone-desktop/frontend/src/main.tsx)
- [calls.rs](../../../yeyofone-desktop/crates/voip/src/calls.rs)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update D06 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
