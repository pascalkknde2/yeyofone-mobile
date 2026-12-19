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

## Decision and verification (Stage 1)

18 December 2026. Decision: a tray (menu-bar) app, built in stages. Stage 1 is built and checked. Stage 2 (an operating-system notification for incoming calls that opens the app when clicked) and Stage 3 (opt-in launch at login) are not built.

| Question | Behavior now |
|---|---|
| Closing the window | The window is hidden and the app keeps running, so the phone stays registered and can ring. A tray or menu-bar icon opens the window again (left click, or "Open YeyoFone"). On macOS the Dock icon also reopens it. |
| Quitting | Only Quit ends the app: the tray menu, or the application menu (Cmd+Q). |
| Quitting during a call | Held back. The window comes forward and asks "Quit while on a call?". "Keep the call" is the default; "Quit and end the call" quits. A call that is still ringing counts. |
| Starting a second copy | The second copy exits and the running one is brought forward, so there is one registration and one microphone owner. |
| Incoming call | Unchanged: the window is unminimized, shown and focused, now also when it was hidden by closing. |
| No tray available | If the tray icon cannot be created (for example a Linux desktop without an indicator service), closing the window quits the app instead of hiding it, so a hidden window can never be stranded. |

Checks run:

| Check | Result |
|---|---|
| Decision logic | 4 unit tests: what counts as a call in progress, hide versus quit on close, quit held back only during a call. |
| Quit question | 3 frontend tests: wording, "Keep the call" first and focused, French, Spanish and German translations. Typecheck clean; 81 frontend tests pass; desktop crate 34 pass, clippy clean. |
| Live on macOS (debug build, isolated home folder, no account) | Started with one window. Clicking the close button: the process kept running and had 0 windows. A second launch exited at once, the first kept running and its window came back; one copy in total. Quit from the application menu with no call: the app exited. No tray error was logged. |

Not verified:
- A real quit attempt during a real call. Only the decision is tested; the window question has not been seen against a live call.
- Clicking the tray menu items and seeing the tray icon (no tray error was logged, but the icon was not looked at).
- Dock reopen, Linux (tray needs an indicator service) and Windows.
- Alerts when the window is hidden: Stage 2. Until then a call rings by bringing the window forward, with no sound-only or notification alert.
- The same call answered from the window and from another place (Stage 2 introduces a second place to answer).

## Stage 2: incoming-call notification

18 December 2026. Decision: a simple notification, not Answer and Decline buttons (Tauri's notification plugin has no buttons on desktop; native buttons would need separate macOS and Linux code, a signed app to test, and leave Windows out).

- When a call rings and the window is hidden in the tray, minimized or behind another app, the app sends a system notification "Incoming call from <caller>". A window that is visible and in front gets none. The window still comes forward as before.
- It is sent once per ringing call (the same change check that already drives the window), so answering or declining in the window cannot be repeated from the notification: the notification has no actions.
- The text is English only for now; the caller number needs no translation, but the words do. The desktop side does not know the language chosen in the window.
- Uses `tauri-plugin-notification`, pinned at 2.8.1.

Checks run: one unit test for when a notification is sent (hidden, behind another app and minimized send one, in front sends none); desktop crate 35 tests pass; clippy clean.

Not verified: that a notification actually appears. That needs a real incoming call to a packaged app, and on macOS the system must allow notifications for it; an unpackaged debug build is shown under another identity or not at all. Whether clicking it brings the app forward on each system is also unchecked. Launch at login (Stage 3) is not built.
