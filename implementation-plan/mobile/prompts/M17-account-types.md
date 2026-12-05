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
