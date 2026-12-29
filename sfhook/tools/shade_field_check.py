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
5. Optics 29 (B1): srlong 1 + srrim 0 emit optics 28's field and body byte for byte; the default
   long-edge weight (srlong 2) leaves the ends and short sides at 28's displacement, raises the long
   edges' to G x (band first, then amplitude, under the fold cap), stays continuous along the outline,
   and the CPU twin never folds (det > 0; sigma_min >= 0.38 at the defaults (G 2), >= 0.18 at the range's
   extremes, where the arcs add a shear to a compression already at the cap); the rim (srrim, native only) keeps one
   read, keeps hue, never passes alpha, adds nothing on black and little on light backdrops.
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
    m = re.search(r"\(([\d.]+) \* band \* t \* t", field) or re.search(r"aw = mix\(([\d.]+), min\(", field)
    amp = float(m.group(1))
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


# PR 233 final round: the diagnostic block, compiled in only with srdiag=1.
DIAG_BLOCK = A2_SHADE[A2_SHADE.index("  if (oulg_sk >= 0.7) {\n"):A2_SHADE.index("  return vec4(clamp(")]
A2_SHADE_PLAIN = A2_SHADE.replace(DIAG_BLOCK, "")


def shade_fn(text):
    m = re.search(r"mediump vec4 oulg_shade\(sampler2D s, highp vec2 uv\) \{\n.*?\n\}\n", text, re.S)
    assert m, "no oulg_shade"
    return m.group(0)


def check_filter():
    _, native = clear2(generate("shaderefract=1,srrim=0,srdiag=1"))
    fn = shade_fn(native)
    assert fn.count("textureLod(") == 1 and "oulg_bspline" not in fn and "oulg_disc" not in fn, fn
    assert "  mediump vec4 c = textureLod(s, uv, 0.0);\n" in fn
    assert "oulg_disc2" not in native, "the native path must not emit the shade disc"
    assert fn.replace("  mediump vec4 c = textureLod(s, uv, 0.0);\n", "") == A2_SHADE.replace(
        "  mediump vec4 c = oulg_bspline(s, uv);\n  if (oulg_br >= 0.5) c = mix(c, oulg_disc2(s, uv), clamp(oulg_br / 6.0, 0.0, 1.0));\n", ""), \
        "native: same diagnostic and gain as optics 27"
    _, disc = clear2(generate("shaderefract=1,srfilter=1,srdiag=1"))
    assert shade_fn(disc) == A2_SHADE, shade_fn(disc)
    _, plain = clear2(generate("shaderefract=1,srfilter=1"))
    assert shade_fn(plain) == A2_SHADE_PLAIN, "srdiag 0: optics 27's oulg_shade without the diagnostic"
    assert "mediump vec4 oulg_disc2(" in disc and "i < 32;" in disc.split("oulg_disc2(")[1]
    _, bad = clear2(generate("shaderefract=1,srfilter=7,srrim=0,srdiag=1"))
    assert shade_fn(bad) == fn, "an invalid filter falls back to native"
    # Everything outside oulg_shade/oulg_disc2 is the same text in both modes.
    strip = lambda t: re.sub(r"mediump vec4 oulg_disc2\(.*?\n\}\n", "", t.replace(shade_fn(t), ""), flags=re.S)
    assert strip(native) == strip(disc), "the filter changes only oulg_shade and oulg_disc2"
    print("shade refraction filter: native = one read (no B-spline, no disc); srfilter=1 = optics 27's oulg_shade")


