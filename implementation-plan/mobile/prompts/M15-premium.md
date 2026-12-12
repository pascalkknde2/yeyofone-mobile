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

## Verification

**Status (6 December 2026): entitlements drafted for approval; no billing code and no page change.** Chosen with the product owner: define the paid line first.

**The finding that drives everything:** every feature on the Premium page is either already free or not built, so billing would have nothing to unlock today.

| Page says | Reality (apps today) |
|---|---|
| HD voice | G.722 wideband already ships to everyone (M09). |
| Unlimited recording, "backed up" | Recording is free in release builds (M10); there is no backup or cloud storage. |
| AI call notes | Android has on-device English notes; nothing is metered or server-side; iOS notes are separate. |
| Team video rooms | A preview with sample participants, now hidden from release (M12). The plan says not to sell it. |
| Priority support | A service, not an app feature. |

The Settings subtitle ("Unlock HD calls, unlimited recording & more") makes the same claims.

**Proposed entitlements (for approval)**
- **Free forever, including what already ships:** calling on any number of accounts, history, recording to the device, transfer/merge, forwarding, chat, voicemail dialing, on-device notes. Taking shipped features away from current users would break trust; grandfather rather than gate.
- **`pro` (subscription):** only things not built yet: recording backup/cloud storage, call-history sync across devices, call statistics. Nothing to enable until at least one exists.
- **`ai` (add-on, metered):** server transcription, summaries and voicemail-to-text. Needs a service and a cost model first.
- **Business/white-label/CRM:** sold to organisations on the web; delivered to the app through managed sign-in (M14), not an in-app purchase.

**Lifecycle (one rule set for both platforms)**
- States: none → trial (14 days) → active → billing retry/grace → expired; plus revoked (refund).
- The store receipt is the source of truth, verified by a server (App Store Server API / Google Play Developer API with real-time notifications). The app caches the result with an expiry date and never trusts a local flag alone.
- Restore: StoreKit `AppStore.sync()` / current entitlements on iOS; `queryPurchasesAsync` on Android; cross-platform needs a signed-in account (ties to M14).
- Lapse behaviour: server-side features (sync, backup, AI) stop; the user keeps everything already on the device. Recordings are never deleted because a plan ended.
- Prices come from the store product, not from strings in the app.

**Store set-up this needs (the user runs these)**
- Apple: paid Developer Program (also needed for PushKit, M04), agreements/tax/banking in App Store Connect, a subscription group and products, sandbox testers. A local StoreKit configuration file can test purchase flows in Xcode before that, but not restore on a real install or expiry on a device.
- Google: Play Console merchant profile, subscription products, licence testers, an internal-testing track.

**Acceptance when built (not run):** purchase, cancel, reinstall and restore, expiry (sandbox accelerated renewals), refund/revoke, offline use of the cached entitlement, and a free user seeing no change.

**Page copy to change once approved:** drop the benefit list and the "Free" plan row; say "Premium isn't available yet" without naming features; make the Settings subtitle neutral (for example "Plans and upcoming features").

**Outstanding product decisions:** approve or change the free/pro/ai boundary; in-app purchase versus web sales (Apple and Google take a share of in-app subscriptions); who runs the entitlement service; when the paid Apple account is bought.

## Decision update (6 December 2026)

The product owner will propose building the paid features first (recording backup, history sync, statistics, AI notes) and put them behind payment afterwards. So:
- **Billing, purchase and restore are deferred** until at least one paid feature exists and works; M15 is not started in code.
- The free/pro/ai boundary above stays a draft to be confirmed when those features are proposed.
- The Premium page copy stays as it is until the features are scheduled; the false-claims note above still applies to anything shipped before then.
