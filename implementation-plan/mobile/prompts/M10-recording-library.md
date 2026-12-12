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
