# M20 Product roadmap decisions

**Scope** — Mobile product. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#suggested-delivery-order) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Triage the longer-term feature concept in the audit with product. For each selected idea identify a user, measurable outcome, service dependency and smallest test. Record deferred decisions.

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M20 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

**Status (6 December 2026): the 20 ideas in `YeyoFone-features.md` are triaged below for product to approve. Nothing is implemented; M20 stays a decision until the picks are agreed.**

**How I chose.** The ideas that fit today's apps are the ones that make a call failure explainable: this project spent most of its time on faults like stale registrations, SRTP/RTP mismatches, blocked cellular SIP and offline recipients that the apps could not name. Ideas needing a new service wait for the service decisions already open (the relay for M05/M07, the identity service for M14, entitlements for M15).

### Select now (no new service)

| Idea | User | Measurable outcome | Dependency | Smallest test |
|---|---|---|---|---|
| **10 Diagnostics** (a page, not yet the assistant of 11) | A person whose call failed, and whoever supports them | The page names the cause of the faults we have actually met. Target: 5 of 5 injected faults named correctly, and a support person can tell "no inbound" from "no audio" from a screenshot. | None: registration state, transport, SRTP, network type and PJSIP's own call statistics (RTT, jitter, loss) are already inside the engine. | Inject wrong password, wrong port, TLS cert mismatch, SRTP required against a non-SRTP PBX, and airplane mode; read the page each time. |
| **5 Never silently downgrade encryption** (with the visible part of 4) | A security-minded user or IT admin | Every call shows whether it is TLS+SRTP, and an account set to require encryption never places an unencrypted call. Target: 0 unencrypted calls from a "require" account in the test run. | None. "Require SRTP" already refuses non-TLS (M02). | Call a PBX extension that doesn't offer SRTP from a "require" account (expect a clear refusal) and from an "optional" one (expect an "unencrypted" mark). |
| **1 Setup that disappears** | New user with a QR code from an admin | Install to first successful call in under 2 minutes; target first-call success rate above 90% across the 3 test phones. | None. QR scanning exists; add a final step that registers, calls the echo test and plays it back. | Scan a QR on a fresh install of each platform and time it to a heard echo. |
| **19 Accessibility** (as a quality bar) | Blind and low-vision users | A full call (dial, answer, mute, hang up) is completable with VoiceOver and TalkBack. | None. Many controls already got labels during the device-test work. | One scripted pass per platform with the screen reader on. |

### Select once a prerequisite lands

| Idea | Waiting for |
|---|---|
| **3/18 Self-healing calls and resilience** | Continues M08: finish Android Wi-Fi→cellular and add "registered but nothing arrives" detection. Outcome already measurable: re-registration within about 10 s of a network change (seen on both phones). |
| **15 One identity across devices**, **17 Enterprise policy** | The identity service and credential model (M14). |
| **6/7 Privacy-first AI, AI call assistant** | The M15 paid line and, for anything beyond today's on-device English notes, a service and consent design (M16). |
| **12 Support mode** | Diagnostics (above) produces the export it would share. |

### Discovery only (no user outcome and test yet)
- **2 Health Engine** and **13 Network Quality Map:** need diagnostics data collected over time and a server to aggregate it.
- **8 Yeyo Shield** (spam/risk) and **9 Privacy Dashboard:** need a reputation data source and the diagnostics/AI decisions.
- **11 Troubleshooting assistant:** a layer on top of Diagnostics; revisit after it ships and real support questions are known.
- **14 Smart audio** and **20 Adaptive Network Mode:** echo cancellation exists; adaptation needs audio-quality measurement and, for bitrate adaptation, Opus, which M09 left out.
- **16 Professional mode** (BLF, attendant features): needs a named customer and PBX features to match.

### Recommendation
1. Build **Diagnostics** first. It is the cheapest idea that changes every other decision: it produces the data for support, the Health Engine and the assistant, and it would have shortened most of the faults found in M05, M08 and M19.
2. Then **encryption indicator** and the **setup test step**, which are small and independent.
3. Keep the identity service, relay and entitlements decisions as the gate for the "after prerequisite" list.
4. Delivery-order steps 1 to 4 of the audit are done (correct what users can trust, iOS voice account path, mobile CI, release checks), except the items still waiting on the relay, the paid Apple account and the store keys listed in the tracker. Step 5 gets the answer above: an enterprise pilot needs M14's service, a communications release has durable text now (M11), and a paid release waits for features (M15).