def check_text():
    off = generate("shaderefract=0")
    assert not any("oulg_clear2" in t or "oulg_shade" in t for t in off), "mode 0 must emit nothing"
    field, text = clear2(generate("shaderefract=1"))
    assert params(field, text) == (1.0, 0.4499, 0.03, 24.0, 44.0, 0.92), params(field, text)
    assert "oulg_pf > 1.5 ? oulg_shade(s, uv)" in text and "oulg_tone(texture(" not in text.split("oulg_sample")[1]
    assert "oulg_pf > 1.5 && oulg_pf < 2.5) return oulg_over" not in text, "srlight 0: no compositor light on profile 2"
    # Optics 27: the branch records the decoded level and the displacement; the body applies the dim
    # only at level >= 0.3 and the diagnostic only at >= 0.7.
    assert "highp float oulg_sk = 0.0;" in text and "highp vec2 oulg_sv = vec2(0.0);" in text
    assert "oulg_sk = clamp((k - 0.1) / 1.1, 0.0, 1.0); oulg_sv = oulg_clear2(q, hs, r, k); return oulg_sv;" in text
    assert text.count("oulg_sk >= 0.3 ?") == 1
    check_diag()
    field, text = clear2(generate("shaderefract=1,srband=1,sramp=0.5,srbody=0.15,sredge=64,srcore=64,srdim=0.3"))
    band, amp, l0, edge, core, gain = params(field, text)
    assert (band, l0, edge, core, gain) == (1.0, 0.15, 64.0, 64.0, 0.70)
    assert amp == 0.3999, amp  # (0.75 - 0.15) / 1.5 = 0.4, rounded down
    field, text = clear2(generate("shaderefract=1,srband=2,sramp=-1,srbody=0.2,sredge=50,srcore=40,srdim=0.5"))
    band, amp, l0, edge, core, gain = params(field, text)
    assert (band, amp, l0, core, gain) == (1.0, 0.4499, 0.03, 40.0, 0.92), "invalid values use the defaults"
    assert edge == 40.0, "an outline blur above the core is lowered to the core"
    _, text = clear2(generate("shaderefract=1,srlight=0.3"))
    assert "oulg_pf > 1.5 && oulg_pf < 2.5) return oulg_over(c, oulg_glow(s, uv, 0.300" in text
    print("shade refraction: GLSL parameters, amplitude cap, fallbacks and light ownership passed")


def check_diag():
    """PR 233 final round: no normal program can draw the diagnostic, whatever a tag decodes to."""
    grid = ("oulg_sk >= 0.7", "length(oulg_jx * ts)", "dg * c.a", "fract(uv * ts")
    for cfg in ("shaderefract=1", "shaderefract=1,srrim=0", "shaderefract=1,srfilter=1",
                "shaderefract=1,srlong=1,srrim=0", "shaderefract=1,srdiag=0", "shaderefract=1,srdiag=7",
                "shaderefract=0,srdiag=1", "shaderefract=1,shaderefractdiag=1"):
        for t in generate(cfg):
            hit = [g for g in grid if g in t]
            assert not hit, f"{cfg}: diagnostic text in a normal program: {hit} " + (t[max(0, t.find(hit[0]) - 300):t.find(hit[0]) + 60] if hit else "")
    on = [t for t in generate("shaderefract=1,srdiag=1") if "oulg_shade(" in t]
    assert on and all(t.count("if (oulg_sk >= 0.7) {") == 1 and "length(oulg_jx * ts)" in t for t in on)
    # The two variants differ only by the diagnostic block.
    _, plain = clear2(generate("shaderefract=1"))
    _, diag = clear2(generate("shaderefract=1,srdiag=1"))
    assert diag.replace(DIAG_BLOCK, "", 1) == plain, "srdiag changes only the diagnostic block"
    # Every level the module sends decodes to s < 0.7 except the diagnostic; with srdiag 0 even that
    # one falls through to the gain branch: s >= 0.3 -> 1 - srdim, never a grid.
    print("shade diagnostic: absent from every normal program (8 configurations); srdiag=1 adds only its block")


