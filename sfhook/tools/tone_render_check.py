"""PR240 R5: the shade card's bidirectional regional exposure (sf.clear tm:5) through the generated GLES,
in headless Mesa (software EGL: proof of the generated program's arithmetic, not of the device's GPU).

Usage: tone_render_check.py <dir: tm, no rim> <dir: tm, rim> <dir: no tm, no rim> <dir: no tm, rim>
(each the refract_check output of the synthetic dump, built with OULG_NOWBAR_MOTION like the device).

A refracting profile-2 card (corner radius 64.06) is drawn with its top-right radius carrying a tm:5
slot k: lift floor(TL) + 0.25 + k / 16, reduction the same minus 1 (floor(TR) = floor(TL) - 1), over
uniform fields, a gradient, saturated yellow/green/blue and the colourful scene. Checks:
 1. identity: without a slot (TR = TL) the tm program draws exactly what the program without the tonal
    operator draws (rim and no rim, card and panel), so unselected surfaces are bit-identical; a TR one
    unit above TL (no tm:5 value) is identity too;
 2. the whole card, both directions: over a uniform field every covered pixel takes the same
    transformation (max spread 1/255), equal to the numpy model; nothing outside the card changes; alpha
    kept;
 3. over a gradient and the colourful scene the card is the model applied to the unslotted card pixel by
    pixel (centre and periphery, refraction included); reduction keeps the chromaticity exactly;
 4. lift: luminance is the model's Y' (decoupled from chroma), neutrals equal R4's tm:4 operator, white
    stays white, saturated yellow/green/blue keep their hue and end less saturated than R4 drew them at
    the same slot, with no channel outside [0, 1];
 5. the rim of a lifted or reduced card is the rim a naturally lighter / darker card of that body draws;
 6. monotonic: luminance rises with the lift slot and falls with the reduction slot.
"""
import ctypes as ct
import os
import re
import sys
from pathlib import Path

import numpy as np

os.environ.setdefault("EGL_PLATFORM", "surfaceless")
os.environ.setdefault("LIBGL_ALWAYS_SOFTWARE", "1")
egl = ct.CDLL("libEGL.so.1")
gles = ct.CDLL("libGLESv2.so.2")
ptr, i32, u32, f32 = ct.c_void_p, ct.c_int, ct.c_uint, ct.c_float
W, H = 1440, 1200


def bind(lib, name, result, *args):
    fn = getattr(lib, name)
    fn.restype, fn.argtypes = result, args
    return fn


def ints(*values):
    return (i32 * len(values))(*values)


display = bind(egl, "eglGetDisplay", ptr, ptr)(None)
assert bind(egl, "eglInitialize", u32, ptr, ptr, ptr)(display, None, None)
assert bind(egl, "eglBindAPI", u32, u32)(0x30A0)
config, count = ptr(), i32()
assert bind(egl, "eglChooseConfig", u32, ptr, ptr, ptr, i32, ptr)(
    display, ints(0x3033, 1, 0x3040, 0x40, 0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3038),
    ct.byref(config), 1, ct.byref(count))
context = bind(egl, "eglCreateContext", ptr, ptr, ptr, ptr, ptr)(display, config, None, ints(0x3098, 3, 0x3038))
surface = bind(egl, "eglCreatePbufferSurface", ptr, ptr, ptr, ptr)(display, config, ints(0x3057, W, 0x3056, H, 0x3038))
assert context and surface
assert bind(egl, "eglMakeCurrent", u32, ptr, ptr, ptr, ptr)(display, surface, surface, context)


def gl(name, result, *args):
    return bind(gles, "gl" + name, result, *args)


def checked(obj, kind, status):
    ok = i32()
    gl("Get" + kind + "iv", None, u32, u32, ptr)(obj, status, ct.byref(ok))
    if not ok.value:
        log = ct.create_string_buffer(16384)
        gl("Get" + kind + "InfoLog", None, u32, i32, ptr, ptr)(obj, len(log), None, log)
        raise AssertionError(log.value.decode())
    return obj


