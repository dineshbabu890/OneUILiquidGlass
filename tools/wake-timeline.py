#!/usr/bin/env python3
"""Wake timeline: SystemUI's KG_WAKE_* lines and SurfaceFlinger's SF_LIFT_* lines on one clock.

Both sides log uptime milliseconds: Probe's t= is SystemClock.uptimeMillis and oulg_sf.c's t= /
start= is CLOCK_MONOTONIC, the same clock. Every KG_WAKE_DISPLAY state=2 (display on) opens a
window; the window lists, relative to it, the resume, each traced frame (KG_WAKE_FRAME: row alpha,
the fade and alpha the blur region took, its radius and tag, the program exposure and body light
the glass drew with) and each lift-program burst the compositor reported.

The compositor side needs debug.oulg.trace=1 set BEFORE SurfaceFlinger starts (the library reads it
once, when it loads); this tool never sets it and nothing here restarts anything. Without it the
SF column stays empty and the tool says so.

A program bind is a draw call of a program compiled with a lift, not proof that a tagged card was
in that draw: the profile is selected on the GPU per pixel.

Usage: tools/wake-timeline.py LOGCAT [--window MS]
"""
import argparse
import re
import sys

T = re.compile(r"\bt=(\d+)\b")


def parse(path):
    java, sf, sf_on = [], [], None
    with open(path, errors="replace") as f:
        for line in f:
            if "SF_LIFT_TRACE on" in line:
                sf_on = line.split("SF_LIFT_TRACE", 1)[1].strip()
            if "SF_LIFT_USE" in line:
                m = T.search(line)
                if m: sf.append((int(m.group(1)), "SF_LIFT_USE " + line.split("SF_LIFT_USE", 1)[1].strip()))
            elif "SF_LIFT_BIND" in line:
                m = T.search(line)
                if m: sf.append((int(m.group(1)), "SF_LIFT_BIND " + line.split("SF_LIFT_BIND", 1)[1].strip()))
            elif "SF_LIFT_BURST" in line:
                m = re.search(r"start=(\d+) end<=(\d+) binds=(\d+) bits=(\d+)", line)
                if m: sf.append((int(m.group(1)), "SF_LIFT_BURST until +%d ms binds=%s bits=%s"
                                 % (int(m.group(2)) - int(m.group(1)), m.group(3), m.group(4))))
            elif "event=KG_WAKE_" in line:
                m = T.search(line)
                if not m: continue
                ev = line.split("event=", 1)[1].strip()
                java.append((int(m.group(1)), ev))
    return java, sf, sf_on


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("log")
    ap.add_argument("--window", type=int, default=600)
    a = ap.parse_args()
    java, sf, sf_on = parse(a.log)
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
        print("\n== display on at t=%d" % t0)
        rows = [(t, "java", ev) for t, ev in java if t0 <= t <= t0 + a.window]
        rows += [(t, "sf", ev) for t, ev in sf if t0 - 50 <= t <= t0 + a.window]
        for t, side, ev in sorted(rows):
            print("%+6d ms  %-4s %s" % (t - t0, side, ev))
    return 0


if __name__ == "__main__":
    sys.exit(main())
