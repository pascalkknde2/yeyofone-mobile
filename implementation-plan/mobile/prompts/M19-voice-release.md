# M19 Mobile voice release checks

**Scope** — Android + iOS. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#suggested-delivery-order) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Run the release smoke matrix on real phones. Cover locking, headset routing, incoming cancellation, call waiting, hold/accept, decline, swap and remote hangup. Record build, OS and observed outcome for each.

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update M19 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Run 5 December 2026.

**Builds**
- Matrix: the release variant (R8, not debuggable) of commit `34e8be1` (the M08 branch tip), signed with the local debug key. The upload keystore variables (`YEYOFONE_UPLOAD_*`) aren't set on this Mac, so a store-signed build wasn't possible.
- Fix checks: a debug build of the same tree plus the two fixes below.

**Phones**

| Phone | OS | Extension | Role |
|---|---|---|---|
| Moto G Pure `ZY22GBNGM9` | Android 12 (SDK 31), secure lock screen | 1005 | Phone under test |
| Samsung A17 `RZGL61GDE2X` | Android 17 (SDK 37) | 1001 | Caller; phone under test for call waiting |
| iPhone | iOS (your phone) | 1008 | Second caller for call waiting (you dialled) |

PBX: sysinfos.co.uk FreeSWITCH, over UDP.

**Android matrix (release variant)**

| # | Check | Observed | Result |
|---|---|---|---|
| A1 | Incoming with the app in the background, answer from the notification, remote hangup | Rang in under 1 s with notification Accept/Decline. Connected (state 5). Ended on the Moto when the Samsung hung up. Summary showed Incoming 00:07. | Pass |
| A2 | Decline from the notification | The Moto sent 603 and the ringing and notification stopped. The PBX then sent the caller to voicemail (connected 1.5 s later); that's PBX routing. | Pass |
| A3 | Caller cancels while ringing | 487 received. Ring and incoming notification stopped. A "Missed call · Pascal Kankonde · Ext. 1001" notification appeared. | Pass |
| A4 | Locked screen (dozing) | The screen woke to the full-screen incoming UI. Answered over the keyguard and connected. Remote hangup ended the call. | Pass, but see fix F1 |
| A5a | Call waiting, hold & accept (Samsung under test: echo `*9196` active, iPhone 1008 calls 1001) | A "Call waiting · Dany Kankonde · Ext. 1008" banner appeared over the active call. Accept connected 1008 and put `*9196` on hold; the banner showed "*9196 · On hold" with a swap button. | Pass |
| A5b | Swap, both ways | The first swap made `*9196` active (timer running) with 1008 on hold; the second swap brought 1008 back. | Pass |
| A5c | Remote hangup of the active leg (iPhone hangs up) | The 1008 leg ended (21:44:15). The held `*9196` call stayed connected and came to the front as "On hold". Resume (▶) made it active again. | Pass |
| A5d | Decline a waiting call | During the active echo call the banner appeared. Decline sent 603. The banner disappeared and the echo call carried on without interruption. | Pass |
| A6a | Bluetooth headset routes the call (Samsung, AirPods over HFP; 6 December 2026) | With the AirPods connected, the communication device moved from `bt_a2dp` (media) to `bt_sco` when the echo call connected. Audio mode 3 (in communication) owned by YeyoFone, with a route client on `bt_sco`. | Pass |
| A6b | In-call output picker | More › Output device listed Earpiece, Speaker and "Pascal's AirPods - Find My" (selected). Speaker → `speaker`, Earpiece → `earpiece`, AirPods → `bt_sco`, each applied by Android. | Pass |
| A6c | Headset disconnects mid-call | AirPods put in their case at about 00:35. The route moved `bt_sco` → `earpiece` at 00:35:08 with the call still up; you heard the audio from the phone. The output row then read "Earpiece", and the call ended normally after 2:24. | Pass |
| A6d | Wired headset (Android and iOS) | Not run. Deferred on 6 December 2026 by your decision; revisit when a wired or USB-C headset is available. iOS would currently label it "Earpiece" (finding S3). | Deferred |
| A7 | Screen lock during an active call | Not run as a separate check. A4's call stayed up with the keyguard showing. | Pending |

