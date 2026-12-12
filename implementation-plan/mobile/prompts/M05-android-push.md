# M05 Android incoming calls after process reclamation

**Scope** — Android + relay. Read the [mobile audit](../MOBILE-IMPLEMENTATION-AUDIT.md#voice-mvp-gaps) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Exercise the existing wake flow before changing it. Correlate the FCM event, registration and INVITE, and fix the first reproducible failure.

## Finding and acceptance criteria

FCM reception and per-account relay registration exist. Success depends on the release relay URL, device credential, FCM sender and PBX retry/fork after wake. Deployment state is unverified. Exercise the documented process-reclamation scenario on a physical device using the intended release configuration. Capture wake, registration, retried INVITE and two-way audio. Repeat after token rotation. Record user force-stop separately.

## Source entry points

- [killed-process-push-wake.md](../../../yeyofone-android/docs/killed-process-push-wake.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update M05 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
