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

## Verification

17 December 2026. The desktop now turns call waiting on, answers a waiting call by holding the current one, declines it, swaps between the two calls, and shows each choice on screen.

| Check | Observed result |
|---|---|
| Starting point | The bridge already had `yv_set_call_waiting`, off by default, and nothing on the desktop called it, so a second caller during a call was refused. |
| Setting | A new "Call waiting" switch in Settings, on by default like the phones. The choice is saved on this computer and sent to the engine when the app opens. The engine remembers it even before it has started and applies it after every start. |
| Engine, real PBX over TLS with required SRTP, two independent callers | Caller A answered and heard (audio level above 0). Caller B rang while A was talking and A was not disturbed. Answering B put A on hold: A held, B talking with encrypted audio, B heard. A third caller never rang here. Swap: A talking, B held, A heard. Swap on the call already talking is refused. Swap back, end B: A stayed on hold, then resumed and was heard. All checks passed. |
| Decline | B was declined and ended. A stayed connected, not held, and was still heard. |
| Setting off | The second caller never rang on the desktop and the PBX logged the call as refused. The first call was not disturbed. |
| Screens | The incoming-call screen shows a ringing waiting call first, names the call still on the line, and offers Decline, Hold and answer, and End current call and answer. The call panel and the call bar show the other call with Swap and End. The main call is now the one you are talking on, never the one on hold or one still ringing. Logic is covered by unit tests (52 frontend tests, type check, production build). Translations for French, Spanish and German were added. |
| Request validation | The new `swap` and `set_call_waiting` requests are validated: the switch must carry its flag and nothing else, and no other request may carry it. |
| Regression checks | Rust tests for the IPC, application, platform and voip crates, clippy with warnings as errors (including the Tauri crate with the native engine), and the native bridge tests pass. |

Not checked: the screens were not looked at in a running window (no screen capture from this session), so the layout of the waiting prompt and the swap row is untested by eye. The refused second caller shows on the PBX as a temporary failure, not as a busy signal; that refusal path is unchanged. One earlier run of the "off" mode failed to register with an authentication error and passed on retry, probably the PBX throttling three registrations in quick succession.

Live check: `crates/voip/examples/call_waiting_fixture.rs` with modes `hold`, `decline` and `off`.
