"""Replay Now Bar and Quick Tools geometry through the generated GLES shaders in a headless Mesa context."""
import ctypes as ct
import os
from pathlib import Path
import re
import struct
import math
import sys

os.environ.setdefault("EGL_PLATFORM", "surfaceless")
os.environ.setdefault("LIBGL_ALWAYS_SOFTWARE", "1")
egl = ct.CDLL("libEGL.so.1")
gles = ct.CDLL("libGLESv2.so.2")
ptr, i32, u32, f32 = ct.c_void_p, ct.c_int, ct.c_uint, ct.c_float
WIDTH, HEIGHT = 1440, 1200


def bind(lib, name, result, *args):
    fn = getattr(lib, name)
    fn.restype, fn.argtypes = result, args
    return fn


def ints(*values):
    return (i32 * len(values))(*values)


display = bind(egl, "eglGetDisplay", ptr, ptr)(None)
assert bind(egl, "eglInitialize", u32, ptr, ptr, ptr)(display, None, None)
assert bind(egl, "eglBindAPI", u32, u32)(0x30A0)  # GLES
config, count = ptr(), i32()
choose = bind(egl, "eglChooseConfig", u32, ptr, ptr, ptr, i32, ptr)
assert choose(display, ints(0x3033, 1, 0x3040, 0x40, 0x3024, 8, 0x3023, 8,
                            0x3022, 8, 0x3021, 8, 0x3038), ct.byref(config), 1, ct.byref(count))
assert count.value == 1
context = bind(egl, "eglCreateContext", ptr, ptr, ptr, ptr, ptr)(
    display, config, None, ints(0x3098, 3, 0x3038))
surface = bind(egl, "eglCreatePbufferSurface", ptr, ptr, ptr, ptr)(
    display, config, ints(0x3057, WIDTH, 0x3056, HEIGHT, 0x3038))
assert context and surface
assert bind(egl, "eglMakeCurrent", u32, ptr, ptr, ptr, ptr)(display, surface, surface, context)


def gl(name, result, *args):
    return bind(gles, "gl" + name, result, *args)


def compile_shader(source, stage):
    # Shader sources use Samsung's NV extension. W is constant 1 for this replay,
    # so ordinary interpolation gives identical coordinates on Mesa.
    source = re.sub(r"^#extension GL_NV_shader_noperspective_interpolation.*\n", "", source, flags=re.M)
    source = source.replace("noperspective ", "").encode()
    shader = gl("CreateShader", u32, u32)(stage)
    gl("ShaderSource", None, u32, i32, ptr, ptr)(shader, 1, ct.byref(ct.c_char_p(source)), None)
    gl("CompileShader", None, u32)(shader)
    return checked_object(shader, "Shader", 0x8B81)


def checked_object(obj, kind, status):
    ok = i32()
    gl("Get" + kind + "iv", None, u32, u32, ptr)(obj, status, ct.byref(ok))
    if not ok.value:
        log = ct.create_string_buffer(16384)
        gl("Get" + kind + "InfoLog", None, u32, i32, ptr, ptr)(obj, len(log), None, log)
        raise AssertionError(log.value.decode())
    return obj


def program(vertex, fragment):
    p = gl("CreateProgram", u32)()
    for source, stage in ((vertex, 0x8B31), (fragment, 0x8B30)):
        shader = compile_shader(source, stage)
        gl("AttachShader", None, u32, u32)(p, shader)
        gl("DeleteShader", None, u32)(shader)
    gl("LinkProgram", None, u32)(p)
    return checked_object(p, "Program", 0x8B82)


def location(p, kind, name):
    return gl("Get" + kind + "Location", i32, u32, ct.c_char_p)(p, name.encode())


def uniform(p, name, *values):
    gl(f"Uniform{len(values)}f", None, i32, *([f32] * len(values)))(
        location(p, "Uniform", name), *values)


