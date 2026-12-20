#!/usr/bin/env python3
"""Checks the add-on's meeting passes against a real LiveKit server, both in local containers.

Needs Docker. Run from anywhere: yeyofone-desktop/pbx/check-meeting-token.py
The two functions are taken from yeyofone/api.php as they are, so FusionPBX is not needed.
"""
import base64, json, pathlib, re, subprocess, sys, tempfile, time, urllib.error, urllib.request

HERE = pathlib.Path(__file__).resolve().parent
KEY, SECRET = "devkey", "local-test-secret-of-at-least-32-characters"
PORT = 17880


def run(*args, **kw):
    return subprocess.run(args, check=True, capture_output=True, text=True, timeout=60, **kw).stdout


def php(body, config):
    source = (HERE / "yeyofone/api.php").read_text()
    functions = [re.search(rf"\tfunction {name}\(.*?\n\t}}\n", source, re.S).group(0)
                 for name in ("yeyofone_livekit", "yeyofone_meeting_jwt")]
    with tempfile.TemporaryDirectory() as work:
        folder = pathlib.Path(work)
        (folder / "test.php").write_text("<?php\n" + "".join(functions) + body)
        # The config, with its secret, is written inside the container only, never on this machine.
        return run("docker", "run", "--rm", "--network", "none",
                   "-v", f"{folder}/test.php:/test.php:ro", "-e", f"LIVEKIT_CONF={config}",
                   "php:8.3-cli-alpine", "sh", "-c",
                   'mkdir -p /etc/yeyofone && printf %s "$LIVEKIT_CONF" > /etc/yeyofone/livekit.conf && php /test.php')


def status(token):
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{PORT}/rtc/validate?access_token={token}", timeout=5) as r:
            return r.status
    except urllib.error.HTTPError as error:
        return error.code


def check(label, ok):
    print(("ok   " if ok else "FAIL ") + label)
    if not ok:
        check.failed = True


check.failed = False
good = f'url = "ws://127.0.0.1:{PORT}"\napi_key = "{KEY}"\napi_secret = "{SECRET}"\n'
mint = """$c = yeyofone_livekit();
echo json_encode([yeyofone_meeting_jwt($c, 'domain/sales', 'user/device-1', 'Sam · 1005', time()),
    yeyofone_meeting_jwt($c, 'domain/sales', 'user/device-1', 'Sam · 1005', time() - 3600)]);"""
token, expired = json.loads(php(mint, good))

server = run("docker", "run", "-d", "--rm", "-p", f"127.0.0.1:{PORT}:7880",
             "-e", f"LIVEKIT_KEYS={KEY}: {SECRET}", "livekit/livekit-server:latest").strip()
try:
    for _ in range(40):
        try:
            urllib.request.urlopen(f"http://127.0.0.1:{PORT}/", timeout=1)
            break
        except OSError:
            time.sleep(0.5)
    check("LiveKit accepts the pass", status(token) == 200)
    check("an expired pass is refused", status(expired) == 401)
    head, body, signature = token.split(".")
    claims = json.loads(base64.urlsafe_b64decode(body + "=" * (-len(body) % 4)))
    claims["video"]["room"] = "other-domain/sales"
    forged = base64.urlsafe_b64encode(json.dumps(claims).encode()).decode().rstrip("=")
    check("a pass edited to another room is refused", status(f"{head}.{forged}.{signature}") == 401)
    check("the pass is for one room only", json.loads(base64.urlsafe_b64decode(body + "=="))["video"]["room"] == "domain/sales")
finally:
    subprocess.run(["docker", "stop", server], capture_output=True, timeout=60)

for label, config in [("a short secret", good.replace(SECRET, "short")),
                      ("an unencrypted remote address", good.replace("127.0.0.1", "203.0.113.5")),
                      ("an empty file", "")]:
    check(f"{label} leaves meetings off", php("echo yeyofone_livekit() === null ? 'off' : 'on';", config) == "off")
sys.exit(1 if check.failed else 0)
