# D02 Contacts, operators and presence

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Choose directory and presence sources. Connect search and dialing to real entries, and show an unavailable state where the server cannot provide operator or queue status.

## Finding and acceptance criteria

The directory uses a fixed list with generated phone numbers, email addresses and group memberships. Operator status and queue counts are sample data. The notification bell displays an informational notice. Connecting a SIP account does not populate these views. Choose local contacts or a PBX directory as the source of names and numbers. Add presence and queue events only when the server supplies them. Verify that a changed contact, offline operator and empty queue are represented accurately after reconnecting.

## Source entry points

- [main.tsx](../../../yeyofone-desktop/frontend/src/main.tsx)
- [api.php](../../../yeyofone-desktop/pbx/yeyofone/api.php)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update D02 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
