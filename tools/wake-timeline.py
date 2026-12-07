#!/usr/bin/env python3
"""Wake timeline: SystemUI's KG_WAKE_* lines and SurfaceFlinger's SF_LIFT_* lines on one clock.

Clocks (round 8; round 7 used the wrong one):
  * Probe's header t= is SystemClock.elapsedRealtime (diagnostics/Probe.java), which keeps counting
    in deep sleep. It is NOT the clock of anything below.
  * The KG_WAKE_* payloads carry uptime= (SystemClock.uptimeMillis), and oulg_sf.c's t= / start= are
    CLOCK_MONOTONIC: the same clock on Android (uptimeMillis reads CLOCK_MONOTONIC). This tool aligns
    the two sides on those values only.
  * A round-7 log has no uptime= yet: KG_WAKE_FRAME's payload t= (the first t= after the event
    name) is uptime there; the header t= is skipped. KG_WAKE_DISPLAY/MATERIAL had no internal time
    in round 7, so the tool places them by the header minus the elapsedRealtime-uptime offset
    measured on the frames, and marks them.

Validation: for every Java line that carries both clocks, header t= minus uptime= is the time the
device spent asleep since boot; within one log it must be constant up to a few ms (it only grows
across a suspend). The tool prints the offsets it saw and flags a spread above --tolerance. When the
logcat epoch column is present (logcat -v epoch), it also checks that the epoch and uptime deltas of
the same lines agree.

The compositor side needs debug.oulg.trace=1 set BEFORE SurfaceFlinger starts (the library reads it
once, when it loads); this tool never sets it and nothing here restarts anything. Without it the
SF column stays empty; the tool says which library identity (SF_BUILD) it saw, if any.

A program bind is a draw call of a program compiled with a lift, not proof that a tagged card was
in that draw: the profile is selected on the GPU per pixel.

Usage: tools/wake-timeline.py LOGCAT [--window MS] [--tolerance MS]
"""
import argparse
import re
import sys

HEADER = re.compile(r"\bv=1 t=(\d+) event=")
UPTIME = re.compile(r"\buptime=(\d+)\b")
T = re.compile(r"\bt=(\d+)\b")
EPOCH = re.compile(r"^\s*(\d{9,11}\.\d{3})\s")


def java_times(line):
    """(header elapsedRealtime or None, internal uptime or None) of a Probe line."""
    h = HEADER.search(line)
    header = int(h.group(1)) if h else None
    payload = line.split("event=", 1)[1] if "event=" in line else ""
    m = UPTIME.search(payload)
    if m:
        return header, int(m.group(1))
    # Round 7: KG_WAKE_FRAME's own t= (uptime) follows the event name.
    if payload.startswith("KG_WAKE_FRAME"):
        m = T.search(payload)
        if m:
            return header, int(m.group(1))
    return header, None


def parse(path):
    java, sf, sf_on, builds, pending, offsets, epochs = [], [], None, [], [], [], []
    with open(path, errors="replace") as f:
        for line in f:
            e = EPOCH.search(line)
            epoch = float(e.group(1)) if e else None
            if "SF_LIFT_TRACE on" in line:
                sf_on = line.split("SF_LIFT_TRACE", 1)[1].strip()
            if "SF_BUILD " in line:
                builds.append(line.split("SF_BUILD", 1)[1].strip())
            if "SF_LIFT_USE" in line:
                rest = line.split("SF_LIFT_USE", 1)[1]
                m = T.search(rest)
                if m: sf.append((int(m.group(1)), "SF_LIFT_USE " + rest.strip()))
            elif "SF_LIFT_BIND" in line:
                rest = line.split("SF_LIFT_BIND", 1)[1]
                m = T.search(rest)
                if m: sf.append((int(m.group(1)), "SF_LIFT_BIND " + rest.strip()))
            elif "SF_LIFT_BURST" in line:
                m = re.search(r"start=(\d+) end<=(\d+) binds=(\d+) bits=(\d+)", line)
                if m: sf.append((int(m.group(1)), "SF_LIFT_BURST until +%d ms binds=%s bits=%s"
                                 % (int(m.group(2)) - int(m.group(1)), m.group(3), m.group(4))))
            elif "event=KG_WAKE_" in line:
                header, up = java_times(line)
                ev = line.split("event=", 1)[1].strip()
                if up is not None:
                    java.append((up, ev))
                    if header is not None: offsets.append(header - up)
                    if epoch is not None: epochs.append((epoch, up))
                elif header is not None:
                    pending.append((header, ev))
    # Lines without an internal time (round 7): header minus the offset measured on the others.
    derived = 0
    if pending and offsets:
        off = sorted(offsets)[len(offsets) // 2]
        for header, ev in pending:
            java.append((header - off, ev + "  [uptime derived from header]"))
            derived += 1
    java.sort(key=lambda r: r[0])
    return java, sf, sf_on, builds, offsets, epochs, derived, len(pending) - derived


def check_clocks(offsets, epochs, tolerance):
    ok = True
    if offsets:
        lo, hi = min(offsets), max(offsets)
        print("clock: header elapsedRealtime - uptime = %d..%d ms over %d lines (time asleep since boot)"
              % (lo, hi, len(offsets)))
        if hi - lo > tolerance:
            print("clock: WARNING offset spread %d ms > %d: a suspend inside the log, or mixed clocks" % (hi - lo, tolerance))
            ok = False
    else:
        print("clock: no line with both clocks")
    if len(epochs) >= 2:
        worst = 0.0
        e0, u0 = epochs[0]
        for e, u in epochs[1:]:
            worst = max(worst, abs((e - e0) * 1000.0 - (u - u0)))
        print("clock: epoch vs uptime deltas agree within %.0f ms over %d lines" % (worst, len(epochs)))
        if worst > tolerance:
            print("clock: WARNING epoch and uptime disagree by %.0f ms (expected across a suspend)" % worst)
            ok = False
    return ok


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("log")
    ap.add_argument("--window", type=int, default=600)
    ap.add_argument("--tolerance", type=int, default=20)
    a = ap.parse_args()
    java, sf, sf_on, builds, offsets, epochs, derived, lost = parse(a.log)
    check_clocks(offsets, epochs, a.tolerance)
    if derived: print("clock: %d line(s) without uptime= placed by the median offset" % derived)
    if lost: print("clock: %d line(s) without any usable time skipped" % lost)
    if builds:
        for b in builds: print("SF build:", b)
    else:
        print("SF build: no SF_BUILD line (a library before round 8, or the log does not reach its load)")
    if sf_on is None:
        print("SF trace: no SF_LIFT_TRACE line (debug.oulg.trace was not 1 when SurfaceFlinger loaded the library,"
              " or the log does not reach back to its start)")
    else:
        print("SF trace:", sf_on)
    opens = [t for t, ev in java if ev.startswith("KG_WAKE_DISPLAY") and "state=2" in ev]
    if not opens:
        print("no KG_WAKE_DISPLAY state=2 in", a.log)
        return 1
    for t0 in opens:
        print("\n== display on at uptime=%d" % t0)
        rows = [(t, "java", ev) for t, ev in java if t0 <= t <= t0 + a.window]
        rows += [(t, "sf", ev) for t, ev in sf if t0 - 50 <= t <= t0 + a.window]
        for t, side, ev in sorted(rows):
            print("%+6d ms  %-4s %s" % (t - t0, side, ev))
    return 0


if __name__ == "__main__":
    sys.exit(main())