def shader(source, stage):
    source = re.sub(r"^#extension GL_NV_shader_noperspective_interpolation.*\n", "", source, flags=re.M)
    source = source.replace("noperspective ", "").encode()
    s = gl("CreateShader", u32, u32)(stage)
    gl("ShaderSource", None, u32, i32, ptr, ptr)(s, 1, ct.byref(ct.c_char_p(source)), None)
    gl("CompileShader", None, u32)(s)
    return checked(s, "Shader", 0x8B81)


def program(vertex, fragment):
    p = gl("CreateProgram", u32)()
    for source, stage in ((vertex, 0x8B31), (fragment, 0x8B30)):
        s = shader(source, stage)
        gl("AttachShader", None, u32, u32)(p, s)
        gl("DeleteShader", None, u32)(s)
    gl("LinkProgram", None, u32)(p)
    return checked(p, "Program", 0x8B82)


def loc(p, kind, name):
    return gl("Get" + kind + "Location", i32, u32, ct.c_char_p)(p, name.encode())


def uniform(p, name, *v):
    gl(f"Uniform{len(v)}f", None, i32, *([f32] * len(v)))(loc(p, "Uniform", name), *v)


def attribute(p, name, *v):
    idx = loc(p, "Attrib", name)
    if idx >= 0:
        gl("DisableVertexAttribArray", None, u32)(idx)
        gl(f"VertexAttrib{len(v)}f", None, u32, *([f32] * len(v)))(idx, *v)


TEXTURE = u32()
gl("GenTextures", None, i32, ptr)(1, ct.byref(TEXTURE))


def upload(img):
    rgba = np.ascontiguousarray(np.concatenate([img, np.full((H, W, 1), 255, np.uint8)], 2))
    gl("BindTexture", None, u32, u32)(0x0DE1, TEXTURE)
    for param, value in ((0x2800, 0x2601), (0x2801, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)):
        gl("TexParameteri", None, u32, u32, i32)(0x0DE1, param, value)
    gl("TexImage2D", None, u32, i32, i32, i32, i32, i32, u32, u32, ptr)(
        0x0DE1, 0, 0x1908, W, H, 0, 0x1908, 0x1401, rgba.ctypes.data_as(ptr))


gl("Viewport", None, i32, i32, i32, i32)(0, 0, W, H)
quad = (f32 * 16)(-1, -1, 0, 0, 1, -1, 0, 0, -1, 1, 0, 0, 1, 1, 0, 0)
buf = u32()
gl("GenBuffers", None, i32, ptr)(1, ct.byref(buf))
gl("BindBuffer", None, u32, u32)(0x8892, buf)
gl("BufferData", None, u32, ct.c_ssize_t, ptr, u32)(0x8892, ct.sizeof(quad), quad, 0x88E4)

CX, CY, HW, HH, R = 720, 600, 520, 180, 64.06


