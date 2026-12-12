# D08 Desktop lifecycle and alerts

**Scope** — Desktop OS integration. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Choose close-window and quit semantics. Implement the supported tray and alert behavior and deduplicate answer/decline across window and OS actions.

## Finding and acceptance criteria

Incoming calls can unminimize and focus the running app. Closing the app ends registration. I found no tray lifecycle, OS-level actionable call notification, opt-in launch at login, or single-instance activation flow. Define what closing the window means during a call. Test minimized, hidden, closed-window and deliberately quit states separately. If background ringing is promised, retain a visible tray/menu-bar process and handle answer/decline exactly once.

## Source entry points

- [main.rs](../../../yeyofone-desktop/src-tauri/src/main.rs)
- [PHASE-09-REPORT.md](../../../yeyofone-desktop/docs/PHASE-09-REPORT.md)
- [07-DESKTOP-INTEGRATION.md](../../../yeyofone-desktop/prompt/07-DESKTOP-INTEGRATION.md)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update D08 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
