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

**Outstanding**

On a release build of each app on a physical phone:
- Call a second endpoint and tap Record. Speak on both ends, then hang up.
- Force-quit and relaunch the app, open Settings › Recording Calls, find the file and play it. Confirm both voices are audible.
- Delete the file.
- During a call, confirm playback and delete are blocked.
