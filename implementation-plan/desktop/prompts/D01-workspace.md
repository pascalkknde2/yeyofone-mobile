# D01 Overview, Statistics and search

**Scope** — Desktop UI. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Fix the production start page and boundaries between sample and real data. Route recording actions to native history and test empty and populated profiles.

## Finding and acceptance criteria

The app opens on Overview. People, recording rows, team totals and chart trends come from constants. The period selector uses fixed dates and scales sample counts. Search filters sample records. The global design-preview banner is development-only. For the next release, open on real Call history or show an explicit demo workspace. Populate personal metrics from native history and team metrics from an authorized PBX data source. A new profile should show an empty state. A completed call should appear once and affect the correct reporting period.

## Source entry points

- [main.tsx](../../../yeyofone-desktop/frontend/src/main.tsx)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update D01 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.
