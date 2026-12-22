# YeyoFone Desktop — TODO

Improvements for the desktop app (`yeyofone-desktop/`). When a task is finished, tick its box and add the date and PR, e.g. `- [x] … — done 2026-10-10 (#36)`.

## In progress

- [x] **Share screen in the Team room** (in PR #36). The share menu offers Share screen and Share agenda; the captured screen shows live on the stage, only on this device. Still to do: try it with a real click in the app. — replaced by screen share in video meetings, tried Mac to Samsung, done 2026-12-21 (#249).

## Quick wins

- [x] **1. Remove leftovers from the old Team room.** About 20 translations in `frontend/src/translations.ts` and 4 patterns in `frontend/src/i18n.tsx` ("…joined the preview room", "…has the floor in this preview", "Room focus: …", "Focus …") are no longer used. — done 2026-10-09 (#36): removed 22 translations and 5 patterns (also "Agenda: …").
- [x] **2. Deal with the preview screens that can no longer be opened.** Since PR #33 these have no way in: incoming-call and video-call previews (`CallWindows.tsx`), Call forwarding, Ring groups and Audio conference (`CallingFeatures.tsx`), plus their state in `main.tsx`. Delete the code or give the screens a real place in the app. — done 2026-10-09 (#36): Call forwarding, Ring groups and Audio conference now open from a "Calling features" section in Settings; the incoming/video call demo windows are deleted (`CallIcon` moved to its own file, 30 demo-only translations removed).
- [x] **3. Set the Team room's opening focus on purpose.** The first button ("Notes") gets focus when the room opens, so keyboard users may see an outline there. Focus the Meeting tab or the Close button instead. — done 2026-10-09 (#36): focus now starts on the "Team room" title, with no outline.
- [x] **4. Arrow keys in the share menu.** It is marked as a menu, so ↑/↓ should move between items; today only Tab works. — done 2026-10-09 (#36): ↑/↓ wrap, Home/End jump, Tab and Escape close (Escape returns focus to the share button).

## Make the Team room more real

These run on your own device only; nothing is sent to other people.

- [x] **5. Real camera preview on your own tile.** Camera capture is already allowed by the app, so the Camera button can show your webcam instead of initials. — done 2026-10-09 (#37): Camera starts off; turning it on shows your live, mirrored video in your tile and on the stage. Added `NSCameraUsageDescription` to Info.plist.
- [x] **6. Real mic activity for you.** Light your "speaking" badge from the microphone level, and make Mute actually stop the mic. — done 2026-10-09 (#37): the mic starts muted; Unmute opens it and your speaking badge follows the real mic level; Mute releases it.
- [x] **7. Show your screen in your own tile while sharing**, so someone else can be on the stage while you still see what you share. — done 2026-10-09 (#37): putting someone else on stage keeps your share running and moves your screen into your tile; clicking your tile brings it back.

## Quality

- [x] **8. Tests for Voicemail and the Team room.** `frontend/tests/` covers call logic, the dialer, registration and recording waveforms (11 tests), but no screens. Start with:
  - Voicemail: the call button stays disabled until an account is registered.
  - Team room: Share screen stops capturing when you leave the room.
  — done 2026-10-09 (#38): the screens' rules moved into `src/mailbox.ts` and `src/roomMedia.ts` and are covered by 9 new tests (20 in total). The tests check those modules, not the rendered screens; screen-level tests would need a DOM test setup (e.g. happy-dom).
- [ ] **9. Test these in the real app:**
  - [ ] Voicemail call: dial *97, enter the PIN with the keypad, hang up.
  - [ ] Incoming call after the event-permission fix (#34): the call screen should appear without the half-second delay.
  - [x] Share screen with a real click, including the macOS Screen Recording prompt and a release build. — done 2026-12-21 (#249), in video meetings. The first permission grant needs an app restart.
  - [ ] Ring groups → Call group with a real ring group. A native test call to 2000 on 2026-10-10 got SIP 480 (nobody available), so the PBX needs a real group first.
  - [ ] Merge calls: call your phone (1001), Add call to a second phone, Merge, check all three hear each other, then hang up one side and check the other stays.
  - [ ] Team room camera and mic: macOS asks once for each, your video appears, the speaking badge follows your voice, and Mute/Camera off release the devices. (The Team room preview left the meeting flow; check this in a video meeting. Video and sound were confirmed 2026-12-20, #237; the permission prompts, speaking badge and device release were not.)

## Housekeeping

- [x] **10. Remove or archive the nested `yeyofone-desktop/.git`.** It is an older, separate repo (remote `pascalkknde2/yeyofone-desktop`) with its own uncommitted changes, while the `yeyofone-mobile` repo already tracks these files. Easy to commit to the wrong repo by mistake. — done 2026-10-10: it had no unpushed commits or stashes (HEAD = origin/main `301dacc`), so its `.git` was moved out to `~/yeyofone-desktop-nested-git-backup-2026-10-10`. To restore: move that folder back to `yeyofone-desktop/.git`.
- [x] **11. Keep `account.md` and `ssh.md` out of git.** They are in the `yeyofone-mobile` root and have stayed uncommitted. If they hold account or SSH details, add them to `.gitignore`. — done 2026-10-09 (#39): both ignored and `account.md` untracked. Its earlier version is still in git history (`5bb8a94`, on GitHub) and one line looks like a credential, so rotate it if it is real.

## Calls

- [x] **12. Merge calls.** Add call, then Merge joins you and two other people in one call (native `yv_call_merge`, engine action `consult_merge`). — done 2026-10-10 (#41). Tested against the local SIP fixture; not yet tried with real phones (see item 9).
- [x] **13. Improve the in-call screen.** Dark look matching the call bar, bigger caller info, labelled main buttons (Mute, Keypad, Hold, Add call, More, Hang up), a two-calls view with Merge, and a conference view with per-person End. — done 2026-10-10 (#41).
- [x] **17. More call screen polish.** Dark calling (outgoing) and ringing (incoming) screens with a pulsing avatar and big labelled buttons; a "Call ended" summary with Call again / Close; keyboard shortcuts during a call (M mute, H hold, K keypad, digits send tones); a Muted badge. — done 2026-10-10 (#46).
- [x] **18. Call screen: recent numbers, hold time, copy number.** Recent numbers from call history as one-tap buttons in the dialer and suggestions in Add call / Transfer; "On hold · 01:20" on the call screen and bar; a Copy number button with "Copied" feedback. — done 2026-10-10 (#47).
- [x] **14. Rebuild the iOS framework** with `yeyofone-ios/tools/build-pjsip-ios.sh --bridge-only` so iOS also gets the shared bridge's new merge function (the change is additive; nothing in iOS uses it yet). — done 2026-10-11 (#52), rebuilt with the call handoff bridge functions.
- [x] **19. Call handoff between the Mac, iPhone and Android, in every direction.** A call on one device shows "Continue call on this device?" on the account's other devices; one tap moves it there with an INVITE carrying Replaces, and the other party notices nothing. Needs `multiple-registrations` on the PBX. — done 2026-10-11 (#52).
- [x] **23. Encrypted calls: TLS signalling and SRTP media, tested on real devices.** iPhone 1008, Samsung A17 1001 and the desktop (1005) now place and answer calls over TLS 1.3 (port 5061) with SRTP (SDES, AES_256_CM_HMAC_SHA1_80) required; each call screen shows "Encrypted". Fixes: iOS dialled `sips:`, which PJSIP ends as soon as the PBX answers with a plain `sip:` Contact, so it now dials `sip:...;transport=tls`; the shared bridge (`native/bridge.cpp`) accepts that form and only rewrites real `sips:` targets. FusionPBX also offered plain RTP to the callee, so `pbx/enable-extension-srtp.sh` adds `rtp_secure_media=true` to an extension's dial string (dry run by default, `--apply`, `--rollback`; applied to 1001 and 1008 on 2026-12-19, backup in `/root/extension-srtp-backup/` on the PBX). `pbx/enable-global-srtp.sh` is the global alternative and is not used. Desktop checked with the headless `tls_call_fixture` and the rebuilt native bridge — done 2026-12-19 (#220).
- [x] **24. Encrypted calls on the desktop window.** The saved 1005 account is now TLS on 5061 with Require SRTP, and `enable-extension-srtp.sh --apply 1005` was run on the PBX (backup `/root/extension-srtp-backup/20261219-155626/`). Placing a call to 1001 and answering one from the installed app both work and show "Encrypted". Fixed on the way: incoming calls showed no badge and the raw account id — done 2026-12-19 (#225).
- [ ] **25. Give extension 1005 a longer SIP password.** It is 7 characters and the account accepts TLS logins. Change it in FusionPBX, then enter the new one in every app that uses 1005.

## AI assistant

- [ ] **20. AI call notes (phase 1).** Recordings are transcribed on the Mac with local Whisper and split into "You" and "Caller" (the bridge now also writes `.you.wav` and `.them.wav`). Claude writes a summary, action items, decisions, a follow-up draft and coaching. Call history gets AI notes and search over what was said. The new AI insights page shows mood, talk share, topics and coaching. Settings › AI assistant holds the Keychain key, model downloads, and automatic notes and recording. See `docs/ai-notes.md`. — implemented 2026-10-12. Still to do: a real recorded call end to end (the three-track recording isn't covered by the native fixture tests, because it runs without audio).
- [ ] **21. PBX add-on and voicemail transcripts (phase 2).** `pbx/yeyofone/api.php` (FusionPBX API-key login, permission-checked) lists live calls and the user's voicemails. The Voicemail page shows messages with Transcribe / AI notes. — implemented 2026-10-12. Still to do: install the add-on (`pbx/install-yeyofone-api.sh`), create an API key, and link extension 1005 to a FusionPBX user. Update 2026-12-22: meeting passes worked on the real PBX on 2026-12-20, so the add-on is installed and a keyed user with an extension exists (`meet1005`). Voicemail transcripts are still unverified, and the newer add-on actions need a reinstall.
- [ ] **22. Manager Listen / Whisper / Barge (phase 3).** A Live calls page that dials `*33<ext>`, keys in the eavesdrop PIN from the Keychain, and switches modes with DTMF 0 / 2 / 3. — implemented 2026-10-12. Still to do: a real test with two agents on a call.

## Appearance

- [x] **15. Dark and light mode.** Sun/Moon toggle in the top bar and Light / Dark / System in Settings → Appearance (Lucide icons); the choice is remembered and System follows the computer. Colours moved to tokens in `frontend/src/theme-colors.css` (light = original design, dark = computed and tuned). — done 2026-10-10 (#44).
- [x] **16. Dark mode for the Team room's side panel** (Chat / Participants), which stays white; the rest of the room is already dark. — done 2026-10-10 (#45): the panel, Notes view, shared agenda, share menu and error banner use room colour variables with dark values; light mode is pixel-identical.

## Bigger projects (plan first)

- [ ] **Real video calls and screen sharing over SIP.** The native PJSIP build is audio-only today; needs video enabled and a screen-capture video source.
- [x] **A real conference backend** (for example a WebRTC media server such as LiveKit, plus signalling and accounts), so others in the Team room actually see and hear you. — done 2026-12-20 (#237), LiveKit on the PBX; see `../MEETINGS.md`.
- [ ] **22. Voicemail, ring groups, queues, fax, monitoring (phase 3).** Built 2026-12-16 on the add-on: voicemail mark heard/unheard and delete; a Phone system page with ring groups (list, enable/disable), call queues (agents, callers waiting, own agent status) and fax (received/sent files, download); live calls and Listen/Whisper/Barge already existed. Still to do: reinstall the add-on (`pbx/install-yeyofone-api.sh`), test each against the PBX (it has no ring groups, queues or fax boxes yet), create/edit forms, send fax, and French/Spanish/German strings. Hot desk built 2026-12-16 as "sign in at a desk": it uses FusionPBX follow-me (the extension also rings a desk number); add-on actions `hot_desk`, `hot_desk_sign_in`, `hot_desk_sign_out`, a Hot desk tab on desktop, Android and iOS. Still to do: reinstall the add-on and try it against the PBX. Since then: ring-group editing (#258), meeting scheduling (#253) and the invitation link page (#260) also wait on that reinstall.

## Suggested order

Do 1–4 together as one small cleanup PR, then 5–7 to make the Team room work for real on your own device.
