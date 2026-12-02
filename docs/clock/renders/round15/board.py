import sys, numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy import ndimage as ndi
sys.path.insert(0, '.')
from glass_sim import render, composite

W, H = 760, 560
FONT = '/home/user/OneUILiquidGlass/app/src/main/resources/oulg/clock/oulg_adaptive_clock.ttf'

def wall_ref():
    yy, xx = np.mgrid[0:H, 0:W].astype(float)
    img = np.zeros((H, W, 3))
    img[:] = np.array([0.04, 0.07, 0.25])
    disc = np.hypot(xx - 470, yy - 330) < 260
    img[disc] = np.array([0.42, 0.50, 0.82]) + 0
    shade = np.clip((xx - 300) / 500, 0, 1)[..., None] * np.array([0.1, 0.1, 0.1])
    img = img + np.where(disc[..., None], shade, 0)
    teal = (xx - 0) ** 2 / 360 ** 2 + (yy - 700) ** 2 / 330 ** 2 < 1
    img[teal] = np.array([0.30, 0.62, 0.58])
    return ndi.gaussian_filter(img, (1.5, 1.5, 0))

def wall_photo():
    yy, xx = np.mgrid[0:H, 0:W].astype(float)
    sky = np.array([0.72, 0.74, 0.76]) - (yy / H)[..., None] * 0.15
    img = np.broadcast_to(sky, (H, W, 3)).copy()
    col = np.abs(xx - 480) < 70
    img[col] = np.array([0.62, 0.60, 0.56])
    rng = np.random.default_rng(3)
    tree = np.zeros((H, W))
    for _ in range(60):
        cx, cy, r = rng.uniform(0, 380), rng.uniform(250, 560), rng.uniform(20, 60)
        tree = np.maximum(tree, (np.hypot(xx - cx, yy - cy) < r).astype(float))
    img = np.where(tree[..., None] > 0, np.array([0.20, 0.33, 0.16]) + rng.normal(0, .03, (H, W, 3)), img)
    lines = (np.abs(((xx + yy * 0.2) % 40) - 20) < 1.2) & (yy > 430)
    img[lines] = np.array([0.15, 0.15, 0.17])
    return ndi.gaussian_filter(np.clip(img, 0, 1), (2, 2, 0))

def glyph_mask(text='19:04', size=260, wght=800, hegt=250):
    im = Image.new('L', (W, H), 0)
    d = ImageDraw.Draw(im)
    f = ImageFont.truetype(FONT, size)
    f.set_variation_by_axes([wght, hegt])
    bb = d.textbbox((0, 0), text, font=f)
    d.text(((W - (bb[2] - bb[0])) / 2 - bb[0], (H - (bb[3] - bb[1])) / 2 - bb[1]), text, font=f, fill=255)
    a = np.asarray(im) / 255.0
    return a > 0.5, a

BASE = dict(amp=8, ior=1.5, disp=.06, ratio=.62, bmin=1.2, bmax=12, lit=1, angle=236, rimw=1.6,
            key=.42, back=.38, fresnel=.14, inner=.32, adapt=.4, shade=.05, lift=.04, sat=1.15, sheen=0, blur=3,
            gradient=True)
PROFILES = {
    'R12 (antes)': dict(BASE, key=.65, back=.32, fresnel=.1, lift=.22, sat=1.25, sheen=.22, blur=5, gradient=False),
    'R13 (atual)': dict(BASE),
}

def board(profiles, out, scale=0.5):
    rows = []
    for wall, wg in ((wall_ref(), 800), (wall_photo(), 300)):
        mask, aa = glyph_mask(wght=wg)
        tiles = []
        for name, P in profiles.items():
            tex = ndi.gaussian_filter(wall, (P['blur'], P['blur'], 0))
            g = render(tex, mask, P)
            out_img = composite(wall, g, aa)
            im = Image.fromarray((np.clip(out_img, 0, 1) * 255).astype(np.uint8))
            ImageDraw.Draw(im).text((10, 8), name, fill=(255, 255, 255))
            tiles.append(im)
        row = Image.new('RGB', (W * len(tiles), H))
        for i, t in enumerate(tiles): row.paste(t, (i * W, 0))
        rows.append(row)
    b = Image.new('RGB', (rows[0].width, H * len(rows)))
    for i, r in enumerate(rows): b.paste(r, (0, i * H))
    b = b.resize((int(b.width * scale), int(b.height * scale)), Image.LANCZOS)
    b.save(out)

CAND = {
    'R13 (atual)': dict(BASE),
    'D': dict(BASE, bmax=40, ratio=.95, amp=24, blur=9, lift=.16, rimw=2.0, key=.7, back=.2, fresnel=.08, shade=.0, emboss=1.3, embossIso=.6, inner=.6, sat=1.08),
    'E': dict(BASE, bmax=40, ratio=.95, amp=12, blur=6, lift=.14, rimw=2.0, key=.7, back=.2, fresnel=.08, shade=.0, emboss=1.3, embossIso=.6, inner=.6, sat=1.08),
}
if __name__ == '__main__':
    import sys
    board(CAND, 'board_cand.png')
