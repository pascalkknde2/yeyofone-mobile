# YeyoFone implementation plan

Use the audits to understand the findings, then open a task from the [implementation tracker](TRACKER.md). Each task links to its implementation prompt, source evidence and acceptance checks. Status and ownership are maintained in the tracker.

| Platform | Findings | Assignments |
|---|---|---|
| Android and iOS | [Mobile audit](mobile/MOBILE-IMPLEMENTATION-AUDIT.md) | [Mobile tracker](TRACKER.md#mobile) · [Prompt files](mobile/prompts) |
| Desktop | [Desktop audit](desktop/DESKTOP-IMPLEMENTATION-AUDIT.md) | [Desktop tracker](TRACKER.md#desktop) · [Prompt files](desktop/prompts) |

## Suggested first assignments

- **Mobile** — Start with [iOS destination and account selection](mobile/prompts/M01-ios-dialing.md). The wrong host can route a call to a different person. Start push-delivery staging in parallel if the relay owner and test phones are available.
- **Desktop** — Start with [the production workspace](desktop/prompts/D01-workspace.md) and [native NAT settings](desktop/prompts/D03-nat.md). One affects the figures operators see, the other affects whether callers can hear each other.

## Shared work

Coordinate M02/M03 and D03/D04 before editing the shared PJSIP C bridge. Agree on the ABI once, update the Rust and Swift consumers, rebuild the iOS framework, and verify both clients. Coordinate M07/D06 on the forwarding contract and M12/D07 on remote meeting protocols if funded.

## Using a prompt

Give the implementer the linked prompt and repository checkout. Assign the tracker row when work starts. For a verification task, collect evidence on the existing implementation before opening a fix. A task requiring a physical device or service stays open until its acceptance check runs or the team records a decision to defer it.
