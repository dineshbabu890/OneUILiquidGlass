"""Host replica of GlyphGlass AGSL main() (round 13) for profile comparison boards.
Approximation: distance field from a binary glyph mask (EDT), local half-stroke by max filter,
identity glyph->display transform. Not the device GPU."""
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy import ndimage as ndi

def srgb_to_lin(c):
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)

def lin_to_srgb(c):
    c = np.clip(c, 0, 1)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)

def smoothstep(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0, 1)
    return t * t * (3 - 2 * t)

def unit_shift(depth, ior):
    u = 1.0 - depth
    s = np.sqrt(np.maximum(1 - u * u, 0.0004))
    t1 = np.arctan(u / s)
    t2 = np.arcsin(np.clip(np.sin(t1) / ior, -1, 1))
    return s * np.tan(t1 - t2)

def shape(ior):
    d = np.linspace(0, 1, 4001)
    sh = unit_shift(d, ior)
    peak = sh.max()
    slope = np.max((sh[:-1] - sh[1:]) * 4000)
    return peak, 0.9 * peak / max(slope, 1e-9)

def bilinear(img, x, y):
    h, w = img.shape[:2]
    x = np.clip(x, 0, w - 1); y = np.clip(y, 0, h - 1)
    x0 = np.floor(x).astype(int); y0 = np.floor(y).astype(int)
    x1 = np.minimum(x0 + 1, w - 1); y1 = np.minimum(y0 + 1, h - 1)
    fx = (x - x0)[..., None]; fy = (y - y0)[..., None]
    return (img[y0, x0] * (1 - fx) * (1 - fy) + img[y0, x1] * fx * (1 - fy)
            + img[y1, x0] * (1 - fx) * fy + img[y1, x1] * fx * fy)

