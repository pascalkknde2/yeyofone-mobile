# M08 Network changes during a call

**Scope** — iOS + Android. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Reproduce network handover with an active call and while idle. Identify whether registration, signaling or media fails and correct that path.

## Finding and acceptance criteria

iOS refreshes on foreground activation. The Swift network monitor found in Advanced Settings supplies status for that screen. No corresponding app-level recovery path was found for an active call when the network changes. Android has a network-aware registration coordinator. Test registration recovery and active media recovery separately across Wi-Fi/cellular, temporary loss and return. Add native transport/media recovery where the call fails, and show a recoverable error when the session cannot resume.

## Source entry points

- [RootView.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/RootView.swift)
- [MoreSettingsScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/MoreSettingsScreens.swift)
- [RegistrationCoordinator.kt](../../../yeyofone-android/core/registration/src/main/kotlin/com/yeyofone/core/registration/RegistrationCoordinator.kt)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update M08 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Worked 5 December 2026 on the Moto G Pure `ZY22GBNGM9` (Android 12, extension 1005, UDP, sysinfos.co.uk FreeSWITCH). Network changes were made with `adb shell svc wifi disable|enable`. Cellular is an O2 UK SIM.

**Baseline (before the change)**

| Test | Result |
|---|---|
| Idle, Wi-Fi off (cellular becomes default) | No SIP traffic at all for 60+ s. `AndroidNetworkStatus.online()` stays `true`, so nothing reacts. |
| Inbound call from 1001 during that window | The Moto never received an INVITE. The PBX answered the call itself (voicemail), using the stale Wi-Fi contact. |
| Idle, Wi-Fi back on | No SIP traffic for 45 s. |
| Code review | Neither client called PJSIP's IP-change handling. iOS had no network listener outside the Advanced Settings status screen. Android re-registered only on refresh timers or after being fully offline. |

**Fix**

- **Android.**
  - `NetworkStatus.changes()` emits when the default network or its addresses change, including the same network returning after a loss. The logic is in `networkChanges`.
  - `RegistrationCoordinator` calls `SipRegistrationGateway.handleNetworkChange()`. `PjsipEngine` runs `Endpoint.handleIpChange(IpChangeParam())` on the PJSIP thread.
  - Each account's loop is restarted to follow the REGISTER that PJSIP sends for the IP change. It subscribes before the change, so the event can't be missed. If that REGISTER fails, the loop registers normally.
- **iOS.**
  - New bridge function `yv_handle_ip_change` runs `pj::Endpoint::handleIpChange`. The xcframework was rebuilt with `--bridge-only`, and the desktop native layer with `build-native.py`.
  - `NetworkChangeMonitor` (`NWPathMonitor` plus interface addresses) and `NetworkChangeDetector` apply the same rules as Android. `AppStore.networkChanged()` passes the change to the engine and shows a recoverable notice if the hand-off fails during a call.
- **Both.** PJSIP's default `AccountIpChangeConfig` applies: shut the old transport, re-register, and re-INVITE calls with `REINIT_MEDIA | UPDATE_CONTACT | UPDATE_VIA` rather than hanging up.

**After the change (Moto, debug build of this tree)**

| Test | Result |
|---|---|
| Idle, Wi-Fi off | REGISTER sent about 15 s later, once Android switched the default network. On cellular, it got no response; see the blocker below. |
| Idle, Wi-Fi back on | Re-registered 3 s later: REGISTER 200 at 20:51:04 for Wi-Fi on at 20:51:01. |
| Active call to `*9196` (echo, answers by itself), Wi-Fi off for 12 s then on | The call stayed up. A re-INVITE (cseq 30183) went out 2 s after Wi-Fi returned and got 200, media re-attached, and the call ended normally with BYE 200 after about 60 s. |

**Checks run**
- `:core:registration:testDebugUnitTest`: 9 tests pass, 3 of them new. They cover the hand-off, following PJSIP's re-registration, the fallback when it fails, and change detection.
- `scripts/run-unit-tests.sh` includes the new Swift `NetworkChangeTests`.
- `xcodebuild` (Debug, iOS Simulator), `:app:assembleDebug` and the desktop `build-native.py` all pass.

**Blocker: cellular on the test SIM.** On cellular, even a fresh app start gets no response to REGISTER over UDP 5060. The carrier or the PBX firewall is dropping SIP from that network. So the Wi-Fi-to-cellular half of the test needs one of:
- a SIM or carrier that passes SIP,
- the account on TCP or TLS, or
- a PBX rule allowing the carrier's addresses.

**iOS checks (6 December 2026)**

iPhone 13 Pro Max (1008, iOS 26.6.2, carrier Three UK), Release build of the stable-contact branch, connected by **USB**. Over Wi-Fi, the test's own connection would drop with the network. Driven by the new device test `YeyofoneUITests/NetworkChangeDeviceTests`: it switches Wi-Fi in the Settings app and prints `M08 <step>` markers. The engine log (`-YFEngineLog`) was then pulled with `devicectl`.

| Test | Observed (engine log) | Result |
|---|---|---|
| Idle, Wi-Fi off (cellular takes over) | Wi-Fi off at 00:03:35. "Start handling IP address change" at 00:03:43; transports shut down; registration sent from the new public address over cellular; 200 OK at 00:03:43.4. | Pass |
| Idle, Wi-Fi back on | Wi-Fi on at 00:04:25. IP-change handling at 00:04:32; re-registered 200 at 00:04:32.8. | Pass |
| Call to `*9196`, Wi-Fi off for about 20 s then on | Off at 00:05:55: re-registered over cellular and "send re-INVITE with flags 0x32 triggered by IP change" at 00:06:02, with a new media transport. On at 00:06:16: the same at 00:06:24. The call stayed CONFIRMED and was still up at 00:06:45; it ended normally at 00:06:51. | Pass |

Notes:
- **Cellular works on this SIM.** Three UK passes SIP over UDP 5060, unlike the giffgaff SIM in the Moto.
- **Detection gap.** iOS reported each change about 7 s after the switch, so audio pauses for that long before the re-INVITE restores it.
- **Log noise.** After hang-up, the app polled the ended call six times about 100 ms apart, each logging `pjsua_call_get_info … ESESSIONTERMINATED`. It's harmless.
- **Stable-contact fix (M19 S1) confirmed.** The local port stayed 49685 across launches. A bridge retry was added because an immediate relaunch can find the port still held by the previous process: up to 10 × 200 ms before falling back.

**Outstanding**
- Android only: a Wi-Fi-to-cellular switch, idle and during a call. The Moto's giffgaff SIM drops SIP. iOS passed this on Three UK, and Android uses the same PJSIP IP-change path.
- Audio checked by ear across the switch. Nobody listened on the echo call; the evidence is the media re-attaching.
- iOS: done (see above).
- Whether a call on the same Wi-Fi address would have survived even without the re-INVITE. The active-call test was run only after the change.
