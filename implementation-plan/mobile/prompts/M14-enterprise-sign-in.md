# M14 Enterprise sign-in and provisioning

**Scope** — Both mobile clients + identity service. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#other-visible-or-planned-features) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Review the linked backend proposal and agree on the discovery, authentication and profile contract before implementing managed enrolment.

## Finding and acceptance criteria

Both enterprise pages explain managed sign-in and offer manual SIP setup. The mobile flow lacks work-account discovery, authentication and applying a returned account profile. Reuse the existing backend proposal as a contract to validate with the service owner. Test first sign-in, cancellation, expiration and removal of a managed account. [Backend proposal](../../../ENTERPRISE-SIGN-IN-BACKEND-PROMPT.md)

## Source entry points

- [SettingsPages.kt](../../../yeyofone-android/app/src/main/kotlin/com/yeyofone/app/ui/settings/SettingsPages.kt)
- [SettingsPages.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/SettingsPages.swift)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update M14 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
