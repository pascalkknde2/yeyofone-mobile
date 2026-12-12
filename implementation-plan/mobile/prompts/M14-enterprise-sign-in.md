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

## Verification

**Status (6 December 2026): contract reviewed; no sign-in code written.** The proposal needs an identity-service owner, a staging URL and a test tenant, and none exists yet. Nothing here can be exercised on a device until they do, so the client work stays deferred and the acceptance checks (first sign-in, cancellation, expiry, removal) are untested.

**What the apps do today:** both enterprise pages already say "Work-account sign-in isn't available yet" and offer manual SIP setup. Removed the "New" badge from the Settings entry on both platforms, since it advertised a feature that isn't there.

**Client readiness against the proposal**

| Needed by the contract | Today |
|---|---|
| Redirect `com.yeyofone.app.Yeyofone://enterprise/callback` (iOS), `com.yeyofone.app://enterprise/callback` (Android) | Bundle id and application id match, but neither app registers a URL scheme or handles a callback. |
| Browser sign-in with PKCE and `state` | No PKCE helper, no `ASWebAuthenticationSession` / Custom Tabs flow, no HTTP client for the service. |
| Store access and refresh tokens | Possible with the existing secure stores (Keychain `PasswordStore`, Android Keystore-backed storage); not wired. |
| Apply `sip_account` | The account model has every field except the managed-account marker (tenant, device id, "managed" so it can't be edited). `srtp_required` maps onto the existing "require SRTP, TLS only" policy. `sips:…;transport=tls` registrar URIs already validate. |
| Device list and revoke | No screen. |
| `ENTERPRISE_API_BASE_URL` | Not in either build. The push relay's `PUSH_RELAY_URL` build setting is the pattern to copy. |

**Problems found in the contract (to settle with the service owner)**
1. **Per-device SIP credentials may not be possible on this PBX.** FreeSWITCH/FusionPBX gives an extension one password, and this PBX deliberately allows several registrations on one extension (call handoff, text chat and call forwarding are all keyed by extension). A separate `auth_username` per device usually means a separate extension. Decide: one credential per user extension (rotate it on revocation; revocation then affects all that user's devices) or per-device sub-extensions (and accept that handoff, chat and forwarding then work per sub-extension). Until then "revocation prevents future registration" can't be promised for a single device.
2. **Push relay enrolment is a second, unconnected step.** M05/M07 need a relay device credential issued by an operator. The `exchange` response should include it (`relay: {url, credential}`), or enrolment ends with an account that registers but never wakes for calls or forwards.
3. **Expiry and removal have no signal.** Nothing tells the app that an organisation disabled the person; it would loop on SIP 401/403. Define what `me` / `refresh` return then, and what the app shows ("Sign in again", never silently keep the password).
4. **Custom URL schemes can be intercepted on Android.** The proposal says to prefer verified App Links once an HTTPS domain exists; make that a requirement for release, and use `ASWebAuthenticationSession` on iOS (which binds the callback scheme).
5. **Anti-enumeration versus a useful error.** Unknown or ineligible emails get the same `start` response, so the only failure the user sees is in the browser or the callback. Specify the generic `error=` value and the app's message.
6. **Capabilities.** Add a way for the service to learn what each platform supports (TLS/TCP/UDP, SRTP, ICE) before issuing config, as the proposal itself requires an `unsupported_sip_configuration` outcome.
7. **Stable `account_id`** is a string; the iOS account id is a `UUID` and Android uses its own ids, so the managed marker needs the service's id stored beside the local one.

**Outstanding product decisions:** who owns and hosts the identity service; the credential model (item 1); whether enterprise is in the next release at all (the tracker lists it as an enterprise-pilot priority).

**When unblocked, the client work is:** URL scheme and callback handling, PKCE + browser flow, token storage and refresh, managed-account marker and read-only editor, device list/revoke and sign-out, expiry handling, base-URL build setting, and the four acceptance checks on both platforms.
