#!/usr/bin/env python3
"""Checks the add-on's ring-group editing, running the real api.php in a PHP container.

Needs Docker. Run from anywhere: yeyofone-desktop/pbx/check-ring-groups.py
FusionPBX itself is replaced by small stand-ins (a database kept in a JSON file, session, settings,
permissions), so only the add-on's own code is under test. Nothing is sent anywhere.
"""
import json, os, pathlib, shutil, subprocess, sys, tempfile

HERE = pathlib.Path(__file__).resolve().parent
IMAGE = "php:8.3-cli-alpine"
G1 = "11111111-1111-4111-8111-111111111111"
G_OTHER = "22222222-2222-4222-8222-222222222222"

REQUIRE = r"""<?php
class permissions { static function new() { return new self; } function add(...$a) {} function delete(...$a) {} }
class cache { function delete(...$a) { file_put_contents('/state/cache.log', json_encode($a) . "\n", FILE_APPEND); } }
class event_socket { static function create() { return new self; } }
class settings { function __construct($a = []) {} function get($c, $s, $default = null) { return $default; } }
class database {
	static function new() { return new self; }
	private function load() { return json_decode(file_get_contents('/state/db.json'), true); }
	private function store($db) { file_put_contents('/state/db.json', json_encode($db)); }
	function select($sql, $p = [], $mode = 'all') {
		$db = $this->load();
		if (strpos($sql, 'from v_ring_groups') !== false) {
			foreach ($db['groups'] as $g) { if ($g['ring_group_uuid'] === $p['uuid'] && $p['domain_uuid'] === $g['domain_uuid']) { return $mode === 'row' ? $g : [$g]; } }
			return $mode === 'row' ? [] : [];
		}
		if (strpos($sql, 'from v_ring_group_destinations') !== false) {
			return array_values(array_filter($db['dests'], fn($d) => $d['ring_group_uuid'] === $p['uuid']));
		}
		return [];
	}
	function execute($sql, $p = []) {
		$db = $this->load();
		if (strpos($sql, 'delete from v_ring_group_destinations') !== false) {
			if (getenv('FAIL_DELETE')) { return; }
			$db['dests'] = array_values(array_filter($db['dests'], fn($d) => $d['ring_group_destination_uuid'] !== $p['id']));
		} elseif (strpos($sql, 'update v_ring_groups set ring_group_strategy') !== false) {
			foreach ($db['groups'] as &$g) { if ($g['ring_group_uuid'] === $p['uuid']) { $g['ring_group_strategy'] = $p['strategy']; } }
		}
		$this->store($db);
	}
	function save($array) {
		if (getenv('FAIL_SAVE')) { return false; }
		$db = $this->load();
		foreach ($array['ring_group_destinations'] ?? [] as $d) { $db['dests'][] = $d; }
		$this->store($db);
	}
}
function permission_exists($name) { return in_array($name, explode(',', getenv('PERMS'))); }
function is_uuid($v) { return is_string($v) && preg_match('/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/', $v) === 1; }
function uuid() { return sprintf('%08x-%04x-4%03x-8%03x-%012x', mt_rand(), mt_rand(0, 0xffff), mt_rand(0, 0xfff), mt_rand(0, 0xfff), mt_rand()); }
"""
CHECK_AUTH = r"""<?php
$_SESSION = ['domain_uuid' => 'd-1', 'domain_name' => 'example.test', 'user_uuid' => 'alice', 'username' => 'alice'];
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
work = pathlib.Path(tempfile.mkdtemp(prefix="ringgroups-check-"))
try:
    (work / "site/resources").mkdir(parents=True)
    (work / "site/app/yeyofone").mkdir(parents=True)
    (work / "state").mkdir()
    (work / "site/resources/require.php").write_text(REQUIRE)
    (work / "site/resources/check_auth.php").write_text(CHECK_AUTH)
    (work / "prepend.php").write_text(PREPEND)
    shutil.copy(HERE / "yeyofone/api.php", work / "site/app/yeyofone/api.php")
    for path in [work, work / "site", work / "state"]:
        os.chmod(path, 0o777)

    def dest(uid, group, number, delay=0, timeout=30, enabled="true"):
        return {"ring_group_destination_uuid": uid, "ring_group_uuid": group, "domain_uuid": "d-1", "destination_number": number,
                "destination_delay": delay, "destination_timeout": timeout, "destination_enabled": enabled}

    def reset():
        db = {"groups": [{"ring_group_uuid": G1, "domain_uuid": "d-1", "ring_group_strategy": "simultaneous"},
                         {"ring_group_uuid": G_OTHER, "domain_uuid": "other-domain", "ring_group_strategy": "sequence"}],
              "dests": [dest("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1", G1, "1001"), dest("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa2", G1, "1002", 10, 20),
                        dest("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb1", G_OTHER, "2001")]}
        (work / "state/db.json").write_text(json.dumps(db))
        (work / "state/cache.log").write_text("")

    def db():
        return json.loads((work / "state/db.json").read_text())

    def numbers(group=G1):
        return sorted(d["destination_number"] for d in db()["dests"] if d["ring_group_uuid"] == group)

    def call(perms="ring_group_view,ring_group_edit", env=None, **form):
        out = subprocess.run(
            ["docker", "run", "--rm", "--network", "none", "-w", "/site", "-e", f"PERMS={perms}", "-e", "FORM=" + json.dumps(form)]
            + sum([["-e", f"{k}={v}"] for k, v in (env or {}).items()], [])
            + ["-v", f"{work}/site:/site", "-v", f"{work}/state:/state", "-v", f"{work}/prepend.php:/prepend.php:ro", IMAGE,
               "php", "-d", "auto_prepend_file=/prepend.php", "/site/app/yeyofone/api.php"],
            capture_output=True, text=True, timeout=120)
        try:
            return json.loads(out.stdout)["data"]
        except Exception:
            print("   unreadable reply:", out.stdout[:300], out.stderr[:300])
            return {"error": "unreadable"}

    good = dict(action="ring_group_save", uuid=G1, strategy="sequence", destinations="1001:0:30:true,1003:15:25:false,+441234567890:0:60:true")

    reset()
    check("viewing is not enough to edit", call(perms="ring_group_view", **good) == {"error": "permission"} and numbers() == ["1001", "1002"])
    r = call(**good)
    check("a valid save replies with the strategy and count", r == {"uuid": G1, "strategy": "sequence", "destinations": 3})
    check("the destinations are replaced by the new list", numbers() == ["+441234567890", "1001", "1003"])
    new = {d["destination_number"]: d for d in db()["dests"] if d["ring_group_uuid"] == G1}
    check("delay, ring time and on/off are stored", new["1003"]["destination_delay"] == 15 and new["1003"]["destination_timeout"] == 25 and new["1003"]["destination_enabled"] == "false")
    check("the strategy is stored", db()["groups"][0]["ring_group_strategy"] == "sequence")
    check("another domain's group is untouched", numbers(G_OTHER) == ["2001"] and db()["groups"][1]["ring_group_strategy"] == "sequence")
    check("the dialplan cache is cleared", "dialplan:example.test" in (work / "state/cache.log").read_text())

    for label, change, error in [
        ("a group in another domain", dict(uuid=G_OTHER), "not_found"),
        ("an unknown group", dict(uuid="33333333-3333-4333-8333-333333333333"), "not_found"),
        ("a malformed group id", dict(uuid="x"), "invalid_uuid"),
        ("an unknown strategy", dict(strategy="chaos"), "invalid_strategy"),
        ("a number with a space", dict(destinations="10 01:0:30:true"), "invalid_destination"),
        ("a number with a semicolon", dict(destinations="1001;9:0:30:true"), "invalid_destination"),
        ("a ring time under 5 seconds", dict(destinations="1001:0:2:true"), "invalid_destination"),
        ("a ring time over 300 seconds", dict(destinations="1001:0:301:true"), "invalid_destination"),
        ("a delay over 300 seconds", dict(destinations="1001:301:30:true"), "invalid_destination"),
        ("an on/off that is not true or false", dict(destinations="1001:0:30:yes"), "invalid_destination"),
        ("a destination missing a field", dict(destinations="1001:0:30"), "invalid_destination"),
        ("the same number twice", dict(destinations="1001:0:30:true,1001:5:30:true"), "invalid_destination"),
        ("more than 30 destinations", dict(destinations=",".join(f"{3000 + i}:0:30:true" for i in range(31))), "too_many"),
    ]:
        reset()
        check(f"{label} is refused and nothing changes", call(**{**good, **change}) == {"error": error} and numbers() == ["1001", "1002"] and db()["groups"][0]["ring_group_strategy"] == "simultaneous")

    reset()
    r = call(**{**good, "destinations": ""})
    check("an empty list clears the destinations", r.get("destinations") == 0 and numbers() == [])

    reset()
    out = call(env={"FAIL_SAVE": "1"}, **good)
    check("if saving fails the old destinations are still there", out == {"error": "save_failed"} and numbers() == ["1001", "1002"] and db()["groups"][0]["ring_group_strategy"] == "simultaneous")
finally:
    shutil.rmtree(work, ignore_errors=True)
sys.exit(1 if check.failed else 0)
