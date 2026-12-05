# M01 iOS destination and account selection

**Scope** — iOS. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Preserve explicit hosts and ports through dialing, consultation and transfer. Use the account selected for that call throughout its lifetime.

## Finding and acceptance criteria

`AppStore.sipUri` discards the domain after `@` and supplies the local account domain and port. `callingAccount` picks the first enabled account with an engine token. Consult calls and transfers also use the account/destination helpers. Preserve an explicit SIP destination. Expand only bare extensions with the chosen account. Keep the originating account on subsequent call operations. With two accounts and the same extension on two PBXs, verify the actual destination of a dial, consultation and transfer.

## Source entry points

- [AppStore.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/AppStore.swift)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M01 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

Completed 3 December 2026. The iOS keypad allows outgoing account selection and SIP address entry. Outgoing, incoming and handoff sessions carry the native account token through subsequent call operations. A direct INVITE outside the selected account’s server, port or transport is rejected before requesting microphone access. The selected PBX can receive a blind-transfer target on another server via REFER.

- Built the Yeyofone scheme for the booted iPhone 15 Pro simulator (iOS 17.0).
- Ran the [Swift routing regression checks](../../../yeyofone-ios/tests/SipDestinationTests.swift), covering bare extensions, explicit addresses, ports, TCP, transfer targets and rejected input.
- Used an isolated simulator test bundle invoking the production AppStore and packaged native engine with two loopback SIP endpoints on ports 25471 (A) and 25472 (B). Both served extension 400. With B selected, an explicit dial to A was rejected locally. Dialing B produced an INVITE to `sip:400@127.0.0.1:25472`. After switching the outgoing selection to A, consulting bare extension 400 produced a second SIP dialog through B. The REFER on B carried `sip:400@127.0.0.1:25471` as its Refer-To target.
- This test exercised signaling. Production PBX transfer completion and physical-device audio were outside this routing check.
