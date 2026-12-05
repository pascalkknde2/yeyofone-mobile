# M10 Recording library

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Make recording capture and library access consistent in release builds and verify the saved file can be found and played after restart.

## Finding and acceptance criteria

Both clients can start native recording and have a local library. The Recording Calls settings entry opens an unavailable page in release builds. Align the in-call action and the library under one release decision. On a release build, record both legs, hang up, relaunch, find and play the file.

## Source entry points

- [SettingsScreen.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/settings/SettingsScreen.kt)
- [SettingsScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsScreens.swift)
- [Pjsua2EndpointBackend.kt](../../../yeyofone-android/core/voip-pjsip/src/main/kotlin/com/yeyofone/core/voip/pjsip/Pjsua2EndpointBackend.kt)
- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M10 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Implemented 5 December 2026. The device check on a release build is outstanding.

**Release decision (5 December 2026, product owner): ship recording in release builds.** Before this change, both apps already offered Record (and the AI assistant, which records) during calls in release builds. The library that lists the files was debug-only, so release users could record a call but not find it.

**Both clients**

- Settings › Recording Calls opens the library in every build. Its subtitle no longer advertises auto-record or format, which don't exist.
- The library lists, searches and plays recordings, and can now delete them after confirmation.
- During a call, playback and delete are disabled and a banner explains why: playback would take over call audio, and the file in use may still be recording. A call that starts during playback stops it.
- The library notes that recordings stay on the phone and that the other person isn't told.
- Titles drop the time stamp (`Noah-Anderson-20261205-171600` becomes "Noah Anderson"). Size is shown on each row.
- iOS now reports a failed playback or delete instead of failing silently, and the storage bar is filled in.
- iOS file naming and listing moved to [SavedRecording.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/SavedRecording.swift). `AppStore.setRecording` uses it.
- Release builds of iOS failed before this change: the `#Preview` in `ContentView.swift` called the debug-only `openForDebugging`. The previews are now wrapped in `#if DEBUG`.

**Checks run**

- `swiftc Yeyofone/Yeyofone/Model/SavedRecording.swift tests/SavedRecordingTests.swift` passed (see [SavedRecordingTests.swift](../../../yeyofone-ios/tests/SavedRecordingTests.swift)). It covers titles, file names, a fresh listing (newest first, playable files only) and delete.
- `xcodebuild` for the Yeyofone scheme succeeded in the Debug and Release configurations on the iPhone 15 Pro simulator (iOS 17.0).
- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:compileReleaseKotlin` passed: 85 unit tests, including the new `RecordingTitleTest`.

**Android release-build check (5 December 2026)**

Samsung A17 `RZGL61GDE2X`, Android 17, extension 1001. Release variant of `34e8be1` (R8, not debuggable), signed with the local debug key. Your iPhone (1008) called it.

| Step | Observed |
|---|---|
| Answer and record | Answered at 21:57:48. More options › Record at 21:58:04; the row changed to "Stop recording · This call is being recorded". |
| Hang up while recording | You hung up at 21:58:33 with recording still on. Ending the call stopped and saved the file. |
| Relaunch | `am force-stop com.yeyofone.app`, then launched again (new process 15132). |
| Find | Settings › Call Settings › "Recording Calls · Saved recordings, Storage" listed "Dany Kankonde · 00:28 · 0 minutes ago · 880 KB" first of 3 recordings. The privacy note and storage line were shown. |
| Play | Tapping play switched to pause, and the system media player for the app reported state started. |
| Both sides audible | Confirmed by you by ear: both voices are heard on the playback. |

**Found and fixed:** on this phone's width, the size on each row wrapped one character per line ("88 / 0 / K / B"), squeezed by the new delete button. The relative time now truncates and the size stays on one line. Verified on the Samsung with a debug build: "00:28 · 2 minut… · 880 KB". The recordings also survived that app update.

**iOS release-build check (5 December 2026)**

iPhone 13 Pro Max on iOS 26.6.2, extension 1008. Release configuration of `719a646`, signed with your free Personal Team and installed with `devicectl`. The Samsung (1001) answered.

| Step | Observed |
|---|---|
| First attempt | The call connected for 65 s, but no recording was made: `Documents` stayed empty, so recording never started. The cause wasn't established; the retry worked. |
| Record and hang up | You tapped Record at 22:08:21 and hung up at 22:09:01 with recording on. The engine wrote `Pascal-kankonde-20261205-220821.wav` (mixed), plus `.you.wav` and `.them.wav`. |
| Both sides captured | Copied off with `devicectl device copy from` and measured (34.3 s, 16 kHz mono). Mixed: 19 of 35 s at speech level, peak 30683. `.them`: 15 s, peak 29944. `.you` (iPhone mic): 4 s, peak 7071. Both sides are present; the iPhone microphone side is noticeably quieter. |
| Find after relaunch | Settings › Recording Calls showed one entry for the call, 00:34, after the fix below. |
| Play | You confirmed by ear that both voices are heard. |

**Found and fixed:** the shared bridge writes `<name>.you.wav` and `<name>.them.wav` next to each recording, for call notes. The iOS library listed every `.wav`, so one call showed three times. The side entries kept their timestamp in the title, and deleting the mixed file left the side files behind.
- **Fix:** `SavedRecording` now hides the side files, counts them in the recording's size, and deletes them with it. Covered by `SavedRecordingTests`; verified on the iPhone (one entry).
- **Android:** writes only the mixed file, so it isn't affected.

**Follow-ups (not blocking M10)**
- The iPhone microphone level on recordings is low compared with the far side.
- The first-attempt failure to start recording wasn't reproduced.
- Delete the file.
- During a call, confirm playback and delete are blocked.
