#!/usr/bin/env python3
"""Controlled comparison of the body light on one backdrop: lockscreen (compositor profile 1),
locked shade and unlocked shade (app-side BodyLift). Same backdrop, same geometry; only the
material decision differs. A host twin of the formulas, not a measurement of the display:
 - lockscreen: refract.h OULG_FS_CLEAR_MATERIAL_FMT (sat, veil toward level, dim, cool) then
   OULG_FS_LIFT_FMT with sf.kclift, on the blurred backdrop;
 - shade: BodyLift.adaptiveWeight(mean, p90) x shadebodylift, BodyLift.delta with the light-text
   cap (shadecap) and limitHighlights, on the body under the card's veil and fill.
Without --log it prints the grey sweep; with --log LOGCAT --view ID it also takes each shade
opening's last measured backdrop of that card (BODY_LIFT) and its bar state.

Usage: tools/locked-shade-continuity.py [--log LOGCAT --view ID] [--kclift 0.35] [--bodylift 0.25]
       [--cap 0.55] [--layers 0.962]
"""
import argparse
import re


def luma(c): return .2126 * c[0] + .7152 * c[1] + .0722 * c[2]
def smooth(t): t = min(1, max(0, t)); return t * t * (3 - 2 * t)
def lift(c, k): return 1 - (1 - min(1, max(0, c))) ** (1 + k)


def weight(mean, p90):
    hi = p90 if p90 > mean else mean
    l = mean + .5 * (hi - mean)
    return 1 - smooth((l - .30) / (.75 - .30))


def kg(rgb, k, veil=.04, level=.85):
    y = luma(rgb); yt = y + veil * (level - y)
    sc = [.86 / .92744, .94 / .92744, 1.06 / .92744]
    out = [c + (yt - y) * s for c, s in zip(rgb, sc)] if yt > y else [c * yt / max(y, 1e-3) for c in rgb]
    return [lift(c, k) for c in out]


def shade(body, mean, p90, bodylift, cap, light_text=True):
    w = weight(mean, p90); k = bodylift * w
    d = [lift(c, k) - c for c in body]
    if light_text:
        before = luma(body); added = luma(d); room = max(cap, before) - before
        if added > room:
            s = max(0, room) / added if added > 0 else 0
            d = [x * s for x in d]
    added = luma(d); roomh = max(0, .92 - p90)
    if added > roomh and added > 0: d = [x * roomh / added for x in d]
    return w, [b + x for b, x in zip(body, d)]


def scenes(path, view):
    bar, last = None, {}
    for line in open(path, errors="replace"):
        m = re.search(r"barState=(\d)", line)
        if m and "event=BODY_LIFT" not in line: bar = m.group(1)
        if "event=BODY_LIFT" in line and "viewId=" + view + " " in line:
            d = dict(re.findall(r"(\w+)=(\S+)", line.split("event=BODY_LIFT", 1)[1]))
            if d.get("weight") not in (None, "nan"): last[int(d["generation"])] = (bar, d)
    out = {}
    for g, (b, d) in sorted(last.items()):
        out["g%d bar=%s" % (g, b)] = ([float(x) for x in d["backdrop"].split("/")], float(d["mean"]), float(d["p90"]))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log"); ap.add_argument("--view")
    ap.add_argument("--kclift", type=float, default=.35)
    ap.add_argument("--bodylift", type=float, default=.25)
    ap.add_argument("--cap", type=float, default=.55)
    ap.add_argument("--layers", type=float, default=.962, help="body/backdrop ratio of the card's veil and fill")
    a = ap.parse_args()
    if a.log and a.view:
        print("scene | backdrop rgb luma | mean/p90 | KG d | shade weight | shade d | KG - shade")
        for n, (bd, m, p) in scenes(a.log, a.view).items():
            B = luma(bd); w, sh = shade([c * a.layers for c in bd], m, p, a.bodylift, a.cap)
            dk = luma(kg(bd, a.kclift)) - B; ds = luma(sh) - B
            print("%s | %.3f | %.3f/%.3f | %+.3f | %.3f | %+.3f | %+.3f" % (n, B, m, p, dk, w, ds, dk - ds))
        print("note: the shade's rgb is the whole capture's colour unless shadelocal=1; mean/p90 are the card's rows")
    print("\ngrey sweep (mean = p90 = B)")
    for B in [.2, .3, .4, .45, .5, .55, .6, .65, .7, .75, .8]:
        w, sh = shade([B * a.layers] * 3, B, B, a.bodylift, a.cap)
        print("B=%.2f  KG %+.3f  shade %+.3f (weight %.2f)" % (B, luma(kg([B] * 3, a.kclift)) - B, luma(sh) - B, w))


if __name__ == "__main__":
    main()
