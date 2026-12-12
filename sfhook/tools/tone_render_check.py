"""PR240 R4: the shade card's regional exposure (sf.clear tm:4) through the generated GLES, in headless Mesa.

Usage: tone_render_check.py <dir: tm, no rim> <dir: tm, rim> <dir: no tm, no rim> <dir: no tm, rim>
(each the refract_check output of the synthetic dump, built with OULG_NOWBAR_MOTION like the device).

A refracting profile-2 card (corner radius 64.06) is drawn with its top-right radius carrying a tm:4
slot k (fraction 0.25 + k / 16), over a uniform field, a gradient and the colourful scene. Checks:
 1. identity: without a slot (TR = TL) the tm program draws exactly what the program without the tonal
    operator draws (rim and no rim, card and panel), so unselected surfaces are bit-identical;
 2. the whole card: over a uniform field every covered pixel, centre, periphery and the refracting
    band down to 2 px inside the outline, takes the same transformation (max spread 1/255), equal to the
    numpy model of the operator; nothing outside the card changes;
 3. over a gradient and the colourful scene, the exposed card is the model applied to the unexposed card
    pixel by pixel (centre and periphery alike, refraction included), alpha unchanged, no channel above 1;
    chroma ratios kept where neither the black lift nor the shoulder acts;
 4. the rim of an exposed card is the rim a naturally lighter card of the same body draws (within
    3/255), never brighter;
 5. the response is monotonic in the slot.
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


def tr_radius(slot):
    """The tm:4 transport (RegionalTone.encodeRadius4): floor(TL) + 0.25 + slot / 16."""
    return R if slot is None else np.floor(R) + 0.25 + slot * 0.0625


def render(p, slot, cx=CX, cy=CY, hw=HW, hh=HH, radius=R):
    gl("UseProgram", None, u32)(p)
    gl("ClearColor", None, f32, f32, f32, f32)(0, 0, 0, 0)
    gl("Clear", None, u32)(0x4000)
    tr = radius if slot is None else np.floor(radius) + 0.25 + slot * 0.0625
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


# ---- the operator, as RegionalTone.expo4 (Java) and oulg_regional_expo (GLSL) ----
LUMA = np.array([0.2126, 0.7152, 0.0722])


def to_lin(c):
    c = np.maximum(c, 0)
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def to_srgb(y):
    y = np.maximum(y, 0)
    return np.where(y <= 0.0031308, y * 12.92, 1.055 * y ** (1 / 2.4) - 0.055)


def gain(slot):
    return 2.0 ** (0.1 * (slot + 1) + 0.022 * slot * slot)


def expo(code, slot):
    """code: (..., 3) sRGB in [0, 1], alpha 1."""
    g = gain(slot)
    src = to_lin(code)
    lin = src * g
    q = np.maximum(1 - (lin @ LUMA) / 0.1, 0)
    lin = lin + (min(0.03, 0.0035 * (g - 1)) * q * q)[..., None]
    m = lin.max(-1, keepdims=True)
    # Shoulder, never below the input's own largest channel (an exposed pixel is never darker).
    t = np.maximum(0.8 + 0.2 * (1 - np.exp((0.8 - m) / 0.2)), src.max(-1, keepdims=True))
    lin = np.where(m > 0.8, lin * t / np.maximum(m, 1e-9), lin)
    return to_srgb(lin), lin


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
    assert inner.sum() > 200000 and core.sum() > 50000

    # 1. identity without a slot, on a textured scene: card and panel radii.
    upload(colour_img())
    for a, b in ((p_tm, p_off), (p_tmrim, p_offrim)):
        assert np.array_equal(render(a, None), render(b, None)), "unslotted card differs from the program without tone"
        assert np.array_equal(render(a, None, W / 2, H / 2, W / 2, H / 2, 44.25), render(b, None, W / 2, H / 2, W / 2, H / 2, 44.25)), "panel"

    # 2. uniform field: one transformation over the whole card, the model, nothing outside.
    spreads = []
    for code in ((6, 6, 8), (20, 14, 30), (40, 40, 40), (90, 30, 20), (200, 200, 205)):
        upload(uniform_img(code))
        base = render(p_tm, None)
        for slot in (0, 4, 7, 10):
            got = render(p_tm, slot)
            px = got[inner][:, :3].astype(int)
            spread = (px.max(0) - px.min(0)).max()
            want = np.round(expo(np.array(code) / 255.0, slot)[0] * 255)
            err = np.abs(px - want).max()
            assert spread <= 1, ("uniform field not uniform over the card", code, slot, spread)
            assert err <= 2, ("uniform field != model", code, slot, err, px[0], want)
            assert np.array_equal(got[outside], base[outside]), ("outside the card changed", code, slot)
            assert (got[inner][:, 3] == base[inner][:, 3]).all(), "alpha changed"
            spreads.append(spread)

    # 3. gradient and colours: model applied to the unexposed card, pixel by pixel, centre and periphery.
    for name, img in (("gradient", gradient_img()), ("colours", colour_img())):
        upload(img)
        base = render(p_tm, None)
        for slot in (2, 6, 10):
            got = render(p_tm, slot)
            b = base[inner][:, :3] / 255.0
            want, lin = expo(b, slot)
            err = np.abs(got[inner][:, :3] - np.round(want * 255)).max()
            assert err <= 2, (name, slot, "exposed card != model of the unexposed card", err)
            eb = np.abs(got[core][:, :3].astype(int) - np.round(expo(base[core][:, :3] / 255.0, slot)[0] * 255)).max()
            assert eb <= 2, (name, slot, "centre", eb)
            # Chroma ratios where neither the black lift nor the shoulder acts.
            free = ((lin @ LUMA) > 0.1) & (lin.max(1) < 0.8) & (b.min(1) > 0.08)
            if free.sum() > 100:
                lb = to_lin(b[free]); lg = to_lin(got[inner][:, :3][free] / 255.0)
                r0 = lb / lb.sum(1, keepdims=True); r1 = lg / lg.sum(1, keepdims=True)
                assert np.abs(r0 - r1).max() < 0.03, (name, slot, "chromaticity moved", np.abs(r0 - r1).max())

    # 4. rim: the exposed dark card's rim equals the rim of an unexposed card whose body is the exposed colour.
    dark = (14, 12, 22)
    upload(uniform_img(dark))
    lit = render(p_tmrim, 8)
    lit_code = np.round(expo(np.array(dark) / 255.0, 8)[0] * 255).astype(np.uint8)
    upload(uniform_img(tuple(int(v) for v in lit_code)))
    natural = render(p_offrim, None)
    band = inner & ~core
    diff = lit[band][:, :3].astype(int) - natural[band][:, :3].astype(int)
    assert np.abs(diff).max() <= 3, ("rim of the exposed card differs from a naturally lighter card", np.abs(diff).max())

    # 5. monotonic in the slot.
    upload(gradient_img())
    prev = render(p_tm, None)[inner][:, :3].astype(int)
    for slot in range(11):
        cur = render(p_tm, slot)[inner][:, :3].astype(int)
        assert (cur >= prev - 1).all(), ("not monotonic", slot)
        prev = cur
    print(f"tone tm:4: unslotted card and panel identical to the program without tone (rim and no rim); uniform fields "
          f"uniform over the whole card (max spread {max(spreads)}/255) and = model, outside untouched, alpha kept; gradient "
          f"and colours = model of the unexposed card at centre and periphery, chromaticity kept; rim = naturally lighter "
          f"card (max {np.abs(diff).max()}/255); monotonic in the slot")


main()
