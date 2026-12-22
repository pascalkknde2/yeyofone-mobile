# D06 Forwarding, ring groups and hosted audio rooms

**Scope** — Desktop + PBX. Read the [desktop audit](../DESKTOP-IMPLEMENTATION-AUDIT.md#confirmed-gaps-and-partial-implementations) and the [tracker](../../TRACKER.md) before starting.

## Assignment

Deliver a confirmed forwarding read/write path first. Keep group administration and hosted conference controls visibly scoped until their PBX contracts and permissions exist.

## Finding and acceptance criteria

Settings saves a routing preview into React state. Forwarding has no PBX read/write. “Call group” can dial an existing group extension, while membership edits stay local. “Join audio preview” simulates participants and host controls. Native three-way merge already mixes real calls. Implement forwarding first using a permission-checked PBX contract. Confirm it persists across restart and still routes when the desktop is closed. Treat group administration and hosted rooms as separate work. Verify group dialing against a populated group.

## Source entry points

- [CallingFeatures.tsx](../../../yeyofone-desktop/frontend/src/CallingFeatures.tsx)
- [main.tsx](../../../yeyofone-desktop/frontend/src/main.tsx)
- [calls.rs](../../../yeyofone-desktop/crates/voip/src/calls.rs)

## Handoff

Verify the current behavior first and preserve existing working paths. Implement through the normal release entry point and test the success and failure cases. Update D06 in the [tracker](../../TRACKER.md) with the outcome, commands or device evidence, and remaining work.

## Verification

**Forwarding (2026-12-18).** Settings › Call forwarding now opens Phone system › Forwarding, which reads and writes the PBX through two new add-on actions (`forwarding`, `forwarding_set`, FusionPBX `call_forward` permission, the user's own extensions only). The old preview dialog is gone.

Checked on the real PBX (84.247.130.32) with a throwaway user (`pbx/setup-forwarding-test-user.sh --apply`, linked to extension 1007 only, removed again with `--rollback`):

- `me` reports `forwarding: true`; `forwarding` lists only extension 1007.
- Refused: another user's extension (404), unknown rule, destination equal to the extension, destination with a space or `;`, ring time on a rule other than no-answer or outside 5–120 (400), and a wrong API key (redirect to login). Nothing changed after these.
- **Forward all, 1007 → 1006:** a call placed to 1007 from the PBX reached the softphone registered as 1006 (caller 1002), connected, and its audio was received. The FreeSWITCH log shows `forward_all_enabled=true`, `forward_all_destination=1006` and a bridge to `user/1006`. The desktop app was not involved.
- **Unreachable rule** (1007 has no phone registered): the call reached 1006 the same way.
- **All rules off:** the same call no longer reached 1006.
- **Ring time:** `no_answer` with 20 s is stored (`call_timeout=20`) and read back.
- The rules are in the PBX database, so they apply with the desktop closed. The FreeSWITCH service itself was not restarted.
- Cleanup confirmed: no test user, no link to 1007, no extension left forwarding, no test channels.

Test receiver: `call_waiting_fixture` with `YF_REQUIRE_SRTP=0` (a call the PBX starts itself offers plain audio, which the default encrypted-only receiver refuses).

Not done: the busy and no-answer rules were not exercised with a registered phone on the forwarded extension; the new tab was not looked at on screen; ring-group administration and hosted audio rooms stay out of scope until their PBX contracts exist (group dialing against a populated group still to verify).

**Ring-group editing (2026-12-21).** Phone system › Ring groups now has an Edit button (for people with the FusionPBX `ring_group_edit` permission) beside Enable/Disable. It changes how the group rings (simultaneous, sequence, enterprise, rollover, random) and replaces its list of destinations: number or extension, delay 0–300 s, ring time 5–300 s, on/off, up to 30, each number once. It is saved by a new add-on action, `ring_group_save`, then read back from the PBX.

Checked:

- `pbx/check-ring-groups.py` runs the real `api.php` in PHP against stand-ins for FusionPBX's database, session and permissions: 22 checks. They cover viewing without edit permission (refused), a good save, the stored delay, ring time and on/off, another domain's group untouched, the dialplan cache cleared, 13 kinds of bad input each refused with nothing changed, an emptied list, and a failed save leaving the old destinations in place (the new list goes in before the old one is deleted).
- Rust: the destination checks and the not-connected message (12 `pbx` tests); clippy clean. Frontend: typecheck, 139 tests (5 new for the editor's checks).

Not done: it was **not run against the real PBX** (the add-on must be reinstalled first with `pbx/install-yeyofone-api.sh`), so the table and column names, the temporary permissions FusionPBX's `save()` needs, and that a call actually rings the edited destinations are unproven. The editor was not looked at on screen. Creating and deleting groups, the group name, and the no-answer fallback are still not built; hosted audio rooms are still out of scope.
