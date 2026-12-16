#!/usr/bin/env python3
"""InstallerX dialog lens (refract.h OULG_FS_IX_*, ixmode 1).

usage: ix_check.py <refract_check binary> <dump>

 - identity: ix unset and ix=0 with every ix* parameter set produce byte-identical programs, and no
   program mentions the dialog lens;
 - ix=1: the vertex rewrite decodes r x.75 to kp 9, the FillRRect fragment captures the texture shift
   and dispatches profile 4 to oulg_ix, the clip program decodes rph x.25;
 - the slab amplitude is capped at min(0.5, (0.75 - lens) / 1.5);
 - the field (Python twin of oulg_ix_field) keeps every Jacobian eigenvalue of p -> p + s(p) >= 0.25
   (no fold, at most 4x magnification) over the parameter range and dialog shapes.
"""
import subprocess
import sys
import tempfile
from pathlib import Path

import math

rc, dump = sys.argv[1], sys.argv[2]
fails = []


def gen(args):
    out = Path(tempfile.mkdtemp())
    cmd = [rc, dump, str(out), "0"] + ([args] if args else [])
    subprocess.run(cmd, check=True, capture_output=True, text=True)
    return {p.name: p.read_text() for p in sorted(out.glob("mod_*"))}


base = gen("")
off = gen("ix=0,ixlens=0.5,ixband=0.5,ixamp=0.1,ixdisp=0.2,ixlift=1,ixsat=1.5,ixlight=1,ixlwidth=12,ixbody=0.5,ixrim=0.9,ixline=0.2,ixprism=3,ixspec=0.5,ixveil=0.4,ixundim=0.5,ixabsorb=0.3,ixcorner=1")
if base != off:
    fails.append("identity: ix=0 with parameters differs from ix unset")
if any("oulg_ix" in t or "9.0 :" in t for t in base.values()):
    fails.append("identity: the dialog lens is emitted while off")

on = gen("ix=1")
verts = [t for n, t in on.items() if n.endswith(".vert")]
frags = [t for n, t in on.items() if n.endswith(".frag")]
if not verts or not all("vec4(oulg_ok ? (oulg_f > 0.74 && oulg_f < 0.76) ? 9.0 : (" in t for t in verts):
    fails.append("ix=1: vertex carrier decode missing")
fill = [t for t in frags if "voulg_tag" in t and "uinnerRect" not in t]
clip = [t for t in frags if "uinnerRect" in t]
for t in fill:
    if "oulg_ixd = oulg_tx * oulg_ds.x + oulg_ty * oulg_ds.y;" not in t and "oulg_sample" in t:
        fails.append("ix=1: FillRRect shift capture missing")
    if "oulg_sample" in t and t.count("oulg_pf > 3.5 ? oulg_ix(s, uv)") != 2:
        fails.append("ix=1: FillRRect dispatch missing")
    if "if (oulg_pf > 3.5) return oulg_ix_field(q, hs, r);" not in t \
            and "if (oulg_pf > 3.5) return oulg_ix_fold(q, hs, r, oulg_ix_field(q, hs, r));" not in t:
        fails.append("ix=1: field ladder missing")
for t in clip:
    if "(oulg_f > 0.24 && oulg_f < 0.26) ? 9.0 : (" not in t or "oulg_ixd = oulg_dx" not in t:
        fails.append("ix=1: clip carrier decode or capture missing")
if not fill or not clip:
    fails.append(f"ix=1: programs fill={len(fill)} clip={len(clip)}")

capped = gen("ix=1,ixlens=0.6,ixamp=0.5")
if not any("(0.0999 * band" in t or "(0.1000 * band" in t for t in capped.values()):
    fails.append("cap: ixamp not capped at (0.75 - 0.6) / 1.5")


def field(q, hs, r, lens, band, amp):
    w = (abs(q[0]) - (hs[0] - r), abs(q[1]) - (hs[1] - r))
    v = (max(w[0], 0.0), max(w[1], 0.0))
    l = math.hypot(*v)
    depth = r - l - min(max(w[0], w[1]), 0.0)
    b = min(max(band * r, 8.0), r)
    R = min(hs)
    s = [-lens * q[0] * R / hs[0], -lens * q[1] * R / hs[1]]
    if l <= 0.0 or depth <= 0.0 or depth >= b:
        return s
    n = (v[0] / l * math.copysign(1, q[0]), v[1] / l * math.copysign(1, q[1]))
    t = 1.0 - depth / b
    m = amp * b * t * t * (3.0 - 2.0 * t)
    return [s[0] - n[0] * m, s[1] - n[1] * m]


