#!/usr/bin/env python3
"""Reads what each transfer_fixture endpoint received (the "them" track of every call it recorded)
and compares who heard whom with what a transfer or merge should do.
Usage: check-transfers.py <scenario> <logs-dir>
Keep the slots in step with the plans in examples/transfer_fixture.rs.
"""
import array
import glob
import math
import os
import re
import sys
import wave

# A steady tone of the speaker's pitch reads about 0.2 where it is heard. Other audio the PBX plays
# (hold music) has no energy at that pitch, so it does not count as the conversation.
HEARD, QUIET, EDGE = 0.08, 0.02, 0.6
PITCH = {"A": 440, "B": 880, "C": 300}

# scenario -> [(from s, to s, speaker, {listener: should hear})]
EXPECT = {
    "blind": [
        (8, 11, "A", {"B": True, "C": False}),
        (18, 21, "B", {"C": True, "A": False}),
        (22, 25, "C", {"B": True, "A": False}),
    ],
    "attended": [
        (8, 11, "A", {"B": True, "C": False}),
        (16, 19, "A", {"C": True, "B": False}),
        (20, 23, "C", {"A": True, "B": False}),
        (28, 31, "B", {"C": True, "A": False}),
        (32, 35, "C", {"B": True, "A": False}),
    ],
    "declined": [
        (8, 11, "A", {"B": True, "C": False}),
        (24, 27, "A", {"B": True, "C": False}),
        (28, 31, "B", {"A": True, "C": False}),
    ],
    "merge": [
        (8, 11, "A", {"B": True, "C": False}),
        (16, 19, "A", {"C": True, "B": False}),
        (26, 29, "A", {"B": True, "C": True}),
        (30, 33, "B", {"A": True, "C": True}),
        (34, 37, "C", {"A": True, "B": True}),
        (42, 45, "A", {"B": True, "C": False}),
        (46, 49, "B", {"A": True, "C": False}),
    ],
}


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


def hold_gap(directory):
    """(start s, end s) during which A's first call was on hold, from A's logged actions. The
    recorder writes nothing while a call is held, so the file is shorter than the call by this."""
    log = open(os.path.join(directory, "A.log")).read()
    times = {action: int(ms) / 1000 for ms, action in re.findall(r"^EVENT A \+(\d+) ms (consult_\w+)", log, re.M)}
    start = times.get("consult_start")
    ends = [times[k] for k in ("consult_cancel", "consult_merge", "consult_complete") if k in times]
    return (start, min(ends)) if start is not None and ends else None


def recordings(directory, role):
    """[(samples, rate, start s, length s, gap)] for every call the role recorded."""
    log = open(os.path.join(directory, f"{role}.log")).read()
    found = []
    for call, at in re.findall(rf"^RECSTART {role} (\S+) (\d+)$", log, re.M):
        path = os.path.join(directory, f"{role}-{call}.them.wav")
        if os.path.exists(path):
            with wave.open(path) as w:
                raw = array.array("h", w.readframes(w.getnframes()))
                gap = hold_gap(directory) if (role == "A" and call == "a1") else None
                found.append(([x / 32768 for x in raw], w.getframerate(), int(at) / 1000,
                              w.getnframes() / w.getframerate(), gap))
    return found


def level(recs, a, b, hz):
    """Loudest tone of pitch `hz` among the role's recordings over [a, b]; None when none covers it."""
    best = None
    for samples, rate, begins, length, gap in recs:
        # Time on the call's clock to time in the file (which skips the held period).
        skipped = (gap[1] - gap[0]) if gap and a >= gap[1] else 0.0
        if gap and a < gap[1] and b > gap[0]:
            continue  # the window overlaps the hold: nothing was recorded there
        lo, hi = max(a - skipped, begins), min(b - skipped, begins + length)
        if hi - lo < 0.5 * (b - a):
            continue
        part = samples[int((lo - begins) * rate):int((hi - begins) * rate)]
        value = tone_level(part, rate, hz) if part else 0.0
        best = value if best is None else max(best, value)
    return best


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in EXPECT:
        sys.exit(__doc__)
    scenario, directory = sys.argv[1], sys.argv[2]
    for role in "ABC":
        for line in open(os.path.join(directory, f"{role}.log")).read().splitlines():
            if line.startswith(("FAIL", "EVENT", "NOREC")):
                print(line)
    recs = {role: recordings(directory, role) for role in "ABC"}
    ok = True
    print(f"\n{'slot':12} {'speaker':8} {'listener':8} {'level':>6}  expected   result")
    for a, b, speaker, listeners in EXPECT[scenario]:
        for listener, should in listeners.items():
            value = level(recs[listener], a + EDGE, b - EDGE, PITCH[speaker])
            if value is None:
                # No call at all on that side in that window counts as silence.
                verdict = "ok" if not should else "NO DATA"
                shown = "no call"
            else:
                shown = f"{value:.3f}"
                verdict = "ok" if (value >= HEARD if should else value <= QUIET) else "DIFFERENT"
            ok &= verdict == "ok"
            print(f"{a:>3}-{b:<3} s    {speaker:8} {listener:8} {shown:>6}  "
                  f"{'hears' if should else 'silent':9}  {verdict}")
    print(f"{scenario}: " + ("ALL AS EXPECTED" if ok else "SOME DIFFER FROM WHAT SHOULD HAPPEN"))
    sys.exit(0 if ok else 1)


main()