### Outstanding product decisions
- Approve or change the "select now" list.
- Which release is next: enterprise pilot, communications, or paid (this orders everything below the first list).
- Who owns the relay, identity service and entitlement service.

## Diagnostics: first increment (6 December 2026)

Approved by product ("continue with Diagnostics"). Phase 1 explains **why an account isn't registered**, on both platforms, in Settings › Advanced under each account: a cause and what to do about it.

**Causes named:** wrong username or password (SIP 401/403/407), extension not found (404), server name not found (DNS), server not answering (timeout, 408/480/503, blocked or wrong port), secure connection failed (TLS), server refused (other SIP errors, with the code), settings not valid, and no internet, which is reported before any failure the missing network caused. Working, connecting and turned-off accounts show nothing extra.

**Evidence**
- Unit tests on both platforms (`AccountDiagnosisTest`, `tests/AccountDiagnosisTests.swift`) cover each cause, the offline-first rule and the healthy cases.
- Samsung (Android debug build), throwaway account added then deleted: a made-up host name showed **"Server name not found — Check the server address for typing mistakes"**; the real host with a wrong password (one rejected REGISTER, 403) showed **"Wrong username or password"**.
- Not run on a device: wrong port, TLS mismatch and airplane mode (same code path, covered by unit tests), and the iPhone page. The 5-of-5 target is therefore met by tests, 2 of 5 on a device. I avoided repeated wrong-password attempts against the PBX because its fail2ban could block the phone's address.

**Still to do for Diagnostics:** the live call numbers (round trip, jitter, packet loss) from PJSIP's stream statistics during a call, a microphone-permission line, per-account transport and encryption (this overlaps the encryption indicator), a copyable summary for support, and the iPhone check.

**Found on the way**
- Android had no way to delete an account (the confirm string existed but nothing used it). Added **Delete** with a confirmation at the bottom of Account Details.
- Android's codec list includes extras beyond G.722/PCMU/PCMA; M09 now says so.

## Diagnostics: live call quality (6 December 2026)

During a connected call both apps now show a chip under the timer: a verdict (Good / Fair / Poor) with round trip, jitter and packet loss, for example "Good · 31 ms · jitter 1 ms · 0.0% lost". It refreshes about every 2 seconds and is hidden while the call is on hold.

**Where the numbers come from:** PJSIP's own RTCP and receive statistics for the audio stream. Android reads them through PJSUA2 (`getStreamStat`); iOS and desktop share a new bridge call, `yv_call_quality` (iOS xcframework rebuilt). Round trip needs the other end to send RTCP reports, so it can be missing; unknown numbers aren't held against the call. Loss is cumulative since the call began.

**Verdict thresholds (unit-tested on both platforms):** Poor above 5% loss, 400 ms round trip or 80 ms jitter; Fair above 1% loss, 250 ms or 30 ms; otherwise Good.

**Finding while testing:** the first RTCP reports of a call are unreliable. The iPhone's first reading was "789 ms" and then settled at about 30 ms. The chip therefore waits 6 seconds after the call connects.

**Evidence**
- Samsung ↔ Moto (debug builds): both ends showed a Good chip, "43 ms · jitter 3 ms · 0.0% lost" on the Moto and "138 ms · jitter 8 ms · 0.0% lost" on the Samsung.
- iPhone → Moto (`CallQualityDeviceTests`, Release build): after settling, "Good · 41 → 31 → 28 → 30 ms · jitter 1 ms · 0.0% lost", then "Fair · 36 ms · jitter 7 ms · 2.7% lost" late in the call, a real loss burst that the cumulative figure kept.
- Android and iOS unit tests (`CallQualityRatingTest`, `CallQualityTests`), the Android release compile and lint, and the iOS Release build pass. The 6-second grace was added after the device runs and not re-run on a device.

**Not done:** a degraded-network test (no way to add loss from here), and desktop does not show the chip yet. Still open for Diagnostics: microphone line, copyable summary for support, iPhone view of the account causes.

## Diagnostics: microphone line (6 December 2026)

Settings › Advanced now has a **Microphone** section on both platforms: "Allowed — Other people can hear you on calls", or "Not allowed — Tap to open settings and allow the microphone, or people won't hear you", which opens the app's page in the system settings. iOS also has "Not asked yet" (you'll be asked on your first call). The answer is re-read when you return from Settings.