def smoothstep(a, b, x):
    t = clip((x - a) / (b - a), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def field(qx, qy, hs, r, band_f, a, l0, g=1.0):
    """CPU twin of oulg_clear2: OULG_FS_CLEAR_FIELD_FMT (g = 1, optics 28) or OULG_FS_SHADE_FIELD_FMT."""
    wx, wy = abs(qx) - (hs[0] - r), abs(qy) - (hs[1] - r)
    vx, vy = max(wx, 0.0), max(wy, 0.0)
    l = math.hypot(vx, vy)
    bevel = clip(r * 0.42, 16, 56)
    depth = r - l - min(max(wx, wy), 0.0)
    band = clip(band_f * r, bevel, r)
    big_r = min(hs)
    sx, sy = -big_r * (qx / hs[0]) * l0, -big_r * (qy / hs[1]) * l0
    if l <= 0 or depth <= 0:
        return sx, sy, depth
    nx, ny = (vx / l) * sign(qx), (vy / l) * sign(qy)
    cap = int((0.75 - l0) / 1.5 * 1e4) / 1e4
    m = (ny * ny if hs[0] >= hs[1] else nx * nx) * smoothstep(1.25, 2.0, max(hs) / max(min(hs), 1.0))
    bl = min(band * g, r)
    bw = band + (bl - band) * m
    aw = a + (min(a * g * band / bl, cap) - a) * m
    if depth >= bw:
        return sx, sy, depth
    t = 1 - depth / bw
    d = aw * bw * t * t * (3 - 2 * t)
    return sx - nx * d, sy - ny * d, depth


def check_jacobian(hs, r, band_f, amp, l0, g=1.0, smax_bound=1.001, smin_bound=0.249):
    a = int(min(amp, (0.75 - l0) / 1.5) * 1e4) / 1e4
    h, smin, smax, dmin = 0.05, 9.0, 0.0, 9.0
    for qx in linspace(-hs[0] + 0.2, hs[0] - 0.2, 241):
        for qy in linspace(-hs[1] + 0.2, hs[1] - 0.2, 97):
            if field(qx, qy, hs, r, band_f, a, l0, g)[2] < 0.2:
                continue  # outside the rounded outline: never drawn

            def m(x, y):
                f = field(x, y, hs, r, band_f, a, l0, g)
                return x + f[0], y + f[1]
            px, mx, py, my = m(qx + h, qy), m(qx - h, qy), m(qx, qy + h), m(qx, qy - h)
            hi, lo, det = svd2((px[0] - mx[0]) / (2 * h), (py[0] - my[0]) / (2 * h),
                               (px[1] - mx[1]) / (2 * h), (py[1] - my[1]) / (2 * h))
            smin, smax, dmin = min(smin, lo), max(smax, hi), min(dmin, det)
    assert dmin > 0 and smin >= smin_bound and smax <= smax_bound, (hs, r, band_f, amp, l0, g, dmin, smin, smax)
    return 1 / smin, smax


def outline_point(hs, r, s_len, depth):
    """The point at depth `depth` inside the outline, s_len px along it from the top middle, clockwise."""
    ax, ay = hs[0] - r, hs[1] - r  # arc centre (first quadrant)
    rho = r - depth
    seg = [ax, math.pi / 2 * rho, ay, ay, math.pi / 2 * rho, ax]  # top half, arc, half the side; mirrored
    s = s_len
    if s <= ax:
        return s, hs[1] - depth
    s -= ax
    arc = math.pi / 2 * rho
    if s <= arc:
        th = math.pi / 2 - s / max(rho, 1e-9)
        return ax + rho * math.cos(th), ay + rho * math.sin(th)
    s -= arc
    return hs[0] - depth, ay - min(s, ay)


def check_b1_field():
    """Per-edge displacement of the default field vs optics 28, continuity along the outline, no fold."""
    a = 0.30
    for hs, r in (((670, 108), 107.0), ((670, 193.5), 107.0)):
        def mag(x, y, g):
            f = field(x, y, hs, r, 0.60, a, 0.03, g)
            return math.hypot(f[0], f[1])
        top28, top29 = mag(0, hs[1] - 0.5, 1.0), mag(0, hs[1] - 0.5, 2.0)
        end28, end29 = mag(hs[0] - 0.5, 0, 1.0), mag(hs[0] - 0.5, 0, 2.0)
        dome = 0.03 * min(hs)
        assert abs(end29 - end28) < 1e-9, "the ends keep optics 28's field"
        ratio = (top29 - dome) / (top28 - dome)
        assert 1.95 < ratio < 2.05, (hs, ratio)
        if hs[1] - r > 1:  # a group card's short straight sides keep 28's field too
            side = (hs[0] - 0.5, (hs[1] - r) / 2)
            assert abs(mag(*side, 2.0) - mag(*side, 1.0)) < 1e-9
        # Continuity: |F| along contours inside the outline changes by < 0.6 px per 0.5 px of arc length.
        total = (hs[0] - r) + math.pi / 2 * r + (hs[1] - r)
        for depth in (1.0, 8.0, 24.0, 48.0):
            prev, worst = None, 0.0
            s_len = 0.0
            while s_len < total - 0.5:
                x, y = outline_point(hs, r, s_len, depth)
                cur = mag(x, y, 2.0)
                if prev is not None:
                    worst = max(worst, abs(cur - prev))
                prev, s_len = cur, s_len + 0.5
            assert worst < 0.6, (hs, depth, worst)
        print(f"shade refraction B1 field {2 * hs[0]:.0f}x{2 * hs[1]:.0f}: outline |F| long edge {top28:.1f} -> {top29:.1f} px,"
              f" end {end28:.1f} -> {end29:.1f} px (dome {dome:.1f}); continuous along the outline")


def rim(c, a, gain, w):
    """CPU twin of OULG_FS_SHADE_RIM_FMT's three lines."""
    rl = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
    rk = 1.0 + gain * w * max(a - rl, 0.0)
    k = max(min(rk, a / max(max(c), 1e-3)), 1.0)
    return [v * k for v in c]


def check_rim():
    steps = [i / 8 for i in range(9)]
    for gain in (0.5, 1.5):
        for r_ in steps:
            for g_ in steps:
                for b_ in steps:
                    c = [r_, g_, b_]
                    for w in (0.0, 0.5, 1.0):
                        o = rim(c, 1.0, gain, w)
                        assert max(o) <= 1.0 + 1e-9, (c, o)
                        assert all(x >= y - 1e-12 for x, y in zip(o, c)), "the rim only adds light"
                        k = [x / y for x, y in zip(o, c) if y > 0]
                        assert not k or max(k) - min(k) < 1e-9, "one factor for every channel: hue kept"
                        if w == 0.0:
                            assert o == c
    assert rim([0, 0, 0], 1.0, 1.5, 1.0) == [0, 0, 0], "nothing on black"
    white = rim([0.95, 0.95, 0.95], 1.0, 0.5, 1.0)[0] - 0.95
    blue = rim([0.10, 0.30, 0.80], 1.0, 0.5, 1.0)
    assert white <= 0.03 and blue[2] > 0.95, (white, blue)
    print("shade refraction B1 rim: hue kept, <= alpha, nothing on black, +%.3f on white 0.95, blue 0.80 -> %.3f" % (white, blue[2]))


F28 = """highp vec2 oulg_clear2(highp vec2 q, highp vec2 hs, highp float r, highp float k) {
  highp vec2 w = abs(q) - (hs - vec2(r));
  highp vec2 v = max(w, vec2(0.0));
  highp float l = length(v);
  highp float bevel = clamp(r * 0.42, 16.0, 56.0);
  highp float depth = r - l - min(max(w.x, w.y), 0.0);
  highp float band = clamp(0.6000 * r, bevel, r);
  highp float sb = oulg_smootherstep(0.0, band, depth);
  oulg_bw = sb > 0.0 ? pow(sb, 2.000) : 0.0;
  oulg_br = mix(24.00, 44.00, oulg_bw);
  highp vec2 u = q / max(hs, vec2(1.0));
  highp vec2 s = -min(hs.x, hs.y) * u * (vec2(0.0300) + 0.0000 * u * u);
  if (l <= 0.0 || depth <= 0.0 || depth >= band) return s;
  highp float t = 1.0 - depth / band;
  return s - (v / l) * sign(q) * (0.3000 * band * t * t * (3.0 - 2.0 * t));
}
"""


def check_b1_text():
    # srlong 1 + srrim 0: optics 28's field and body, byte for byte (field from cf00939's generated GLSL).
    f28, t28 = clear2(generate("shaderefract=1,srlong=1,srrim=0,srband=0.6,sramp=0.3"))
    assert f28 == F28, f28
    assert "oulg_rw" not in t28 and shade_fn(t28).count("textureLod(") == 1
    field, text = clear2(generate("shaderefract=1"))
    assert "highp float bl = min(band * 2.0000, r);" in field
    assert "highp float aw = mix(0.4499, min(0.4499 * 2.0000 * band / bl, 0.4800), m);" in field
    assert "* smoothstep(1.25, 2.0, max(hs.x, hs.y) / max(min(hs.x, hs.y), 1.0));" in field
    assert "oulg_rw = depth > 0.0 ? rq * rq : 0.0;" in field and text.count("highp float oulg_rw;\n") == 1
    fn = shade_fn(text)
    assert fn.count("textureLod(") == 1 and "oulg_disc" not in fn and "oulg_bspline" not in fn, "the rim keeps one read"
    assert "  mediump float rk = 1.0 + 0.5000 * oulg_rw * max(c.a - rl, 0.0);\n" in fn
    rimless = fn.replace("  mediump float rl = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));\n", "").replace(
        "  mediump float rk = 1.0 + 0.5000 * oulg_rw * max(c.a - rl, 0.0);\n", "").replace(
        "  c.rgb *= max(min(rk, c.a / max(max(c.r, max(c.g, c.b)), 1e-3)), 1.0);\n", "")
    assert rimless == shade_fn(t28), "the rim adds three lines to the native body, nothing else"
    # Under the disc filter (optics 27's chain) there is no rim: its body stays A2's.
    _, disc = clear2(generate("shaderefract=1,srfilter=1"))
    assert shade_fn(disc) == A2_SHADE_PLAIN and "oulg_rw" not in disc
    # srlong alone keeps the body of 28; srrim alone keeps 28's distribution (G = 1).
    _, lo = clear2(generate("shaderefract=1,srrim=0"))
    assert shade_fn(lo) == shade_fn(t28) and "oulg_rw" not in lo
    f, _ = clear2(generate("shaderefract=1,srlong=1"))
    assert "min(band * 1.0000, r)" in f and "oulg_rw = " in f
    # Out-of-range values fall back; the cap follows srbody.
    f, t = clear2(generate("shaderefract=1,srlong=3,srrim=2"))
    assert "min(band * 2.0000, r)" in f and "1.0 + 0.5000 * oulg_rw" in t
    f, _ = clear2(generate("shaderefract=1,srbody=0.15,srlong=2.5"))
    assert "min(0.3999 * 2.5000 * band / bl, 0.3999)" in f, f  # (0.75 - 0.15) / 1.5, rounded down
    print("shade refraction B1 text: srlong=1 srrim=0 == optics 28; defaults G 2.0, rim 0.5, one read; disc has no rim")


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
    return decoders, offsets, splits


def check_scaled(decoders, offsets, splits):
    """PR 233 final round: a tagged corner radius scaled with the card (the launch collapse reached
    scale 0.9187 on the device) loses its fraction. Count how many scaled tags of each level decode to
    profile 2 at the diagnostic level: the reason the diagnostic must not be compiled into normal programs."""
    fractions = [0.0625, 0.125, 0.1875]
    total = diag = 0
    for lo, hi, base in decoders[:1]:
        for r10 in range(431, 1275, 7):
            r = r10 / 10.0
            for f in fractions[:2]:
                tag = math.floor(r) + f
                if tag > r:
                    tag -= 1.0
                if tag <= 42.0:
                    continue
                for s1000 in range(850, 1000, 3):
                    v = tag * s1000 / 1000.0
                    frac = v - math.floor(v)
                    total += 1
                    if lo < frac < hi and clip((frac - base) / 0.15, 0.0, 1.0) >= splits[1]:
                        diag += 1
    assert diag > 0, "a scaled non-diagnostic tag can decode to the diagnostic level"
    print(f"shade refraction scaled tags: {diag}/{total} non-diagnostic tags scaled by 0.85-1.0 decode to the "
          f"diagnostic level; with srdiag 0 those programs have no diagnostic to draw")


def main():
    check_text()
    check_filter()
    _, text = clear2(generate("shaderefract=1,srdiag=1"))
    check_scaled(*check_levels(text))
    cases = [((670, 108), 108, 0.60, 0.30, 0.03), ((400, 60), 58.2, 0.60, 0.30, 0.03), ((670, 300), 108, 0.60, 0.30, 0.03),
             ((670, 108), 107.17, 1.0, 0.5, 0.15), ((670, 108), 108, 0.42, 0.5, 0.0)]
    mags = [check_jacobian(*c)[0] for c in cases]
    assert mags[0] < 1.95, mags[0]
    print("shade refraction field (srlong 1): det > 0, 0.25 <= sigma <= 1 over the drawn domain; max magnification "
          + ", ".join(f"{m:.2f}x" for m in mags))
    check_b1_text()
    check_b1_field()
    # The long-edge weight turns with the normal on the arcs, where the radial displacement then varies
    # along the outline: a shear on top of the radial compression. At the defaults (G 2) magnification
    # stays <= 2.6x and the tangential stretch <= 8 %; with 28's band and amplitude and G up to 2.5,
    # <= 3.8x and <= 11 %. Where the
    # amplitude already sits at the fold cap (sramp 0.5 or srbody 0.15) the shear takes sigma_min to
    # 0.18 on the arcs (<= 5.5x locally): still det > 0 everywhere, never a fold.
    b1 = [((670, 108), 107, 0.60, 0.30, 0.03, 2.0), ((670, 193.5), 107, 0.60, 0.30, 0.03, 2.0),
          ((400, 60), 58.2, 0.60, 0.30, 0.03, 2.0), ((670, 300), 108, 0.60, 0.30, 0.03, 2.0),
          ((500, 330), 107, 0.60, 0.30, 0.03, 2.5), ((670, 108), 107, 0.60, 0.30, 0.03, 2.5)]
    res = [check_jacobian(*c[:5], g=c[5], smax_bound=1.12, smin_bound=0.26) for c in b1]
    print("shade refraction B1 field (28's band and amplitude, srlong <= 2.5): det > 0, sigma_min >= 0.26, sigma_max <= 1.12;"
          " max magnification / stretch " + ", ".join(f"{m:.2f}x/{s:.2f}" for m, s in res))
    ext = [((670, 108), 107.17, 1.0, 0.5, 0.15, 2.5), ((670, 108), 108, 0.42, 0.5, 0.0, 2.5),
           ((670, 193.5), 107, 0.42, 0.40, 0.15, 2.5), ((670, 108), 107, 0.60, 0.50, 0.0, 2.0),
           ((670, 193.5), 107, 1.0, 0.30, 0.03, 2.5)]
    res = [check_jacobian(*c[:5], g=c[5], smax_bound=1.21, smin_bound=0.18) for c in ext]
    # Optics 32 defaults: band r, amplitude .45 (long edges at the cap .48). The tangential singular
    # value at an arc is 1 - A t (3 - 2t) - l0 >= 1 - 1.125 A - l0, so the ends stay fold-free too.
    d32 = [((670, 108), 107, 1.0, 0.45, 0.03, 2.0), ((670, 193.5), 107, 1.0, 0.45, 0.03, 2.0),
           ((400, 60), 58.2, 1.0, 0.45, 0.03, 2.0), ((670, 300), 108, 1.0, 0.45, 0.03, 2.0)]
    r32 = [check_jacobian(*c[:5], g=c[5], smax_bound=1.02, smin_bound=0.24) for c in d32]
    print("shade refraction field (optics 32 defaults): det > 0, sigma_min >= 0.24; max magnification / stretch "
          + ", ".join(f"{m:.2f}x/{s:.2f}" for m, s in r32))
    print("shade refraction B1 field (range extremes): det > 0, sigma_min >= 0.18, sigma_max <= 1.21;"
          " max magnification / stretch " + ", ".join(f"{m:.2f}x/{s:.2f}" for m, s in res))
    check_rim()


main()
