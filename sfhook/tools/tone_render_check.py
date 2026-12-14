"""Mesa GLES check of tm:6 fields, alpha, geometry and legacy identity."""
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


def render(p, cx=CX, cy=CY, hw=HW, hh=HH, radius=R, tr_over=None):
    gl("UseProgram", None, u32)(p)
    gl("ClearColor", None, f32, f32, f32, f32)(0, 0, 0, 0)
    gl("Clear", None, u32)(0x4000)
    tr = radius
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


LUMA = np.array([0.2126, 0.7152, 0.0722])


def to_lin(c):
    c = np.maximum(c, 0)
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def to_srgb(y):
    y = np.maximum(y, 0)
    return np.where(y <= 0.0031308, y * 12.92, 1.055 * y ** (1 / 2.4) - 0.055)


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
    # Unencoded cards, panels and reserved codes must stay neutral.


    upload(colour_img())
    for a, b in ((p_tm, p_off), (p_tmrim, p_offrim)):
        assert np.array_equal(render(a), render(b)), "unslotted card differs from the program without tone"
        assert np.array_equal(render(a, W / 2, H / 2, W / 2, H / 2, 44.25), render(b, W / 2, H / 2, W / 2, H / 2, 44.25)), "panel"
    assert np.array_equal(render(p_tm, tr_over=np.floor(R) + 1.5), render(p_off, tr_over=np.floor(R) + 1.5))
    for direction in (0, -1):
        for slot in range(11):
            tr = np.floor(R) + direction + .25 + slot / 16
            assert np.array_equal(render(p_tm, tr_over=tr), render(p_off, tr_over=tr))

    # Gradient and colours: model applied to the unslotted card, pixel by pixel, centre and periphery.
    for name, img in (("gradient", gradient_img()), ("colours", colour_img())):
        upload(img)
        base = render(p_tm)
        src = to_lin(base[inner][:, :3] / 255.)
        y = (src @ LUMA)[:, None]
        for k in (0, 1):
            got = render(p_tm, tr_over=np.floor(R) + 1.25 + k/16)
            a = np.maximum(y - .16, 0)
            want = (src * np.where(y > .16, (.16 + a/(1+6*a))/np.maximum(y,1e-6), 1)
                    if k else src + (1-src)*.105*np.maximum(1-y/.24,0)**2/np.maximum(1-y,1e-6))
            err = np.abs(got[inner][:,:3] - np.round(to_srgb(want)*255)).max()
            assert err <= 3, (name, "field", k, err)
            assert np.array_equal(got[outside], base[outside])
            assert np.array_equal(got[:, :, 3], base[:, :, 3])
    print("tm:6 field model, legacy identity, alpha and geometry PASS")


main()