**Why it matters:** a refused microphone is a silent failure, since the call connects and the other person hears nothing, and the call-quality chip would still say Good.

**Evidence:** Samsung (Android debug build): "Allowed" with the permission granted; after revoking it with `adb shell pm revoke`, the app asked again at launch, and after I denied it the line read "Not allowed" and tapping it opened the app's system settings page. I re-granted the permission afterwards. Android compile passes; the iOS Release build passes. The iPhone page and the iOS denied state were not viewed on a device.

**Still open for Diagnostics:** a copyable summary for support, the iPhone check of the account-cause and microphone rows, and a speaker/route line.

## Diagnostics: support summary (6 December 2026)

Settings › Advanced › **Share diagnostics** opens the system share sheet with a plain-text summary, so a person with a problem can send it to whoever supports them. It is always English with fixed words, whatever language the app is shown in:

```
YeyoFone diagnostics
Contains your extension and server address, no passwords.
Generated: 2026-12-06T18:30:00Z
App: 0.1.0 (release)
System: Android 17 (API 37)
Device: samsung SM-S...
Network: wifi
Microphone: allowed
Accounts: 1
- 1001@sysinfos.co.uk | UDP port 5060 | encryption optional | srtp off | ice off | enabled | registration: working
Audio codecs: G722/16000, PCMU/8000, PCMA/8000
```

**What it leaves out:** passwords, authentication usernames, display names, STUN/TURN credentials and any call history or numbers dialled. It does include the extension and server address, which support needs, and says so on the first line and under the button. A failing account shows the cause code (for example `wrong_credentials (SIP 403)`); the codes are the same on both platforms and don't change with the app language.

**Evidence:** exact-text unit tests on both platforms (`DiagnosticsReportTest`, `tests/DiagnosticsReportTests.swift`) and the Android and iOS builds pass. On the Samsung the share sheet opened with the subject "YeyoFone diagnostics". I did not read the full text off a device, and the iPhone's share sheet was not opened.

**Remaining for Diagnostics:** the iPhone check of the account-cause, microphone and share rows; a speaker/route line; showing the quality chip on desktop.

## Diagnostics: audio output line (6 December 2026)

Settings › Advanced has an **Audio output** section on both platforms: where call audio goes now, and what else is available, for example "Earpiece — Available: Earpiece, Speaker". The support summary gains a matching line, `Audio output: earpiece (available: earpiece, speaker)`.

**What "now" means:** Android reads the system's current communication device, which is the earpiece until a call picks another route, and shows "Chosen when a call starts" when none is set. iOS shows the output the audio session is using at this moment (the system's own name, such as "Speaker" or "AirPods"); outside a call that can be the loudspeaker even though a call will start on the earpiece, so it is a snapshot, not a promise. Both refresh when the page is shown again.

**Why:** "they can't hear me" and "I can't hear them" are often a route, such as a Bluetooth headset that is connected but not carrying the call. M19's headset checks needed exactly this information from the log.

**Evidence:** Samsung (Android debug build): "Earpiece — Available: Earpiece, Speaker". The updated exact-text report tests pass on both platforms, Android release compile and lint pass, and the iOS Release build passes. Not viewed on the iPhone, and not run with a Bluetooth or wired headset connected.

**Remaining for Diagnostics:** the iPhone check of the account-cause, microphone, audio-output and share rows (a single device test would cover them all), and showing the call-quality chip on desktop.

## Diagnostics: iPhone check (6 December 2026)

`DiagnosticsDeviceTests` (opt-in with `TEST_RUNNER_YF_DIAG=1`) walks Settings › Advanced on the iPhone (iOS 26.6.2, Release build, USB) and reads what the page shows. Results from the passing run:

- **Microphone:** "Allowed — Other people can hear you on calls."
- **Audio output:** "Speaker — Available: Earpiece, Speaker". Outside a call the system reports the loudspeaker, as the notes for that line warned.
- **Account:** "Dany Kankonde · Registered · sip:1008@sysinfos.co.uk" with no cause row.
- **Support:** the "Share diagnostics" row is there ("Your extension and server address, no passwords.") and tapping it opens the system share sheet.
- **A fault:** a throwaway account with a made-up server name (`nosuch.sysinfos.co.uk`, no traffic reaches the PBX) showed "Registration failed" with **"Server name not found — Check the server address for typing mistakes."** The test then deleted it, leaving only the phone's own account. A first, interrupted run had left two such accounts; a cleanup test (`YF_DIAG=cleanup`) removed them and the final run confirmed 0 remain.