**iOS matrix (Release build of `719a646`, iPhone 13 Pro Max, iOS 26.6.2, extension 1008)**

Driven by the new device test `YeyofoneUITests/VoiceMatrixDeviceTests` (one method per row, skipped unless `TEST_RUNNER_YF_M19` names it). The Samsung (1001) was driven over adb by a script that waits for the test's `M19 <step>` markers.

| # | Check | Observed | Result |
|---|---|---|---|
| I1 | Incoming with the app in the background, answered from the CallKit UI, remote hangup | CallKit UI 1 s after the 180. Accepted and connected (200). The Samsung hung up and the iPhone call ended. Recents: Incoming 7 s. | Pass, with finding S1 |
| I2 | Decline from the CallKit UI | UI dismissed within 4 s; Recents: Missed. The caller kept hearing ringing for 11 s, until cancelled. | Pass on the iPhone; finding S1 |
| I3 | Caller cancels while ringing | App in the foreground. The ring stopped within 2 s of the 487; Recents: Missed. | Pass |
| I4 | Call waiting during `*9196`: hold & accept, swap both ways, waiting caller hangs up, decline a second waiting call | Waiting UI shown. Hold & Accept connected the Samsung, and the hold banner appeared. Swap worked both ways. After the Samsung hung up, the held echo call remained. The second waiting call was declined and the echo continued. | Pass; the caller kept ringing after the decline (S1) |
| I5 | Locked iPhone | Full-screen CallKit UI with "slide to answer". The test slid to answer and the call connected (200). Hang-up ended it. | Pass |

| I6 | Bluetooth headset (AirPods connected to the iPhone; 6 December 2026) | Echo call started on "Bluetooth". The picker offered "Earpiece \| Speaker \| Bluetooth ✓", and choosing Speaker, Earpiece and Bluetooth each changed the route. After READY at 01:08:32 you put the AirPods in their case: at 01:09:00 the route showed Earpiece, the call was still up, and you heard the audio from the phone. | Pass |

**iOS findings**
- **S1, stale registrations.** The PBX keeps an old contact for 1008 after the app restarts, because multiple registrations are on and the app has no stable instance id. Effects:
  - A declined or blocked call keeps ringing back to the caller until the PBX's 30 s timeout, then goes to voicemail (I2, I4; also seen in M06).
  - A second leg of the same call reaches the app and is logged as answered elsewhere, giving a duplicate Recents entry with no duration at 22:59 (I1).
  - RFC 5626 (`+sip.instance`) isn't an option: the bridge and Android keep `sipOutboundUse=0`, because FreeSWITCH sent no RTP with `;ob`.
  - **Fixed 5 December 2026 (stable Contact).** Both apps chose a random local SIP port on every launch, so each restart registered a new Contact, and the old one stayed bound for the 300 s registration time.
  - Engine log evidence, from `-YFEngineLog` pulled with `devicectl`:
    - Every launch registered on a new port.
    - PJSIP rewrote the private Contact to the public one with method 4, which leaves the private binding in place.
    - After three quick restarts, a call never reached the live app; the Samsung saw no 180, and the call went to voicemail after 30 s.
  - **iOS fix:**
    - New bridge call `yv_set_account_port(token, port)`. `AppStore` passes a per-account port from `SipPortStore` (chosen once, 20000–59999, kept in UserDefaults; forgotten when the account is deleted). If the port is taken, the bridge falls back to any free one.
    - The bridge sets `contactRewriteMethod = NO_UNREG | ALWAYS_UPDATE`, so the private binding is removed in the same REGISTER.
    - The xcframework was rebuilt with `--bridge-only`, and the desktop native layer was rebuilt.
  - **Android fix:** `PjsipEngineConfiguration.localPorts` from `SipPortPreference` (one port per transport per install), with the same fallback and rewrite method.
  - **Verified on the iPhone:** two runs of three restarts followed by a call. The port was 49685 on every launch; the call reached the iPhone (RANG); the decline sent the caller to voicemail at once. In run 2 the 180 came 1 s after dialling. Before the fix: no INVITE at all.
  - **Verified on the Moto:** ports 23449/31080 were unchanged across an update and a restart, and a call rang 1 s after dialling.
  - **Tests:** `SipPortStoreTests` (Swift) and `SipPortPreferenceTest` (Android); `:core:voip-pjsip` tests pass.
  - **Desktop (same bridge):** `PjsipEngine::add_account` calls `yv_set_account_port` with a port derived from the account id (FNV-1a mapped into 20000–59999). It needs no storage, because desktop account ids are stable. Covered by `stable_port_tests`; all 16 `yeyofone-voip` tests pass.
  - **Port retry:** an immediate relaunch can find the port still held by the previous process (`bind() … Address already in use`). The bridge now retries up to 10 × 200 ms before falling back; afterwards the iPhone got 49685 on every launch (verified in M08).
  - **Desktop live check:** `registration_probe` run twice for `account-1005` bound SIP to UDP 30505 both times (the expected derived port). Register, refresh, unregister and re-register all passed.
