# M18 Mobile CI

**Scope** — Android + iOS. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#suggested-delivery-order) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Add mobile build and deterministic test checks to CI. Keep device/PBX outcomes separately recorded. Demonstrate the jobs on the current tree and record which device checks require staging.

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M18 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Implemented 5 December 2026. The first GitHub-hosted run is outstanding.

[mobile-ci.yml](../../../.github/workflows/mobile-ci.yml) runs on pull requests and on pushes to `main` that touch `yeyofone-android/`, `yeyofone-ios/` or the workflow itself. It can also be started manually. Its jobs need no device, network service or PBX.

**Android** (`ubuntu-24.04`, Temurin JDK 17, Gradle cache): `./gradlew test :app:assembleDebug :app:assembleRelease`. The release APK is unsigned, which still exercises R8 and the PJSUA2 keep rules. Test reports are uploaded when the job fails. The PJSIP native libraries and `google-services.json` are committed, so no build secrets are needed.

**iOS** (`macos-26`, Xcode 26):
- [scripts/run-unit-tests.sh](../../../yeyofone-ios/scripts/run-unit-tests.sh) compiles and runs every Swift regression check in `yeyofone-ios/tests`. Each test file names its sources in a `// Run with swiftc …` line. The two files that had no such line now do.
- `xcodebuild build-for-testing` (Debug) builds the app and the UI-test bundle. `xcodebuild build` (Release) builds the release configuration. Both target `generic/platform=iOS Simulator` with signing off.
- A shared `Yeyofone` scheme is now committed. Before this, xcodebuild generated one on the fly, which isn't reliable on a clean checkout.

**Demonstrated locally on this tree**
- `scripts/run-unit-tests.sh` ran all 6 suites and exited 0. It exits 1 with a GitHub error annotation in each failure case: a failing `precondition`, a compile error, and a test file with no run line. Each case was tried with a temporary file, removed afterwards.
- The iOS `build-for-testing` (Debug) and Release build commands from the workflow both succeeded with Xcode 26.4.1.
- Android: `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:compileReleaseKotlin` and `:core:calling:testDebugUnitTest` passed earlier the same day. The full workflow command, including the R8 `assembleRelease`, was stopped locally when the Mac ran low on memory. It has not completed yet.

**Kept out of CI (separate gates).** These checks need devices or services. Record their results in each task's Verification section.

| Gate | Needs | Tasks |
|---|---|---|
| Live SIP and conference UI suites (`YeyofoneUITests`) | Staging PBX account (`TEST_RUNNER_YF_SIP_*`) and a peer extension | M01–M03, M19 |
| Incoming-call preferences after restart | Two phones and a PBX | M06 |
| Forwarding with the app closed | Staging push relay URL, a device credential, and a third endpoint | M07 |
| Recording both sides, then relaunch and play | Release build on a physical phone and a second endpoint | M10 |
| Push wake after process reclamation | Physical phones; FCM/APNs; relay; PBX retry | M04, M05 |
| Network changes during a call | Physical phones on Wi-Fi and cellular | M08 |

**GitHub-hosted runs (5 December 2026).** Both jobs passed on [#121](https://github.com/pascalkknde2/yeyofone-mobile/pull/121) (run 47563967306), [#122](https://github.com/pascalkknde2/yeyofone-mobile/pull/122) (run 47563972759) and [#125](https://github.com/pascalkknde2/yeyofone-mobile/pull/125) (run 47568756538). That covers the `macos-26` image and the R8 release build. #125 included a rebuilt iOS framework.

**Remaining repository setting:** make "Mobile CI" a required check on `main` in the branch protection rules.