def render(p, slot, cx=CX, cy=CY, hw=HW, hh=HH, radius=R, dim=False, tr_over=None):
    gl("UseProgram", None, u32)(p)
    gl("ClearColor", None, f32, f32, f32, f32)(0, 0, 0, 0)
    gl("Clear", None, u32)(0x4000)
    # The tm:5 transport (RegionalTone.encodeRadius5): lift floor(TL) + 0.25 + slot / 16, reduction - 1.
    tr = radius if slot is None else np.floor(radius) + 0.25 + slot * 0.0625 - (1.0 if dim else 0.0)
    if tr_over is not None:
        tr = tr_over
    attribute(p, "aa_bloat_and_coverage", 0, 0, 0, 1)
    attribute(p, "radii_selector", 1, 0, 0, 0)
    attribute(p, "skew", hw, 0, 0, hh)
    attribute(p, "translate", cx, cy)
    attribute(p, "radii_x", radius / hw, tr / hw, radius / hw, radius / hw)
    attribute(p, "radii_y", radius / hh, tr / hh, radius / hh, radius / hh)
    attribute(p, "color", 1, 1, 1, 1)
    attribute(p, "local_rect", cx - hw, cy - hh, cx + hw, cy + hh)
    uniform(p, "sk_RTAdjust", 2 / W, -1, 2 / H, -1)
    matrix = (f32 * 9)(1 / W, 0, 0, 0, 1 / H, 0, 0, 0, 1)
    gl("UniformMatrix3fv", None, i32, i32, ct.c_ubyte, ptr)(loc(p, "Uniform", "umatrix_S1_c0"), 1, 0, matrix)
    corner = loc(p, "Attrib", "corner_and_radius_outsets")
    gl("EnableVertexAttribArray", None, u32)(corner)
    gl("VertexAttribPointer", None, u32, i32, u32, ct.c_ubyte, i32, ptr)(corner, 4, 0x1406, 0, 0, None)
    gl("DrawArrays", None, u32, i32, i32)(0x0005, 0, 4)
    gl("DisableVertexAttribArray", None, u32)(corner)
    out = np.zeros((H, W, 4), np.uint8)
    gl("ReadPixels", None, i32, i32, i32, i32, u32, u32, ptr)(0, 0, W, H, 0x1908, 0x1401, out.ctypes.data_as(ptr))
    assert gl("GetError", u32)() == 0
    return out


# ---- the operator, as RegionalTone.expoRgb (Java) and oulg_regional_expo (GLSL) ----
LUMA = np.array([0.2126, 0.7152, 0.0722])


def to_lin(c):
    c = np.maximum(c, 0)
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def to_srgb(y):
    y = np.maximum(y, 0)
    return np.where(y <= 0.0031308, y * 12.92, 1.055 * y ** (1 / 2.4) - 0.055)


def gain(slot):
    return 2.0 ** (0.1 * (slot + 1) + 0.022 * slot * slot)


def shoulder_y(ye, y):
    return np.where(ye <= 0.8, ye, np.maximum(0.8 + 0.2 * (1 - np.exp((0.8 - ye) / 0.2)), y))


def expo(code, slot, dim=False):
    """tm:5. code: (..., 3) sRGB in [0, 1], alpha 1. Returns (sRGB, linear)."""
    src = to_lin(code)
    g = gain(slot)
    if dim:
        lin = src / g
        return to_srgb(lin), lin
    y = src @ LUMA
    ye = y * g
    q = np.maximum(1 - ye / 0.1, 0)
    ye = ye + min(0.03, 0.0035 * (g - 1)) * q * q
    yp = shoulder_y(ye, y)
    mx = src.max(-1)
    cap = np.maximum(1.0, mx)
    yp = np.minimum(yp, np.maximum(cap / (1 + 0.5 * np.maximum(mx / np.maximum(y, 1e-5) - 1, 0)), y))
    scaled = np.where((y > 1e-5)[..., None], src * (yp / np.maximum(y, 1e-12))[..., None], yp[..., None])
    d = scaled - yp[..., None]
    sat = np.where(mx > 1e-5, (mx - src.min(-1)) / np.maximum(mx, 1e-12), 0)
    k = np.clip(1 - np.log2(g) * (0.05 + 0.07 * sat), 0.5, 1.0)
    with np.errstate(divide="ignore", invalid="ignore"):
        up = np.where(d > 1e-6, (cap[..., None] - yp[..., None]) / d, np.inf)
        dn = np.where(d < -1e-6, yp[..., None] / -d, np.inf)
    k = np.maximum(np.minimum(k, np.minimum(up, dn).min(-1)), 0)
    lin = yp[..., None] + k[..., None] * d
    return to_srgb(lin), lin


