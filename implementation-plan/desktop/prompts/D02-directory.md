# D02 Contacts, operators and presence

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Choose directory and presence sources. Connect search and dialing to real entries, and show an unavailable state where the server cannot provide operator or queue status.

## Finding and acceptance criteria

The directory uses a fixed list with generated phone numbers, email addresses and group memberships. Operator status and queue counts are sample data. The notification bell displays an informational notice. Connecting a SIP account does not populate these views. Choose local contacts or a PBX directory as the source of names and numbers. Add presence and queue events only when the server supplies them. Verify that a changed contact, offline operator and empty queue are represented accurately after reconnecting.

## Source entry points

- [main.tsx](../../../yeyofone-desktop/frontend/src/main.tsx)
- [api.php](../../../yeyofone-desktop/pbx/yeyofone/api.php)

## Handoff

Record the options, recommendation and outstanding product decision. A deferred feature stays deferred. Once scope is agreed, implement the selected behavior and verify its acceptance checks. Update D02 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Decision and verification (local contacts)

18 December 2026. Decision: local contacts first. A phone system directory and presence are a later step.

What changed in the shipping app (the sample directory stays only in a development build, behind the sample workspace switch):
- Contacts is now a real page: add, edit, delete (with a second click to confirm), search and one-click Call, which opens the dialer with the number. The top search box filters it by name, number (with or without spaces), email or note. A new profile shows "No contacts yet", never sample people.
- Contacts are kept on this computer only, in the app's local storage, and the page says so. A save that fails (storage full or blocked) is shown as an alert. Damaged saved data gives an empty list, never an error.
- Operators no longer shows invented people. It says operator status and queue counts come from the phone system, which does not provide them to this app yet.
- Text is translated into French, Spanish and German.

| Check | Result |
|---|---|
| Rules | 10 tests: name and number checks, trimming and sorting, invalid entries change nothing, a changed contact replaces the old one and keeps its id, delete, search (name, number with and without spacing, email, note), the dialer gets the number without punctuation, a saved list reads back changed, damaged and duplicate saved entries are skipped, a failing store is reported. |
| Page | 6 rendered-page tests: empty profile shows no sample people, a contact shows Call, Edit and Delete, search with and without a match, a failed save alert, the operators message, translations. |
| Whole frontend | Typecheck clean; 101 tests pass. |

Not done or not verified:
- The page was not clicked through in a running window (add, edit, delete and Call were tested as rules and rendered pages, not as clicks), and the dialer opening with the number was not seen.
- No PBX directory, no presence (who is online) and no queue counts. These need a new action in the PBX add-on, installed on the phone system by the owner.
- Contacts are not shared between computers and are not backed up; clearing the app's local data removes them.
- Incoming-call and history screens do not yet show a contact's name for a known number.