So the account-cause, microphone, audio-output and share rows now each have a device check on both platforms. A wrong-password fault was not tried on the iPhone, for the same fail2ban reason as on the Samsung.

**Remaining for Diagnostics:** the call-quality chip on desktop, and a headset connected while looking at the audio output line.

## Diagnostics: encryption indicator (6 December 2026)

A chip under the call timer now says how much of the call is protected, on both platforms, with a lock icon. It appears as soon as the audio stream is known (the quality chip still waits 6 seconds).

| Account transport | Audio | Chip |
|---|---|---|
| TLS | SRTP | **Encrypted** (green lock) |
| TLS | plain RTP | Call setup encrypted, audio not (orange) |
| not TLS | SRTP | Audio encrypted, but its keys are not protected (orange) |
| not TLS | plain RTP | Not encrypted (grey, open lock) |

The third row matters: SRTP keyed with SDES puts the key in the call setup, so over UDP or TCP anyone on the path can read it. The indicator doesn't call that encrypted. Whether the audio is SRTP is read from the live stream (`stream.proto` on Android; a new `srtp_active` field on the shared bridge's `YvCallQuality`, iOS xcframework rebuilt), not assumed from the account setting.

**"Never silently downgrade":** an account set to require encryption already refuses an unencrypted call. M02 made required SRTP mandatory and only allowed on TLS, and the bridge rejects it over UDP or TCP. This adds the visible half: the person can see what each call actually got.

**Evidence**
- Unit tests on both platforms (`CallProtectionTest`, `tests/CallProtectionTests.swift`) cover the four rows and "nothing is claimed before the stream is known". Android release compile and lint, the iOS suite and the iOS Release build pass.
- Samsung ↔ Moto call (UDP, no SRTP): the Moto showed **Not encrypted**. iPhone → Moto (`CallQualityDeviceTests`): **Not encrypted**.
- **Not run on a device:** the Encrypted path, and refusal of a "require" account against a server without SRTP. The PBX has nothing listening on TCP 5061 or 5081 (only 5060 answered), so a TLS account cannot register against it. These need a TLS-capable PBX or a test server; M02's evidence used a loopback fixture.

**Remaining from the M20 list:** the setup test step and the accessibility pass; plus the quality chip on desktop and a headset check of the audio output line.

## Diagnostics: setup test step (6 December 2026)

Account details now has a **Test your setup** button on both platforms, opening a short checklist and an echo call:

1. **Account registered**, or, if not, the same cause and fix as Settings › Advanced (wrong credentials, server not found, no internet and so on). A registration still connecting shows as waiting, not failed.
2. **Microphone allowed**, or a tap through to the system settings.
3. **Call the echo test**, enabled only when both checks pass. It calls an editable number, `*9196` by default (FusionPBX's echo test, which plays your voice back a moment after you speak). The ordinary call screen then shows the encryption chip and, after 6 seconds, the quality chip, so one call tells you that audio arrives and how well.

The rules for the checks are shared logic with unit tests on both platforms (`SetupChecksTest`, `tests/SetupChecksTests.swift`).

**Evidence**
- Samsung (Android debug build): the page showed "Account registered — Connected to sysinfos.co.uk" and "Allowed"; the echo call connected and showed "Not encrypted" and "Good · 74 ms · jitter 7 ms · 0.0% lost".
- iPhone (`DiagnosticsDeviceTests` with `YF_DIAG=setup`, Release build): the same two checks, the button enabled, the call connected (00:08) with "Not encrypted" and "Good · 93 ms · jitter 1 ms · 0.0% lost".
- Android unit tests, release compile and lint, the iOS suite and the Release build pass.

**Not done, and why**
- **Not automatic.** The person still has to listen for their own voice; the app does not detect the echo or ask "did you hear yourself?". The numbers show packets arriving, not that the microphone picked up speech.
- **Not offered after adding an account.** It is a button on the account page, not a step that opens by itself after a QR scan; I held back from changing the add-account flow. The 2-minute install-to-first-heard-echo target was not timed.
- **The default echo number is specific to this kind of PBX.** Other systems use another number, which is why the field is editable; it is not remembered between visits.
- On Android, "Call the echo test" opens the keypad with the number filled in, as call-back from Recents does, and the person presses Call. iOS calls directly.

**Remaining from the M20 "select now" list:** the accessibility pass. Plus the quality chip on desktop and a headset check of the audio output line.

## Diagnostics: accessibility pass (6 December 2026)

Goal from the M20 table: a full call (dial, answer, mute, hang up) completable with VoiceOver and TalkBack. I did not run either screen reader by ear. I audited both apps with what the platforms offer and fixed what the audits found.

**iOS: Xcode's accessibility audit on the iPhone** (`AccessibilityAuditDeviceTests`, opt-in `YF_A11Y=1`; Home, Keypad, Contacts, Calls, Chat, Settings, Advanced, Accounts, Account details, Test your setup, and a live call with its keypad and options). Before: 137 findings. The important result is what was *not* found: **no control on the call path lacked a label** (digits, Call, Hang up, Mute, Speaker, Keypad, More, Accept all read out). What it found:
- **Tap targets under 44 pt:** the round buttons in Recents, the star and pencil buttons in Contacts, and the "Edit" and "See All" links on Home. Fixed: their tappable area is now 44 pt (the circle drawn is unchanged); the Favorite button also now reports On or Off.
- **Contrast:** secondary text and section captions were grey on light backgrounds (the caption grey was 2.6:1 on white). Darkened `textSecondary` (to `#55657A`) and `inactiveGray` (to `#64748B`) in light mode. The dark theme is unchanged and was not audited.
- After those fixes the count was 121 (contrast 69, tap target 26, clipped text 22, label not human-readable 4).

**Android: a script over `uiautomator` dumps** (checks every clickable control for a name, from itself or its children as TalkBack merges them, and for a size under 48 dp), run on the Samsung over Home, Contacts, Calls, Chat, Settings, the keypad, Accounts, Account details, Test your setup, Incoming Calls and a live call with its keypad. Found and fixed: **seven switches had no name**, so TalkBack would say only "switch, off": the enable switch for each account in the list, and the switches for Auto Answer, Call Waiting, Voicemail and Do Not Disturb on the account page, the Incoming Calls settings, the favourite switch in the contact editor and the debug-log switch. Each now carries its label. Re-run on the Samsung: 0 findings on those pages. Not covered: contrast, text scaling, and the contact editor and the bottom of Advanced (navigation didn't reach them).

**Still open**
- **iOS, not yet re-run after the last round:** 26 "hit area too small" findings on the Recents list that name no element, so I can't tell what they are without the frames; and 69 contrast findings, mostly in translucent cards and keypad letters where the colours come from the background rather than the two tokens changed. The audit run that would show frames stopped because the iPhone locked.
- **Not done:** listening with VoiceOver and TalkBack (focus order, whether announcements make sense), large-text layouts, dark theme, reduce-motion, and the SIP address read aloud ("sip:1008@..." is flagged as not human-readable).
- **Not run on iOS after the final edit:** the full audit; the iOS suite and Release build pass.

**Follow-up run (iPhone unlocked, same day).** The audit gave 133 findings: contrast 81, tap target 26, clipped text 22, label not human-readable 4. The total moves by a dozen between runs with no related change (121 earlier), because the contrast check depends on what is behind translucent cards at that moment, so treat the contrast count as indicative, not exact. The 26 Recents tap-target findings still name no element even with frames requested, so they are likely system-drawn parts of the list rather than our buttons; I could not pin them down.

One finding was ours to fix: the new **quality and encryption chips** used the bright accent colours as text on a pale tint of the same colour, about 2.5:1. In light mode they now use darker shades (green `#047857`, orange `#B45309`, red `#B91C1C`) on both platforms, which reach 4.5:1 by calculation; dark mode keeps the accents. The chips were not re-audited on a device after this. Android compile, tests and lint, the iOS suite and the Release build pass.

**What this pass settles and what it does not.** Settled: no unlabeled control on the call path on either platform, no unnamed switches left on the Android pages audited, 44 pt and 48 dp tap targets on the controls we draw. Not settled: a person using VoiceOver or TalkBack for a whole call (focus order, announcements, call-state changes spoken), large text, dark theme, and the remaining contrast and Recents findings. That needs someone who relies on a screen reader, or at least a manual walk-through with one switched on; I recommend it before calling M20's accessibility item done.