def expo4(code, slot):
    """R4's tm:4 lift, for the comparison (chroma ratios kept, shoulder on the largest channel)."""
    g = gain(slot)
    src = to_lin(code)
    lin = src * g
    q = np.maximum(1 - (lin @ LUMA) / 0.1, 0)
    lin = lin + (min(0.03, 0.0035 * (g - 1)) * q * q)[..., None]
    m = lin.max(-1, keepdims=True)
    t = np.maximum(0.8 + 0.2 * (1 - np.exp((0.8 - m) / 0.2)), src.max(-1, keepdims=True))
    lin = np.where(m > 0.8, lin * t / np.maximum(m, 1e-9), lin)
    return to_srgb(lin), lin


def purity(lin):
    """Chroma relative to luminance (distance from the neutral of the same Y, over Y)."""
    y = lin @ LUMA
    return np.linalg.norm(lin - y[..., None], axis=-1) / np.maximum(y, 1e-6)


def hue(lin):
    """Hue angle of linear RGB around the neutral axis (degrees)."""
    a = lin[..., 0] - 0.5 * (lin[..., 1] + lin[..., 2])
    b = np.sqrt(3) / 2 * (lin[..., 1] - lin[..., 2])
    return np.degrees(np.arctan2(b, a))


def uniform_img(code):
    return np.tile(np.array(code, np.uint8), (H, W, 1))


def gradient_img():
    x = np.linspace(0, 1, W)[None, :, None]
    y = np.linspace(0, 1, H)[:, None, None]
    img = np.array([0.02, 0.03, 0.06]) * (1 - x) + np.array([0.35, 0.22, 0.12]) * x * y + 0.01
    return np.clip(np.round(img * 255), 0, 255).astype(np.uint8)


def colour_img():
    img = np.zeros((H, W, 3)) + np.array([0.04, 0.05, 0.08])
    for (x0, y0), col in zip(((240, 420), (520, 420), (800, 420), (1080, 420), (380, 640), (900, 640)),
                             ((0.25, 0.04, 0.04), (0.03, 0.2, 0.06), (0.05, 0.08, 0.3), (0.3, 0.26, 0.03),
                              (0.9, 0.85, 0.8), (0.0, 0.0, 0.0))):
        img[y0:y0 + 140, x0:x0 + 140] = col
    for _ in range(2):
        for axis in (0, 1):
            c = np.cumsum(np.pad(img, [(8, 8) if a == axis else (0, 0) for a in range(2)] + [(0, 0)], mode="edge"), axis=axis)
            img = (np.take(c, np.arange(16, c.shape[axis]), axis=axis) - np.take(c, np.arange(0, c.shape[axis] - 16), axis=axis)) / 16.0
    return np.clip(np.round(img * 255), 0, 255).astype(np.uint8)


def inside_mask(margin):
    """Pixels whose centre lies at least `margin` px inside the rounded rect (GL rows from the bottom)."""
    yy, xx = np.mgrid[0:H, 0:W] + 0.5
    qx, qy = np.abs(xx - CX) - (HW - R), np.abs(yy - CY) - (HH - R)
    d = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - R
    # The test draws the card's quad without corner outsets (as struct_render_check): the corner squares
    # outside the arcs are still drawn, so "outside" is outside the rectangle.
    box = np.maximum(np.abs(xx - CX) - HW, np.abs(yy - CY) - HH)
    return d <= -margin, box >= 2