- **S3, route labels.** iOS shows a generic "Bluetooth" rather than the headset's name (Android shows "Pascal's AirPods"). `AudioController.currentRoute()` maps anything that isn't Bluetooth or the speaker to "Earpiece", so a wired headset would also be shown as "Earpiece". Not changed, because there was no wired headset to verify a fix with.
- **Fixed:** the in-call sub-screens' back button (`CenteredBackHeader`) had no accessibility label; VoiceOver read "arrow left". It's now labelled Back, or Close for the cross icon.
- **S2, background delivery.** With the app in the background, one run received no INVITE at all; the Samsung saw no 180. Without PushKit, iOS suspends the app (M04). I3 was therefore run in the foreground.

**Found and fixed**

- **F1 (privacy, release blocker).** `MainActivity` called `setShowWhenLocked(true)` unconditionally. After a call on a locked phone, the whole app stayed on top of the secure keyguard (`deviceLocked=1`, `mKeyguardOccluded=true`), so the keypad, call history and contacts were usable without unlocking.
  - **Fix:** show over the lock screen only while a call is ringing or in progress, by following `callManager.sessions`.
  - **Verified on the Moto:** during the call `mKeyguardOccluded=true`; after the remote hangup `mKeyguardOccluded=false`, `isKeyguardShowing=true`, and the lock screen was shown.
- **F2 (missed calls after updates).** Installing an update kills the process, and nothing restarted the incoming-call service until the user opened the app. A test call after an update went to voicemail and the Moto logged nothing.
  - **Fix:** `BootReceiver` also handles `MY_PACKAGE_REPLACED`, which is exempt from Android 12's background foreground-service limits.
  - **Verified:** after `install -r`, the service started on its own ("Background started FGS: Allowed") and registered 200 about 16 s later.

**Also observed**
- **Unexplained hang-up.** In the first call-waiting attempt, the Samsung's app ended the echo call by itself at 21:41:37 (`localHangupRequested=true`), 19 s after it connected and before the second call arrived. No adb input was sent then. If nobody touched the phone, this is an app-side hang-up to investigate; it didn't happen again over the 2 min 15 s of the next echo call.
- **Wording.** The call-waiting banner keeps the heading "Call waiting" when it shows the held call ("*9196 · On hold"). "On hold" would be clearer.
- **Real process reclamation (for M05).** Right after that update, the low-memory killer reclaimed the app (`ApplicationExitInfo reason=3 LOW_MEMORY`) while the phone optimised the new APK. Android restarted the sticky service after 75 s, and it re-registered 80 s after the kill. Calls in that window can't reach the phone without push.
- **Minor.** A call the user declined is notified as "Missed call". Most phone apps don't do that.
- **Known, separate.** Calls placed by the Samsung over UDP drop on the receiving side after about 32 s (HANDOFF.md), so checks were kept under 30 s.

**Checks run:** `:app:testDebugUnitTest` (85 tests) passed with both fixes.

**Pending**
- **A6d:** wired headset on both platforms — deferred by decision (6 December 2026).
- **A7:** a screen lock during an active call, as its own check.
- **iOS:** done (I1–I5 above), except headset routing.
- **Store-signed release:** repeat on a build signed with the upload key once the `YEYOFONE_UPLOAD_*` variables are available.
