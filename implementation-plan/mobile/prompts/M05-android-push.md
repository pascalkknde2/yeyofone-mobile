# M05 Android incoming calls after process reclamation

**Scope** — Android + relay. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Exercise the existing wake flow before changing it. Correlate the FCM event, registration and INVITE, and fix the first reproducible failure.

## Finding and acceptance criteria

FCM reception and per-account relay registration exist. Success depends on the release relay URL, device credential, FCM sender and PBX retry/fork after wake. Deployment state is unverified. Exercise the documented process-reclamation scenario on a physical device using the intended release configuration. Capture wake, registration, retried INVITE and two-way audio. Repeat after token rotation. Record user force-stop separately.

## Source entry points

- [killed-process-push-wake.md](../../../yeyofone-android/docs/killed-process-push-wake.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update M05 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Baseline captured 5 December 2026. The push wake path can't be exercised yet; the missing services are listed below.

**Devices:** Moto G Pure `ZY22GBNGM9` (Android 12, extension 1005) received the calls; Samsung A17 `RZGL61GDE2X` (extension 1001) placed them. Both ran debug build 0.1.0, installed 5 December. The PBX is sysinfos.co.uk FreeSWITCH. The emulator's 1005 account wasn't running.

**Baseline 1: unexpected process death, no push**

The app keeps `IncomingCallService` in the foreground, so `am kill` doesn't touch it. `run-as … kill -9` can't signal it on this Android 12 build. `am crash com.yeyofone.app` was used as the nearest stand-in for the low-memory killer.

| Time | Event (Moto log) |
|---|---|
| 20:20:57 | `am crash` (pid 5761) |
| 20:21:00 | Process restarted (pid 28074) for the sticky foreground service |
| 20:21:02.9 | `REGISTER` sent, 401 challenge, then 200 |
| 20:21:03.0 | `YeyoFoneRegistration code=200`, about 6 s after the crash |
| 20:22:12.9 | INVITE from 1001 received; 100 and 180 sent |
| 20:22:13.9 | `Incoming-call ringtone started`; notification shown with Accept and Decline |
| 20:22:35.1 | Answered from the notification; media attached; ACK received, so the call was confirmed |

Audio in both directions wasn't checked by ear, because no person was on the call. The evidence is the media attaching.

The call dropped on the Moto at 20:23:07, 32 s after answering, while the Samsung still showed it connected. This is the known 32-second drop when the caller isn't using TCP (HANDOFF.md); it isn't part of the wake path.

**Baseline 2: user force-stop.** Inconclusive.
- `am force-stop` at 20:24:01 left the process down, as expected: no sticky restart.
- At 20:26:18 another tool reinstalled the app on both phones over adb and launched it. That happened before the test call went out, so the force-stop result wasn't captured.
- Repeat this while nothing else is using the phones. Expected result: no wake until the user opens the app again (FCM isn't delivered to force-stopped apps), and the PBX tries the stale contact until the registration expires.

**Why the M05 scenario can't run yet**

1. **Relay not deployed.** Every "Host and network" and later item in `yeyofone-push-relay/deploy/ROLLOUT-CHECKLIST.md` is unchecked: Docker host, DNS, TLS, and FCM sender credentials on the worker.
2. **FreeSWITCH wake adapter not built.** `yeyofone-push-relay/CLAUDE-HANDOFF.md` says the adapter is "NOT implemented or verified". Its checklist (hold the attempt, send `ringing`, resume the bridge, send `answered`/`cancelled`/`expired`) is open. Without it, nothing sends `sip_invite_wake`.
3. **No release relay URL.** The Android release build needs `-PpushRelayUrl=https://<relay>` and a device credential imported per account. Neither phone has one.
4. **PBX changes go through you.** Writes to FusionPBX are run by you, not this session. Follow the rollout checklist's backup steps before adding the pilot hook for one dedicated extension.

**Still to check once those exist** (release build on the Moto):
- Wake after real process reclamation: FCM event, then re-registration, then retried INVITE, then answer with audio.
- The same after token rotation.
- A caller hanging up during the wake.
- Force-stop, recorded separately.

**Risk note:** with today's always-on foreground service, an unexpected death recovers in about 6 s with no push. Push matters for longer outages: OEM battery killers, the service not restarting, Doze, and reboots before first unlock.

## Relay rollout: what exists now (6 December 2026)

Chosen with the product owner: stage the relay on this Mac behind a tunnel, and write the FreeSWITCH adapter now and test it against the PBX together.

**Checked:** the relay's test suite passes (120 tests with the new adapter tests); `docker compose build` builds the image (first time verified); the built container starts and serves the API: a device registered, a PBX `ringing` event queued one wake, a `cancelled` event followed it with sequence 2, and a device credential was refused (403) on the PBX endpoint.

**Built (in `yeyofone-push-relay`, uncommitted there):**
- `adapter/`: the FreeSWITCH wake adapter. A Lua hook (`yeyo_wake.lua`) for one pilot extension raises a `yeyo::wake` event, plays ringback without answering and waits up to 8 s for the phone to register; a small daemon on the PBX host (Python standard library only) turns that into a relay `ringing` event, tells the held call when the phone registered, and sends exactly one `answered`, `cancelled` or `expired`. Events are stored in a SQLite outbox and retried with the same id until the call's deadline, and live calls survive an adapter restart. 17 tests cover the rules, the Event Socket framing and the outbox against the real relay application.
- `deploy/STAGING-ON-A-MAC.md`: the exact steps and what the owner must provide.

**Found and fixed on the Android side:** a wake push only started the calling service, which does nothing when it is already running. A phone that was awake but whose registration had gone stale would never send the REGISTER the PBX is waiting for, so every such call would have waited out the full 8 s. The wake handler now forces a fresh REGISTER for every enabled account. Unit tests, release compile and lint pass; not yet seen on a device with a real push.

**Not verified, and why**
- The adapter has never run against the real PBX. `adapter/README.md` lists five assumptions the first run must check (the `sofia::register` header names, `Bridge-A-Unique-ID` on the bridge event, `mod_lua` and `ring_ready`, order of push and REGISTER, and that the normal bridge finds the fresh contact).
- No real push has been sent: the worker needs a Firebase service-account key for project `yeyofone`, which the owner must create (the relay's compose file mounts `secrets/firebase.json`).
- A stable HTTPS name is needed before a release app can be built, because the relay URL is baked into the build (`-PpushRelayUrl`).

**Needs the owner:** the Firebase key; a hostname for the relay and a tunnel (a named Cloudflare Tunnel on a hostname they control is the practical choice); and, on the PBX, the read-only `fs_cli` facts, the Lua file and dialplan entry for one pilot extension, and the adapter service, following the backup steps first. PBX writes are run by the owner, not this session.

## Pilot on the real PBX (7 December 2026)

The Mac plus tunnel plan above was replaced: the relay runs on a VPS at `https://relay.sysinfos.co.uk` (Docker, host Nginx, Cloudflare), the Firebase key is on that VPS, and the PBX adapter that ships on the relay's `main` (`yeyo_fs_adapter/`, `freeswitch/`) is installed instead of the one described above. Pilot extension: 1005 (the Moto).

**Checked on devices**
- Release build with `-PpushRelayUrl=https://relay.sysinfos.co.uk` (debug-signed for the test) installed on the Moto. A device credential for 1005 imported in the account screen shows "Active".
- Wake without the PBX: a `ringing` event sent to the relay reached the phone through FCM in about 3 s (`decision=WAKE`) and the app re-registered with 200 OK, with the app process killed beforehand.
- PBX capture on FreeSWITCH 1.11.3: `sofia::register` carries `from-user`, `realm`, `from-host` and `user-agent` (`YeyoFone Android`, matched by the marker `YeyoFone`); the answering outbound leg's `CHANNEL_ANSWER` carries the caller's UUID; the caller's hangup before answer arrives as `ORIGINATOR_CANCEL`.
- Adapter restart mid-call: restarted while the phone was ringing; the adapter reconnected in about a second, the call was answered 40 s later and exactly one `answered` event (sequence 2) reached the relay. A second call hung up early gave one `cancelled`.
- Phone offline (airplane mode): the wake was requested and accepted, the phone never registered, the caller heard ringback for the full 60 s and then reached voicemail, and the adapter sent one `expired` event. The wake added no delay beyond the normal ring.
- Real call through the PBX, awake phone: hook requested the wake, relay accepted (202), push arrived in about 2 s, phone re-registered, rang about 3 s after the dial. A caller hanging up after about 1.6 s produced a cancel push and a `cancelled` event.

**Found and fixed:** Cloudflare blocks Python's default User-Agent (error 1010), so every adapter event got a 403 on the VPS. The adapter now sends its own agent (relay PR #33).

**Installed on the PBX (all reversible):** `yeyo-fs-adapter` service, `yeyo_wake.lua` in the scripts folder, one dialplan entry `yeyo_wake_1005` at order 889, backup in `/root/yeyo-backup-*`. Rollback: disable that entry first (`freeswitch/INSTALL.md` section 7).

**Not verified**
- Cold start: app force-killed, screen off. The foreground service kept the process alive, so only the awake-phone case ran.
- A second registered device and the relay being unreachable.
- Two-way audio on a woken call, and a repeat after FCM token rotation.
- Wake-to-ring latency percentiles: two samples so far.
