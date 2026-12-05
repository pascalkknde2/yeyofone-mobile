# D11 Manager monitoring and provider interoperability

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#integration-and-release-work) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Verify provider transfer, handoff, merge and authorized monitoring using test endpoints. Record what each participant hears in each mode and after one participant leaves.

## Finding and acceptance criteria

Live Calls, Listen/Whisper/Barge, transfers and audio merge have client code. Deployment, dialplan permissions and real audio behavior are external dependencies. Use consenting test participants to verify which parties hear each mode, both transfer outcomes and a three-party call after one participant leaves. Record the provider and build tested. [Desktop TODO](../../../yeyofone-desktop/TODO.md)

## Source entry points

- [LiveCalls.tsx](../../../yeyofone-desktop/frontend/src/LiveCalls.tsx)
- [SETUP-AND-TEST-AI-PBX.md](../../../yeyofone-desktop/docs/SETUP-AND-TEST-AI-PBX.md)

## Handoff

Capture the baseline first. Where a required device, account or service is unavailable, record the exact prerequisite and the checks still pending. Update D11 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
