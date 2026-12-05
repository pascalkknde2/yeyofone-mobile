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

## Client implementation and staging handoff

The app starts a main-queue PushKit registry during normal app initialization when the build supplies an HTTPS relay URL and a VoIP push environment. Enabled SIP accounts use their existing operator-issued device credential. An incoming wake requests a CallKit report before awaiting the relay or SIP registration. A matching INVITE takes over that call. Answering before the INVITE defers the SIP answer until the leg arrives. A cancellation, expired deadline, or decline while waiting ends the pending call. The stored incoming history ID also prevents a late duplicate INVITE from ringing again.

### Device binding and PBX retry contract

The following APNs binding endpoint is a **proposed addition** to the separate relay. Its existing device endpoint accepts an FCM token and its existing DELETE revokes the device credential. The iOS client uses a separate binding so forwarding and Android credentials can keep working.

| Operation | Request or behavior |
|---|---|
| Enrol or rotate | Authenticated `PUT /v1/devices/{device}/voip-token` with a JSON object containing `token` (hex), `account_id` (the app’s local account UUID), and `environment` (`development` or `production`). Return 204. Bind the account and tenant to the authenticated device credential. |
| Disable or invalidate | Authenticated `DELETE` on that same path removes only the APNs binding and returns 204. Support idempotent retries. Remove invalid tokens on APNs feedback and operator revocation. |
| Stage a call | The PBX/relay must persist the ringing event before sending APNs. Choose one UUID for the attempt and use its lowercase string as the relay call ID **and the SIP Call-ID on the device-facing INVITE**. Preserve it on retries. Subscribe to fresh registration before issuing the wake. Scope the registration and selected contact to the intended account/device. |
| Send the wake | Send a VoIP APNs request to the matching environment and bundle topic `com.yeyofone.app.Yeyofone.voip`, with `apns-push-type: voip` and `apns-expiration: 0`. Include `aps: {}` plus the fields below. Use a short ringing deadline, at most 120 seconds ahead. |
| Cancel or answer elsewhere | Commit the terminal state to the existing authenticated `GET /v1/calls/{call_id}` resource, abort the pending PBX retry, and CANCEL any outstanding SIP leg. The client polls state while waiting for the INVITE. Send VoIP pushes only for genuine incoming calls. |

Example APNs payload fields follow. Supply the actual enrolled account UUID and a fresh Unix-seconds expiry string at send time.

```json
{
  "aps": {},
  "schema": "1",
  "type": "incoming_call_wake",
  "account_id": "28F3657F-AAA0-48EB-8FBD-5E61B8CB3D89",
  "call_id": "011f8bbd-2cef-4ec4-988f-83149aa5e5d4",
  "expires_at": "<unix-seconds>"
}
```

### Verification and outstanding gates

- The standalone Swift tests cover account-scoped identity, duplicate delivery identity, stale and malformed payloads, authenticated enrolment, token rotation, invalidation, and cancellation state reads. The HTTP tests use a local URL protocol fixture. Run `scripts/run-unit-tests.sh` from `yeyofone-ios`.
- The default Debug simulator app and push-configured Release iPhone target compiled. The device build used signing disabled for this check. The default build had an empty VoIP environment, and the opt-in build resolved it to `development`.
- For a development-device build, use a push-capable App ID and matching provisioning profile. Set `CODE_SIGN_ENTITLEMENTS=../config/VoIPPush.entitlements`, `VOIP_PUSH_ENVIRONMENT=development` and `PUSH_RELAY_URL=https://<staging-relay>`. Use the production environment and corresponding entitlement for distribution. Verify the signed app’s `aps-environment` and import a relay credential for the enabled account.
- **Blocked on staging.** On 5 December 2026 the inspected relay implemented FCM delivery only. The cached profile for the current team and YeyoFone bundle lacked APNs, as did the previously signed device build. The APNs provider, device binding endpoint, PBX retry adapter, and a push-capable signed build must be available together for physical acceptance.
- On a locked iPhone, repeat after suspension and after OS process reclamation. Exercise ordinary answer and two-way audio, answer before the INVITE, duplicate delivery before and after the INVITE, decline/cancel before the INVITE, and expiry followed by a late INVITE. Check one system call and one history entry per attempt. Record user force-quit separately.

Apple describes the required CallKit report and push completion timing in [Responding to VoIP notifications from PushKit](https://developer.apple.com/documentation/pushkit/responding-to-voip-notifications-from-pushkit).
