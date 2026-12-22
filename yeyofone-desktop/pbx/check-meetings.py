#!/usr/bin/env python3
"""Checks the add-on's colleague and scheduled-meeting actions, running the real api.php in a PHP container.

Needs Docker. Run from anywhere: yeyofone-desktop/pbx/check-meetings.py
FusionPBX itself is replaced by small stand-ins for its database, session and settings, so only the add-on's
own code is under test. Nothing is sent anywhere.
"""
import json, os, pathlib, shutil, subprocess, sys, tempfile, time

HERE = pathlib.Path(__file__).resolve().parent
IMAGE = "php:8.3-cli-alpine"

REQUIRE = r"""<?php
class permissions { static function new() { return new self; } function add(...$a) {} function delete(...$a) {} }
class cache { function delete(...$a) {} }
class event_socket { static function create() { return new self; } }
class settings {
	function __construct($a = []) {}
	function get($c, $s, $default = null) { return getenv('STORAGE') ?: $default; }
}
class database {
	static function new() { return new self; }
	function select($sql, $p = [], $mode = 'all') {
		$people = ['alice' => '1001', 'bob' => '1002', 'cy' => '1003'];
		if (strpos($sql, 'v_extension_users') !== false) {
			$ext = $people[$p['user_uuid']] ?? null;
			return $ext ? [['extension' => $ext]] : [];
		}
		if (strpos($sql, 'from v_extensions') !== false) {
			return [
				['extension' => '1001', 'effective_caller_id_name' => 'Alice Ames', 'description' => ''],
				['extension' => '1002', 'effective_caller_id_name' => '', 'description' => 'Bob Bell'],
				['extension' => '1003', 'effective_caller_id_name' => 'Cy Cole', 'description' => ''],
				['extension' => 'bad ext', 'effective_caller_id_name' => 'Nope', 'description' => ''],
			];
		}
		return [];
	}
}
function permission_exists($name) { return true; }
"""
CHECK_AUTH = r"""<?php
$_SESSION = ['domain_uuid' => 'd-1', 'domain_name' => 'example.test', 'user_uuid' => getenv('USER_UUID'), 'username' => getenv('USER_UUID')];
"""
PREPEND = r"""<?php
$_SERVER['REQUEST_METHOD'] = 'POST';
$_POST = json_decode(getenv('FORM'), true);
"""


def check(label, ok):
    print(("ok   " if ok else "FAIL ") + label)
    if not ok:
        check.failed = True


