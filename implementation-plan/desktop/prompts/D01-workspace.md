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

## Verification

17 December 2026. The release workspace no longer shows sample people, recordings or business numbers. Overview and Statistics are built from the native call history, and the sample workspace is available only in a development build.

| Check | Observed result |
|---|---|
| Starting point | Overview, Statistics and the profile card ran on built-in sample data: four people, ten recording rows, team totals, fixed dates ("04 July – 10 July") and counts scaled by the period. Search filtered the sample rows. |
| Overview | Real. Four numbers for the chosen period (calls, answered with the answer rate, missed, talk time with the average), a chart of calls per hour or per day, and the eight latest calls, filtered by the search box, with a link to Call history. Periods are today, this week, last week and this month, with the real dates in the selected language. |
| Statistics | Real. Incoming, outgoing, answer rate, average call, the same chart, and a per-account table (the real accounts replace the sample "teams"). |
| New profile | With no calls the page says so. With no account it asks for one and opens Settings; with an account it offers to make a call. No sample numbers appear (checked in a rendered test). |
| Counting rules | Only finished calls count, each once by id, in the local calendar period they started in; weeks run Monday to Sunday. A call still ringing or talking shows in the recent list as "In progress" and joins the totals when it ends. A call is answered if it connected; missed means an incoming call nobody answered (one you declined is not missed). Unit tests cover periods, a call near midnight, duplicates, in-progress calls, outcomes, hourly and daily buckets and per-account totals. |
| Real data | The history database on this computer holds 133 calls. For today, this week, last week and this month, the app's totals (calls, incoming, answered, talk time) equal an independent SQL count of the same file, which also serves as the check that the right period gets each call. |
| Profile and search | The profile card shows the real account (name and extension), or says to add one. The search box reads "Search calls" and filters the real recent calls; there are no operators to search. The logo now goes to Overview. |
| Sample data | The sample workspace is behind a switch in the development banner, off by default, and that banner exists only in development builds. The Contacts page still shows sample people and now says so on the page. |
| Regression checks | 67 frontend tests (including rendered pages for empty and populated profiles), the type check, formatting and the production build pass. |

Not done:
- Team metrics. No authorized phone system report is connected, so the Statistics page says so instead of showing numbers. This needs a decision on which PBX report to use.
- Contacts, operators and presence stay sample data; they belong to D02.
- The pages were not looked at in a running window (no screen capture from this session); rendered HTML was checked in tests.
- The app does not yet open on Call history; it opens on the real Overview.
