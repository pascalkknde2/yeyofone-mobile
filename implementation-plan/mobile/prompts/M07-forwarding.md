# M07 Call forwarding

**Scope** — iOS + Android. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Replace local success on iOS with the relay-confirmed state. Reuse the Android contract and verify forwarding with the app closed.

## Finding and acceptance criteria

On iOS, Save assigns one in-memory `forwardingDestination`. The screen says the phone system saves it. Android has a per-account authenticated relay GET/PUT client and distinguishes configuration and server errors. Correct the iOS success text immediately. Use the relay contract and display the confirmed state per account. Set forwarding, close the app, call from a third endpoint, then disable forwarding and confirm the original phone rings again.

## Source entry points

- [SettingsScreens.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsScreens.swift)
- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)
- [ForwardingClient.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ForwardingClient.kt)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M07 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
