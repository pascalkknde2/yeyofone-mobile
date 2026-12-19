#!/usr/bin/env python3
"""Reads what each monitoring_fixture endpoint received (the "them" track of its recording) and
compares who heard whom with what the app tells managers: Listen = nobody hears you, Whisper =
only the agent (the monitored extension) hears you, Barge = both sides hear you.
Usage: check-monitoring.py <logs-dir>   (holds agent/callee/manager .log and .them.wav files)
"""
import array
import math
import os
import re
import sys
import wave

HEARD = 0.08   # amplitude of the speaker's own tone at or above this is it being heard (about 0.2)
QUIET = 0.02   # at or below this is not heard (other audio, such as hold music, has no such tone)
PITCH = {"agent": 440, "callee": 880, "manager": 300}
EDGE = 0.6     # seconds skipped at each end of a slot: that is the switch itself

# slot -> (from s, to s, who speaks, {listener: should hear it}); the callee is the monitored one.
SLOTS = [
    ("listen-agent-speaks", 16, 19, "agent", {"callee": True, "manager": True}),
    ("listen-callee-speaks", 20, 23, "callee", {"agent": True, "manager": True}),
    ("listen-manager-speaks", 24, 27, "manager", {"agent": False, "callee": False}),
    ("whisper-manager-speaks", 30, 33, "manager", {"agent": False, "callee": True}),
    ("barge-manager-speaks", 36, 39, "manager", {"agent": True, "callee": True}),
    ("listen-again-manager-speaks", 42, 45, "manager", {"agent": False, "callee": False}),
    ("after-leave-agent-speaks", 49, 52, "agent", {"callee": True}),
    ("after-leave-callee-speaks", 53, 56, "callee", {"agent": True}),
]


def tone_level(samples, rate, hz):
    """Typical amplitude of the pure tone at `hz` (about 0.2 for the test tone): the median over
    100 ms windows, because the tone's phase jumps now and then and would cancel over a long one."""
    window = rate // 10
    w = 2 * math.pi * hz / rate
    c = 2 * math.cos(w)
    levels = []
    for start in range(0, len(samples) - window + 1, window):
        s1 = s2 = 0.0
        for v in samples[start:start + window]:
            s0 = v + c * s1 - s2
            s2, s1 = s1, s0
        levels.append(math.sqrt(max(s1 * s1 + s2 * s2 - c * s1 * s2, 0.0)) * 2 / window)
    levels.sort()
    return levels[len(levels) // 2] if levels else 0.0


def load(directory, role):
    """(samples scaled to -1..1, rate, seconds after the epoch at which the recording began)."""
    log = open(os.path.join(directory, f"{role}.log")).read()
    for line in log.splitlines():
        if line.startswith("FAIL"):
            print(line)
    start = re.search(r"^RECSTART \S+ (\d+)$", log, re.M)
    path = os.path.join(directory, f"{role}.them.wav")
    if not start or not os.path.exists(path):
        return None
    with wave.open(path) as w:
        raw = array.array("h", w.readframes(w.getnframes()))
        return [x / 32768 for x in raw], w.getframerate(), int(start.group(1)) / 1000


def heard_level(track, a, b, hz):
    samples, rate, begins = track
    lo, hi = int((a - begins) * rate), int((b - begins) * rate)
    part = samples[max(lo, 0):max(hi, 0)]
    return tone_level(part, rate, hz) if part else None


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    tracks = {role: load(sys.argv[1], role) for role in ("agent", "callee", "manager")}
    ok = True
    print(f"{'slot':30} {'speaker':8} {'listener':8} {'level':>6}  expected   result")
    for name, a, b, speaker, listeners in SLOTS:
        for listener, should in listeners.items():
            track = tracks[listener]
            level = heard_level(track, a + EDGE, b - EDGE, PITCH[speaker]) if track else None
            if level is None:
                verdict = "NO DATA"
            elif should and level >= HEARD:
                verdict = "ok"
            elif not should and level <= QUIET:
                verdict = "ok"
            else:
                verdict = "DIFFERENT"
            ok &= verdict == "ok"
            shown = "-" if level is None else f"{level:.3f}"
            print(f"{name:30} {speaker:8} {listener:8} {shown:>6}  "
                  f"{'hears' if should else 'silent':9}  {verdict}")
    print("ALL AS EXPECTED" if ok else "SOME DIFFER FROM WHAT THE APP PROMISES")
    sys.exit(0 if ok else 1)


main()
