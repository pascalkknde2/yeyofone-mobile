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

**Outstanding**
- A Wi-Fi-to-cellular switch during an active call, once cellular SIP works.
- Audio checked by ear across the switch. Nobody listened on the echo call; the evidence is the media re-attaching.
- iOS on the iPhone (extension 1008, steps done by you): the same idle and active-call switches. The Simulator can't switch networks.
- Whether a call on the same Wi-Fi address would have survived even without the re-INVITE. The active-call test was run only after the change.