# sf.ixcorner / sf.ixabsorb: emitted by default, absent at 0.
if not all("oulg_ix_fold(q, hs, r, oulg_ix_field(q, hs, r))" in t for t in fill + clip):
    fails.append("ixcorner: corner fold not dispatched by default")
if not any("rgb *= 1.0 - 0.1800 * exp(-0.08 * (dp - 4.0)" in t for t in frags):
    fails.append("ixabsorb: edge absorption missing at its default")
bare = gen("ix=1,ixcorner=0,ixabsorb=0")
if any("oulg_ix_fold" in t or "mediump float yb" in t for t in bare.values()):
    fails.append("ixcorner/ixabsorb: emitted at 0")


def fold(q, hs, r, s):
    p = (q[0] + s[0], q[1] + s[1])
    c = (hs[0] - (r + 1.5), hs[1] - (r + 1.5))
    a = (abs(p[0]) - c[0], abs(p[1]) - c[1])
    if a[0] <= 0.0 or a[1] <= 0.0:
        return s
    m = 2.0 * min(a)
    return [math.copysign(1, p[0]) * (c[0] + a[0] - m) - q[0], math.copysign(1, p[1]) * (c[1] + a[1] - m) - q[1]]


# Every card pixel samples outside the corner squares (side ceil(r) + 1), and the fold is continuous.
for lens in (0.0, 0.25):
    amp = min(0.5, (0.75 - lens) / 1.5)
    for hs, r in (((305.0, 335.0), 52.75), ((540.0, 700.0), 84.75)):
        side = math.ceil(r + 0.25) + 1.0
        prev = None
        for i in range(0, 241):
            for j in range(0, 241):
                q = (hs[0] * (i / 120.0 - 1.0) * 0.999, hs[1] * (j / 120.0 - 1.0) * 0.999)
                w = (abs(q[0]) - (hs[0] - r), abs(q[1]) - (hs[1] - r))
                if math.hypot(max(w[0], 0.0), max(w[1], 0.0)) > r:
                    continue
                s = fold(q, hs, r, field(q, hs, r, lens, 0.85, amp))
                p = (q[0] + s[0], q[1] + s[1])
                if abs(p[0]) > hs[0] - side + 1e-3 and abs(p[1]) > hs[1] - side + 1e-3:
                    fails.append(f"ixcorner: sample in a corner square at q={q}")
                    break
        for k in range(1, 400):
            # Along the corner diagonal and both square edges the fold has no jump.
            for d in ((1.0, 1.0), (1.0, 0.3), (0.3, 1.0)):
                t = k / 400.0 * r * 0.7
                q0 = (hs[0] - r - 1.5 + t * d[0], hs[1] - r - 1.5 + t * d[1])
                q1 = (q0[0] + 0.01, q0[1] + 0.01)
                s0 = fold(q0, hs, r, [0.0, 0.0]); s1 = fold(q1, hs, r, [0.0, 0.0])
                if math.hypot(s1[0] - s0[0], s1[1] - s0[1]) > 0.1:
                    fails.append(f"ixcorner: fold jumps at {q0}")
                    break

worst = 9.0
for lens in (0.0, 0.25, 0.45, 0.6):
    amp = min(0.5, (0.75 - lens) / 1.5)
    for band in (0.1, 0.85, 1.0):
        for hs, r in (((504.0, 330.0), 84.75), ((540.0, 700.0), 84.75), ((300.0, 90.0), 60.75)):
            h = 0.25
            for i in range(0, 121):
                for j in range(0, 121):
                    q = (hs[0] * (i / 60.0 - 1.0) * 0.999, hs[1] * (j / 60.0 - 1.0) * 0.999)
                    a = field((q[0] + h, q[1]), hs, r, lens, band, amp)
                    b0 = field((q[0] - h, q[1]), hs, r, lens, band, amp)
                    c = field((q[0], q[1] + h), hs, r, lens, band, amp)
                    d = field((q[0], q[1] - h), hs, r, lens, band, amp)
                    j11 = 1 + (a[0] - b0[0]) / (2 * h); j12 = (c[0] - d[0]) / (2 * h)
                    j21 = (a[1] - b0[1]) / (2 * h); j22 = 1 + (c[1] - d[1]) / (2 * h)
                    tr, det = j11 + j22, j11 * j22 - j12 * j21
                    disc = max(tr * tr / 4 - det, 0.0)
                    worst = min(worst, tr / 2 - math.sqrt(disc))
if worst < 0.25 - 2e-3:
    fails.append(f"field: smallest Jacobian eigenvalue {worst:.4f} < 0.25")

for f in fails:
    print("FAIL", f)
print(f"ix: identity off, carrier on, cap, field min eigenvalue {worst:.4f}" if not fails else "ix: FAILED")
sys.exit(1 if fails else 0)
