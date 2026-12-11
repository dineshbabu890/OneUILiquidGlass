#!/usr/bin/env python3
"""Round R4, work 2: numerical feasibility of a spatially adaptive shade blur (host simulation only).

What it answers: given only what a profile-2 card's compositor program can read (the region's already
blurred image at the panel's radius, one texture), can a bounded extra operator suppress the structure
that stays recognisable (a large clock) without spreading colour further than the approved baseline,
and how does that compare with simply raising the global radius?

What it is not: no device frames, no RenderEngine Kawase passes (a Gaussian of AOSP's sigma stands in),
no OCR or human readability, no claim of privacy. Numbers are proxies on a synthetic scene.

Scene (linear-ish sRGB floats, 1080 x 1400): a smooth two-colour wallpaper, four saturated 220 px
patches, a large white 7-segment clock (220 px digits, 22 px strokes) on the dark half, a band of small
dark "text" (2 px strokes in 12 px cells) on a white strip, and a 1 px grid at 40 px pitch.

Metrics (inside each feature's box, against the same scene without that feature, after the same filter):
  residual = RMS of the luma the feature still adds / the feature's original luma amplitude (1.0 = intact;
             mostly the grey wash a blurred feature leaves, not its shape);
  *_detail = the same above a 6 px Gaussian scale (stroke-scale modulation: what makes small text and
             thin lines readable);
  digit = luma contrast between a lit segment and the gap beside it, / the original contrast;
  chroma = RMS of the chroma map's difference from the baseline (r = 34) chroma map, over the frame:
           0 = the colour distribution of the approved blur; larger = colour spread further.
Usage: python3 tools/blur_feasibility_sim.py [--json]
"""
import json
import sys

import numpy as np

H, W = 1400, 1080


def sigma(radius):
    """AOSP RenderEngine's user radius to Gaussian sigma (convertBlurUserRadiusToSigma)."""
    return 0.57735 * radius + 0.5 if radius > 0 else 0.0


def blur(img, s):
    if s <= 0:
        return img.copy()
    fy = np.fft.fftfreq(H)[:, None]
    fx = np.fft.fftfreq(W)[None, :]
    g = np.exp(-2.0 * (np.pi ** 2) * (s ** 2) * (fx ** 2 + fy ** 2))
    # Edge padding is not modelled (circular); features sit far from the frame edges.
    return np.real(np.fft.ifft2(np.fft.fft2(img, axes=(0, 1)) * g[..., None], axes=(0, 1)))


def luma(img):
    return img @ np.array([0.2126, 0.7152, 0.0722])


def chroma(img):
    return img - luma(img)[..., None]


SEG = {  # 7-segment: a b c d e f g
    '0': 'abcdef', '1': 'bc', '2': 'abdeg', '3': 'abcdg', '4': 'bcfg', '5': 'acdfg', '6': 'acdefg',
    '7': 'abc', '8': 'abcdefg', '9': 'abcdfg'}


