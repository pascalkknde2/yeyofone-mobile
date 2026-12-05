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