def render(backdrop_srgb, mask, P, extra=None):
    """backdrop_srgb: HxWx3 float (already blurred as the texture), mask: HxW bool glyph."""
    H, W = mask.shape
    depth = ndi.distance_transform_edt(mask)  # inside distance to contour, px
    halfd = ndi.maximum_filter(depth, size=int(depth.max() * 2 + 3)) * mask
    halfd = np.maximum(halfd, 1)
    gy, gx = np.gradient(ndi.gaussian_filter(depth, 1.0))
    n = np.hypot(gx, gy) + 1e-6
    inward = np.stack([gx / n, gy / n], -1)  # toward the inside
    gys, gxs = np.gradient(ndi.gaussian_filter(depth, 4.0))
    ns = np.hypot(gxs, gys) + 1e-6
    outward = -np.stack([gxs / ns, gys / ns], -1)
    peak, fold = shape(P['ior'])
    gain = P['amp']
    b = np.maximum(np.clip(halfd * P['ratio'], P['bmin'], P['bmax']), np.minimum(gain / fold, halfd * 0.95))
    yy, xx = np.mgrid[0:H, 0:W].astype(float)
    amp = np.minimum(gain, fold * b)
    dd = np.clip(depth / np.maximum(b, 1e-4), 0, 1)
    s = np.where(depth < b, unit_shift(dd, P['ior']) / max(peak, 1e-4) * amp, 0.0)
    disp = P['disp']
    c = np.stack([bilinear(backdrop_srgb, xx + inward[..., 0] * s * k, yy + inward[..., 1] * s * k)[..., i]
                  for i, k in enumerate([1 - disp, 1, 1 + disp])], -1)
    lin = srgb_to_lin(c)
    lum = np.array([0.2126, 0.7152, 0.0722])
    r = b + 6
    L = lambda dx, dy: srgb_to_lin(bilinear(backdrop_srgb, xx + dx, yy + dy)) @ lum
    lpp, lmp, lpm, lmm = L(r, r), L(-r, r), L(r, -r), L(-r, -r)
    ambient = (lpp + lmp + lpm + lmm) / 4
    adapt = (1 + P['adapt']) * (1 - ambient) + (1 - P['adapt']) * ambient
    lit = P['lit']
    ang = np.radians(P['angle']); ld = np.array([np.cos(ang), np.sin(ang)])
    rw = P['rimw']
    edge = 1 - smoothstep(0.6 * rw, 1.4 * rw, depth)
    band = 1 - smoothstep(0, np.maximum(b, 1), depth)
    gxl = ((lpp + lpm) - (lmp + lmm)) * 0.5; gyl = ((lpp + lmp) - (lpm + lmm)) * 0.5
    gl = np.hypot(gxl, gyl)
    if P.get('gradient', True):
        directional = smoothstep(0.04, 0.25, gl / np.maximum(ambient, 0.05))
        tl = np.where(gl[..., None] > 1e-5, np.stack([gxl, gyl], -1) / (gl[..., None] + 1e-9), ld)
        dirv = 0.25 * ld + 0.8 * tl
        dirv /= np.linalg.norm(dirv, axis=-1, keepdims=True) + 1e-9
        facing = np.sum(outward * dirv, -1)
        keyw = smoothstep(-0.35, 1, facing); backw = smoothstep(-0.35, 1, -facing)
        even = 0.5 * (P['key'] + P['back']) * edge
        rim = (even * 0.75 * (1 - directional) + keyw * keyw * edge * P['key'] * directional) * adapt
        cool = (even * 0.25 * (1 - directional) + backw * edge * P['back'] * directional) * adapt
        facing_fixed = np.sum(outward * ld, -1)
    else:
        facing = np.sum(outward * ld, -1)
        keyw = smoothstep(-0.35, 1, facing); backw = smoothstep(-0.35, 1, -facing)
        rim = keyw * keyw * edge * P['key'] * adapt
        cool = backw * edge * P['back'] * adapt
        facing_fixed = facing
    fres = edge * edge * P['fresnel']
    shade_back = smoothstep(-0.35, 1, -facing_fixed) if not P.get('shadeIso') else 0.6
    shade = shade_back * band * (1 - band) * P['shade']
    l = lin @ lum
    lin = l[..., None] + (lin - l[..., None]) * (1 + (P['sat'] - 1) * lit)
    inner = smoothstep(0.8 * rw, 1.6 * rw, depth) * (1 - smoothstep(1.6 * rw, 3.2 * rw, depth))
    darken = inner * P['inner'] * ambient * ambient
    lin = lin * ((1 - shade * lit - darken * lit) * (1 + 0.03 * lit))[..., None]
    lin = lin + ((rim + fres) * lit)[..., None] * np.array([1, .995, .985]) + (cool * lit)[..., None] * np.array([.97, .985, 1])
    if P.get('emboss', 0):
        # Bevel relief: brighter on the side facing the light, darker on the other, across the bevel.
        if P.get('gradient', True):
            dirE = ld[None, None] * (1 - directional)[..., None] + tl * directional[..., None]
            dirE /= np.linalg.norm(dirE, axis=-1, keepdims=True) + 1e-9
            facingE = np.sum(outward * dirE, -1)
            strength = P['emboss'] * (P.get('embossIso', .55) + (1 - P.get('embossIso', .55)) * directional)
        else:
            facingE = facing_fixed; strength = P['emboss']
        emb = np.clip(band * (1 - band) * 4, 0, 1) * (depth < b)
        lin = lin * (1 + strength * emb * facingE)[..., None]
    shown = lin_to_srgb(np.clip(lin, 0, 1))
    bright = smoothstep(0.35, 0.9, ambient)
    shown = shown + (1 - shown) * (P['lift'] * lit * (1 - 0.75 * bright))[..., None]
    shown = shown * (1 - P['adapt'] * 0.45 * bright * lit)[..., None]
    ys, xs = np.nonzero(mask)
    pnx = (xx - xs.min()) / max(1, xs.max() - xs.min()) - .5
    pny = (yy - ys.min()) / max(1, ys.max() - ys.min()) - .5
    toward = np.clip(0.5 + (pnx * ld[0] + pny * ld[1]) * 1.2, 0, 1)
    shown = shown + (1 - shown) * (P['sheen'] * lit * toward * toward)[..., None]
    if extra: shown = extra(shown, locals())
    return shown

def composite(wall_sharp, glass, mask_aa):
    return wall_sharp * (1 - mask_aa[..., None]) + glass * mask_aa[..., None]
