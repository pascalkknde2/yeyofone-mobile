#!/usr/bin/env python3
"""Checks the meeting link page (yeyofone/meet.php) by running it in a PHP container.

Needs Docker. Run from anywhere: yeyofone-desktop/pbx/check-meet-page.py
Nothing is sent anywhere; the page needs no FusionPBX.
"""
import json, pathlib, subprocess, sys

HERE = pathlib.Path(__file__).resolve().parent
IMAGE = "php:8.3-cli-alpine"
# Serves the page with PHP's own web server and fetches it, so the real status and headers are seen.
FETCH = r"""$qs = http_build_query(json_decode(getenv('GET'), true));
$ctx = stream_context_create(['http' => ['ignore_errors' => true]]);
$body = file_get_contents('http://127.0.0.1:8000/meet.php?' . $qs, false, $ctx);
preg_match('/ (\d{3}) /', $http_response_header[0], $m);
echo json_encode(['body' => $body, 'headers' => $http_response_header, 'status' => (int)$m[1]]);"""


def check(label, ok):
    print(("ok   " if ok else "FAIL ") + label)
    if not ok:
        check.failed = True


check.failed = False


def page(**query):
    out = subprocess.run(
        ["docker", "run", "--rm", "-e", "GET=" + json.dumps(query), "-v", f"{HERE}/yeyofone:/s:ro", IMAGE, "sh", "-c",
         "php -S 127.0.0.1:8000 -t /s >/dev/null 2>&1 & sleep 1; php -r \"$(cat <<'EOF'\n" + FETCH + "\nEOF\n)\""],
        capture_output=True, text=True, timeout=120)
    return json.loads(out.stdout)


ok = page(room="Weekly Sync-ab12")
check("a valid room shows the room and an Open YeyoFone link", "Weekly Sync-ab12" in ok["body"] and 'href="yeyofone://meeting/weekly%20sync-ab12"' in ok["body"])
check("the page opens the app by itself too", "location.href" in ok["body"] and "yeyofone://meeting/weekly%20sync-ab12" in ok["body"])
check("the page is not cached and cannot be framed or sniffed", any(h.lower().startswith("cache-control: no-store") for h in ok["headers"]) and any("X-Frame-Options: DENY" in h for h in ok["headers"]) and any("nosniff" in h for h in ok["headers"]))
check("a policy blocks anything that is not the page's own style and script", any(h.startswith("Content-Security-Policy: default-src 'none'") for h in ok["headers"]))
check("unicode names work", 'href="yeyofone://meeting/r%C3%A9union-1"' in page(room="Réunion-1")["body"])

for label, room in [("markup", "<script>alert(1)</script>"), ("a quote and attribute", '"><img src=x onerror=alert(1)>'), ("a slash", "a/b"),
                    ("a leading dash", "-x"), ("an empty room", ""), ("a room over 40 characters", "a" * 41), ("a space and newline", "a\nb")]:
    r = page(room=room)
    check(f"{label} is refused with a plain message", r["status"] == 400 and "not valid" in r["body"] and "<script>alert" not in r["body"] and "onerror" not in r["body"] and "yeyofone://" not in r["body"].split("<main>")[1])
check("a missing room is refused", page()["status"] == 400)
check("a list instead of a name is refused", page(room=["a"])["status"] == 400)
sys.exit(1 if check.failed else 0)