def draw_digit(mask, ch, x0, y0, h=220, w=120, t=22):
    m = h // 2
    rects = {'a': (x0, y0, x0 + w, y0 + t), 'g': (x0, y0 + m - t // 2, x0 + w, y0 + m + t // 2),
             'd': (x0, y0 + h - t, x0 + w, y0 + h), 'f': (x0, y0, x0 + t, y0 + m), 'b': (x0 + w - t, y0, x0 + w, y0 + m),
             'e': (x0, y0 + m, x0 + t, y0 + h), 'c': (x0 + w - t, y0 + m, x0 + w, y0 + h)}
    for s in SEG[ch]:
        a, b, c, d = rects[s]
        mask[b:d, a:c] = 1.0


def scene(parts=('clock', 'text', 'grid', 'patches')):
    y = np.linspace(0, 1, H)[:, None, None]
    x = np.linspace(0, 1, W)[None, :, None]
    top, bottom = np.array([0.05, 0.06, 0.12]), np.array([0.30, 0.18, 0.10])
    img = (top * (1 - y) + bottom * y) + 0.04 * x * np.array([0.5, 0.2, -0.2])
    img = np.broadcast_to(img, (H, W, 3)).copy()
    # A white strip for the small text (a light app's content under the shade).
    img[980:1180, 60:1020] = 0.92
    if 'patches' in parts:
        for (yy, xx), c in zip(((80, 60), (80, 800), (700, 60), (700, 800)),
                               ((0.10, 0.25, 0.85), (0.95, 0.45, 0.05), (0.15, 0.70, 0.20), (0.80, 0.10, 0.60))):
            img[yy:yy + 220, xx:xx + 220] = c
    if 'grid' in parts:
        img[400:640:40, 60:1020] = 0.85
        img[400:640, 60:1020:40] = 0.85
    if 'clock' in parts:
        m = np.zeros((H, W))
        for i, ch in enumerate('1245'):
            draw_digit(m, ch, 330 + i * 150 + (40 if i > 1 else 0), 120)
        m[175:197, 640:662] = 1.0  # colon
        m[265:287, 640:662] = 1.0
        img = img * (1 - m[..., None]) + 0.97 * m[..., None]
    if 'text' in parts:
        rng = np.random.default_rng(7)
        m = np.zeros((H, W))
        for row in range(1000, 1160, 20):
            for col in range(80, 1000, 12):
                if rng.random() < 0.15:
                    continue
                for _ in range(2):
                    if rng.random() < 0.5:
                        x0 = col + rng.integers(0, 9); m[row:row + 12, x0:x0 + 2] = 1.0
                    else:
                        y0 = row + rng.integers(0, 11); m[y0:y0 + 2, col:col + 10] = 1.0
        img = img * (1 - m[..., None]) + 0.08 * m[..., None]
    return img


BOX = {'clock': (110, 350, 320, 960), 'text': (990, 1170, 70, 1010), 'grid': (390, 650, 50, 1030)}
# A lit vertical segment (b of '2' at x 330+150) and the open area beside it inside the digit.
DIGIT = {'lit': (130, 220, 572, 592), 'gap': (145, 215, 515, 545)}


def disc(n, r):
    """Vogel disc of n taps, radius r (the shape refract.h's disc path uses)."""
    i = np.arange(n) + 0.5
    rad = r * np.sqrt(i / n)
    ang = i * 2.399963
    return np.stack([rad * np.cos(ang), rad * np.sin(ang)], 1)


_GRID = np.mgrid[0:H, 0:W].astype(np.float32)


def shift(img, dx, dy):
    """Bilinear read at (x + dx, y + dy), clamped at the frame (textureLod on a clamped texture)."""
    ys, xs = _GRID
    x = np.clip(xs + dx, 0, W - 1.001); y = np.clip(ys + dy, 0, H - 1.001)
    x0 = np.floor(x).astype(int); y0 = np.floor(y).astype(int); fx = (x - x0)[..., None]; fy = (y - y0)[..., None]
    a = img[y0, x0]; b = img[y0, x0 + 1]; c = img[y0 + 1, x0]; d = img[y0 + 1, x0 + 1]
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


def adaptive(base, taps=8, reach=48.0, lo=0.08, hi=0.25, k=0.85):
    """The proposed per-card operator, from the blurred image alone (what profile 2 can read):
    local luma mean and RMS deviation over a Vogel disc; where the relative deviation is high (a
    structure the blur left recognisable) the luma moves towards the local mean; chroma is kept as
    the baseline blur has it, so the colour distribution does not spread. Reads: 1 + taps."""
    Y = luma(base)
    acc = np.zeros_like(Y); acc2 = np.zeros_like(Y)
    for dx, dy in disc(taps, reach):
        s = luma(shift(base, dx, dy)); acc += s; acc2 += s * s
    mean = acc / taps
    dev = np.sqrt(np.maximum(acc2 / taps - mean * mean, 0.0))
    rel = dev / (mean + 0.06)
    t = np.clip((rel - lo) / (hi - lo), 0, 1); w = t * t * (3 - 2 * t) * k
    Y2 = Y + (mean - Y) * w
    return np.clip(base + (Y2 - Y)[..., None], 0.0, 1.0), w


def residual(out, without_out, box, amp, detail=0.0):
    """RMS of the luma a feature still adds in its box / its original amplitude. detail > 0: only the
    part above that Gaussian scale (stroke-scale modulation, not the grey wash it leaves)."""
    y0, y1, x0, x1 = box
    d = luma(out) - luma(without_out)
    if detail > 0:
        d = d - luma(blur(np.repeat(d[..., None], 3, 2), detail))
    d = d[y0:y1, x0:x1]
    return float(np.sqrt(np.mean(d * d)) / amp)


def run():
    full = scene()
    parts = {'clock': scene(('text', 'grid', 'patches')), 'text': scene(('clock', 'grid', 'patches')),
             'grid': scene(('clock', 'text', 'patches'))}
    amp = {k: float(np.sqrt(np.mean((luma(full)[b[0]:b[1], b[2]:b[3]] - luma(parts[k])[b[0]:b[1], b[2]:b[3]]) ** 2)))
           for k, b in BOX.items()}
    base34 = blur(full, sigma(34))
    ref_chroma = chroma(base34)
    rows = []
    filters = [('global r=24', lambda im: blur(im, sigma(24))), ('global r=34 (baseline)', lambda im: blur(im, sigma(34))),
               ('global r=52 (native, uncapped)', lambda im: blur(im, sigma(52))), ('global r=80', lambda im: blur(im, sigma(80))),
               ('r=34 + adaptive 8 taps', lambda im: adaptive(blur(im, sigma(34)), 8)[0]),
               ('r=34 + adaptive 16 taps', lambda im: adaptive(blur(im, sigma(34)), 16)[0]),
               # R5: the tap counts struct.h compiles (sf.srstructtaps) and a longer reach (sf.srstructreach).
               ('r=34 + adaptive 4 taps', lambda im: adaptive(blur(im, sigma(34)), 4)[0]),
               ('r=34 + adaptive 6 taps', lambda im: adaptive(blur(im, sigma(34)), 6)[0]),
               ('r=34 + adaptive 12 taps', lambda im: adaptive(blur(im, sigma(34)), 12)[0]),
               ('r=34 + adaptive 8 taps reach 64', lambda im: adaptive(blur(im, sigma(34)), 8, 64.0)[0]),
               ('r=24 + adaptive 8 taps', lambda im: adaptive(blur(im, sigma(24)), 8)[0])]
    d0 = luma(full); lit0 = d0[DIGIT['lit'][0]:DIGIT['lit'][1], DIGIT['lit'][2]:DIGIT['lit'][3]].mean()
    gap0 = d0[DIGIT['gap'][0]:DIGIT['gap'][1], DIGIT['gap'][2]:DIGIT['gap'][3]].mean()
    for name, f in filters:
        out = f(full)
        outs = {k: f(parts[k]) for k in BOX}
        r = {k: residual(out, outs[k], BOX[k], amp[k]) for k in BOX}
        detail = {k: residual(out, outs[k], BOX[k], amp[k], 6.0) for k in ('text', 'grid')}
        L = luma(out)
        lit = L[DIGIT['lit'][0]:DIGIT['lit'][1], DIGIT['lit'][2]:DIGIT['lit'][3]].mean()
        gap = L[DIGIT['gap'][0]:DIGIT['gap'][1], DIGIT['gap'][2]:DIGIT['gap'][3]].mean()
        ch = chroma(out) - ref_chroma
        rows.append({'filter': name, 'clock': round(r['clock'], 3), 'digit': round(float((lit - gap) / (lit0 - gap0)), 3),
                     'text': round(r['text'], 4), 'text_detail': round(detail['text'], 5),
                     'grid': round(r['grid'], 4), 'grid_detail': round(detail['grid'], 5),
                     'chroma_vs_baseline': round(float(np.sqrt(np.mean(ch * ch))), 4)})
    _, w = adaptive(base34, 8)
    # The adaptive weight where it should act (clock) and where it should not (patch interiors, frame).
    rows.append({'filter': 'adaptive weight (8 taps)', 'mean_w_clock': round(float(w[110:350, 320:960].mean()), 3),
                 'mean_w_patch_interior': round(float(w[130:250, 110:230].mean()), 3),
                 'mean_w_frame': round(float(w.mean()), 3)})
    return rows


if __name__ == '__main__':
    out = run()
    if '--json' in sys.argv:
        print(json.dumps(out, indent=1))
    else:
        for r in out:
            print('  '.join(f'{k}={v}' for k, v in r.items()))
