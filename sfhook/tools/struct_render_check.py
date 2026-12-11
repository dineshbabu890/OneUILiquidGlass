"""PR 235 R5: the shade structure operator (struct.h) through the generated GLES, in headless Mesa.

Usage: struct_render_check.py <dir: srstruct on> <dir: srstruct off> <dir: on, zero field> <dir: diagnostic>
(each the refract_check output of the synthetic dump, built with OULG_NOWBAR_MOTION like the device).

The bound texture stands for RenderEngine's blurred region image: one texel per screen pixel, so a tap
at a fractional pixel offset is a bilinear read the numpy model reproduces exactly. Checks, for both
program families (FillRRect + vertex rewrite, and the CircularRRect clip):
 1. the panel tag (corner radius 44.25, whole-pixel sides, no profile tag) runs the operator: the
    output matches the numpy model of the generated constants (offsets, strength, thresholds) within
    2/255, it changes the image where a large structure is (>= 20/255), not inside a uniform patch,
    and it keeps the chroma (R - G, G - B) wherever no channel clips;
 2. any other radius (44.0, 44.5, 45.25, 56.25), fractional sides, or the program compiled with
    srstruct 0 draws exactly what the original program draws;
 3. a refracting profile-2 card with a zero field (sramp 0, srbody 0, srlong 1, no rim, no dim level)
    draws, pixel for pixel, what the panel draws at the same place: the card continues the panel;
    R5d: the same card drawn from a sharper image (one box pass, the R5c collection's card radius 20
    against the panel's 50) does not: the discontinuity is the radius, not the operator;
 4. the diagnostic build marks the panel (blue) and the operator's weight (red).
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


def scene(passes=3):
    """A blurred-looking backdrop: dark gradient, a large bright 7-segment '4' (the clock case),
    saturated patches and one uniform grey field, smoothed by three box passes (about 12 px)."""
    y = np.linspace(0, 1, H)[:, None, None]
    img = (np.array([0.05, 0.06, 0.12]) * (1 - y) + np.array([0.30, 0.18, 0.10]) * y) * np.ones((H, W, 3))
    for x0, y0, x1, y1 in ((300, 150, 360, 520), (300, 460, 640, 520), (580, 150, 640, 900)):
        img[y0:y1, x0:x1] = 0.95
    for (x0, y0), col in zip(((820, 160), (1100, 160), (820, 700), (1100, 700)),
                             ((0.9, 0.1, 0.1), (0.1, 0.8, 0.2), (0.15, 0.25, 0.95), (0.95, 0.85, 0.1))):
        img[y0:y0 + 260, x0:x0 + 260] = col
    img[620:1200, 40:720] = 0.45
    for _ in range(passes):
        for axis in (0, 1):
            c = np.cumsum(np.pad(img, [(12, 12) if a == axis else (0, 0) for a in range(2)] + [(0, 0)], mode="edge"), axis=axis)
            hi = np.take(c, np.arange(24, c.shape[axis]), axis=axis)
            lo = np.take(c, np.arange(0, c.shape[axis] - 24), axis=axis)
            img = (hi - lo) / 24.0
    return np.clip(np.round(img * 255), 0, 255).astype(np.uint8)


def texture(img):
    rgba = np.ascontiguousarray(np.concatenate([img, np.full((H, W, 1), 255, np.uint8)], 2))
    name = u32()
    gl("GenTextures", None, i32, ptr)(1, ct.byref(name))
    gl("BindTexture", None, u32, u32)(0x0DE1, name)
    for param, value in ((0x2800, 0x2601), (0x2801, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)):
        gl("TexParameteri", None, u32, u32, i32)(0x0DE1, param, value)
    gl("TexImage2D", None, u32, i32, i32, i32, i32, i32, u32, u32, ptr)(
        0x0DE1, 0, 0x1908, W, H, 0, 0x1908, 0x1401, rgba.ctypes.data_as(ptr))
    return name


TEX = scene()
SHARP = texture(scene(1))
MAIN = texture(TEX)
gl("Viewport", None, i32, i32, i32, i32)(0, 0, W, H)
quad = (f32 * 16)(-1, -1, 0, 0, 1, -1, 0, 0, -1, 1, 0, 0, 1, 1, 0, 0)
buf = u32()
gl("GenBuffers", None, i32, ptr)(1, ct.byref(buf))
gl("BindBuffer", None, u32, u32)(0x8892, buf)
gl("BufferData", None, u32, ct.c_ssize_t, ptr, u32)(0x8892, ct.sizeof(quad), quad, 0x88E4)

CLIP_VERTEX = """#version 300 es
out highp vec2 vTransformedCoords_2_S0;
void main() {
    vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
    gl_Position = vec4(p, 0.0, 1.0);
    vTransformedCoords_2_S0 = (p + 1.0) * 0.5;
}"""


def render(p, family, cx, cy, hw, hh, radius):
    """One rounded rect centred at (cx, cy) px (GL rows from the bottom), texture coordinate = screen
    position / size in both families. Returns the frame as (H, W, 4) uint8, row 0 at the bottom."""
    gl("UseProgram", None, u32)(p)
    gl("ClearColor", None, f32, f32, f32, f32)(0, 0, 0, 0)
    gl("Clear", None, u32)(0x4000)
    if family == "fill":
        attribute(p, "aa_bloat_and_coverage", 0, 0, 0, 1)
        attribute(p, "radii_selector", 1, 0, 0, 0)
        attribute(p, "skew", hw, 0, 0, hh)
        attribute(p, "translate", cx, cy)
        attribute(p, "radii_x", *([radius / hw] * 4))
        attribute(p, "radii_y", *([radius / hh] * 4))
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
    else:
        uniform(p, "uinnerRect_S2", cx - hw + radius, cy - hh + radius, cx + hw - radius, cy + hh - radius)
        uniform(p, "uradiusPlusHalf_S2", radius + .5, radius + .5)
        uniform(p, "u_skRTFlip", 0, 1)
        gl("DrawArrays", None, u32, i32, i32)(0x0004, 0, 3)
    out = np.zeros((H, W, 4), np.uint8)
    gl("ReadPixels", None, i32, i32, i32, i32, u32, u32, ptr)(0, 0, W, H, 0x1908, 0x1401, out.ctypes.data_as(ptr))
    assert gl("GetError", u32)() == 0
    return out


def constants(fragment):
    """The operator's generated constants: taps (dx, dy, weight), the centre's weight, k, lo (R5e: the
    context rule, w = k smoothstep(0, lo, |l0 - m| / (m + 0.06)))."""
    taps = [(float(a), float(b), float(c)) for a, b, c in re.findall(
        r"oulg_jx \* (-?[\d.]+) \+ oulg_jy \* (-?[\d.]+), 0\.0\)\); m \+= ([\d.]+) \* l;\n", fragment)]
    centre = float(re.search(r"mediump float m = ([\d.]+) \* l0;", fragment).group(1))
    k, lo = map(float, re.search(r"mediump float w = ([\d.]+) \* smoothstep\(0\.0, ([\d.]+), abs\(l0 - m\) / \(m \+ 0\.06\)\);", fragment).groups())
    assert len(taps) in (4, 6, 8, 12), taps
    # R5c: point-symmetric pairs (each tap's mirror is present with the same weight).
    for x, y, w in taps:
        assert any(abs(x + a) < 1e-3 and abs(y + b) < 1e-3 and w == c for a, b, c in taps), (x, y, w)
    return taps, centre, k, lo


def bilinear(img, x, y):
    x = np.clip(x, 0, W - 1); y = np.clip(y, 0, H - 1)
    x0 = np.minimum(np.floor(x).astype(int), W - 2); y0 = np.minimum(np.floor(y).astype(int), H - 2)
    fx = (x - x0)[..., None]; fy = (y - y0)[..., None]
    a, b, c, d = img[y0, x0], img[y0, x0 + 1], img[y0 + 1, x0], img[y0 + 1, x0 + 1]
    return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy


LUMA = np.array([0.2126, 0.7152, 0.0722])


def model(xs, ys, taps, centre, k, lo):
    """oulg_struct at pixel centres (xs + 0.5, ys + 0.5): the centre and weighted taps at fractional
    pixel offsets."""
    t = TEX.astype(np.float64) / 255.0
    c = t[ys, xs]
    l0 = c @ LUMA
    m = centre * l0
    total = centre
    for ox, oy, wt in taps:
        l = bilinear(t, xs + ox, ys + oy) @ LUMA
        m += wt * l; total += wt
    m /= total
    u = np.clip(np.abs(l0 - m) / (m + 0.06) / lo, 0, 1)
    w = k * u * u * (3 - 2 * u)
    raw = c + ((m - l0) * w)[:, None]
    return np.clip(raw, 0, 1) * 255, raw, w


def main():
    on, off, zero, diag = (Path(a) for a in sys.argv[1:5])
    vertex = {"fill": (on / "mod_001.vert").read_text(), "clip": CLIP_VERTEX}
    frag = {"fill": "mod_002.frag", "clip": "mod_004.frag"}
    rng = np.random.default_rng(235)
    xs = rng.integers(60, W - 60, 1500); ys = rng.integers(60, H - 60, 1500)
    for family in ("fill", "clip"):
        f_on = (on / frag[family]).read_text()
        assert "oulg_sp = " in f_on and "oulg_struct(s, uv, c)" in f_on, family
        taps, centre, k, lo = constants(f_on)
        p_on = program(vertex[family], f_on)
        p_off = program(vertex[family], (off / frag[family]).read_text())
        p_orig = program((on / "orig_001.vert").read_text() if family == "fill" else CLIP_VERTEX,
                         (on / frag[family].replace("mod_", "orig_")).read_text())
        cx, cy, hw, hh = W / 2, H / 2, W / 2, H / 2
        plain = render(p_orig, family, cx, cy, hw, hh, 44.25)
        got = render(p_on, family, cx, cy, hw, hh, 44.25)
        want, raw, w = model(xs, ys, taps, centre, k, lo)
        g = got[ys, xs, :3].astype(float); base = plain[ys, xs, :3].astype(float)
        err = np.abs(g - want).max()
        assert err <= 2, (family, "panel != model", err)
        moved = np.abs(g - base).max(1)
        assert moved.max() >= 20, (family, "operator inactive", moved.max())
        # The uniform patch: points whose every tap (and the box blur's reach around it) lies in it.
        gy, gx = np.mgrid[640:1200:6, 60:720:6]
        ok = np.ones(gx.shape, bool)
        flat = np.all(TEX == TEX[900, 380], axis=2)
        for ox, oy, _ in taps + [(0.0, 0.0, 0.0)]:
            tx = np.clip(np.round(gx + ox).astype(int), 0, W - 1); ty = np.clip(np.round(gy + oy).astype(int), 0, H - 1)
            for ex in (-1, 0, 1):
                for ey in (-1, 0, 1):
                    ok &= flat[np.clip(ty + ey, 0, H - 1), np.clip(tx + ex, 0, W - 1)]
        ux, uy = gx[ok], gy[ok]
        assert ux.size >= 50, (family, "uniform patch: too few points with every tap inside", ux.size)
        umoved = np.abs(got[uy, ux, :3].astype(int) - plain[uy, ux, :3].astype(int)).max()
        assert umoved <= 1, (family, "uniform patch changed", umoved)
        free = ((raw > 0) & (raw < 1)).all(1)
        chroma = np.abs(np.diff(g, axis=1) - np.diff(base, axis=1))[free].max()
        assert chroma <= 2, (family, "chroma changed", chroma)
        # 1b. The shade window's own geometry: full width and taller than this viewport (QHD+ 1440x3120,
        # FHD+ 1080x2340, and an odd height whose half size is x.5). Inside the rect, the model.
        for dw, dh in ((1440, 3120), (1080, 2340), (1440, 3119)):
            full = render(p_on, family, W / 2, H / 2, dw / 2, dh / 2, 44.25)[ys, xs, :3].astype(float)
            inside = np.abs(xs - W / 2) < dw / 2 - 50
            assert np.abs(full - want)[inside].max() <= 2, (family, "display-size panel != model", dw, dh)
        # 2. Every other draw: the original program's pixels, exactly.
        for r, size in ((44.0, (hw, hh)), (44.5, (hw, hh)), (45.25, (hw, hh)), (56.25, (hw, hh)), (44.25, (hw - .25, hh))):
            assert np.array_equal(render(p_on, family, cx, cy, size[0], size[1], r), render(p_orig, family, cx, cy, size[0], size[1], r)), (family, r, size)
        assert np.array_equal(render(p_off, family, cx, cy, hw, hh, 44.25), plain), (family, "srstruct 0 changed the panel")
        # 3. Continuity: a profile-2 card (fraction 0.06: no dim level) with a zero field over the panel.
        p_zero = program(vertex[family] if family == "clip" else (zero / "mod_001.vert").read_text(), (zero / frag[family]).read_text())
        panel = render(p_zero, family, cx, cy, hw, hh, 44.25)
        card = render(p_zero, family, 760, 640, 400, 150, 64.06)
        inner = np.zeros((H, W), bool); inner[640 - 147:640 + 147, 760 - 330:760 + 330] = True
        inner &= card[..., 3] == 255
        cont = np.abs(card[..., :3].astype(int) - panel[..., :3].astype(int))[inner].max()
        assert inner.sum() > 100000 and cont <= 1, (family, "card does not continue the panel", cont, inner.sum())
        assert np.abs(card[..., :3].astype(int) - plain[..., :3].astype(int))[inner].max() >= 20, (family, "card operator inactive")
        # 3b. R5d: the card's region blurred less than the panel's (R5c's 50/20) does not continue it.
        gl("BindTexture", None, u32, u32)(0x0DE1, SHARP)
        sharp = render(p_zero, family, 760, 640, 400, 150, 64.06)
        gl("BindTexture", None, u32, u32)(0x0DE1, MAIN)
        jump = np.abs(sharp[..., :3].astype(int) - panel[..., :3].astype(int))[inner].max()
        assert jump >= 20, (family, "a less blurred card region must show as a discontinuity", jump)
        # 4. Diagnostic: the panel is marked blue, the weight red.
        p_diag = program(vertex[family], (diag / frag[family]).read_text())
        d = render(p_diag, family, cx, cy, hw, hh, 44.25)[ys, xs].astype(float)
        assert (np.abs(d[:, 2] - (0.4 * want[:, 2] + 0.6 * 255)) <= 3).all(), (family, "diagnostic: panel not marked")
        # The weight channel amplifies llvmpipe's 8-bit bilinear weights through the smoothstep slope.
        assert (np.abs(d[:, 0] - (0.4 * want[:, 0] + 0.6 * 255 * w / k)) <= 12).all() and (w > 0.5 * k).any(), (family, "diagnostic: weight not shown")
        print(f"struct {family}: panel = model (max {err:.0f}/255, {len(taps)} taps, k {k}), moved up to {moved.max():.0f}/255 on the "
              f"structure, {umoved} inside the uniform patch ({ux.size} points), chroma kept (max {chroma:.0f}); other radii / fractional sides / srstruct 0 "
              f"identical to the original; display-size panels (1440x3120, 1080x2340, odd height) = model; zero-field card = panel (max {cont}/255), from a less blurred region {jump}/255; diagnostic marks panel and weight")


main()
