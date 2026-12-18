# D11 Manager monitoring and provider interoperability

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Verify provider transfer, handoff, merge and authorized monitoring using test endpoints. Record what each participant hears in each mode and after one participant leaves.

## Finding and acceptance criteria

Live Calls, Listen/Whisper/Barge, transfers and audio merge have client code. Deployment, dialplan permissions and real audio behavior are external dependencies. Use consenting test participants to verify which parties hear each mode, both transfer outcomes and a three-party call after one participant leaves. Record the provider and build tested. [Desktop TODO](../../../yeyofone-desktop/TODO.md)

## Source entry points

- [LiveCalls.tsx](../../../yeyofone-desktop/frontend/src/LiveCalls.tsx)
- [SETUP-AND-TEST-AI-PBX.md](../../../yeyofone-desktop/docs/SETUP-AND-TEST-AI-PBX.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D11 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

2026-12-18. Provider: the project's FusionPBX with FreeSWITCH 1.11.3 (`sysinfos.co.uk`). Build: desktop `main` at cfb0e9a plus this change, native stack from `target/native`, Intel Mac. Endpoints: staging extensions 1006, 1007 and 1002, registered over TLS from this computer, one process each.

**Method.** A new test hook (`PjsipEngine::send_test_tone`, not reachable from the app) sends a steady tone into a call in place of the microphone, a different pitch per endpoint. Only one party speaks per time slot, every endpoint records its calls, and a checker measures the tone of the speaker's pitch in the "them" track (what that endpoint received) for each slot. Hold music has no energy at those pitches and is not counted as speech. Tones read about 0.2 where heard and 0.000 where not.

**Listen, Whisper, Barge** (`pbx/run-monitoring-test.sh 1006 1007 1002`; agent 1006 calls 1007, manager 1002 dials `*33` + 1007 and keys the PIN like the app does). All 14 checks as the app promises:
- Listen: the manager hears both parties; the manager's own audio reaches nobody.
- Whisper (digit 2): the manager's audio reaches only the monitored extension (1007), not the other party.
- Barge (digit 3): the manager's audio reaches both.
- Back to Listen: nobody hears the manager again.
- After the manager leaves: the two parties still hear each other.

**Transfers and merge** (`pbx/run-transfer-test.sh <scenario> 1006 1007 1002`; A calls B and moves B to C). All as expected:
- blind: B and C hear each other both ways; A's call ends.
- attended (consult, then complete): B is on hold music (not a tone) while A talks to C; after completing, B and C hear each other and A is out.
- declined: C declines; the PBX sends A's consult call on to C's voicemail (extension 1002 has voicemail on), so it keeps ringing on A's side until A uses Cancel. After Cancel, A and B talk again both ways.
- merge: after merging, all three hear each other (each pair, both ways); after C hangs up, A and B still hear each other both ways.

**Findings**
- A declined consult does not end by itself when the target has voicemail: the app must offer Cancel (it does, as `consult_cancel`). Worth showing a hint in the app while a consult rings for a long time.
- Call recordings skip the time a call is on hold, so a recording's timeline is shorter than the call and later timestamps shift. This affects transcript timing after a hold. Not changed here.
- Test-only fix: the unit test that lists the AI services read the real macOS keychain, which makes a fresh test binary wait for an approval dialog and hang. Tests now use stand-ins for the key store (this also protects the macOS release workflow that runs the tests).

**Not verified**
- The same scenarios from the app's own screens (Live Calls, the transfer and merge buttons); only the engine and the PBX paths were driven.
- Other providers or PBX software: only this FusionPBX/FreeSWITCH.
- Monitoring a call that is transferred or merged, and a manager joining a monitored call from a phone.

```
cargo test --workspace --locked --features native-voip
SSHPASS=... pbx/run-monitoring-test.sh 1006 1007 1002
SSHPASS=... pbx/run-transfer-test.sh blind|attended|declined|merge 1006 1007 1002
```
