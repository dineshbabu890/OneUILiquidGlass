#!/usr/bin/env python3
"""PR 235 R5c: host simulation of a refracting shade card crossing a large clock (numpy only).

The R5b device frames showed a card over an app's 15:46 clock drawing "stretched" bright copies of the
digits, while the panel around it hid the clock. This model reproduces that path off the device and
compares operator designs before any of them is compiled:

  panel(x) = OP(T_panel)(x)                       panel texture: the backdrop blurred at the panel radius
  card(x)  = OP(T_card)(x + F(x - card centre))   card texture: blurred at the card region's radius;
                                                  F = the approved profile-2 field (optics 29, CPU twin of
                                                  OULG_FS_SHADE_FIELD_FMT, the device's sf.clear defaults)

OP reads only the blurred texture, at the refracted coordinate, with taps at screen-pixel offsets (the
texture Jacobian oulg_jx / oulg_jy maps one screen pixel to one texel here): exactly what the generated
GLSL does (struct_render_check.py proves the GLSL equals the numpy operator within 2/255).

Stand-ins, not device data: RenderEngine's Kawase blur is a Gaussian of AOSP's sigma (0.57735 r + 0.5);
the texture is not downsampled; no dim gain, no rim. The numbers are proxies on a synthetic scene: they
rank designs, they do not measure legibility on the phone.

Metrics, over the card's interior (depth > 3 px) or the panel around it:
  digit   correlation of the output luma with the clock's own shape, seen through the same field
          (1 = the digits are drawn as they are; what makes them readable);
  ghost   RMS of the output's structure (luma minus a 24 px Gaussian of it) that is NOT explained by
          that shape (regression residual): stretched duplicate contours the operator adds;
  edge    max |card - panel| just inside the outline where the field is ~0 (the card does not continue
          the panel when the two textures differ);
  chroma  RMS change of the chroma (rgb - luma) against the same path without the operator;
  flicker mean |frame-to-frame change| inside the card while it scrolls 4 px per frame over the clock,
          against the operator-off path (1 = no added temporal change).
Usage: python3 tools/shade_card_struct_sim.py [--png DIR] [--more]   (table)
       python3 tools/shade_card_struct_sim.py --check                    (CI assertions, a 1440 x 480 crop)

R5d: residual clock contrast and colour blotch metrics (`residual`).
R5e: --check compares the deviation rule the R5d device ran (50/20 and its intended 50/50) with the
context rule on three rings that replaced it (`design_rings3`), on the clock and on single objects
(`pearl`: core retention, pearl index, halo, new extrema).
"""
import sys
from pathlib import Path

import numpy as np

H, W = 1000, 1440
LUMA = np.array([0.2126, 0.7152, 0.0722])


def sigma(radius):
    return 0.57735 * radius + 0.5 if radius > 0 else 0.0


def gauss(img, s):
    if s <= 0:
        return img.copy()
    fy = np.fft.fftfreq(img.shape[0])[:, None]
    fx = np.fft.fftfreq(img.shape[1])[None, :]
    g = np.exp(-2.0 * np.pi ** 2 * s ** 2 * (fx ** 2 + fy ** 2))
    if img.ndim == 2:
        return np.real(np.fft.ifft2(np.fft.fft2(img) * g))
    return np.real(np.fft.ifft2(np.fft.fft2(img, axes=(0, 1)) * g[..., None], axes=(0, 1)))


def blurred(img, radius):
    """Edge-padded Gaussian (the FFT is circular): the frame's own edge colour continues outside."""
    pad = int(4 * sigma(radius)) + 2
    p = np.pad(img, ((pad, pad), (pad, pad), (0, 0)), mode="edge")
    return gauss(p, sigma(radius))[pad:-pad, pad:-pad]


SEG = {'1': 'bc', '4': 'bcfg', '5': 'acdfg', '6': 'acdefg'}


