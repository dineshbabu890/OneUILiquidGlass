#!/usr/bin/env python3
"""Unlocked-shade refraction (optics 28, profile 2 with debug.oulg.sf.shaderefract=1).

1. The generated GLSL carries the field, the blur curve and the gain the properties ask for, with
   the amplitude capped at min(sramp, (0.75 - srbody) / 1.5) rounded down, and out-of-range values
   fall back to the defaults.
2. A CPU twin of that field (OULG_FS_CLEAR_FIELD_FMT with l2 = 0) over the drawn domain (depth > 0):
   the sampling map x + F(x) has a positive determinant and singular values in [0.25, 1] at the
   defaults and at the extremes the range check admits: it never folds, never minifies, and
   magnifies at most 4x (1.92x at the defaults).
3. Optics 27's strength channel: the module's three levels (SemBlurBridge.SHADE_LEVEL_FRACTION) decode,
   through both decoders the rewrite emits (the vertex tag on the radius, the clip program on radius +
   0.5) and through an fp16 copy of either, to profile 2 and to the level the generated fragment
   shader splits at (no dim / the panel's dim / diagnostic), for every radius the module may send.
4. Optics 28's filter: srfilter 0 (default) makes oulg_shade one bilinear read of the region texture
   (no B-spline, no disc, oulg_disc2 not emitted); srfilter 1 emits optics 27's oulg_shade unchanged.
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
    gain = float(re.search(r"c\.rgb \* \(oulg_sk >= 0\.3 \? ([\d.]+) : 1\.0\), 0\.0, 1\.0\)", text).group(1))
    return band, amp, l0, edge, core, gain


# Optics 27's oulg_shade (A2's device dump, mod_002.frag), kept verbatim by srfilter=1.
A2_SHADE = """mediump vec4 oulg_shade(sampler2D s, highp vec2 uv) {
  mediump vec4 c = oulg_bspline(s, uv);
  if (oulg_br >= 0.5) c = mix(c, oulg_disc2(s, uv), clamp(oulg_br / 6.0, 0.0, 1.0));
  if (oulg_sk >= 0.7) {
    highp vec2 ts = vec2(textureSize(s, 0));
    highp vec2 w = max(vec2(length(oulg_jx * ts), length(oulg_jy * ts)) / 16.0, vec2(1e-4));
    highp vec2 d = abs(fract(uv * ts / 16.0 + 0.5) - 0.5) / w;
    mediump float line = 1.0 - clamp(min(d.x, d.y) - 0.75, 0.0, 1.0);
    mediump vec3 dg = vec3(1.0 - oulg_bw, line, clamp(length(oulg_sv) / 24.0, 0.0, 1.0));
    return vec4(mix(c.rgb, dg * c.a, 0.65), c.a);
  }
  return vec4(clamp(c.rgb * (oulg_sk >= 0.3 ? 0.9200 : 1.0), 0.0, 1.0), c.a);
}
"""


def shade_fn(text):
    m = re.search(r"mediump vec4 oulg_shade\(sampler2D s, highp vec2 uv\) \{\n.*?\n\}\n", text, re.S)
    assert m, "no oulg_shade"
    return m.group(0)


def check_filter():
    _, native = clear2(generate("shaderefract=1"))
    fn = shade_fn(native)
    assert fn.count("textureLod(") == 1 and "oulg_bspline" not in fn and "oulg_disc" not in fn, fn
    assert "  mediump vec4 c = textureLod(s, uv, 0.0);\n" in fn
    assert "oulg_disc2" not in native, "the native path must not emit the shade disc"
    assert fn.replace("  mediump vec4 c = textureLod(s, uv, 0.0);\n", "") == A2_SHADE.replace(
        "  mediump vec4 c = oulg_bspline(s, uv);\n  if (oulg_br >= 0.5) c = mix(c, oulg_disc2(s, uv), clamp(oulg_br / 6.0, 0.0, 1.0));\n", ""), \
        "native: same diagnostic and gain as optics 27"
    _, disc = clear2(generate("shaderefract=1,srfilter=1"))
    assert shade_fn(disc) == A2_SHADE, shade_fn(disc)
    assert "mediump vec4 oulg_disc2(" in disc and "i < 32;" in disc.split("oulg_disc2(")[1]
    _, bad = clear2(generate("shaderefract=1,srfilter=7"))
    assert shade_fn(bad) == fn, "an invalid filter falls back to native"
    # Everything outside oulg_shade/oulg_disc2 is the same text in both modes.
    strip = lambda t: re.sub(r"mediump vec4 oulg_disc2\(.*?\n\}\n", "", t.replace(shade_fn(t), ""), flags=re.S)
    assert strip(native) == strip(disc), "the filter changes only oulg_shade and oulg_disc2"
    print("shade refraction filter: native = one read (no B-spline, no disc); srfilter=1 = optics 27's oulg_shade")


def check_text():
    off = generate("shaderefract=0")
    assert not any("oulg_clear2" in t or "oulg_shade" in t for t in off), "mode 0 must emit nothing"
    field, text = clear2(generate("shaderefract=1"))
    assert params(field, text) == (0.60, 0.30, 0.03, 24.0, 44.0, 0.92), params(field, text)
    assert "oulg_pf > 1.5 ? oulg_shade(s, uv)" in text and "oulg_tone(texture(" not in text.split("oulg_sample")[1]
    assert "oulg_pf > 1.5 && oulg_pf < 2.5) return oulg_over" not in text, "srlight 0: no compositor light on profile 2"
    # Optics 27: the branch records the decoded level and the displacement; the body applies the dim
    # only at level >= 0.3 and the diagnostic only at >= 0.7.
    assert "highp float oulg_sk;" in text and "highp vec2 oulg_sv;" in text
    assert "oulg_sk = clamp((k - 0.1) / 1.1, 0.0, 1.0); oulg_sv = oulg_clear2(q, hs, r, k); return oulg_sv;" in text
    assert "if (oulg_sk >= 0.7) {" in text and "textureSize(s, 0)" in text
    assert text.count("oulg_sk >= 0.3 ?") == 1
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


def fp16(v):
    e = math.frexp(v)[1] - 1
    ulp = 2.0 ** (e - 10)
    return round(v / ulp) * ulp


def check_levels(text):
    """The module's levels through both decoders, highp and fp16, to the fragment shader's split."""
    src = (root / "refract.h").read_text()
    java = (root.parent / "app/src/main/java/io/github/igorcv88/oneuiliquidglass/glass/SemBlurBridge.java").read_text()
    fractions = [float(x.rstrip("f")) for x in
                 re.search(r"SHADE_LEVEL_FRACTION = \{([^}]*)\}", java).group(1).split(",")]
    assert fractions == [0.0625, 0.125, 0.1875], fractions
    splits = sorted(float(x) for x in re.findall(r"oulg_sk >= ([\d.]+)", text))
    assert splits == [0.3, 0.7], splits
    decoders = []
    for call in re.findall(r'OULG_DECODE\("oulg_f", ([^)]*)\)', src):
        args = [float(a.strip().strip('"')) for a in call.split(",")]
        lo, hi, base = args[6:9]  # the third band returns 4.0 + k: profile 2
        decoders.append((lo, hi, base))
    assert len(decoders) == 2, decoders
    # The vertex tag reads the radius itself; the clip program the radius + 0.5 (oulg_rph).
    offsets = {0.04: 0.0, 0.54: 0.5}
    checked = 0
    for lo, hi, base in decoders:
        shift = offsets[round(lo, 2)]
        for r10 in range(431, 1275):
            r = r10 / 10.0
            for level, f in enumerate(fractions):
                tag = math.floor(r) + f
                if tag > r:
                    tag -= 1.0
                if tag <= 42.0:
                    continue
                for v in (tag + shift, fp16(tag + shift)):
                    frac = v - math.floor(v)
                    assert lo < frac < hi, (r, level, v, frac, lo, hi)
                    sk = clip((frac - base) / 0.15, 0.0, 1.0)
                    got = 2 if sk >= splits[1] else 1 if sk >= splits[0] else 0
                    assert got == level, (r, level, v, sk)
                    checked += 1
    print(f"shade refraction levels: {checked} radius/level/precision cases decode to profile 2 and their level")


def main():
    check_text()
    check_filter()
    _, text = clear2(generate("shaderefract=1"))
    check_levels(text)
    cases = [((670, 108), 108, 0.60, 0.30, 0.03), ((400, 60), 58.2, 0.60, 0.30, 0.03), ((670, 300), 108, 0.60, 0.30, 0.03),
             ((670, 108), 107.17, 1.0, 0.5, 0.15), ((670, 108), 108, 0.42, 0.5, 0.0)]
    mags = [check_jacobian(*c) for c in cases]
    assert mags[0] < 1.95, mags[0]
    print("shade refraction field: det > 0, 0.25 <= sigma <= 1 over the drawn domain; max magnification "
          + ", ".join(f"{m:.2f}x" for m in mags))


main()
