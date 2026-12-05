# M04 iOS incoming calls after suspension or process reclamation

**Scope** — iOS + relay. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Implement token enrolment and CallKit reconciliation around one stable call identity. Coordinate the PBX retry with the relay. Record the staging prerequisites.

## Finding and acceptance criteria

CallKit handles a call delivered to the running SIP engine. Foreground activation refreshes registrations. The mobile source has no PushKit token registration, VoIP push handler or APNs-to-CallKit wake flow. Implement device enrolment, token updates, server delivery, immediate CallKit reporting and reconciliation with the SIP INVITE. On a locked physical iPhone, test answer, cancellation, duplicate delivery and a delayed INVITE. Expect one call screen and one history entry.

## Source entry points

- [CallKitController.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Engine/CallKitController.swift)
- [RootView.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Screens/RootView.swift)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update M04 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