check.failed = False
work = pathlib.Path(tempfile.mkdtemp(prefix="meetings-check-"))
try:
    (work / "site/resources").mkdir(parents=True)
    (work / "site/app/yeyofone").mkdir(parents=True)
    (work / "site/resources/require.php").write_text(REQUIRE)
    (work / "site/resources/check_auth.php").write_text(CHECK_AUTH)
    (work / "prepend.php").write_text(PREPEND)
    shutil.copy(HERE / "yeyofone/api.php", work / "site/app/yeyofone/api.php")
    (work / "storage").mkdir()
    for path in [work, work / "site", work / "storage"]:
        os.chmod(path, 0o777)

    def call(user, **form):
        out = subprocess.run(
            ["docker", "run", "--rm", "--network", "none", "-w", "/site", "-e", f"USER_UUID={user}", "-e", "STORAGE=/storage",
             "-e", "FORM=" + json.dumps(form), "-v", f"{work}/site:/site", "-v", f"{work}/storage:/storage",
             "-v", f"{work}/prepend.php:/prepend.php:ro", IMAGE,
             "php", "-d", "auto_prepend_file=/prepend.php", "/site/app/yeyofone/api.php"],
            capture_output=True, text=True, timeout=120)
        try:
            return json.loads(out.stdout)["data"]
        except Exception:
            print("   unreadable reply:", out.stdout[:300], out.stderr[:300])
            return {"error": "unreadable"}

    soon = int(time.time()) + 3600
    good = dict(title="Weekly sync", room="weekly-sync-ab12", start=soon, invited="1002,1002,bad ext,1003", guests="tim@example.org,not-an-email,a b@c.co")

    check("someone with no extension cannot list colleagues", call("nobody", action="colleagues") == {"error": "permission"})
    people = call("alice", action="colleagues")
    check("colleagues list the others with their names", people == [{"extension": "1002", "name": "Bob Bell"}, {"extension": "1003", "name": "Cy Cole"}])
    check("someone with no extension cannot save", call("nobody", action="meeting_save", **good) == {"error": "permission"})

    saved = call("alice", action="meeting_save", **good)
    check("a meeting is saved with an id", isinstance(saved.get("id"), str) and len(saved["id"]) == 16)
    check("invitees are cleaned and de-duplicated", saved.get("invited") == ["1002", "1003"])
    check("bad email addresses are dropped", saved.get("guests") == ["tim@example.org"])
    check("the reply does not leak the host's user id", "hostUser" not in saved and saved.get("hostExtension") == "1001")

    for label, change in [("an empty title", dict(title="  ")), ("a bad room name", dict(room="-x")),
                          ("a negative time", dict(start=-5)), ("a time years away", dict(start=soon + 400 * 86400)),
                          ("a malformed id", dict(id="zzz"))]:
        check(f"{label} is refused", call("alice", action="meeting_save", **{**good, **change}) == {"error": "invalid_meeting"})

    mine = call("alice", action="meetings")
    check("the host sees it as theirs", len(mine) == 1 and mine[0]["mine"] is True and "hostUser" not in mine[0])
    theirs = call("bob", action="meetings")
    check("an invited colleague sees it, not as theirs", len(theirs) == 1 and theirs[0]["mine"] is False and theirs[0]["host"] == "alice")
    call("alice", action="meeting_save", **{**good, "room": "other-room", "invited": "1002"})
    check("a colleague left out does not see that meeting", [m["room"] for m in call("cy", action="meetings")] == ["weekly-sync-ab12"])
    check("an invited colleague sees both", len(call("bob", action="meetings")) == 2)

    check("an invitee cannot change it", call("bob", action="meeting_save", **{**good, "id": saved["id"], "title": "Hijack"}) == {"error": "permission"})
    check("an invitee cannot delete it", call("bob", action="meeting_delete", id=saved["id"]) == {"error": "permission"})
    edited = call("alice", action="meeting_save", **{**good, "id": saved["id"], "title": "Renamed"})
    check("the host can change it, keeping its id", edited.get("id") == saved["id"] and edited.get("title") == "Renamed")
    check("a change does not add a second copy", len([m for m in call("alice", action="meetings") if m["id"] == saved["id"]]) == 1)

    many = call("alice", action="meeting_save", **{**good, "room": "crowd", "invited": ",".join(str(2000 + i) for i in range(50))})
    check("at most 30 colleagues are kept", len(many.get("invited", [])) == 30)

    check("the host can delete it", call("alice", action="meeting_delete", id=saved["id"]) == {"deleted": saved["id"]})
    check("it is gone for everyone", all(m["id"] != saved["id"] for m in call("bob", action="meetings")))
    check("deleting it again is refused", call("alice", action="meeting_delete", id=saved["id"]) == {"error": "permission"})
    check("a malformed id cannot be deleted", call("alice", action="meeting_delete", id="../../etc") == {"error": "invalid_meeting"})

    folder = work / "storage/yeyofone-meetings"
    check("meetings live in one file per domain inside the storage folder", [p.name for p in folder.iterdir()] == ["example.test.json"])

    stale = json.loads((folder / "example.test.json").read_text())
    stale.append({"id": "f" * 16, "title": "Old", "room": "old", "start": int(time.time()) - 3 * 86400, "created": 1, "invited": ["1002"], "guests": [], "host": "alice", "hostExtension": "1001", "hostUser": "alice"})
    (folder / "example.test.json").write_text(json.dumps(stale))
    check("a meeting from days ago is dropped", all(m["id"] != "f" * 16 for m in call("bob", action="meetings")))
finally:
    shutil.rmtree(work, ignore_errors=True)
sys.exit(1 if check.failed else 0)