def attribute(p, name, *values):
    idx = location(p, "Attrib", name)
    if idx >= 0:
        gl("DisableVertexAttribArray", None, u32)(idx)
        gl(f"VertexAttrib{len(values)}f", None, u32, *([f32] * len(values)))(idx, *values)


def texture():
    width = height = 192
    pixels = bytes(v for y in range(height) for x in range(width) for v in
                   (35 + x * 130 // width, 20 + y * 150 // height,
                    35 + 110 * ((x // 24 + y // 24) % 2), 255))
    name = u32()
    gl("GenTextures", None, i32, ptr)(1, ct.byref(name))
    gl("BindTexture", None, u32, u32)(0x0DE1, name)
    for param, value in ((0x2800, 0x2601), (0x2801, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)):
        gl("TexParameteri", None, u32, u32, i32)(0x0DE1, param, value)
    gl("TexImage2D", None, u32, i32, i32, i32, i32, i32, u32, u32, ptr)(
        0x0DE1, 0, 0x1908, width, height, 0, 0x1908, 0x1401, ct.c_char_p(pixels))


def render(p, family, half_w, half_h, radius, fp16=False, stretch=1.0, alpha=1.0):
    gl("UseProgram", None, u32)(p)
    gl("Clear", None, u32)(0x4000)
    if family == "fill":
        attribute(p, "aa_bloat_and_coverage", 0, 0, 0, 1)
        attribute(p, "radii_selector", 1, 0, 0, 0)
        attribute(p, "skew", half_w, 0, 0, half_h)
        attribute(p, "translate", WIDTH / 2, HEIGHT / 2)
        attribute(p, "radii_x", *([radius * stretch / half_w] * 4))
        attribute(p, "radii_y", *([radius / half_h] * 4))
        attribute(p, "color", alpha, alpha, alpha, alpha)
        attribute(p, "local_rect", 0, 0, 1, 1)
        uniform(p, "sk_RTAdjust", 2 / WIDTH, -1, 2 / HEIGHT, -1)
        matrix = (f32 * 9)(1, 0, 0, 0, 1, 0, 0, 0, 1)
        gl("UniformMatrix3fv", None, i32, i32, ct.c_ubyte, ptr)(
            location(p, "Uniform", "umatrix_S1_c0"), 1, 0, matrix)
        corner = location(p, "Attrib", "corner_and_radius_outsets")
        gl("EnableVertexAttribArray", None, u32)(corner)
        gl("VertexAttribPointer", None, u32, i32, u32, ct.c_ubyte, i32, ptr)(
            corner, 4, 0x1406, 0, 0, None)
        gl("DrawArrays", None, u32, i32, i32)(0x0005, 0, 4)
        gl("DisableVertexAttribArray", None, u32)(corner)
    else:
        inner_w, inner_h = half_w - radius * stretch, half_h - radius
        uniform(p, "uinnerRect_S2", WIDTH / 2 - inner_w, HEIGHT / 2 - inner_h,
                WIDTH / 2 + inner_w, HEIGHT / 2 + inner_h)
        rph = radius + .5
        if fp16:
            rph = struct.unpack("e", struct.pack("e", rph))[0]
        if family == "ellipse":
            # The real DZIF clip scales dxy before evaluating the implicit ellipse.
            scale = radius * max(stretch, 1.0)
            uniform(p, "testAlpha", alpha)
            uniform(p, "uscale_S2", scale, 1 / scale)
            uniform(p, "uinvRadiiXY_S2", (scale / (radius * stretch)) ** 2,
                    (scale / radius) ** 2)
        else:
            uniform(p, "uradiusPlusHalf_S2", rph, rph)
        uniform(p, "u_skRTFlip", 0, 1)
        gl("DrawArrays", None, u32, i32, i32)(0x0004, 0, 3)
    pixels = (ct.c_ubyte * (WIDTH * HEIGHT * 4))()
    gl("ReadPixels", None, i32, i32, i32, i32, u32, u32, ptr)(
        0, 0, WIDTH, HEIGHT, 0x1908, 0x1401, pixels)
    assert gl("GetError", u32)() == 0
    return pixels


root = Path(sys.argv[1])
fill_vertex = (root / "mod_001.vert").read_text()
clip_vertex = """#version 300 es
out highp vec2 vTransformedCoords_2_S0;
void main() {
    vec2 p = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
    gl_Position = vec4(p, 0.0, 1.0);
    vTransformedCoords_2_S0 = (p + 1.0) * 0.5;
}"""
ellipse_vertex = clip_vertex.replace("out highp vec2 vTransformedCoords_2_S0;",
    "out highp vec2 vTransformedCoords_3_S0; out mediump vec4 vcolor_S0; uniform float testAlpha;").replace(
    "vTransformedCoords_2_S0 = (p + 1.0) * 0.5;",
    "vTransformedCoords_3_S0 = (p + 1.0) * 0.5; vcolor_S0 = vec4(testAlpha);")
gl("Viewport", None, i32, i32, i32, i32)(0, 0, WIDTH, HEIGHT)
texture()
quad = (f32 * 16)(-1, -1, 0, 0, 1, -1, 0, 0, -1, 1, 0, 0, 1, 1, 0, 0)
buf = u32()
gl("GenBuffers", None, i32, ptr)(1, ct.byref(buf))
gl("BindBuffer", None, u32, u32)(0x8892, buf)
gl("BufferData", None, u32, ct.c_ssize_t, ptr, u32)(0x8892, ct.sizeof(quad), quad, 0x88E4)
carrier = 109.914474
cases = [(1.0, 1.0), (.95, .95), (.99916905, .99916905), (.99934685, .99934685),
         (1.0053182, 1.0053182)]
# Geometry can be rounded independently by the compositor. The carrier can also arrive
# with the previous presentation scale. No Java layout or radius refresh is simulated.
# Ordered geometry from the alpha=1.00 press and release on DZIF. The radius
# remained constant as RenderThread rounded the dimensions independently.
recorded_press = [(848, 224), (846, 224), (842, 224), (840, 222),
                  (838, 222), (836, 222), (834, 222), (832, 220),
                  (832, 221), (833, 220), (832, 220), (833, 221),
                  (834, 221), (836, 222), (840, 222), (842, 223),
                  (844, 224), (846, 224), (848, 224)]
recorded_swipe = [(848, 224), (852, 226), (856, 227), (866, 230),
                  (902, 240), (866, 229), (860, 228), (852, 226), (848, 224)]
samples = [(-.8, 0), (.8, 0), (0, 0), (-.4, .5), (.4, -.5),
           (-.35, .93), (.35, -.93), (.97, 0), (-.97, 0)]
families = [("fill", fill_vertex, root, "mod_002.frag"),
            ("clip", clip_vertex, root, "mod_004.frag")]
if len(sys.argv) > 2:
    families.append(("ellipse", ellipse_vertex, Path(sys.argv[2]), "mod_044.frag"))
for family, vertex, directory, frag_name in families:
    fragment = (directory / frag_name).read_text()
    if family == "ellipse":
        # Match the real dump's GLES 3.2 fragment, rather than emulating its coverage.
        vertex = vertex.replace("#version 300 es", "#version 320 es")
    if family == "fill":
        ref_vertex = vertex.replace("voulg_vp = vertexpos;",
                                    "voulg_tag = vec4(2.4, oulg_hs.y - .6590909, oulg_hs);\n"
                                    "voulg_nb_stretch = oulg_nb_stretch;\n"
                                    "voulg_vp = vertexpos;")
        assert ref_vertex != vertex
        ref_fragment = fragment
    elif family == "ellipse":
        ref_vertex = vertex
        ref_fragment = re.sub(r"if \(oulg_xstretch > 0.8 .*?\) \{", "if (true) {", fragment)
        ref_fragment = re.sub(r"highp float oulg_nb = .*?;", "highp float oulg_nb = 0.001636364;", ref_fragment)
        assert ref_fragment != fragment
    else:
        ref_vertex = vertex
        ref_fragment = fragment.replace("if (oulg_nb_ok) oulg_kp = ", "oulg_kp = 2.4;\nif (false) oulg_kp = ")
        ref_fragment = ref_fragment.replace("bool oulg_nb_ok = ", "bool oulg_nb_ok = true || ")
        ref_fragment = re.sub(r"highp float oulg_field_r = .*?;", "highp float oulg_field_r = oulg_hs.y - .6590909;",
                              ref_fragment)
        assert ref_fragment != fragment
    normal, reference = program(vertex, fragment), program(ref_vertex, ref_fragment)
    original = program((root / "orig_001.vert").read_text() if family == "fill" else vertex,
                       (directory / frag_name.replace("mod_", "orig_")).read_text())
    transforms = [(scale, old_scale, 1.) for scale, old_scale in
                  cases + [(1.0, .99916905), (.99916905, 1.0)]]
    if family != "clip":
        transforms += [(.94, .94, 1.06), (.98, .98, .91), (.999, 1., 1.015)]
    for scale, old_scale, stretch in transforms:
        for snap in (False, True):
            w, h = 424 * scale * stretch, 112 * scale
            if snap:
                w, h = round(2 * w) / 2, round(2 * h) / 2
            r = carrier * old_scale
            data = render(normal, family, w, h, r, True, stretch)
            expected = render(reference, family, w, h, r, True, stretch)
            baseline = render(original, family, w, h, r, True, stretch)
            positions = [(int(HEIGHT / 2 + y * h) * WIDTH + int(WIDTH / 2 + x * w)) * 4
                         for x, y in samples]
            assert all(expected[p + 3] > 240 for p in positions), (family, scale, snap, "coverage")
            error = max(abs(data[p + c] - expected[p + c]) for p in positions for c in range(3))
            original_diff = max(abs(baseline[p + c] - expected[p + c]) for p in positions for c in range(3))
            assert original_diff >= 8, (family, scale, snap, "optical effect is absent from reference")
            # Independent device-pixel rounding after a deliberately anisotropic
            # transform perturbs the recovered strength. Keep this bound well below
            # the 80+ level delta observed when the optical body is actually bypassed.
            limit = 24 if snap and stretch != 1. else 10
            assert error <= limit, (family, scale, old_scale, snap, error)
    fixed_carrier = 109 + .22 + .06 * (.4 - .1) / 1.1
    for width, height in recorded_press + recorded_swipe:
        w, h = width / 2, height / 2
        data = render(normal, family, w, h, fixed_carrier)
        expected = render(reference, family, w, h, fixed_carrier)
        positions = [(int(HEIGHT / 2 + y * h) * WIDTH + int(WIDTH / 2 + x * w)) * 4
                     for x, y in samples]
        error = max(abs(data[p + c] - expected[p + c]) for p in positions for c in range(3))
        assert error <= 10, (family, width, height, "recorded fixed radius", error)
    # Optics 31: expanded and mid-collapse Now Bar geometries (r < 0.90*h, fractional RT bounds)
    # stay on the Now Bar fixed carrier instead of dropping to profile-1 integer-pixel matching.
    expanded_carrier = 108 + .22 + .06 * (.4 - .1) / 1.1
    for w, h in [(670.4, 225.3), (620.6, 175.4), (560.3, 145.7)]:
        data = render(normal, family, w, h, expanded_carrier)
        baseline = render(original, family, w, h, expanded_carrier)
        point = (HEIGHT // 2 * WIDTH + WIDTH // 2) * 4
        delta = max(abs(data[point + c] - baseline[point + c]) for c in range(3))
        assert delta >= 8, (family, w, h, "expanded/collapse Now Bar dropped optical material", delta)
    # Even a native affordance with an accidental matching radius must stay
    # outside the capsule route. Exercise a real profile-1 notification too.
    for w, h, r in [(79.5, 79.5, 79.5), (79.5, 79.5, 79.23636),
                    (424., 112., 112.), (424., 112., 100.)]:
        assert render(normal, family, w, h, r)[:] == render(original, family, w, h, r)[:]
    if family == "fill":
        legacy_vertex = re.sub(r"bool oulg_fixed_ok = .*?;", "bool oulg_fixed_ok = false;", vertex)
        legacy = program(legacy_vertex, fragment)
    elif family == "clip":
        legacy_fragment = re.sub(r"if \(\(oulg_fixed_hs\.y .*?\) \{", "if (false) {", fragment)
        assert legacy_fragment != fragment
        legacy = program(vertex, legacy_fragment)
    else:
        legacy = original
    assert render(normal, family, 670., 108., 107.34091)[:] == render(legacy, family, 670., 108., 107.34091)[:]
    if family != "clip":  # the circular fixture has no paint alpha uniform
        w, h = 433., 115.
        point = (HEIGHT // 2 * WIDTH + WIDTH // 2) * 4
        for alpha in (.41, .67, .98, 1.0):
            data = render(normal, family, w, h, fixed_carrier, alpha=alpha)
            expected = render(reference, family, w, h, fixed_carrier, alpha=alpha)
            assert abs(data[point + 3] - round(alpha * 255)) <= 1, (family, alpha)
            assert max(abs(data[point + c] - expected[point + c]) for c in range(3)) <= 10, (family, alpha)
    print(f"Now Bar {family}: actual GLES body, rails and caps match the profile-1 reference")

    # Replay the local dp resource, getDimensionPixelSize, the builder carrier,
    # Samsung's presentation scale and the compositor's independent rect rounding.
    if family == "fill":
        panel_vertex = vertex.replace("voulg_vp = vertexpos;",
            "voulg_tag = vec4(3.25, -oulg_nb_r * 8.0 / 9.0, oulg_hs);\n"
            "voulg_nb_stretch = oulg_nb_stretch;\n"
            "voulg_vp = vertexpos;")
        panel_reference = program(panel_vertex, fragment)
        native_vertex = re.sub(r"else if \(oulg_nb_uniform .*?\) \{", "else if (false) {", vertex)
        assert native_vertex != vertex
        native_route = program(native_vertex, fragment)
    else:
        panel_fragment = re.sub(r"bool oulg_qt = .*?;", "bool oulg_qt = true;", fragment)
        native_fragment = re.sub(r"bool oulg_qt = .*?;", "bool oulg_qt = false;", fragment)
        assert panel_fragment != fragment and native_fragment != fragment
        panel_reference = program(vertex, panel_fragment)
        native_route = program(vertex, native_fragment)

    def panel_geometry(density, scale, width_delta=0, height_delta=0):
        local_radius = int(24.5 * density + .5)
        local_width = int(260 * density + .5)
        local_height = int(362 * density + .5)
        width = round(local_width * scale) + width_delta
        height = round(local_height * scale) + height_delta
        return width / 2, height / 2, local_radius * scale, local_radius * (9.0 / 8.0) * scale

    measured = panel_geometry(3.0, 1.0919231)
    assert measured[:2] == (426.0, 593.0) and abs(measured[2] - 80.802307) < .00001
    for density, scale, dw, dh, alpha in [
            (3., 1.0919231, 0, 0, 1.), (3., 1.0919231, -12, -19, .96),
            (3., .87, 1, -1, .67), (3., .66, -1, 1, .32),
            (2., 1.30, 0, 1, .92), (3.5, .91, 1, 0, .54),
            (3., 1.0919231, 0, 0, 1.)]:
        w, h, stock_radius, tag_radius = panel_geometry(density, scale, dw, dh)
        native_alpha = 1.0 if family == "clip" else alpha
        data = render(normal, family, w, h, tag_radius, True, alpha=native_alpha)
        expected = render(panel_reference, family, w, h, tag_radius, True, alpha=native_alpha)
        baseline = render(native_route, family, w, h, tag_radius, True, alpha=native_alpha)
        positions = [(int(HEIGHT / 2 + y * h) * WIDTH + int(WIDTH / 2 + x * w)) * 4
                     for x, y in [(0, 0), (.97, 0), (-.97, 0), (0, .98), (.86, -.95)]]
        assert all(abs(data[p + 3] - round(native_alpha * 255)) <= 1 for p in positions), (
            family, w, h, "native fade")
        error = max(abs(data[p + c] - expected[p + c]) for p in positions for c in range(4))
        delta = max(abs(baseline[p + c] - data[p + c]) for p in positions for c in range(3))
        assert error <= 2 and delta >= (4 if alpha == 1.0 else 1), (family, density, scale, alpha, error, delta)
        assert render(normal, family, w, h, stock_radius)[:] == render(
            native_route, family, w, h, stock_radius)[:]
    for w, h, radius in [(426., 426., measured[3]), (426., 112., measured[3]),
                         (426., 593., 81.75)]:
        assert render(normal, family, w, h, radius)[:] == render(native_route, family, w, h, radius)[:]
    # The encoded radius is the actual clip; the smaller decoded radius is
    # only the refraction field. Probe both lighting distances after the real
    # generated shader has run, including the circular/elliptic clip programs.
    # Previously the 45-degree corner was ~4.2 px deeper than the straight rail,
    # suppressing the narrow specular line and backdrop light on that arc.
    probe_fragment, count = re.subn(
        r"output_S1\.rgb = mix\(output_S1\.rgb,[^\n]*oulg_dbg[^\n]*\);",
        "if (oulg_on > 0.0) output_S1.rgb = vec3("
        "clamp(oulg_dp / 16.0, 0.0, 1.0), "
        "clamp((1.0 - oulg_t) * oulg_bv / 16.0, 0.0, 1.0), 1.0) * output_S1.a;",
        fragment)
    assert count == 1, (family, "light-depth probe insertion")
    light_probe = program(vertex, probe_fragment)
    for density, scale in [(3., 1.0919231), (3., .87)]:
        w, h, _, tag_radius = panel_geometry(density, scale)
        pixels = render(light_probe, family, w, h, tag_radius, True)
        for depth in (2.5, 8.5):
            points = [(0., h - depth), (w - depth, 0.)]
            for angle in (15., 45., 75.):
                theta = math.radians(angle)
                points.append((w - tag_radius + (tag_radius - depth) * math.cos(theta),
                               h - tag_radius + (tag_radius - depth) * math.sin(theta)))
            for qx, qy in points:
                x, y = int(WIDTH / 2 + qx), int(HEIGHT / 2 + qy)
                pos = (y * WIDTH + x) * 4
                # Use the sampled pixel centre rather than the requested float.
                dx = abs(x + .5 - WIDTH / 2) - (w - tag_radius)
                dy = abs(y + .5 - HEIGHT / 2) - (h - tag_radius)
                expected_depth = tag_radius - math.hypot(max(dx, 0.), max(dy, 0.)) - min(max(dx, dy), 0.)
                assert pixels[pos + 3] > 240 and pixels[pos + 2] > 240, (
                    family, density, scale, qx, qy, "light probe not admitted")
                for channel in (0, 1):
                    actual_depth = pixels[pos + channel] * 16. / pixels[pos + 3]
                    assert abs(actual_depth - expected_depth) < 1.5, (
                        family, density, scale, qx, qy, channel, actual_depth, expected_depth)
    print(f"Quick Tools {family}: local dp, scale, rounded bounds, optics, fallback and curved light depth passed")
