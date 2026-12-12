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

## Verification

Implemented 5 December 2026. The staging-relay and real-call checks are outstanding.

**iOS** now uses the same relay contract as Android's `ForwardingClient`: `GET/PUT /v1/accounts/{account}/forwarding` with a bearer token. See [CallForwarding.swift](../../../yeyofone-ios/Yeyofone/Yeyofone/Model/CallForwarding.swift).

- **Credential.** Account Details has a new Relay credential section to import, replace or remove the operator-issued device credential (`issue-credential --role device`). Validation follows Android's `PushCredential`: the role must be `device`, the token at least 16 characters, identifiers must pass the relay rules, and the credential's account must match the SIP username. The credential is stored in the Keychain (`com.yeyofone.app.relay-credential`, this device only). It is removed when the account is deleted.
- **Relay URL.** It comes from the `PUSH_RELAY_URL` build setting, through `YFPushRelayURL` in Info.plist. For example: `xcodebuild … PUSH_RELAY_URL=https://relay.example`. Only HTTPS is accepted and redirects are refused. When the setting is empty (the default), forwarding shows "not available in this build". This matches Android's `pushRelayUrl`.
- **Confirmed state.** The in-memory `forwardingDestination` is gone. `AppStore.forwarding` is stored per account and written only from relay responses. It is cleared on 401/403/404 and kept when the relay can't be reached. It is refreshed when the forwarding page or Account Details opens, after a credential import, and whenever the app returns to the foreground.
- **Screens.** Forwarding is per account, from Account Details, and from Settings › Incoming Calls for the first account. The Home banner shows only a confirmed forwarding number. The page says what the phone system confirmed. Save waits for the relay and shows a distinct message for each failure: invalid number, not set up, credential rejected, account unknown to the relay, relay unreachable (with Retry-After when sent). Forwarding numbers are not logged.

**Android** already used the relay. Its forwarding page now shows a separate message for not set up, credential rejected and account unknown to the relay, instead of one generic "Couldn't save". Its page note now says forwarding works with the app closed. Messages are translated for de, es, fr and en-GB.

**Checks run**

- `swiftc Yeyofone/Yeyofone/Model/CallForwarding.swift tests/CallForwardingTests.swift` passed (see [CallForwardingTests.swift](../../../yeyofone-ios/tests/CallForwardingTests.swift)). It covers credential validation, endpoint building (HTTPS only, encoding, an unexpanded build setting), PUT bodies with a null destination, response mapping (200/400/401/403/404/429 with Retry-After, malformed body, no response), destination rules, and that nothing is sent without a credential.
- `xcodebuild` for the Yeyofone scheme succeeded on the iPhone 15 Pro simulator (iOS 17.0), with and without `PUSH_RELAY_URL`. A simulator screenshot confirmed the Incoming Calls page.
- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` passed: 82 tests.

**Contract check against the relay's code (6 December 2026)**

No relay is deployed, so the clients were checked against the relay source (`~/IdeaProjects/yeyofone-push-relay`, `GET/PUT /v1/accounts/<account>/forwarding`), using its own Flask test harness with an in-memory FusionPBX stand-in:
- The relay's 23 forwarding tests pass.
- A replay of the exact bytes the clients send, in a scratch copy of its tests (the relay repo is untouched), passes 10 of 10:
  - the iOS body (`{"destination":"+447700900010","enabled":true}`, sorted keys) and its disable form with `"destination":null`;
  - the Android body (`{"enabled":true,"destination":"400"}`) and its disable form;
  - star and hash codes (`*72`, `#21#`);
  - the GET shape: exactly `{"enabled","destination"}`, as the clients parse it;
  - another account's credential: 403.
- **Mismatch found and fixed:** the relay accepts destinations of `[0-9*#+]{1,32}` only, because the value goes into the PBX dialplan. Both apps' validators also accepted the DTMF letters A–D, so "12A" passed the app and got a 400 from the relay. Both validators now match the relay (iOS `ForwardingRelay.isValidDestination`; Android `AccountValidator.isValidPhoneDestination`, which only the forwarding screen uses; the voicemail-number pattern is unchanged). Tests added on both.
- When the relay has no FusionPBX settings it answers 503 `forwarding_unavailable`; both clients show their generic "couldn't reach your phone system, try again" message for that.

**What a real check needs from you**
1. A relay reachable over **HTTPS** (the clients refuse anything else), configured with `fusionpbx_dsn`, `fusionpbx_domain` and the cache-invalidation SSH settings. Without them every forwarding call is a 503.
2. A **device credential** for the test account, from the relay's `issue-credential --role device`, scoped to that extension.
3. Builds with the relay URL: Android `-PpushRelayUrl=https://…`, iOS `PUSH_RELAY_URL=https://…`.
4. A **PBX change** (writing forwarding for one test extension). You run PBX writes yourself. Back up and note the extension's current forwarding first, as the relay's rollout checklist says.

Then the acceptance run: set forwarding from the app, close the app, call the extension from a third phone and confirm it rings the forwarding number; turn forwarding off and confirm the original phone rings again.

**Outstanding**

- Build both apps with the staging `PUSH_RELAY_URL` and import a device credential for each test account.
- Set forwarding, force-quit the app, and call the account from a third endpoint. The call should reach the forwarding number.
- Turn forwarding off and call again. The original phone should ring.
- Check a revoked credential (401) and an unknown account (404) against the relay.
- Naming: iOS calls it the "relay credential" because iOS push wake-up doesn't exist yet (M04). Android calls it the "push credential". Align the wording when M04 lands.
