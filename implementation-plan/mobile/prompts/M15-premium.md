# M15 Premium purchase and restore

**Scope** — Both mobile clients. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Define the paid entitlements and their lifecycle. Implement purchase and restore only for the agreed products, with test-store evidence.

## Finding and acceptance criteria

Premium pages describe benefits and display a disabled purchase action. There is no purchase or restore path from those pages. Confirm which features are paid before integrating store billing, persisted entitlements and restoration. Test purchase, reinstall/restore and expiration in store test environments. [Monetization plan](../../../MONETIZATION-PLAN.md)

## Source entry points

- [SettingsPages.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/settings/SettingsPages.kt)
- [SettingsPages.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsPages.swift)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M15 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