def digit(mask, ch, x0, y0, h=290, w=160, t=44):
    m = h // 2
    r = {'a': (x0, y0, x0 + w, y0 + t), 'g': (x0, y0 + m - t // 2, x0 + w, y0 + m + t // 2),
         'd': (x0, y0 + h - t, x0 + w, y0 + h), 'f': (x0, y0, x0 + t, y0 + m), 'b': (x0 + w - t, y0, x0 + w, y0 + m),
         'e': (x0, y0 + m, x0 + t, y0 + h), 'c': (x0 + w - t, y0 + m, x0 + w, y0 + h)}
    for s in SEG[ch]:
        a, b, c, d = r[s]
        mask[b:d, a:c] = 1.0


def scene():
    """A dark app (the collector's clock pattern): white 15:46 at about the device's size, coloured
    patches, small text lines."""
    y = np.linspace(0, 1, H)[:, None, None]
    img = np.broadcast_to(np.array([0.09, 0.11, 0.15]) * (1 - y) + np.array([0.16, 0.19, 0.24]) * y, (H, W, 3)).copy()
    clock = np.zeros((H, W))
    for i, ch in enumerate('1546'):
        digit(clock, ch, 180 + i * 230 + (70 if i > 1 else 0), 110)
    clock[180:224, 686:730] = 1.0
    clock[300:344, 686:730] = 1.0
    img = img * (1 - clock[..., None]) + 0.97 * clock[..., None]
    for (yy, xx), c in zip(((560, 90), (600, 900), (760, 480)), ((0.95, 0.60, 0.15), (0.20, 0.80, 0.70), (0.85, 0.20, 0.40))):
        img[yy:yy + 120, xx:xx + 200] = c
    # a saturated patch beside the clock, inside the card's band: chroma and clipping under the field
    img[160:330, 1215:1385] = (0.98, 0.52, 0.05)
    rng = np.random.default_rng(5)
    text = np.zeros((H, W))
    for row in range(450, 530, 22):
        for col in range(60, 1380, 13):
            if rng.random() < 0.2:
                continue
            x0 = col + rng.integers(0, 9)
            text[row:row + 14, x0:x0 + 3] = 1.0
    img = img * (1 - text[..., None]) + 0.85 * text[..., None]
    return img, clock


def smoothstep(a, b, x):
    t = np.clip((x - a) / (b - a), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def field(qx, qy, hs, r, band_f=0.60, amp=0.30, l0=0.03, g=2.0):
    """Vectorised twin of OULG_FS_SHADE_FIELD_FMT (sfhook/tools/shade_field_check.py `field`)."""
    a = int(min(amp, (0.75 - l0) / 1.5) * 1e4) / 1e4
    wx, wy = np.abs(qx) - (hs[0] - r), np.abs(qy) - (hs[1] - r)
    vx, vy = np.maximum(wx, 0.0), np.maximum(wy, 0.0)
    l = np.hypot(vx, vy)
    bevel = np.clip(r * 0.42, 16, 56)
    depth = r - l - np.minimum(np.maximum(wx, wy), 0.0)
    band = np.clip(band_f * r, bevel, r)
    big = min(hs)
    sx, sy = -big * (qx / hs[0]) * l0, -big * (qy / hs[1]) * l0
    ok = (l > 0) & (depth > 0)
    ls = np.where(l > 0, l, 1.0)
    nx, ny = (vx / ls) * np.sign(qx), (vy / ls) * np.sign(qy)
    cap = int((0.75 - l0) / 1.5 * 1e4) / 1e4
    m = (ny * ny if hs[0] >= hs[1] else nx * nx) * smoothstep(1.25, 2.0, max(hs) / max(min(hs), 1.0))
    bl = min(band * g, r)
    bw = band + (bl - band) * m
    aw = a + (min(a * g * band / bl, cap) - a) * m
    t = 1 - depth / bw
    d = np.where(ok & (depth < bw), aw * bw * t * t * (3 - 2 * t), 0.0)
    return sx - nx * d, sy - ny * d, depth


def bilinear(img, x, y):
    """Bilinear read clamped to the texture (textureLod on a clamp-to-edge texture). The integer cell
    is clamped and asserted: on CI's Python 3.14 a NumPy 2.2.6 built from source (no cp314 wheel)
    indexed one row past a cell that the assert had just bounded; CI now installs a binary wheel."""
    x = np.asarray(x, np.float64); y = np.asarray(y, np.float64)
    assert np.isfinite(x).all() and np.isfinite(y).all(), "non-finite sample coordinate"
    h, w = img.shape[0], img.shape[1]
    x = np.minimum(np.maximum(x, 0.0), w - 1.0); y = np.minimum(np.maximum(y, 0.0), h - 1.0)
    x0 = np.minimum(np.maximum(np.floor(x).astype(np.int64), 0), w - 2)
    y0 = np.minimum(np.maximum(np.floor(y).astype(np.int64), 0), h - 2)
    assert 0 <= y0.min() and y0.max() <= h - 2 and 0 <= x0.min() and x0.max() <= w - 2, \
        ("cell out of range", img.shape, y0.min(), y0.max(), x0.min(), x0.max(), float(y.max()), float(x.max()))
    fx = (x - x0)[..., None]; fy = (y - y0)[..., None]
    a, b, c, d = img[y0, x0], img[y0, x0 + 1], img[y0 + 1, x0], img[y0 + 1, x0 + 1]
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


def vogel(n, reach):
    i = np.arange(n) + 0.5
    rad = reach * np.sqrt(i / n)
    ang = i * 2.399963
    return [(float(a), float(b)) for a, b in np.stack([rad * np.cos(ang), rad * np.sin(ang)], 1)]


# The operator family. Each design is (taps [(dx, dy, weight)], include_centre_weight) and the struct.h
# weight w = k smoothstep(lo, lo + 0.17, d / (m + 0.06)), luma moved toward m by w, same offset on rgb.
def design_vogel(n, reach):
    return [(dx, dy, 1.0) for dx, dy in vogel(n, reach)], 0.0


def design_rings(n, reach, centre=1.0):
    """R5c: point-symmetric taps (pairs at +o and -o) on rings at reach/2 and reach, the centre
    included, Gaussian-like weights: a zero-phase low-pass of the texture (no net shift of any
    structure), whose sparse sampling the source blur already band-limits when the tap spacing stays
    under ~2 sigma of it."""
    taps = []
    half = n // 2
    inner = half // 2
    for i in range(inner):
        a = np.pi * (i + 0.25) / inner
        o = (0.5 * reach * np.cos(a), 0.5 * reach * np.sin(a))
        taps += [(o[0], o[1], 1.0), (-o[0], -o[1], 1.0)]
    outer = half - inner
    for i in range(outer):
        a = np.pi * (i + 0.75) / outer
        o = (reach * np.cos(a), reach * np.sin(a))
        taps += [(o[0], o[1], 0.5), (-o[0], -o[1], 0.5)]
    return taps, centre


# R5e: three rings (reach / 2, reach, 2 x reach), pairs split per tap count, weights 1, 1/2, 1/4
# (struct.h OULG_STRUCT_RING<n>), and the context rule: w = k smoothstep(0, lo, |l0 - m| / (m + 0.06)).
SPLIT3 = {4: (1, 1, 0), 6: (1, 1, 1), 8: (2, 1, 1), 12: (2, 2, 2)}


def design_rings3(n, reach, k=0.6, centre=1.0):
    taps = []
    for ring, (pairs, r, wt) in enumerate(zip(SPLIT3[n], (0.5, 1.0, 2.0), (1.0, 0.5, 0.25))):
        for i in range(pairs):
            a = np.pi * (i + 0.25 + ring / 3.0) / pairs
            o = (r * reach * np.cos(a), r * reach * np.sin(a))
            taps += [(o[0], o[1], wt), (-o[0], -o[1], wt)]
    return taps, centre, "context", k


def operate(tex, xs, ys, design, k=0.85, lo=0.08):
    """struct.h on the blurred texture. A two-element design is R5c/R5d's deviation rule (w from the
    taps' RMS deviation d), a four-element one (taps, centre, rule, k) names its rule and strength."""
    taps, centre = design[0], design[1]
    rule = design[2] if len(design) > 2 else "deviation"
    if len(design) > 3:
        k = design[3]
    c = bilinear(tex, xs, ys)
    l0 = c @ LUMA
    tw = sum(t[2] for t in taps) + centre
    m = centre * l0
    m2 = centre * l0 ** 2
    for dx, dy, wt in taps:
        l = bilinear(tex, xs + dx, ys + dy) @ LUMA
        m = m + wt * l; m2 = m2 + wt * l * l
    m /= tw
    if rule == "context":
        w = k * smoothstep(0.0, lo, np.abs(l0 - m) / (m + 0.06))
    else:
        d = np.sqrt(np.maximum(m2 / tw - m * m, 0))
        w = k * smoothstep(lo, lo + 0.17, d / (m + 0.06))
    return np.clip(c + ((m - l0) * w)[..., None], 0, 1), w


CARD = dict(cx=720.0, hs=(660.0, 108.0), r=100.0)


def render(src, clock, panel_r, card_r, design, card_cy, struct=True):
    """The panel everywhere, the card over it (pixel-exact composition at the card's interior)."""
    tp = blurred(src, panel_r)
    tc = tp if card_r == panel_r else blurred(src, card_r)
    ys, xs = np.mgrid[0:H, 0:W].astype(float)
    panel = operate(tp, xs, ys, design)[0] if struct and design else tp.copy()
    qx, qy = xs - CARD['cx'], ys - card_cy
    fx, fy, depth = field(qx, qy, CARD['hs'], CARD['r'])
    inside = depth > 0
    sx, sy = xs[inside] + fx[inside], ys[inside] + fy[inside]
    out = panel.copy()
    out[inside] = operate(tc, sx, sy, design)[0] if struct and design else bilinear(tc, sx, sy)
    shape = gauss(clock, 6.0)
    seen = np.zeros_like(clock)
    seen[inside] = bilinear(shape[..., None], sx, sy)[..., 0]
    seen[~inside] = shape[~inside]
    return out, depth, seen, np.hypot(fx, fy)


def metrics(out, ref_off, depth, seen, panel_ref, field_mag):
    inner = depth > 3
    yl = out @ LUMA
    hp = yl - gauss(yl, 24.0)
    sh = seen - gauss(seen, 24.0)
    a, b = hp[inner], sh[inner]
    beta = (a * b).sum() / max((b * b).sum(), 1e-9)
    ghost = float(np.sqrt(np.mean((a - beta * b) ** 2)))
    yi = yl[inner]; si = seen[inner]
    corr = float(np.corrcoef(yi, si)[0, 1])
    # where the field is about zero (the card's middle) the card should be the panel's own pixel
    still = (depth > 40) & (np.abs(field_mag) < 0.5)
    edge = float(np.abs(out[still] - panel_ref[still]).max())
    ch = (out - (out @ LUMA)[..., None]) - (ref_off - (ref_off @ LUMA)[..., None])
    chroma = float(np.sqrt(np.mean(ch[inner] ** 2)))
    return corr, ghost, edge, chroma


def panel_digit(out, clock):
    """Panel only (outside the card): correlation of the luma with the clock's shape in the clock box."""
    box = (slice(100, 420), slice(160, 1300))
    return float(np.corrcoef((out @ LUMA)[box].ravel(), gauss(clock, 6.0)[box].ravel())[0, 1])


def flicker(src, clock, panel_r, card_r, design, base=None):
    frames = [render(src, clock, panel_r, card_r, design, cy)[0] for cy in (250.0, 254.0, 258.0)]
    _, depth, _, _ = render(src, clock, panel_r, card_r, None, 254.0, struct=False)
    inner = depth > 3
    change = float(np.mean([np.abs(frames[i + 1] - frames[i])[inner].mean() for i in range(2)]))
    return change


CONFIGS = [
    # name, panel radius, card radius, design (None: operator off)
    ("R4 approved: 40/40, off", 40, 40, None),
    ("R5b device: 40/20, off", 40, 20, None),
    ("R5b device: 40/20, vogel4 r64", 40, 20, design_vogel(4, 64)),
    ("matched 40/40, vogel4 r64", 40, 40, design_vogel(4, 64)),
    ("matched 40/40, vogel8 r48", 40, 40, design_vogel(8, 48)),
    ("matched 40/40, vogel8 r64", 40, 40, design_vogel(8, 64)),
    ("matched 40/40, rings8 r48", 40, 40, design_rings(8, 48)),
    ("matched 40/40, rings8 r64", 40, 40, design_rings(8, 64)),
    ("matched 40/40, rings12 r64", 40, 40, design_rings(12, 64)),
    ("40/20, rings8 r48", 40, 20, design_rings(8, 48)),
]
if "--more" in sys.argv:
    CONFIGS = [CONFIGS[0], CONFIGS[2], CONFIGS[7],
               ("matched 40/40, rings8 r56", 40, 40, design_rings(8, 56)),
               ("matched 40/40, rings8 r64 c2", 40, 40, design_rings(8, 64, 2.0)),
               ("matched 40/40, rings6 r64", 40, 40, design_rings(6, 64)),
               ("matched 40/40, rings4 r48", 40, 40, design_rings(4, 48)),
               ("40/20, rings8 r64", 40, 20, design_rings(8, 64))]


def ring_table(path, n):
    """OULG_STRUCT_RING<n> as struct.h compiles it."""
    import re
    text = Path(path).read_text()
    body = re.search(r"OULG_STRUCT_RING%d\[%d\]\[3\] = \{(.*?)\};" % (n, n), text, re.S).group(1)
    return [tuple(float(v) for v in row.split(",")) for row in re.findall(r"\{([^{}]+)\}", body)]


def residual(out, depth, clock, src):
    """R5d: the clock's residual contrast (digit pixels minus nearby background, over the source's own
    contrast) inside the card and on the panel beside it; and the sharpness of the colour patches inside
    the card (RMS of the chroma's detail above a 24 px Gaussian): concentrated blotches score high."""
    yl = out @ LUMA
    inner = depth > 3
    dm = gauss(clock, 2.0) > 0.95
    bg = gauss(clock, 30.0) < 0.02
    rows = np.zeros_like(clock, bool)
    rows[150:360, 160:1200] = True
    ys = src @ LUMA
    c_src = ys[dm & rows].mean() - ys[bg & rows].mean()
    card = (yl[inner & dm & rows].mean() - yl[inner & bg & rows].mean()) / c_src
    out_card = ~(depth > 0)
    box = np.zeros_like(clock, bool)
    box[100:420, 160:1200] = True
    panel = (yl[out_card & dm & box].mean() - yl[out_card & bg & box].mean()) / c_src
    ch = out - yl[..., None]
    hp = ch - gauss(ch, 24.0)
    return float(card), float(panel), float(np.sqrt(np.mean(hp[inner] ** 2)))


def pearl(design, radius=50, size=160, kind="disk"):
    """R5e: one white object on the dark app background, blurred at the panel radius, through the
    operator, on the line through its centre. Returns (core retention: output core contrast over the
    native one; pearl index: retention at the core over retention where the native profile is at half
    its peak, > 1 = a core kept brighter than its flanks; halo: the largest raise of the surroundings
    beyond the native profile's 5 % point, over the native peak; ripple: the largest outward increase of
    the profile, over the peak, a new extremum)."""
    h, w = 900, 1400
    bg, fg = 0.12, 0.97
    img = np.full((h, w, 3), bg)
    yy, xx = np.mgrid[0:h, 0:w]
    cx, cy = w // 2, h // 2
    if kind == "disk":
        img[(xx - cx) ** 2 + (yy - cy) ** 2 <= (size / 2) ** 2] = fg
    else:
        img[(np.abs(xx - cx) <= size / 2) & (np.abs(yy - cy) <= 300)] = fg
    tex = blurred(img, radius)
    xs = np.arange(cx - 400, cx + 401).astype(float)
    pn = tex[cy, cx - 400:cx + 401] @ LUMA - bg
    po = operate(tex, xs, np.full_like(xs, cy), design)[0] @ LUMA - bg if design else pn
    pk, c = pn.max(), 400
    half = c + int(np.argmax(pn[c:] < 0.5 * pk))
    far = c + int(np.argmax(pn[c:] < 0.05 * pk))
    core = po[c] / pn[c]
    return (float(core), float(core / (po[half] / pn[half])), float(max(0.0, (po[far:] - pn[far:]).max()) / pk),
            float(max(0.0, np.diff(po[c:]).max()) / pk))


def check():
    """CI (sfhook/tools/check.sh): a 1440 x 480 crop (the clock, the card, a saturated patch), the
    approved field, and single objects. R5e: the R5d device ran panel 50 / card 20 with the deviation
    rule (rings 8 taps, reach 64, k 0.85); its intended 50/50 kept the same rule. The chosen operator is
    the context rule on three rings (12 taps, reach 96, k 0.6) at 50/50. Asserts that the chosen one
    attenuates a numeral's and a 160 px disc's core as much as their flanks (no pearl) where the
    deviation rule keeps the disc's core, adds no halo or new extremum beyond bounds, lowers the clock in
    the card and on the panel, continues the panel, adds no duplicate contours or temporal change, keeps
    chroma, and that struct.h compiles the taps this model evaluates."""
    global H
    H = 480
    root = Path(__file__).resolve().parents[1]
    for n in (4, 6, 8, 12):
        got = ring_table(root / "sfhook/struct.h", n)
        want = [(round(x, 6), round(y, 6), w) for x, y, w in design_rings3(n, 1.0)[0]]
        assert len(got) == n and all(abs(a - c) < 2e-6 and abs(b - d) < 2e-6 and e == f
                                     for (a, b, e), (c, d, f) in zip(got, want)), (n, got, want)
    src, clock = scene()
    cy = 254.0
    res = {}
    r5d = design_rings(8, 64)
    chosen = design_rings3(12, 96)
    for key, pr, cr, design in (("r4", 40, 40, None), ("device", 50, 20, r5d), ("r5d", 50, 50, r5d), ("chosen", 50, 50, chosen)):
        out, depth, seen, fm = render(src, clock, pr, cr, design, cy, struct=design is not None)
        off, _, _, _ = render(src, clock, pr, cr, None, cy, struct=False)
        tp = blurred(src, pr)
        ys, xs = np.mgrid[0:H, 0:W].astype(float)
        panel_ref = operate(tp, xs, ys, design)[0] if design else tp
        corr, ghost, middle, chroma = metrics(out, off, depth, seen, panel_ref, fm)
        card, panel, blotch = residual(out, depth, clock, src)
        res[key] = dict(ghost=ghost, middle=middle, chroma=chroma, card=card, panel=panel, blotch=blotch,
                        flicker=flicker(src, clock, pr, cr, design))
        for size, kind in ((160, "disk"), (44, "bar")):
            res[key].update(zip((f"core{size}", f"pearl{size}", f"halo{size}", f"ripple{size}"), pearl(design, pr, size, kind)))
        print(key, " ".join(f"{k}={v:.4f}" for k, v in res[key].items()))
    dev, r5, ch = res["device"], res["r5d"], res["chosen"]
    assert r5["core160"] >= 0.95 and r5["pearl160"] > 1.02, ("the deviation rule should keep the disc's core (the pearl)", r5)
    assert ch["core160"] <= 0.85 and ch["pearl160"] <= 0.97 and ch["pearl44"] <= 0.97, ("pearl: a core kept brighter than its flanks", ch)
    assert ch["core44"] <= r5["core44"] - 0.05, ("the numeral's core is not attenuated more than R5d", ch, r5)
    assert max(ch["halo160"], ch["halo44"]) <= 0.15 and max(ch["ripple160"], ch["ripple44"]) <= 0.02, ("halo or new extremum", ch)
    assert ch["middle"] <= 0.01 and dev["middle"] >= 0.05, ("card does not continue the panel / unequal radii unseen", ch, dev)
    assert ch["card"] <= r5["card"] - 0.04 and ch["panel"] <= r5["panel"] - 0.04, ("the clock is not lower than R5d's", ch, r5)
    assert ch["ghost"] <= r5["ghost"] and ch["flicker"] <= r5["flicker"], ("duplicate contours or temporal change", ch, r5)
    assert ch["chroma"] <= 0.01 and ch["blotch"] <= r5["blotch"] + 0.001, ("chroma changed", ch, r5)
    print("shade card struct sim: R5e context rule, rings3 12 taps reach 96 k 0.6, 50/50 vs R5d deviation rule (rings 8, 64, 0.85): "
          f"160 px disc core {ch['core160']:.2f} (R5d {r5['core160']:.2f}), pearl index {ch['pearl160']:.2f} (R5d {r5['pearl160']:.2f}), "
          f"numeral stroke core {ch['core44']:.2f} (R5d {r5['core44']:.2f}), halo <= {max(ch['halo160'], ch['halo44']):.3f}, "
          f"ripple <= {max(ch['ripple160'], ch['ripple44']):.3f}; clock in the card {ch['card']:.3f} (R5d {r5['card']:.3f}, 50/20 {dev['card']:.3f}), "
          f"on the panel {ch['panel']:.3f} (R5d {r5['panel']:.3f}); card = panel within {ch['middle']:.4f}; ghost {ch['ghost']:.4f} "
          f"(R5d {r5['ghost']:.4f}); flicker {ch['flicker']:.5f} (R5d {r5['flicker']:.5f}); chroma {ch['chroma']:.4f}; struct.h taps = model")


def main():
    if "--check" in sys.argv:
        return check()
    png = Path(sys.argv[sys.argv.index("--png") + 1]) if "--png" in sys.argv else None
    src, clock = scene()
    cy = 254.0
    rows = []
    for name, pr, cr, design in CONFIGS:
        out, depth, seen, fm = render(src, clock, pr, cr, design, cy, struct=design is not None)
        off, _, _, _ = render(src, clock, pr, cr, None, cy, struct=False)
        # the panel as drawn by the same config, without the card: the continuity metric's reference
        tp = blurred(src, pr)
        ys, xs = np.mgrid[0:H, 0:W].astype(float)
        panel_ref = operate(tp, xs, ys, design)[0] if design else tp
        corr, ghost, edge, chroma = metrics(out, off, depth, seen, panel_ref, fm)
        fl = flicker(src, clock, pr, cr, design)
        rows.append((name, corr, ghost, edge, chroma, fl, panel_digit(out, clock)))
        if png is not None:
            png.mkdir(parents=True, exist_ok=True)
            img = (np.clip(out[60:440, 100:1400], 0, 1) * 255).astype(np.uint8)
            write_png(png / (name.replace(':', '').replace(' ', '_').replace('/', '-').replace(',', '') + '.png'), img)
    print(f"{'config':34s} {'digit':>6s} {'ghost':>7s} {'middle':>6s} {'chroma':>7s} {'flicker':>8s} {'panel':>6s}")
    for name, corr, ghost, edge, chroma, fl, pd in rows:
        print(f"{name:34s} {corr:6.3f} {ghost:7.4f} {edge:6.3f} {chroma:7.4f} {fl:8.5f} {pd:6.3f}")
    return rows


def write_png(path, img):
    import struct
    import zlib
    h, w, _ = img.shape
    raw = b"".join(b"\x00" + img[y].tobytes() for y in range(h))

    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b""))


if __name__ == "__main__":
    main()
