# M17 IAX and WebRTC accounts

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Keep SIP creation reachable and remove or explicitly identify unsupported IAX and WebRTC choices in release navigation.

## Finding and acceptance criteria

The account selectors expose additional account types, while creation and registration implement SIP. Remove unsupported choices from production navigation or identify them as planned. Schedule another protocol only against a concrete provider and interoperability test.

## Source entry points

- [AccountsScreen.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/accounts/AccountsScreen.kt)
- [AccountScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/AccountScreens.swift)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M17 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Completed 5 December 2026.

**Before:** both account lists had SIP, IAX and WebRTC tabs. The IAX and WebRTC tabs only said "This account type is not supported yet", while their + button still opened the SIP editor.

**Now:** both apps list SIP accounts directly, without the tab bar. The + button and QR scan are always shown. Every other SIP path is unchanged: add, scan, open, enable and disable. The three Android strings that are no longer used were removed from every locale.

**Decision:** IAX or WebRTC returns only with a concrete provider and an interoperability test, as the assignment says. Nothing has been scheduled.

**Checks run**

- `xcodebuild` for the Yeyofone scheme succeeded in Debug and Release on the iPhone 15 Pro simulator (iOS 17.0).
- A simulator screenshot (`-YFScreen accounts`) shows the "SIP accounts" list with the scan and + buttons and no tabs.
- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` passed: 85 tests.
- The Android screen was checked by compiling only; no emulator screenshot was taken.
