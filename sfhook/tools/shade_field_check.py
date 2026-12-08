#!/usr/bin/env python3
"""Unlocked-shade refraction (optics 26, profile 2 with debug.oulg.sf.shaderefract=1).

1. The generated GLSL carries the field, the blur curve and the gain the properties ask for, with
   the amplitude capped at min(sramp, (0.75 - srbody) / 1.5) rounded down, and out-of-range values
   fall back to the defaults.
2. A CPU twin of that field (OULG_FS_CLEAR_FIELD_FMT with l2 = 0) over the drawn domain (depth > 0):
   the sampling map x + F(x) has a positive determinant and singular values in [0.25, 1] at the
   defaults and at the extremes the range check admits: it never folds, never minifies, and
   magnifies at most 4x (1.92x at the defaults).
"""
from pathlib import Path
import re
import subprocess
import tempfile

import math


def clip(v, lo, hi):
    return min(max(v, lo), hi)


def sign(v):
    return (v > 0) - (v < 0)


def linspace(a, b, n):
    return [a + (b - a) * i / (n - 1) for i in range(n)]


def svd2(a, b, c, d):
    """Singular values (largest, smallest) and determinant of [[a, b], [c, d]] (no numpy on CI)."""
    det = a * d - b * c
    s1 = a * a + b * b + c * c + d * d
    root = math.sqrt(max(s1 * s1 - 4 * det * det, 0.0))
    return math.sqrt((s1 + root) / 2), math.sqrt(max((s1 - root) / 2, 0.0)), det

root = Path(__file__).resolve().parents[1]


def generate(cfg):
    with tempfile.TemporaryDirectory() as tmp:
        exe = Path(tmp) / "rc"
        subprocess.run(["cc", "-std=c99", "-Wno-unused-parameter", "-I" + str(root),
                        str(root / "tools/refract_check.c"), "-o", str(exe)], check=True)
        out = Path(tmp) / "out"
        out.mkdir()
        subprocess.run([str(exe), str(root / "tools/testdata/synthetic_dump.txt"), str(out), "0", cfg],
                       check=True, stdout=subprocess.DEVNULL)
        return [f.read_text() for f in sorted(out.glob("mod_*.frag"))]


def clear2(texts):
    for t in texts:
        m = re.search(r"highp vec2 oulg_clear2\(.*?\n\}\n", t, re.S)
        if m:
            return m.group(0), t
    raise AssertionError("no oulg_clear2 in the generated programs")


def params(field, text):
    band = float(re.search(r"clamp\(([\d.]+) \* r, bevel, r\)", field).group(1))
    edge, core = map(float, re.search(r"oulg_br = mix\(([\d.]+), ([\d.]+), oulg_bw\)", field).groups())
    l0 = float(re.search(r"\(vec2\(([\d.]+)\)", field).group(1))
    amp = float(re.search(r"\(([\d.]+) \* band \* t \* t", field).group(1))
    gain = float(re.search(r"c\.rgb \* ([\d.]+), 0\.0, 1\.0\)", text).group(1))
    return band, amp, l0, edge, core, gain


def check_text():
    off = generate("shaderefract=0")
    assert not any("oulg_clear2" in t or "oulg_shade" in t for t in off), "mode 0 must emit nothing"
    field, text = clear2(generate("shaderefract=1"))
    assert params(field, text) == (0.60, 0.30, 0.03, 24.0, 44.0, 0.92), params(field, text)
    assert "oulg_pf > 1.5 ? oulg_shade(s, uv)" in text and "oulg_tone(texture(" not in text.split("oulg_sample")[1]
    assert "oulg_pf > 1.5 && oulg_pf < 2.5) return oulg_over" not in text, "srlight 0: no compositor light on profile 2"
    field, text = clear2(generate("shaderefract=1,srband=1,sramp=0.5,srbody=0.15,sredge=64,srcore=64,srdim=0.3"))
    band, amp, l0, edge, core, gain = params(field, text)
    assert (band, l0, edge, core, gain) == (1.0, 0.15, 64.0, 64.0, 0.70)
    assert amp == 0.3999, amp  # (0.75 - 0.15) / 1.5 = 0.4, rounded down
    field, text = clear2(generate("shaderefract=1,srband=2,sramp=-1,srbody=0.2,sredge=50,srcore=40,srdim=0.5"))
    band, amp, l0, edge, core, gain = params(field, text)
    assert (band, amp, l0, core, gain) == (0.60, 0.30, 0.03, 40.0, 0.92), "invalid values use the defaults"
    assert edge == 40.0, "an outline blur above the core is lowered to the core"
    _, text = clear2(generate("shaderefract=1,srlight=0.3"))
    assert "oulg_pf > 1.5 && oulg_pf < 2.5) return oulg_over(c, oulg_glow(s, uv, 0.300" in text
    print("shade refraction: GLSL parameters, amplitude cap, fallbacks and light ownership passed")


def field(qx, qy, hs, r, band_f, a, l0):
    wx, wy = abs(qx) - (hs[0] - r), abs(qy) - (hs[1] - r)
    vx, vy = max(wx, 0.0), max(wy, 0.0)
    l = math.hypot(vx, vy)
    bevel = clip(r * 0.42, 16, 56)
    depth = r - l - min(max(wx, wy), 0.0)
    band = clip(band_f * r, bevel, r)
    big_r = min(hs)
    sx, sy = -big_r * (qx / hs[0]) * l0, -big_r * (qy / hs[1]) * l0
    if l <= 0 or depth <= 0 or depth >= band:
        return sx, sy, depth
    t = 1 - depth / band
    g = a * band * t * t * (3 - 2 * t)
    return sx - (vx / l) * sign(qx) * g, sy - (vy / l) * sign(qy) * g, depth


def check_jacobian(hs, r, band_f, amp, l0):
    a = int(min(amp, (0.75 - l0) / 1.5) * 1e4) / 1e4
    h, smin, smax, dmin = 0.05, 9.0, 0.0, 9.0
    for qx in linspace(-hs[0] + 0.2, hs[0] - 0.2, 241):
        for qy in linspace(-hs[1] + 0.2, hs[1] - 0.2, 97):
            if field(qx, qy, hs, r, band_f, a, l0)[2] < 0.2:
                continue  # outside the rounded outline: never drawn

            def m(x, y):
                f = field(x, y, hs, r, band_f, a, l0)
                return x + f[0], y + f[1]
            px, mx, py, my = m(qx + h, qy), m(qx - h, qy), m(qx, qy + h), m(qx, qy - h)
            hi, lo, det = svd2((px[0] - mx[0]) / (2 * h), (py[0] - my[0]) / (2 * h),
                               (px[1] - mx[1]) / (2 * h), (py[1] - my[1]) / (2 * h))
            smin, smax, dmin = min(smin, lo), max(smax, hi), min(dmin, det)
    assert dmin > 0 and smin >= 0.249 and smax <= 1.001, (hs, r, band_f, amp, l0, dmin, smin, smax)
    return 1 / smin


def main():
    check_text()
    cases = [((670, 108), 108, 0.60, 0.30, 0.03), ((400, 60), 58.2, 0.60, 0.30, 0.03), ((670, 300), 108, 0.60, 0.30, 0.03),
             ((670, 108), 107.17, 1.0, 0.5, 0.15), ((670, 108), 108, 0.42, 0.5, 0.0)]
    mags = [check_jacobian(*c) for c in cases]
    assert mags[0] < 1.95, mags[0]
    print("shade refraction field: det > 0, 0.25 <= sigma <= 1 over the drawn domain; max magnification "
          + ", ".join(f"{m:.2f}x" for m in mags))


main()