def main():
    tm, tmrim, off, offrim = (Path(a) for a in sys.argv[1:5])
    vert = lambda d: (d / "mod_001.vert").read_text()
    frag = lambda d: (d / "mod_002.frag").read_text()
    f_tm = frag(tm)
    assert "oulg_regional_expo(c, oulg_rgain)" in f_tm and "oulg_bw)" not in f_tm.split("oulg_regional_expo(c, oulg_rgain)")[0][-40:]
    p_tm, p_tmrim = program(vert(tm), f_tm), program(vert(tmrim), frag(tmrim))
    p_off, p_offrim = program(vert(off), frag(off)), program(vert(offrim), frag(offrim))
    inner, outside = inside_mask(2)
    core, _ = inside_mask(80)
    band = inner & ~core
    assert inner.sum() > 200000 and core.sum() > 50000

    # 1. identity without a slot, on a textured scene: card and panel radii; TR above TL is no value.
    upload(colour_img())
    for a, b in ((p_tm, p_off), (p_tmrim, p_offrim)):
        assert np.array_equal(render(a, None), render(b, None)), "unslotted card differs from the program without tone"
        assert np.array_equal(render(a, None, W / 2, H / 2, W / 2, H / 2, 44.25), render(b, None, W / 2, H / 2, W / 2, H / 2, 44.25)), "panel"
    assert np.array_equal(render(p_tm, None, tr_over=np.floor(R) + 1.5), render(p_off, None, tr_over=np.floor(R) + 1.5)), \
        "TR one unit above TL must decode to identity"

    # 2. uniform fields, both directions: one transformation over the whole card, the model, nothing outside.
    spreads = []
    for code in ((6, 6, 8), (20, 14, 30), (40, 40, 40), (90, 30, 20), (200, 200, 205), (240, 238, 236), (255, 255, 255)):
        upload(uniform_img(code))
        base = render(p_tm, None)
        for dim in (False, True):
            for slot in (0, 4, 7, 10):
                got = render(p_tm, slot, dim=dim)
                px = got[inner][:, :3].astype(int)
                spread = (px.max(0) - px.min(0)).max()
                want = np.round(expo(np.array(code) / 255.0, slot, dim)[0] * 255)
                err = np.abs(px - want).max()
                assert spread <= 1, ("uniform field not uniform over the card", code, slot, dim, spread)
                assert err <= 2, ("uniform field != model", code, slot, dim, err, px[0], want)
                assert np.array_equal(got[outside], base[outside]), ("outside the card changed", code, slot, dim)
                assert (got[inner][:, 3] == base[inner][:, 3]).all(), "alpha changed"
                if not dim and code == (255, 255, 255):
                    assert (px >= 254).all(), ("white must stay white under a lift", slot)
                spreads.append(spread)

    # 3. gradient and colours: model applied to the unslotted card, pixel by pixel, centre and periphery.
    for name, img in (("gradient", gradient_img()), ("colours", colour_img())):
        upload(img)
        base = render(p_tm, None)
        src = to_lin(base[inner][:, :3] / 255.)
        y = (src @ LUMA)[:, None]
        for k in (0, 1):
            got = render(p_tm, None, tr_over=np.floor(R) + 1.25 + k/16)
            a = np.maximum(y - .16, 0)
            want = (src * np.where(y > .16, (.16 + a/(1+6*a))/np.maximum(y,1e-6), 1)
                    if k else src + (1-src)*.105*np.maximum(1-y/.24,0)**2/np.maximum(1-y,1e-6))
            err = np.abs(got[inner][:,:3] - np.round(to_srgb(want)*255)).max()
            assert err <= 3, (name, "field", k, err)
            assert np.array_equal(got[outside], base[outside])
        for dim in (False, True):
            for slot in (2, 6, 10):
                got = render(p_tm, slot, dim=dim)
                b = base[inner][:, :3] / 255.0
                want, _ = expo(b, slot, dim)
                err = np.abs(got[inner][:, :3] - np.round(want * 255)).max()
                assert err <= 2, (name, slot, dim, "slotted card != model of the unslotted card", err)
                eb = np.abs(got[core][:, :3].astype(int) - np.round(expo(base[core][:, :3] / 255.0, slot, dim)[0] * 255)).max()
                assert eb <= 2, (name, slot, dim, "centre", eb)
                if dim:
                    free = b.min(1) > 0.15
                    if free.sum() > 100:
                        lb = to_lin(b[free]); lg = to_lin(got[inner][:, :3][free] / 255.0)
                        r0 = lb / lb.sum(1, keepdims=True); r1 = lg / lg.sum(1, keepdims=True)
                        assert np.abs(r0 - r1).max() < 0.03, (name, slot, "reduction moved the chromaticity", np.abs(r0 - r1).max())

    # 4. lift: decoupled luminance, neutrals = R4, saturated hues kept and less saturated than R4.
    report = []
    for code in ((40, 40, 40), (120, 120, 120), (3, 3, 3)):
        for slot in (0, 5, 10):
            assert np.abs(expo(np.array(code) / 255.0, slot)[1] - expo4(np.array(code) / 255.0, slot)[1]).max() < 1e-9, \
                ("neutral lift differs from R4", code, slot)
    for name, code in (("yellow", (150, 140, 20)), ("green", (40, 140, 50)), ("blue", (30, 50, 160)), ("dark yellow", (70, 64, 8))):
        upload(uniform_img(code))
        src = to_lin(np.array(code) / 255.0)
        for slot in (3, 7, 10):
            got = render(p_tm, slot)[core][:, :3].astype(float).mean(0) / 255.0
            lin = to_lin(got)
            _, want = expo(np.array(code) / 255.0, slot)
            _, r4 = expo4(np.array(code) / 255.0, slot)
            assert abs(lin @ LUMA - want @ LUMA) <= 0.012 * max(want @ LUMA, 0.05), (name, slot, "luminance != Y'", lin @ LUMA, want @ LUMA)
            assert lin @ LUMA >= src @ LUMA - 1e-3, (name, slot, "a lift darkened")
            dh = (hue(lin) - hue(src) + 180) % 360 - 180
            assert abs(dh) <= 6, (name, slot, "hue moved", dh)
            assert purity(lin) <= purity(r4) + 0.02, (name, slot, "more saturated than R4", purity(lin), purity(r4))
            assert purity(lin) <= purity(src) + 0.02, (name, slot, "lift added chroma", purity(lin), purity(src))
            assert purity(lin) >= 0.4 * purity(src), (name, slot, "lift washed the colour out", purity(lin), purity(src))
            report.append(f"{name}@{slot}: Y {src @ LUMA:.3f}->{lin @ LUMA:.3f} (R4 {r4 @ LUMA:.3f}), purity "
                          f"{purity(src):.2f}->{purity(lin):.2f} (R4 {purity(r4):.2f}), hue {dh:+.1f}deg")

    # 5. rim: a lifted dark card / a reduced light card draws the rim a natural card of that body draws.
    rims = []
    for code, slot, dim in (((14, 12, 22), 8, False), ((225, 222, 215), 8, True)):
        upload(uniform_img(code))
        got = render(p_tmrim, slot, dim=dim)
        body = np.round(expo(np.array(code) / 255.0, slot, dim)[0] * 255).astype(np.uint8)
        upload(uniform_img(tuple(int(v) for v in body)))
        natural = render(p_offrim, None)
        diff = np.abs(got[band][:, :3].astype(int) - natural[band][:, :3].astype(int)).max()
        assert diff <= 3, ("rim differs from a natural card of the transformed body", code, dim, diff)
        rims.append(diff)

    # 6. monotonic: luminance rises with the lift slot and falls with the reduction slot.
    upload(gradient_img())
    base = render(p_tm, None)[inner][:, :3].astype(int)
    for dim in (False, True):
        prev = base
        for slot in range(11):
            cur = render(p_tm, slot, dim=dim)[inner][:, :3].astype(int)
            yc, yp = cur @ LUMA, prev @ LUMA
            assert ((yc >= yp - 1.0) if not dim else (yc <= yp + 1.0)).all(), ("not monotonic", slot, dim)
            prev = cur
    print(f"tone tm:5: unslotted card and panel identical to the program without tone (rim and no rim), TR above TL "
          f"identity; uniform fields uniform over the whole card in both directions (max spread {max(spreads)}/255) and = "
          f"model, outside untouched, alpha kept, white stays white; gradient and colours = model at centre and periphery, "
          f"reduction keeps chromaticity; lift luminance = Y', neutrals = R4; rim = natural card of the transformed body "
          f"(max {max(rims)}/255); monotonic both ways")
    for line in report:
        print("  " + line)


main()
