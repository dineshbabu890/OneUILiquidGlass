// GLSL rewrite for compositor-side refraction.
//
// SurfaceFlinger draws a blur region (and any rounded layer drawn with an image shader) with
// Skia's FillRRectOp: the vertex shader takes the rounded rect as instance attributes
// (radii_selector, radii_x/radii_y normalized to the half size, skew = the half axes in device
// pixels) and the fragment shader only gets normalized arc coordinates (varccoord_S0), so the
// corner radius in pixels is only known in the vertex shader.
//
// Vertex shaders of that op gain two outputs: voulg_tag = (tagged, radius px, half size px) and
// voulg_vp = the position in the rect's normalized [-1, 1] space. The module tags its own cards
// with a corner radius whose fraction encodes the lens strength (see OULG_STRENGTH), below the
// original radius so Skia does not clamp it on a pill whose radius is half its height. Fragment shaders that
// sample one texture through vTransformedCoords then shift that sample inward near the rim of a
// tagged card and blur its body further (layered blur, below); any other draw keeps its exact output.
//
// Each function returns a malloc'd new source, or NULL to keep the original.
#ifndef OULG_REFRACT_H
#define OULG_REFRACT_H
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdarg.h>

#define OULG_VS_DECL_AT "noperspective out highp vec2 varccoord_S0;\n"
#define OULG_FS_DECL_AT "noperspective in highp vec2 varccoord_S0;\n"
#ifdef OULG_NOWBAR_MOTION
#define OULG_NB_VS "flat out highp float voulg_nb_stretch;\n"
#define OULG_NB_FS "flat in highp float voulg_nb_stretch;\n"
#define OULG_NB_INIT "voulg_nb_stretch = 1.0;\n"
#else
#define OULG_NB_VS ""
#define OULG_NB_FS ""
#define OULG_NB_INIT ""
#endif
#define OULG_VS_DECL "flat out highp vec4 voulg_tag;\nnoperspective out highp vec2 voulg_vp;\n" OULG_NB_VS
#define OULG_FS_DECL "flat in highp vec4 voulg_tag;\nnoperspective in highp vec2 voulg_vp;\n" OULG_NB_FS
// Shared GLSL library, the same text in both rewritten program families (FillRRect and rounded-rect
// clip), so a tagged card is filtered, refracted and lit identically whichever program draws it.
// Each program only maps its own geometry into the card's pixel frame (Skia device axes, y down)
// and back to texture space.
//
// Optical profiles. The tag carries a profile beside the lens strength (see OULG_STRENGTH), so the
// surfaces evolve separately in one program:
//  - profile 0, the established material (heads-up; output bit for bit that of v0.7, checked by
//    sfhook/tools/render_check.mjs): quadratic lens, Gaussian-weighted disc, no lighting here (the
//    module draws its edge optics);
//  - profile 1, the lockscreen material: one thick-slab model drives every term (below);
//  - profile 2, shade legibility (expanded-shade cards): no lens and no extra blur, the plain sample
//    tone-mapped against the text colour (below);
//  - profile 3, Quick Settings edge light (v0.26): no lens and no extra blur; the region adds light
//    only in a thin band at the outline, in proportion to the luma of the backdrop right there, and
//    is transparent elsewhere (below). The module draws the basal rim and the veil itself.
//
// Common to both: the blur region's texture is downscaled, so tagged cards read it through a cubic
// B-spline (4 bilinear taps) instead of bilinear blocks. Layered blur: the blur region is a light
// blur (the rim needs detail to refract); tagged cards add a second blur on top, a Vogel disc whose
// radius grows with the depth from the outline, from 0 at the rim to the core radius past the ramp.
// oulg_on (tagged), oulg_pf (profile), oulg_br (radius px), oulg_t/oulg_n (bevel coordinate and
// outward normal, profile 1) and oulg_jx/oulg_jy (texture coords per screen pixel) are set in main()
// before the sample. Each disc is rotated per pixel (interleaved gradient noise, screen-anchored so
// a moving card does not re-draw its grain): residual tap gaps become fine grain instead of ghost
// copies. Past a 6 px radius the B-spline no longer contributes and is skipped.
//
// oulg_field(q, hs, r, kp): q is the position from the card centre, hs the half size, r the corner
// radius, kp the lens strength k plus 2 x profile. With depth from the outline and t = 1 - depth /
// bevel in the bevel band (bevel = clamp(0.42 r, 16, 56) < r, so the band lies outside the inner
// rect where the outward normal n is defined and continuous), it returns the inward sample shift:
//  - profile 0: k * bevel * t^2. Radial Jacobian 1 - 2 k t, folds for k > 0.5 over t > 1 / (2 k).
//  - profile 1: A * bevel * G(t), G = t^2 (3 - 2 t), A = min(k, 0.5). Radial Jacobian 1 - 6 A t (1 - t):
//    1 at the outline (text crossing the rim is offset, not stretched) and at the band's inner edge,
//    smallest (1 - 1.5 A >= 0.25, at most 4x magnification) mid-band; never folds.
// Along a corner arc both multiply by 1 - shift / rho (rho = distance to the corner centre >= r -
// bevel). Shift and derivative vanish at depth = bevel (C1). Checked by sfhook/tools/field_check.c.
// The sampling map's singular values stay <= 1 on both axes: the texture is only ever magnified,
// never minified, so there is no aliasing, but a detail grows up to 1 / sigma_min on screen: 2.5x
// at the rim for profile 0 at k = 0.30, 2.5x mid-band for profile 1 at its default 0.40, 4x at
// profile 1's cap (0.5). Magnification exposes the texture's low resolution, which the B-spline only
// smooths; field_check prints the bound per strength.
//
// Profile 1, the thick slab (v0.11). The bevel's surface tilt follows the same G(t) that drives the
// refraction (shift ~ thickness x slope), up to `tilt` (1.42 rad) at the outline:
//  - interior: an 80 px disc with 48 taps; vibrancy; a soft knee on bright backdrops; adaptive
//    transmission (luma drawn halfway toward 0.40, dark areas lifted by scattered cool light rather
//    than a gain); a luma-neutral cool tint;
//  - the dynamic local edge light shares the same backdrop-sampling oulg_glow with profile 2;
//    Fresnel, white contour and directional specular are retained because they convey the lens's
//    curvature. debug.oulg.sf.kgfixedrim=0 suppresses them only for controlled A/B diagnostics.
#define OULG_FS_GLOBALS "highp float oulg_on, oulg_pf, oulg_br, oulg_bw, oulg_lw, oulg_t, oulg_k, oulg_bv, oulg_grad, oulg_dp, oulg_rad;\nhighp vec2 oulg_jx, oulg_jy, oulg_n, oulg_e, oulg_eo;\n"
#define OULG_FS_BSPLINE \
    "mediump vec4 oulg_bspline(sampler2D s, highp vec2 uv) {\n" \
    "  highp vec2 ts = vec2(textureSize(s, 0));\n" \
    "  highp vec2 st = uv * ts - 0.5;\n" \
    "  highp vec2 i = floor(st);\n" \
    "  highp vec2 f = st - i;\n" \
    "  highp vec2 f2 = f * f, f3 = f2 * f;\n" \
    "  highp vec2 w0 = (-f3 + 3.0 * f2 - 3.0 * f + 1.0) / 6.0;\n" \
    "  highp vec2 w1 = (3.0 * f3 - 6.0 * f2 + 4.0) / 6.0;\n" \
    "  highp vec2 w2 = (-3.0 * f3 + 3.0 * f2 + 3.0 * f + 1.0) / 6.0;\n" \
    "  highp vec2 w3 = f3 / 6.0;\n" \
    "  highp vec2 g0 = w0 + w1, g1 = w2 + w3;\n" \
    "  highp vec2 h0 = (i - 0.5 + w1 / g0) / ts;\n" \
    "  highp vec2 h1 = (i + 1.5 + w3 / g1) / ts;\n" \
    "  return g0.y * (g0.x * textureLod(s, h0, 0.0) + g1.x * textureLod(s, vec2(h1.x, h0.y), 0.0))\n" \
    "       + g1.y * (g0.x * textureLod(s, vec2(h0.x, h1.y), 0.0) + g1.x * textureLod(s, h1, 0.0));\n" \
    "}\n"
// One disc per profile (suffix, taps, taps), with a constant tap count so the loop unrolls:
// area-uniform Vogel taps, Gaussian weights exp(-2 rho^2) (sigma = radius / 2, cut at 2 sigma).
// Placing the taps by the Gaussian's radial CDF with equal weights was tried for profile 1 and
// measured worse: same kernel, more grain (render_check: 1.33 vs 1.04 at 24 taps); the outer
// rings of a stratified pattern get too sparse.
// The heads-up disc with bloom control (index, bloom, taps, taps), used for profile 0 when its bloom
// strength is above 0 (v0.19): a tap much brighter than the pixel's own sample (by more than 0.10
// luma) loses weight, exp(-6 bloom x excess). A small bright object behind the card (a white header
// icon, a vivid bubble) then no longer spreads into a wide stain over the darker area around it:
// the disc, 48 px, carried it ~50 px into the card. Within 0.10 luma, and wherever the backdrop is
// even, the weights are those of the plain disc. Off by default (debug.oulg.sf.hubloom 0): on the
// host, bloom 1.5 cut a green bubble's spread into the card by ~40 % but doubled the backdrop
// structure left in the body (render_check 2.61 -> 5.2: text behind a pop-up reads through it), and
// higher thresholds kept most of that cost while losing the benefit. Compacting bloom is, by
// construction, blurring high-contrast content less.
#define OULG_FS_DISC_BLOOM_FMT \
    "mediump vec4 oulg_disc%d(sampler2D s, highp vec2 uv) {\n" \
    "  const mediump vec3 w709 = vec3(0.2126, 0.7152, 0.0722);\n" \
    "  const mediump float bloom = %.3f;\n" \
    "  mediump float lc = dot(textureLod(s, uv, 0.0).rgb, w709);\n" \
    "  highp float a0 = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" \
    "  highp vec2 dir = vec2(cos(a0), sin(a0));\n" \
    "  const highp mat2 rot = mat2(-0.7373688, 0.6754903, -0.6754903, -0.7373688);\n" \
    "  mediump vec4 acc = vec4(0.0);\n" \
    "  mediump float wsum = 0.0;\n" \
    "  for (int i = 0; i < %d; i++) {\n" \
    "    highp float rr = sqrt((float(i) + 0.5) / %d.0);\n" \
    "    highp vec2 o = dir * (rr * oulg_br);\n" \
    "    mediump vec4 tap = textureLod(s, uv + oulg_jx * o.x + oulg_jy * o.y, 0.0);\n" \
    "    mediump float w = exp(-2.0 * rr * rr) * exp(-6.0 * bloom * max(dot(tap.rgb, w709) - lc - 0.10, 0.0));\n" \
    "    acc += w * tap;\n" \
    "    wsum += w;\n" \
    "    dir = rot * dir;\n" \
    "  }\n" \
    "  return acc / wsum;\n" \
    "}\n"
#define OULG_FS_DISC_FMT \
    "mediump vec4 oulg_disc%d(sampler2D s, highp vec2 uv) {\n" \
    "  highp float a0 = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" \
    "  highp vec2 dir = vec2(cos(a0), sin(a0));\n" \
    "  const highp mat2 rot = mat2(-0.7373688, 0.6754903, -0.6754903, -0.7373688);\n" \
    "  mediump vec4 acc = vec4(0.0);\n" \
    "  mediump float wsum = 0.0;\n" \
    "  for (int i = 0; i < %d; i++) {\n" \
    "    highp float rr = sqrt((float(i) + 0.5) / %d.0);\n" \
    "    highp vec2 o = dir * (rr * oulg_br);\n" \
    "    mediump float w = exp(-2.0 * rr * rr);\n" \
    "    acc += w * textureLod(s, uv + oulg_jx * o.x + oulg_jy * o.y, 0.0);\n" \
    "    wsum += w;\n" \
    "    dir = rot * dir;\n" \
    "  }\n" \
    "  return acc / wsum;\n" \
    "}\n"
// Profile 2's tone map (cap, cap, lift, lift): shade cards are a strong blur under a light veil, so a
// white app behind them turned them white under white (dark-mode) text. The strength channel of
// the tag carries the text colour (k < 0.65: light text, > 0.65: dark text). Light text: luma above
// cap - 0.12 is compressed exponentially toward the cap, hue kept (white 1.0 -> 0.549, mid 0.5 ->
// 0.483). Dark text: luma below lift + 0.12 is lifted toward the lift by mixing with white (black ->
// 0.45). C1 at the knee; backdrops between the knees pass unchanged (sfhook/tools/field_check.c).
#define OULG_FS_TONE_FMT \
    "mediump vec4 oulg_tone(mediump vec4 c) {\n" \
    "  mediump float a = max(c.a, 1e-3);\n" \
    "  mediump vec3 rgb = c.rgb / a;\n" \
    "  mediump float y = dot(rgb, vec3(0.2126, 0.7152, 0.0722));\n" \
    "  if (oulg_k < 0.65) {\n" \
    "    mediump float k0 = %.3f - 0.12;\n" \
    "    if (y > k0) rgb *= (k0 + 0.12 * (1.0 - exp((k0 - y) / 0.12))) / y;\n" \
    "  } else {\n" \
    "    mediump float k1 = %.3f + 0.12;\n" \
    "    if (y < k1) rgb = mix(rgb, vec3(1.0), (k1 - 0.12 * (1.0 - exp((y - k1) / 0.12)) - y) / max(1.0 - y, 1e-3));\n" \
    "  }\n" \
    "  return vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);\n" \
    "}\n"
// Light entering the glass at its outline (v0.27), shared by every profile: oulg_glow(gain, depth,
// floor, cap) reads the backdrop at the nearest point of the outline (oulg_eo: from the sample to a
// point 2 px inside the outline, set by the field and mapped to texture space by main) and returns
// the light reaching this pixel, (colour, amount). With u = (luma - floor) / (1 - floor) of that
// edge sample, the general light entering is min(gain x u, cap). Outside KG it decays inward as
// exp(-d/lambda), with lambda growing as u^2 and bounded by r/4. On KG the source is split into
// a short, stronger rim (fixed Gaussian sigma 1.8 px, linear in u without the veil's cap) and
// a much weaker inward veil (which keeps cap). Only that
// veil uses lmax: an actual support distance in px, fading linearly to zero at d >= lmax,
// capped at 0.9r
// to avoid a seam where the nearest outline point jumps (medial axis). Increasing lmax changes
// how far the veil reaches, never the intensity of the rim. Both terms still depend on the same
// local backdrop luminance u; black produces neither. All light decreases monotonically inward.
// The colour is white tinted 35 % toward the edge sample's hue. Moving content moves the light.
#define OULG_FS_GLOW \
    "mediump vec4 oulg_glow(sampler2D s, highp vec2 uv, mediump float gain, highp float lmax, mediump float fl, mediump float cap) {\n" \
    "  mediump vec4 e = textureLod(s, uv + oulg_eo, 0.0);\n" \
    "  mediump vec3 rgb = e.rgb / max(e.a, 1e-3);\n" \
    "  mediump float u = clamp((dot(rgb, vec3(0.2126, 0.7152, 0.0722)) - fl) / (1.0 - fl), 0.0, 1.0);\n" \
    "  highp float d = max(oulg_dp, 0.0);\n" \
    "  mediump float enter = min(gain * u, cap);\n" \
    "  mediump float lit;\n" \
    "  if (oulg_pf > 0.5 && oulg_pf < 1.5) {\n" \
    "    highp float reach = min(lmax, max(1.5, 0.90 * oulg_rad));\n" \
    "    highp float edgeDistance = d / 1.8;\n" \
    "    mediump float rim = 1.10 * gain * u * exp(-0.5 * edgeDistance * edgeDistance);\n" \
    "    mediump float veil = 0.18 * enter * max(0.0, 1.0 - d / reach);\n" \
    "    lit = min(rim + veil, 0.60);\n" \
    "  } else {\n" \
    "    highp float lam = max(min(1.5 + (lmax - 1.5) * u * u, 0.25 * oulg_rad), 0.5);\n" \
    "    lit = enter * exp(-d / lam) * (1.0 - smoothstep(2.5 * lam, 4.0 * lam, d));\n" \
    "  }\n" \
    "  mediump float m = max(max(rgb.r, rgb.g), max(rgb.b, 1e-3));\n" \
    "  return vec4(mix(vec3(1.0), clamp(rgb / m, 0.0, 1.0), 0.35), lit);\n" \
    "}\n" \
    "mediump vec4 oulg_over(mediump vec4 c, mediump vec4 g) {\n" \
    "  return vec4(c.rgb * (1.0 - g.a) + g.rgb * (g.a * c.a), c.a);\n" \
    "}\n"
// Edge diffusion (optics 22, recalibrated in 23): oulg_glow with the inward veil exposed, (gain,
// depth, floor, cap, k, reach). On profile 1 the veil is k x enter, a share of the light entering
// at the outline, linear to the reach (lmax = sf.kgdepth): k = 0.18 reproduces oulg_glow, the
// approved lock screen. Elsewhere (profiles 0 and 2) it is k x sqrt(u), added to the exponential
// light and falling as (1 - d / reach)^2 so its slope is 0 where it ends. Optics 22 used k x enter
// there too, but enter = min(gain u, cap) is the rim's light (hulight 0.40, lcap 0.28) after the
// luma floor: over a dark backdrop (luma 0.25, u 0.17) it left k 0.35 at ~4/255 8 px inside,
// below what the device showed (25 % / 35 % at 48 px looked like the original). sqrt(u) keeps the
// backdrop response (black still adds nothing, brighter edges diffuse more, moving content moves
// it) without the rim's gain and cap, so one unit means the same light on every backdrop and k
// 0.20 is close to the shade's approved Java diffusion (0.10 x facing). The reach is capped at
// 0.9 r like profile 1's (no seam on the medial axis). The veil v fills the headroom h = 0.60 -
// lit softly (v h / (h + v)): optics 22's hard min() was never reached by k x enter, but k x
// sqrt(u) reaches it on bright backdrops, and a hard ceiling there is a flat milky band whose
// light no longer falls inward. The soft form is increasing in both lit and v, so the sum still
// falls monotonically inward, stays below 0.60, and k = 0 reproduces oulg_glow. Emitted only
// when a profile leaves its default.
#define OULG_FS_GLOWD \
    "mediump vec4 oulg_glowd(sampler2D s, highp vec2 uv, mediump float gain, highp float lmax, mediump float fl, mediump float cap, mediump float k, highp float dreach) {\n" \
    "  mediump vec4 e = textureLod(s, uv + oulg_eo, 0.0);\n" \
    "  mediump vec3 rgb = e.rgb / max(e.a, 1e-3);\n" \
    "  mediump float u = clamp((dot(rgb, vec3(0.2126, 0.7152, 0.0722)) - fl) / (1.0 - fl), 0.0, 1.0);\n" \
    "  highp float d = max(oulg_dp, 0.0);\n" \
    "  mediump float enter = min(gain * u, cap);\n" \
    "  highp float reach = min(dreach, max(1.5, 0.90 * oulg_rad));\n" \
    "  highp float x = clamp(d / reach, 0.0, 1.0);\n" \
    "  mediump float lit;\n" \
    "  if (oulg_pf > 0.5 && oulg_pf < 1.5) {\n" \
    "    highp float edgeDistance = d / 1.8;\n" \
    "    mediump float rim = 1.10 * gain * u * exp(-0.5 * edgeDistance * edgeDistance);\n" \
    "    lit = min(rim + k * enter * (1.0 - x), 0.60);\n" \
    "  } else {\n" \
    "    highp float lam = max(min(1.5 + (lmax - 1.5) * u * u, 0.25 * oulg_rad), 0.5);\n" \
    "    lit = enter * exp(-d / lam) * (1.0 - smoothstep(2.5 * lam, 4.0 * lam, d));\n" \
    "    mediump float v = k * sqrt(u) * (1.0 - x) * (1.0 - x);\n" \
    "    mediump float h = max(0.60 - lit, 0.0);\n" \
    "    lit += v * h / (h + v + 1e-4);\n" \
    "  }\n" \
    "  mediump float m = max(max(rgb.r, rgb.g), max(rgb.b, 1e-3));\n" \
    "  return vec4(mix(vec3(1.0), clamp(rgb / m, 0.0, 1.0), 0.35), lit);\n" \
    "}\n"
// Diagnostic mode 2: display the actual backdrop luminance at the same outline coordinates read
// by oulg_glow(), before premultiplied-alpha composition or the card's material. Green varies from
// black (dark source) to bright green (light source). Compiled into the shader ONLY in mode 2.
#define OULG_FS_KG_LUMA_PROBE \
    "mediump vec4 oulg_kg_luma_probe(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 e = textureLod(s, uv + oulg_eo, 0.0);\n" \
    "  mediump float y = clamp(dot(e.rgb / max(e.a, 1e-3), vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);\n" \
    "  return vec4(0.0, y, 0.0, 1.0);\n" \
    "}\n"
// One case of oulg_light (lo, hi, gain, depth, floor, cap), emitted only for profiles 0-2 whose gain
// is above 0: with every gain at 0 oulg_light is the identity and those profiles draw as in v0.26.
#define OULG_FS_LIGHT_CASE_FMT \
    "  if (oulg_pf > %.1f && oulg_pf < %.1f) return oulg_over(c, oulg_glow(s, uv, %.3f, %.3f, %.3f, %.3f));\n"
// The same case through oulg_glowd (k, reach appended), for a profile whose diffusion is not default.
#define OULG_FS_LIGHT_CASE_D_FMT \
    "  if (oulg_pf > %.1f && oulg_pf < %.1f) return oulg_over(c, oulg_glowd(s, uv, %.3f, %.3f, %.3f, %.3f, %.3f, %.3f));\n"
// Profile 3, the Quick Settings container (gain, depth, floor, cap, body): Samsung's panel blur, the
// module's veil and its basal rim are already there; the region adds what depends on the backdrop.
//  - refraction (v0.27): the field's slab shift (profile 1's formula, own strength `lens`) over the
//    0.42 r bevel, drawn at `body` x (1 - S(depth / bevel)) opacity (S the quintic smootherstep): the
//    backdrop near the outline is seen through the glass edge, magnified at most 1 / (1 - 1.5 lens),
//    and fades into Samsung's panel by the end of the bevel; past it the region is transparent;
//  - the shared edge light over it.
// Black behind the edge adds no light; nothing is tied to a direction or a corner.
// A/B only. Match the captured FillRRect across scroll and clipping. Neither
// screen origin nor displayH/2 participates. The signature is not a role ID.
#define OULG_GRID6 "abs(voulg_tag.y - 143.875) < 0.025 && abs(voulg_tag.z - 672.0) < 0.5 && voulg_tag.w >= 500.0"
#define OULG_FS_EDGE_FMT \
    "mediump vec4 oulg_edge(sampler2D s, highp vec2 uv, mediump vec4 c) {\n" \
    "  mediump vec4 g = oulg_glow(s, uv, %.3f, %.3f, %.3f, %.3f);\n" \
    "  mediump float body = %.3f * (1.0 - oulg_smootherstep(0.0, oulg_bv, oulg_dp));\n" \
    "  return c * (body * (1.0 - g.a)) + vec4(g.rgb * g.a, g.a) * c.a;\n" \
    "}\n"
// Optics 30 (WP2): when qsxfade > 0, a tagged single-image FillRRect profile 3 draws what the
// untouched two-image program draws for the same region: RenderEngine's r < 10 crossfade
// vec4(mix(original, blurred, k).rgb, 1) * paint alpha. Here dst is the original at the draw and c
// is blurred * paint alpha (premultiplied, the blurred backdrop opaque), so src-over of c * k gives
// original * (1 - a k) + blurred * a k: the same result for every paint alpha a, without a split,
// clamp, extra blur, tint or field/lift (none of which the approved two-image route shows). The
// glow/bevel arguments are still formatted, unused, so both variants share one argument list.
#define OULG_FS_EDGE_XFADE_FMT \
    "mediump vec4 oulg_edge(sampler2D s, highp vec2 uv, mediump vec4 c) {\n" \
    "  // oulg_glow(%.3f, %.3f, %.3f, %.3f), body %.3f: not applied in the crossfade state.\n" \
    "  return c * %.4f;\n" \
    "}\n"
// Profile 1's material (core, sat, tone, flat, level, cool x3, tilt, rim, line, spec); profile 0
// passes through untouched. Colour is handled unpremultiplied (the region is opaque; a = 1 in
// practice). Body, scaled by the body-blur weight:
//  - vibrancy and the highlight knee as in v0.9;
//  - adaptive transmission: luma is drawn toward a level by `flat` (a share of its distance), so a
//    dark object behind the card no longer dominates it. Darkening is a gain (hue kept); lifting
//    adds the cool light a frosted slab scatters, not a gain, so a near-black backdrop turns into
//    a lit, cool body instead of amplified noise and chroma;
//  - a luma-neutral cool tint over the whole card.
// Rim, one thickness model: the tilt follows G(t) up to `tilt` rad at the outline. Schlick's
// excess reflectance mixes toward a cool environment brighter above than below; a thin contour
// (Gaussian, 1.6 px, from the outline in px) is the grazing edge of that same surface; the specular
// band sits inside it, peaked mid-bevel and separated from the contour, which reads as thickness.
#define OULG_FS_LENS_FMT \
    "mediump vec4 oulg_material(mediump vec4 c) {\n" \
    "  if (oulg_pf < 0.5) return c;\n" \
    "  mediump float body = clamp(max(oulg_bw, %.2f) * %.2f, 0.0, 1.0);\n" \
    "  mediump float lbody = clamp(oulg_lw * %.2f, 0.0, 1.0);\n" \
    "  mediump float a = max(c.a, 1e-3);\n" \
    "  mediump vec3 rgb = c.rgb / a;\n" \
    "  const mediump vec3 w709 = vec3(0.2126, 0.7152, 0.0722);\n" \
    "  mediump float y = dot(rgb, w709);\n" \
    "  rgb = mix(vec3(y), rgb, 1.0 + (%.3f - 1.0) * body);\n" \
    "  rgb *= 1.0 - %.3f * body * smoothstep(0.65, 1.0, y);\n" \
    "  y = max(dot(rgb, w709), 0.0);\n" \
    "  mediump float yt = y + %.3f * min(body, %.3f) * (%.3f - y);\n" \
    "  const mediump vec3 scatter = vec3(0.86, 0.94, 1.06) / 0.92744;\n" \
    "  rgb = yt > y ? rgb + (yt - y) * scatter : rgb * (yt / max(y, 1e-3));\n" \
    "  rgb *= 1.0 - %.3f * smoothstep(0.5, 1.0, body);\n" \
    "  rgb *= vec3(%.4f, %.4f, %.4f);\n" \
    "  if (oulg_t > 0.0) {\n" \
    "    highp float tg = clamp(1.0 - (1.0 - oulg_t) / %.3f, 0.0, 1.0);\n" \
    "    highp float g = tg * tg * (3.0 - 2.0 * tg);\n" \
    "    mediump float facing = dot(oulg_n, vec2(-0.4512, -0.8924));\n" \
    "    mediump vec3 env = vec3(0.90, 0.94, 1.0) * mix(0.62, 1.0, 0.5 + 0.5 * facing);\n" \
    "    mediump float f = clamp(%.3f * pow(1.0 - cos(%.3f * g), 5.0), 0.0, 1.0);\n" \
    "    f *= 1.0 - oulg_grad * lbody;\n" \
    "    rgb = mix(rgb, env, f);\n" \
    "    highp float px = (1.0 - oulg_t) * oulg_bv;\n" \
    "    mediump float line = %.3f * exp(-px * px / 5.12) * (0.7 + 0.3 * max(facing, 0.0));\n" \
    "    rgb = mix(rgb, vec3(0.97, 0.985, 1.0), clamp(line, 0.0, 1.0));\n" \
    "    mediump float band = smoothstep(0.30, 0.62, tg) * (1.0 - smoothstep(0.80, 0.95, tg));\n" \
    "    band *= 1.0 - oulg_grad * lbody;\n" \
    "    mediump float lobe = pow(max(facing, 0.0), 3.0) + 0.45 * pow(max(-facing, 0.0), 3.0);\n" \
    "    mediump float m = max(max(rgb.r, rgb.g), max(rgb.b, 1e-3));\n" \
    "    mediump vec3 hue = mix(vec3(1.0), rgb / m, 0.3);\n" \
    "    rgb += %.3f * band * lobe * (1.0 - 0.6 * y) * hue;\n" \
    "  }\n" \
    "  return vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);\n" \
    "}\n" \
    "mediump vec4 oulg_body(sampler2D s, highp vec2 uv) { return oulg_pf > 0.5 ? oulg_disc1(s, uv) : oulg_disc0(s, uv); }\n" \
    "mediump vec4 oulg_lens(sampler2D s, highp vec2 uv) {\n" \
    "  if (oulg_br >= 6.0) return oulg_material(oulg_body(s, uv));\n" \
    "  mediump vec4 c = oulg_bspline(s, uv);\n" \
    "  return oulg_material(oulg_br < 0.5 ? c : mix(c, oulg_body(s, uv), oulg_br / 6.0));\n" \
    "}\n" \
    "mediump vec4 oulg_sample(sampler2D s, highp vec2 uv, float bias) {\n" \
    "  %s" \
    "  return oulg_on > 0.0 ? (oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv, bias)) : oulg_light(s, uv, oulg_pf > 1.5 ? oulg_tone(texture(s, uv, bias)) : oulg_lens(s, uv))) : texture(s, uv, bias);\n" \
    "}\n" \
    "mediump vec4 oulg_sample(sampler2D s, highp vec2 uv) {\n" \
    "  %s" \
    "  return oulg_on > 0.0 ? (oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv)) : oulg_light(s, uv, oulg_pf > 1.5 ? oulg_tone(texture(s, uv)) : oulg_lens(s, uv))) : texture(s, uv);\n" \
    "}\n"
// The field (gradient1, ramp1, core1, ccap1, core0, ramp0, edge0, edge0, core0, ramp0, ramp1, core1, ccap1, band1, blurexp1, core1, ccap1, lensbody1,
// acap1);
// programs that sample an external texture get only this and the globals. Profile 0's shift keeps its v0.7 expression.
//
// Profile 1 gradient (v0.22): preserve the outer 4 px, then ease to an 8 px lightly
// blurred glass band at max(8 px, quarter bevel). A second quintic smootherstep
// reaches min(core, ccap) at ramp bevels, without the old hard radius cap. The same
// body coordinate drives tone and fades inner reflection/specular, while the
// refraction field and the outer contour remain unchanged. gradient=0 restores
// the old curve; use ccap=62 as well for the exact v0.21 reference.
//
// Profile 1 continuous field (v0.23, band1 > 0; band1 = 0 is v0.22 exactly). One depth coordinate
// u = depth / band, band = clamp(band1 x r, bevel, r), drives refraction and blur together, so the
// card has no region where the refraction has ended but the blur is still rising:
//  - transition refraction: the slab profile above, A x band x G(1 - u), now across the whole band
//    (before: the 0.42 r bevel only). Radial Jacobian 1 - 6 A t (1 - t) as before: the band is wider,
//    the peak stretch the same; band <= r keeps it outside the inner rect, where the normal is defined.
//    The strength cap acap1 = min(0.5, (0.75 - lensbody) / 1.5) keeps the radial Jacobian of both
//    terms together >= 0.25: at most 4x magnification, v0.22's bound;
//  - body lens: a weak elliptic paraxial dome scaled to the card, -lensbody x q x min(hs) / hs. It is
//    linear: its Jacobian is the constant diag(1 - lensbody R / hs) (R = min(hs); a pill magnifies
//    across its short axis only), smooth everywhere, inside the inner rect and across the medial line
//    included; its shift is lensbody x R at the middle of each side (at most sqrt(2) x that in a corner). (A stadium clamp, tried first,
//    kinked the Jacobian at the medial segment's endpoints.)
//  - blur: min(core, ccap) x S(u)^blurexp (S the quintic smootherstep): ~0 at the outline, the core
//    radius at the end of the band, C2 there; blurexp > 1 keeps the band clear where its refraction
//    is strongest (u = 0.5: 25 % of the core radius at blurexp 2): a larger exponent means less blur
//    in the band, a smaller one more. band1 below bevel / r (~0.42) clamps to the bevel. The material's body weight is that
//    same normalised radius;
//  - lighting: the Fresnel rim, contour and specular band keep the v0.22 bevel coordinate, normal and
//    fade weight (oulg_lw), so the tuned rim does not move with the lens.
//
// Profile 0 edge blur (v0.24, edge0 > 0; edge0 = 0 is v0.7 exactly). The v0.7 radius is 0 up to a
// quarter bevel, so the rim shows the downscaled backdrop magnified up to 2.5x by the lens (bilinear
// texels, B-spline only below 6 px), then rises over a short C1 ramp to the core: on the device (core
// 90, ramp 1) a sharp, blocky rim band against a smeared body. One quintic smootherstep from the
// outline, edge0 at depth 0 to core0 at ramp0 bevels, replaces both: flat (C2) at the outline, so the
// refracted rim keeps one blur radius, and at the core. At edge0 >= 6 px every pixel of the card takes
// the disc alone, so the filter no longer switches inside the card. The shift is unchanged.
#define OULG_FS_FIELD_FMT \
    "highp float oulg_smootherstep(highp float lo, highp float hi, highp float x) {\n" \
    "  highp float u = clamp((x - lo) / (hi - lo), 0.0, 1.0);\n" \
    "  return u * u * u * (u * (u * 6.0 - 15.0) + 10.0);\n" \
    "}\n" \
    "highp vec2 oulg_shift(highp vec2 q, highp vec2 hs, highp float r, highp float kp) {\n" \
    "  oulg_pf = kp >= 6.0 ? 3.0 : kp >= 4.0 ? 2.0 : kp >= 2.0 ? 1.0 : 0.0;\n" \
    "  highp float k = kp - 2.0 * oulg_pf;\n" \
    "  oulg_k = k;\n" \
    "  oulg_t = 0.0;\n" \
    "  oulg_n = vec2(0.0);\n" \
    "  oulg_grad = oulg_pf > 0.5 && oulg_pf < 1.5 ? %.3f : 0.0;\n" \
    "  if (oulg_pf > 1.5 && oulg_pf < 2.5) { oulg_br = 0.0; return vec2(0.0); }\n" \
    "  highp vec2 w = abs(q) - (hs - vec2(r));\n" \
    "  highp vec2 v = max(w, vec2(0.0));\n" \
    "  highp float l = length(v);\n" \
    "  highp float bevel = clamp(r * 0.42, 16.0, 56.0);\n" \
    "  highp float depth = r - l - min(max(w.x, w.y), 0.0);\n" \
    "  if (oulg_pf > 2.5) {\n" \
    "    oulg_br = 0.0;\n" \
    "    oulg_bv = bevel;\n" \
    "    if (l <= 0.0 || depth <= 0.0 || depth >= bevel) return vec2(0.0);\n" \
    "    highp float t3 = 1.0 - depth / bevel;\n" \
    "    return -(v / l) * sign(q) * (%.4f * bevel * t3 * t3 * (3.0 - 2.0 * t3));\n" \
    "  }\n" \
    "  oulg_bw = smoothstep(0.25 * bevel, %.3f * bevel, depth);\n" \
    "  oulg_br = oulg_pf > 0.5 ? min(%.2f * oulg_bw, %.2f)\n" \
    "                          : %.2f * smoothstep(0.25 * bevel, %.3f * bevel, depth);\n" \
    "  if (oulg_pf < 0.5 && %.2f > 0.0) oulg_br = mix(%.2f, %.2f, oulg_smootherstep(0.0, %.3f * bevel, depth));\n" \
    "  if (oulg_pf > 0.5 && oulg_grad > 0.0) {\n" \
    "    highp float start = max(8.0, 0.25 * bevel);\n" \
    "    highp float body = oulg_smootherstep(start, max(start + 1.0, %.3f * bevel), depth);\n" \
    "    highp float core = min(%.2f, %.2f);\n" \
    "    highp float skin = min(8.0, core) * oulg_smootherstep(4.0, start, depth);\n" \
    "    oulg_br = mix(oulg_br, mix(skin, core, body), oulg_grad);\n" \
    "    oulg_bw = mix(oulg_bw, body, oulg_grad);\n" \
    "  }\n" \
    "  oulg_lw = oulg_bw;\n" \
    "  const highp float band1 = %.3f;\n" \
    "  if (oulg_pf > 0.5 && band1 > 0.0) {\n" \
    "    highp float band = clamp(band1 * r, bevel, r);\n" \
    "    highp float sb = oulg_smootherstep(0.0, band, depth);\n" \
    "    oulg_bw = sb > 0.0 ? pow(sb, %.3f) : 0.0;\n" \
    "    oulg_br = mix(%.2f, min(%.2f, %.2f), oulg_bw);\n" \
    "    highp float R = min(hs.x, hs.y);\n" \
    "    highp vec2 s = -%.4f * q * (R / hs);\n" \
    "    if (l <= 0.0 || depth <= 0.0) return s;\n" \
    "    highp vec2 n = (v / l) * sign(q);\n" \
    "    if (depth < bevel) { oulg_t = 1.0 - depth / bevel; oulg_bv = bevel; oulg_n = n; }\n" \
    "    if (depth >= band) return s;\n" \
    "    highp float t = 1.0 - depth / band;\n" \
    "    return s - n * (min(k, %.4f) * band * t * t * (3.0 - 2.0 * t));\n" \
    "  }\n" \
    "  if (oulg_pf > 0.5 && band1 <= 0.0 && %.2f > 0.0)\n" \
    "    oulg_br = mix(%.2f, oulg_br, oulg_smootherstep(0.0, bevel, depth));\n" \
    "  if (l <= 0.0 || depth <= 0.0 || depth >= bevel) return vec2(0.0);\n" \
    "  highp float t = 1.0 - depth / bevel;\n" \
    "  if (oulg_pf > 0.5) {\n" \
    "    oulg_t = t;\n" \
    "    oulg_bv = bevel;\n" \
    "    oulg_n = (v / l) * sign(q);\n" \
    "    return -oulg_n * (min(k, 0.5) * bevel * t * t * (3.0 - 2.0 * t));\n" \
    "  }\n" \
    "  return -(v / l) * sign(q) * (k * bevel * t * t);\n" \
    "}\n" \
    "highp vec2 oulg_field(highp vec2 q, highp vec2 hs, highp float r, highp float kp) {\n" \
    "  highp vec2 s = oulg_shift(q, hs, r, kp);\n" \
    "  if (kp > 0.0 && oulg_pf < 0.5)\n" \
    "    s -= %.4f * q * (min(hs.x, hs.y) / max(hs, vec2(1.0)));\n" \
    "  if (kp > 0.0 && oulg_pf < 1.5)\n" \
    "    s *= oulg_pf < 0.5 ? %.3f : %.3f;\n" \
    "  if (oulg_pf < 1.5) oulg_br *= oulg_pf < 0.5 ? %.3f : %.3f;\n" \
    "  highp vec2 w = abs(q) - (hs - vec2(r));\n" \
    "  highp vec2 v = max(w, vec2(0.0));\n" \
    "  highp float l = length(v);\n" \
    "  highp vec2 n = l > 0.0 ? (v / l) * sign(q) : (w.x > w.y ? vec2(sign(q.x), 0.0) : vec2(0.0, sign(q.y)));\n" \
    "  oulg_dp = r - l - min(max(w.x, w.y), 0.0);\n" \
    "  oulg_rad = r;\n" \
    "  oulg_e = n * max(oulg_dp - 2.0, 0.0) - s;\n" \
    "  return s;\n" \
    "}\n"
// Per-profile parameters, read when a shader is compiled: core radius in px (0 turns the second blur
// off), taps per pixel, the depth at which the core radius is reached (in bevels); profile 1 only:
// body saturation (1 = none), highlight knee (0 = none), rim reflectance gain and specular strength,
// transmission flattening (0 = none) toward a luma level, cool tint (0 = none), rim tilt at the
// outline (rad), contour strength (0 = none), the body radius cap in px (>= core: none) and the cap on
// the flattening weight (1: none), the core dimming gain (0: none) and the width of the rim glow
// (Fresnel and specular band) as a fraction of the bevel band (1: v0.11), the v0.22 gradient mix, and
// the v0.23 continuous field: transition width as a fraction of the corner radius (0: v0.22), body
// lens curvature (uniform magnification excess, 0: none) and the blur curve's exponent over the
// transition; profile 0 only: the bloom control of its body disc (0: none, the plain disc) and its
// edge blur radius in px (0: the v0.7 curve).
struct oulg_profile { float core; int taps; float ramp; float sat; float tone; float rim; float spec; float cap; float lift;
                      float flat; float level; float cool; float tilt; float line; float ccap; float fcap; float cdim; float glow; float bloom; float gradient;
                      float band; float lensbody; float blurexp; float edge; float blur; float refract;
                      float light; float lwidth; float lfloor; float lcap; float lens; float body;
                      float diffuse; float dreach; };
#define OULG_CORE_DEFAULT 56.0f
#define OULG_HU_BLOOM_DEFAULT 0.0f
// Heads-up edge blur (v0.24): 0 keeps the v0.7 curve, a radius of 0 up to 0.25 bevel then a C1
// smoothstep to the core (see the field). Above 0, one quintic curve from this radius at the outline
// to the core at ramp bevels. The configured default remains subject to device validation.
#define OULG_HU_EDGE_DEFAULT 8.0f
#define OULG_HU_BODYLENS_DEFAULT 0.06f
// Lockscreen extra blur at the outline: equal to the core cap, so the card has one blur radius from
// the outline to the middle (DZIF 04/11/2026: with 0 the body past the band read as a sharper-edged
// "miolo" that grew with the card). 0 restores the v0.23 clear rim with the core in the middle.
#define OULG_KG_EDGE_DEFAULT 48.0f
#define OULG_GLOBAL_BLUR_DEFAULT 1.0f
#define OULG_GLOBAL_REFRACT_DEFAULT 1.0f
#define OULG_TAPS_DEFAULT 24
#define OULG_HU_TAPS_DEFAULT 48
#define OULG_RAMP_DEFAULT 1.5f
#define OULG_HU_RAMP_DEFAULT 1.0f
// Lockscreen: a wide body blur, so a large dark object behind the card no longer shows as a blotch
// (render_check structure 1.61 at 56 px / 40 taps, 0.90 at 80 px / 48 taps; grain 0.45 -> 0.54).
#define OULG_KG_CORE_DEFAULT 80.0f
#define OULG_KG_TAPS_DEFAULT 48
#define OULG_KG_RAMP_DEFAULT 1.5f
// Lockscreen effective core: 62 -> 52 px for a modest reduction in blur. In gradient
// mode this is the smooth endpoint rather than a hard clamp on an 80 px curve.
// 52 -> 48 px (04/11/2026): kgedgeblur tops out at 48, and a cap above it leaves the core 4 px
// stronger than the rim.
#define OULG_KG_CCAP_DEFAULT 48.0f
#define OULG_KG_GRADIENT_DEFAULT 1.0f
// Continuous field (v0.23): on the device (v0.22) the refraction ended at the 0.42 r bevel while the
// blur kept rising to 1.5 bevels, so the refraction that was left sat under 10-38 px of blur and only
// the outer ~12 px read as glass. The band now spans 0.85 r (~91 px on a 108 px pill), the blur rises
// over the same band at exponent 2, and a 5 % dome magnifies the whole card.
#define OULG_KG_BAND_DEFAULT 0.85f
#define OULG_KG_LENSBODY_DEFAULT 0.05f
#define OULG_KG_BLUREXP_DEFAULT 2.0f
// Cap on the transmission flattening weight (v0.17). In v0.11 the core took the full `flat` (0.5)
// toward 0.40 and the rim far less: on the host the core sat +0.20 above the wallpaper and followed
// it at 46 %, the rim +0.14 at 81 % (bright contour, darker rim, light core again: a whitish core
// that ignored the wallpaper). Capped at weight 0.5, the rim band (weight <= 0.5 up to ~38 px) is
// as in v0.11 and the core takes half the flattening: +0.13 and 68 %, level with the rim.
#define OULG_KG_FCAP_DEFAULT 0.22f
// Core level with the inner rim (v0.18): the user's rule is that the core must sit at the inner rim's
// luminance (at most ~1 % above), with more blur; a lighter core reads as raised. Measured lift over
// the wallpaper, inner rim (30-45 px) vs core (> 68 px): v0.11 +0.107/+0.202 (skin) and +0.024/+0.102
// (dark); v0.17 (cap 0.5) +0.103/+0.132 and +0.025/+0.072. The flattening cap alone could not close
// it on dark backdrops (the core's wider blur mixes in the brighter surroundings): a cap of 0.22 plus
// a 4 % gain on the deep core only (body 0.5 -> 1, past the rim band), which keeps the core dynamic.
#define OULG_KG_CDIM_DEFAULT 0.0f
#define OULG_KG_SAT_DEFAULT 0.95f
#define OULG_KG_TONE_DEFAULT 0.0f
// Rim glow (v0.19): on device the Fresnel and the specular band spread a lit band ~28 px inward from
// the contour (card over the jacket: 0.59 at the outline to 0.17 at 28 px), a lit rim rather than a
// reflection on the glass surface. Both are drawn 30 % narrower (`glow` 0.7: the band coordinate is
// compressed toward the outline) and weaker (rim 1.0 -> 0.72, spec 0.30 -> 0.19: the 6-15 px band
// loses 33-43 % of its lift on the host, the 15-30 px band about half); the fine
// contour line (`line`) keeps its width and strength. glow 1, rim 1, spec 0.30 restore v0.11.
#define OULG_KG_RIM_DEFAULT 0.72f
#define OULG_KG_SPEC_DEFAULT 0.17f
#define OULG_KG_GLOW_DEFAULT 0.70f
#define OULG_KG_FLAT_DEFAULT 0.50f
#define OULG_KG_LEVEL_DEFAULT 0.85f
#define OULG_KG_COOL_DEFAULT 0.5f
#define OULG_KG_TILT_DEFAULT 1.42f
// Contour (v0.19): the module's hairline is no longer drawn over compositor-lit cards; it peaked
// ~6 px inside this contour, a double outline on the device (bottom edge: 0.43 at 5 px, 0.60 at the
// outline). The contour takes its place: sigma 1.13 -> 1.6 px, gain 0.55 -> 0.62.
#define OULG_KG_LINE_DEFAULT 0.62f
// Shade legibility (profile 2): the brightest luma a light-text card shows (white text keeps ~3.4:1
// at 0.55) and the darkest a dark-text card shows.
#define OULG_SHADE_CAP_DEFAULT 0.55f
#define OULG_SHADE_LIFT_DEFAULT 0.45f
// Quick Settings edge light (profile 3): gain on the edge's luma above the floor, the penetration
// depth (lambda) in px of light from a white edge (v0.27; v0.26 had a fixed 4.5 px band), and the cap
// on the light entering. Black adds nothing; a mid-grey (0.5) ~0.42 at the outline, decaying over
// ~5.5 px; white the cap, over 18 px. Refraction strength (slab A, at most 1.8x magnification at
// 0.30) and the refracted backdrop's opacity at the outline.
#define OULG_QS_LIGHT_DEFAULT 0.90f // Approved gain in Frosted and Clear; manual Termux overrides remain available.
#define OULG_QS_LWIDTH_DEFAULT 18.0f
#define OULG_QS_LFLOOR_DEFAULT 0.06f
#define OULG_QS_LCAP_DEFAULT 0.60f
#define OULG_QS_LENS_DEFAULT 0.30f
#define OULG_QS_BODY_DEFAULT 0.35f
// The same edge light on the other surfaces (v0.27), weaker than on Quick Settings: their materials
// already draw a rim (profile 1's contour and Fresnel, the module's edge optics on profile 0) and
// carry text (profile 2). Gain 0 restores v0.26 exactly for that profile (no code is emitted).
#define OULG_HU_LIGHT_DEFAULT 0.40f
#define OULG_KG_LIGHT_DEFAULT 0.50f
#define OULG_KG_LDEPTH_DEFAULT 16.0f
#define OULG_SHADE_LIGHT_DEFAULT 0.30f
#define OULG_EDGE_LDEPTH_DEFAULT 12.0f
#define OULG_EDGE_LFLOOR_DEFAULT 0.10f
#define OULG_EDGE_LCAP_DEFAULT 0.28f
// Edge diffusion (optics 22): the veil's opacity at the outline (0-1). Profile 1 already has it
// (0.18 of the light entering, linear to sf.kgdepth, which stays its reach). Profiles 0 and 2 have
// none by default (0); their veil is k x sqrt(u) of the edge backdrop (optics 23) and their reach
// is `dreach`: 48 px on the heads-up (optics 23; it only matters once hudiffuse is set), 16 px on
// profile 2. While every profile keeps its default intensity, the generated GLSL is byte for byte
// that of optics 21.
#define OULG_EDGE_DIFFUSE_DEFAULT 0.0f
// Heads-up diffusion approved on the device (6/12, optics 23 calibration): 0.35 at 48 px.
#define OULG_HU_DIFFUSE_DEFAULT 0.35f
#define OULG_KG_DIFFUSE_DEFAULT 0.18f
#define OULG_EDGE_DREACH_DEFAULT 16.0f
#define OULG_HU_DREACH_DEFAULT 48.0f
// Entry 2 only uses cap and lift (the shade has no lens or layered blur) and the edge light; entry 3
// only the light, lens and body terms; the others ignore them.
#define OULG_PROFILES 4
// The optics this library implements, announced to the module (debug.oulg.sf.optics). 10: profile 3.
// 11: profile 3 refraction and the edge light on every profile. 12: the library knows Clear Glass
// (below); it does not mean Clear Glass is compiled: see debug.oulg.sf.clear.
// 22: per-profile edge diffusion (oulg_glowd); defaults generate the GLSL of 21.
// 23: profiles 0/2 diffuse k x sqrt(u), independent of the rim's gain and cap (and emitted with
//     their light at 0); heads-up reach default 48 px. Defaults still generate the GLSL of 21.
// 24: the heads-up diffusion is on by default (sf.hudiffuse 0.35, physically approved): default
//     GLSL now carries oulg_glowd for profile 0 only; the diffusion itself is that of 23.
// 26: the library knows the unlocked-shade refraction (profile 2, debug.oulg.sf.shaderefract); off,
//     the generated GLSL is that of 25.
// 27: profile 2's strength channel selects, per draw, no dim / the panel's dim (sdim) / the
//     diagnostic view (OULG_FS_SHADE_FMT); off, the generated GLSL is still that of 25.
// 28: the shade's filter is selectable (debug.oulg.sf.srfilter): 0 (default) the native path, one
//     bilinear read of RenderEngine's own blurred region texture at the refracted coordinate
//     (OULG_FS_SHADE_NATIVE_FMT); 1 the optics-27 B-spline + 32-tap disc, text unchanged. Off, the
//     generated GLSL is still that of 25.
// 29: the shade's field distributes its edge power by direction (debug.oulg.sf.srlong: the long
//     straight edges of an elongated card take up to G x the displacement of its ends, continuous and
//     C1 around the arcs) and the native path can add an edge light taken from the colour it read
//     (debug.oulg.sf.srrim, OULG_FS_SHADE_RIM_FMT). srlong 1 + srrim 0 generate the GLSL of 28; off,
//     the generated GLSL is still that of 25.
// 30: consolidates WP2 (qsxfade crossfade emulation in profile 3), WP3 (regional linear tonal
//     operator oulg_regional_tone in oulg_shade via TR corner FP16 gain channel), and QS structural
//     suppression equivalence (OULG_STRUCT_QS_R = 46.25). With srtonemap=0, qsst=0, qsxfade=0, the
//     generated GLSL is byte-for-byte identical to optics 29.
// 31: extends OULG_NOWBAR_FIXED_MATCH and OULG_NOWBAR_FIELD_RADIUS_FOR across the full locked Now
//     Bar expand/collapse/expanded geometry envelope (h in [41, 650], aspect in (1.25, 5.5),
//     r in (39, h)) so RenderThread fractional scaling never falls back to profile-1 integer-pixel
//     matching and flashes during collapse.
// 32: defaults only. The shade field's srband is 1.0 and sramp 0.45 (were 0.60 and 0.30): the
//     displacement was smaller than the blur it moved and could not be seen. With explicit
//     srband/sramp the generated GLSL is that of 31.
// 33: the structure operator runs on the panel only. A card's region blurs the image below it, the
//     panel's blur with the operator already applied; the card's own pass pulled every dark area
//     towards its context a second time, adding the same grey to R, G and B. srstruct 0: that of 32.
#define OULG_OPTICS_VERSION "34"
static const struct oulg_profile OULG_PROFILES_DEFAULT[OULG_PROFILES] = {
    {OULG_CORE_DEFAULT, OULG_HU_TAPS_DEFAULT, OULG_HU_RAMP_DEFAULT, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 400.0f, 1.0f, 0.0f, 1.0f,
     OULG_HU_BLOOM_DEFAULT, 0.0f, 0.0f, OULG_HU_BODYLENS_DEFAULT, 1.0f, OULG_HU_EDGE_DEFAULT,
     OULG_GLOBAL_BLUR_DEFAULT, OULG_GLOBAL_REFRACT_DEFAULT,
     OULG_HU_LIGHT_DEFAULT, OULG_EDGE_LDEPTH_DEFAULT, OULG_EDGE_LFLOOR_DEFAULT, OULG_EDGE_LCAP_DEFAULT, 0.0f, 0.0f,
     OULG_HU_DIFFUSE_DEFAULT, OULG_HU_DREACH_DEFAULT},
    {OULG_KG_CORE_DEFAULT, OULG_KG_TAPS_DEFAULT, OULG_KG_RAMP_DEFAULT, OULG_KG_SAT_DEFAULT, OULG_KG_TONE_DEFAULT,
     OULG_KG_RIM_DEFAULT, OULG_KG_SPEC_DEFAULT, 0.0f, 0.0f,
     OULG_KG_FLAT_DEFAULT, OULG_KG_LEVEL_DEFAULT, OULG_KG_COOL_DEFAULT, OULG_KG_TILT_DEFAULT, OULG_KG_LINE_DEFAULT,
     OULG_KG_CCAP_DEFAULT, OULG_KG_FCAP_DEFAULT, OULG_KG_CDIM_DEFAULT, OULG_KG_GLOW_DEFAULT, 0.0f, OULG_KG_GRADIENT_DEFAULT,
     OULG_KG_BAND_DEFAULT, OULG_KG_LENSBODY_DEFAULT, OULG_KG_BLUREXP_DEFAULT, OULG_KG_EDGE_DEFAULT,
     OULG_GLOBAL_BLUR_DEFAULT, OULG_GLOBAL_REFRACT_DEFAULT,
     OULG_KG_LIGHT_DEFAULT, OULG_KG_LDEPTH_DEFAULT, OULG_EDGE_LFLOOR_DEFAULT, OULG_EDGE_LCAP_DEFAULT, 0.0f, 0.0f,
     OULG_KG_DIFFUSE_DEFAULT, OULG_EDGE_DREACH_DEFAULT},
    {0.0f, OULG_TAPS_DEFAULT, OULG_RAMP_DEFAULT, 1.0f, 0.0f, 0.0f, 0.0f, OULG_SHADE_CAP_DEFAULT, OULG_SHADE_LIFT_DEFAULT,
     0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 400.0f, 1.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f,
     OULG_GLOBAL_BLUR_DEFAULT, OULG_GLOBAL_REFRACT_DEFAULT,
     OULG_SHADE_LIGHT_DEFAULT, OULG_EDGE_LDEPTH_DEFAULT, OULG_EDGE_LFLOOR_DEFAULT, OULG_EDGE_LCAP_DEFAULT, 0.0f, 0.0f,
     OULG_EDGE_DIFFUSE_DEFAULT, OULG_EDGE_DREACH_DEFAULT},
    {0.0f, OULG_TAPS_DEFAULT, OULG_RAMP_DEFAULT, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f,
     0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 400.0f, 1.0f, 0.0f, 1.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f,
     OULG_GLOBAL_BLUR_DEFAULT, OULG_GLOBAL_REFRACT_DEFAULT,
     OULG_QS_LIGHT_DEFAULT, OULG_QS_LWIDTH_DEFAULT, OULG_QS_LFLOOR_DEFAULT, OULG_QS_LCAP_DEFAULT,
     OULG_QS_LENS_DEFAULT, OULG_QS_BODY_DEFAULT, OULG_EDGE_DIFFUSE_DEFAULT, OULG_EDGE_DREACH_DEFAULT},
};
// Opt-in A/B probe: 0 suppresses all structural highlights, 1 preserves them. Removing all three
// was visually destructive on the S25 Ultra. This helper never changes the body or blur field.
static void oulg_kg_fixed_rim(struct oulg_profile *kg, float enabled) {
    if (enabled >= 0.5f) return;
    kg->rim = 0.0f;
    kg->line = 0.0f;
    kg->spec = 0.0f;
}
#define OULG_VS_RADII_AT "highp vec2 neighbor_radii = radii_and_neighbors.zw;\n"
#define OULG_VS_POS_AT "gl_Position = vec4(devcoord, 0.0, 1.0);\n"
#define OULG_FS_SAMPLE "texture(uTextureSampler_0_S1, vTransformedCoords_"
#define OULG_FS_FINAL "sk_FragColor = output_S1 * outputCoverage_S0;"
// The tag: the radius fraction lies in a 0.15-wide band and carries the lens strength k (shift at the
// outline as a fraction of the bevel), k = 0.1 + 1.1 * (fraction - base) / 0.15. The band is the
// profile: [0.55, 0.70] profile 0, [0.30, 0.45] profile 1, [0.05, 0.20] profile 2, [0.80, 0.95] profile 3
// (the module sends exactly .875, which an fp16 radius + 0.5 still holds below 256 px). The rect must also have whole-pixel
// sides: a window whose corner radius sweeps during an app-open animation is scaled to fractional
// sizes, so a radius passing through a band does not pass for a card.
#define OULG_STRENGTH(f, base) "(0.1 + 1.1 * clamp((" f " - " base ") / 0.15, 0.0, 1.0))"
// kp = k + 2 x profile from a radius fraction f: loN/hiN bound band N (with a 0.01 margin), baseN
// is its start.
#define OULG_DECODE(f, lo0, hi0, base0, lo1, hi1, base1, lo2, hi2, base2, lo3, hi3, base3) \
    "(" f " > " lo0 " && " f " < " hi0 " ? " OULG_STRENGTH(f, base0) \
    " : " f " > " lo1 " && " f " < " hi1 " ? 2.0 + " OULG_STRENGTH(f, base1) \
    " : " f " > " lo2 " && " f " < " hi2 " ? 4.0 + " OULG_STRENGTH(f, base2) \
    " : " f " > " lo3 " && " f " < " hi3 " ? 6.0 + " OULG_STRENGTH(f, base3) " : 0.0)"

// Now Bar capsule tag, independent of animation state. Keep the shape carrier and material radius separate: the
// former must survive half-precision and device-space rounding, while the latter
// places the normal and bevel at the same near-capsule outline as the static path.
#ifdef OULG_NOWBAR_MOTION
#define OULG_NOWBAR_CODE(w, h, ratio) "(" ratio " - (0.978 + 0.004 * fract((" w " / max(" h ", 1.0)) * 1.7)))"
#define OULG_NOWBAR_MATCH(w, h, r, code) \
    "(" h " >= 42.0 && " h " <= 170.0 && " w " > 2.7 * " h " && " w " < 5.0 * " h \
    " && " r " > 40.0 && " code " >= -0.0008 && " code " <= 0.0068)"
// Optics 17 absolute carrier. Geometry only gates candidate capsules and defines
// the field. In particular, no width, height or pixel rounding enters the strength.
#define OULG_NOWBAR_FIXED_CODE(r) "((fract(" r ") - 0.22) * 0.1)"
#define OULG_NOWBAR_FIXED_MATCH(w, h, r, code) \
    "(" h " >= 41.0 && " h " <= 650.0 && " w " > 1.25 * " h " && " w " < 5.5 * " h \
    " && " r " > 39.0 && " r " < " h \
    " && " code " >= -0.0002 && " code " <= 0.0062)"
// Quick Tools scales local corners and panel bounds together. The native radius is
// about 19% of the half-width; the builder applies a 9/8 carrier multiplier.
#define OULG_QUICK_TOOLS_MATCH(w, h, r) \
    "(" h " > 100.0 && " w " > 0.58 * " h " && " w " < 0.86 * " h \
    " && " r " > 0.205 * " w " && " r " < 0.224 * " w ")"
#define OULG_QUICK_TOOLS_RADIUS(r) "(" r " * (8.0 / 9.0))"
#define OULG_QUICK_TOOLS_K "3.25"
#define OULG_NOWBAR_K(code) "(2.1 + 1.1 * clamp(" code " / 0.006, 0.0, 1.0))"
// Recover the static profile-1 offset for near-capsules. At 848x224 and k=0.40
// the field radius is 111.3409 rather than the carrier's 109.9145 pixels.
// For expanded Now Bar cards (r < 0.90 * h), preserve the actual submitted corner radius.
#define OULG_NOWBAR_FIELD_RADIUS(h, code) "(" h " - (0.70 - 0.15 * clamp(" code " / 0.006, 0.0, 1.0)))"
#define OULG_NOWBAR_FIELD_RADIUS_FOR(h, r, code) \
    "((" r " >= 0.90 * " h ") ? " OULG_NOWBAR_FIELD_RADIUS(h, code) " : (" r "))"
#endif

static int oulg_count(const char *src, const char *needle) {
    int n = 0;
    for (const char *p = strstr(src, needle); p; p = strstr(p + 1, needle)) n++;
    return n;
}

static int oulg_ident_after(const char *src, const char *prefix, char *out, size_t cap) {
    const char *p = strstr(src, prefix);
    if (!p) return 0;
    size_t n = 0;
    while (n + 1 < cap && (p[n] == '_' || (p[n] >= '0' && p[n] <= '9') || (p[n] >= 'a' && p[n] <= 'z') || (p[n] >= 'A' && p[n] <= 'Z'))) { out[n] = p[n]; n++; }
    out[n] = 0;
    return n > strlen(prefix);
}

// Copies src with `with` inserted at `at` (an offset into src) and `cut` bytes removed there.
static char *oulg_splice(const char *src, size_t at, size_t cut, const char *with) {
    size_t total = strlen(src), wl = strlen(with);
    char *out = malloc(total - cut + wl + 1);
    if (!out) return NULL;
    memcpy(out, src, at); memcpy(out + at, with, wl); memcpy(out + at + wl, src + at + cut, total - at - cut + 1);
    return out;
}

// Inserts `with` right after the first occurrence of `anchor`; frees `src` (owned) when given.
static char *oulg_insert_after(char *src, int owned, const char *anchor, const char *with) {
    const char *p = src ? strstr(src, anchor) : NULL;
    char *out = p ? oulg_splice(src, (size_t) (p - src) + strlen(anchor), 0, with) : NULL;
    if (owned) free(src);
    return out;
}

static char *oulg_insert_before(char *src, int owned, const char *anchor, const char *with) {
    const char *p = src ? strstr(src, anchor) : NULL;
    char *out = p ? oulg_splice(src, (size_t) (p - src), 0, with) : NULL;
    if (owned) free(src);
    return out;
}

static int oulg_is_rrect_vertex(const char *src) {
    return strstr(src, "gl_Position") && strstr(src, "in highp vec4 radii_selector;") && strstr(src, "vTransformedCoords_")
        && oulg_count(src, OULG_VS_DECL_AT) == 1 && oulg_count(src, OULG_VS_RADII_AT) == 1
        && oulg_count(src, OULG_VS_POS_AT) == 1 && strstr(src, "highp vec2 pixellength = ") && !strstr(src, "oulg_");
}

// full: computes the tag; otherwise the outputs are declared and zeroed, which keeps a rewritten
// fragment shader linkable if the full version ever fails to compile on the driver.
// tm:6 only. The +1 direction distinguishes field commands from all legacy exposures.
#define OULG_TONEMAP_PROTOCOL 6
// tonemap: optics 30 WP3 regional gain varying (voulg_rgain); 0 emits exact optics-29 vertex GLSL.
static char *oulg_rewrite_vertex_ix(const char *src, int full, int tonemap, int ix) {
    if (!oulg_is_rrect_vertex(src)) return NULL;
    const char *vsDecl = tonemap ? OULG_VS_DECL "flat out highp float voulg_rgain;\n" : OULG_VS_DECL;
    char *s = oulg_insert_after((char *) src, 0, OULG_VS_DECL_AT, vsDecl);
    if (full) {
        s = oulg_insert_after(s, 1, OULG_VS_RADII_AT, "highp vec2 oulg_r0 = radii;\n");
        s = oulg_insert_before(s, 1, OULG_VS_POS_AT,
            "{\n"
            "highp vec2 oulg_hs = vec2(length(skew.xz), length(skew.yw));\n"
            "highp float oulg_rpx = oulg_r0.x * oulg_hs.x;\n"
            "highp float oulg_f = fract(oulg_rpx);\n"
            "highp vec2 oulg_d = abs(fract(oulg_hs * 2.0 + 0.5) - 0.5);\n"
            "bool oulg_ok = oulg_rpx > 40.0 && oulg_d.x < 0.08 && oulg_d.y < 0.08;\n"
            "voulg_tag = vec4(oulg_ok ? " OULG_DECODE("oulg_f", "0.54", "0.71", "0.55", "0.29", "0.46", "0.30", "0.04", "0.21", "0.05", "0.79", "0.96", "0.80") " : 0.0, oulg_rpx, oulg_hs);\n"
#ifdef OULG_NOWBAR_MOTION
            // The selector is per vertex. The tag is uniform across the whole capsule,
            // including rail triangles, so read the unselected instance radii instead.
            OULG_NB_INIT
            "highp float oulg_nb_y = radii_y.x;\n"
            "highp float oulg_nb_r = oulg_nb_y * oulg_hs.y;\n"
            "highp float oulg_nb_w = oulg_hs.y * oulg_nb_y / max(radii_x.x, 0.0001);\n"
            "highp float oulg_nb = " OULG_NOWBAR_CODE("oulg_nb_w", "oulg_hs.y", "oulg_nb_y") ";\n"
            "bool oulg_nb_uniform = all(lessThan(abs(radii_y - vec4(oulg_nb_y)), vec4(0.0001))) "
            "&& all(lessThan(abs(radii_x - vec4(radii_x.x)), vec4(0.0001)));\n"
            "highp float oulg_nb_stretch = oulg_hs.x / max(oulg_nb_w, 1.0);\n"
            "highp float oulg_fixed = " OULG_NOWBAR_FIXED_CODE("oulg_nb_r") ";\n"
            "bool oulg_fixed_ok = " OULG_NOWBAR_FIXED_MATCH("oulg_nb_w", "oulg_hs.y", "oulg_nb_r", "oulg_fixed") ";\n"
            "if (oulg_fixed_ok) oulg_nb = oulg_fixed;\n"
            "if (oulg_nb_uniform && ((oulg_fixed_ok && oulg_nb_stretch > 0.5 && oulg_nb_stretch < 2.0) || "
                         "(oulg_nb_stretch > 0.8 && oulg_nb_stretch < 1.25 && "
                         OULG_NOWBAR_MATCH("oulg_nb_w", "oulg_hs.y", "oulg_nb_r", "oulg_nb") "))) {\n"
            "  voulg_tag.x = " OULG_NOWBAR_K("oulg_nb") ";\n"
            // Negative radius denotes the Now Bar capsule/card. The field uses the capsule
            // radius when near-pill and the real submitted corner radius when expanded.
            "  voulg_tag.y = -" OULG_NOWBAR_FIELD_RADIUS_FOR("oulg_hs.y", "oulg_nb_r", "oulg_nb") ";\n"
            "  voulg_nb_stretch = oulg_nb_stretch;\n"
            "} else if (oulg_nb_uniform && oulg_nb_stretch > 0.8 && oulg_nb_stretch < 1.25 && "
                OULG_QUICK_TOOLS_MATCH("oulg_nb_w", "oulg_hs.y", "oulg_nb_r") ") {\n"
            "  voulg_tag = vec4(" OULG_QUICK_TOOLS_K ", -" OULG_QUICK_TOOLS_RADIUS("oulg_nb_r") ", oulg_hs);\n"
            "  voulg_nb_stretch = oulg_nb_stretch;\n"
            "}\n"
#endif
            "voulg_vp = vertexpos;\n"
            "}\n");
        if (tonemap && s) {
            s = oulg_insert_before(s, 1, "voulg_vp = vertexpos;\n",
                "highp float oulg_r_tl = radii_x.x * oulg_hs.x;\n"
                "highp float oulg_r_tr = radii_x.y * oulg_hs.x;\n"
                "highp float oulg_ftl = fract(oulg_r_tl);\n"
                "highp float oulg_ftr = fract(oulg_r_tr);\n"
                "bool oulg_gok = oulg_d.x < 0.02 && oulg_d.y < 0.02 && oulg_r_tl > 40.0 && oulg_r_tr > 40.0"
                " && abs(floor(oulg_r_tl) - floor(oulg_r_tr)) <= 1.0"
                " && oulg_ftl >= 0.04 && oulg_ftl <= 0.21 && oulg_ftr >= 0.22 && oulg_ftr <= 0.90;\n"
                "if (oulg_gok) { voulg_tag = vec4(" OULG_DECODE("oulg_ftl", "0.54", "0.71", "0.55", "0.29", "0.46", "0.30", "0.04", "0.21", "0.05", "0.79", "0.96", "0.80") ", oulg_r_tl, oulg_hs); }\n"
                "highp float oulg_rk = floor(clamp((oulg_ftr - 0.25) / 0.625, 0.0, 1.0) * 10.0 + 0.5);\n"
                "highp float oulg_rdir = floor(oulg_r_tr) - floor(oulg_r_tl);\n"
                "voulg_rgain = 1.0;\n"
                "if (oulg_gok && oulg_rdir > 0.5 && oulg_rk < 1.5) voulg_rgain = -1.0 - oulg_rk;\n");
        }
        // Optics 34: scale-invariant profile-1 carrier for wide cards (TL==BL, TR==BR=TL*ratio,
        // ratio in [0.986, 0.992]). Runs after tonemap so bounce frames never drop or strobe.
        if (s) {
            s = oulg_insert_before(s, 1, "voulg_vp = vertexpos;\n",
                tonemap
                ? "highp float oulg_p1_tl = radii_x.x * oulg_hs.x;\n"
                  "highp float oulg_p1_tr = radii_x.y * oulg_hs.x;\n"
                  "highp float oulg_p1_rr = radii_x.y / max(radii_x.x, 0.0001);\n"
                  "bool oulg_p1s = oulg_p1_tl > 36.0 && oulg_p1_tr > 36.0"
                  " && oulg_hs.x > 100.0 && oulg_hs.y > 40.0"
                  " && abs(radii_x.x - radii_x.w) < 0.0005 && abs(radii_x.y - radii_x.z) < 0.0005"
                  " && oulg_p1_rr >= 0.9858 && oulg_p1_rr <= 0.9922;\n"
                  "if (oulg_p1s) { voulg_tag = vec4(2.1 + 1.1 * clamp((0.992 - oulg_p1_rr) / 0.006, 0.0, 1.0), oulg_p1_tl, oulg_hs); voulg_rgain = 1.0; }\n"
                : "highp float oulg_p1_tl = radii_x.x * oulg_hs.x;\n"
                  "highp float oulg_p1_tr = radii_x.y * oulg_hs.x;\n"
                  "highp float oulg_p1_rr = radii_x.y / max(radii_x.x, 0.0001);\n"
                  "bool oulg_p1s = oulg_p1_tl > 36.0 && oulg_p1_tr > 36.0"
                  " && oulg_hs.x > 100.0 && oulg_hs.y > 40.0"
                  " && abs(radii_x.x - radii_x.w) < 0.0005 && abs(radii_x.y - radii_x.z) < 0.0005"
                  " && oulg_p1_rr >= 0.9858 && oulg_p1_rr <= 0.9922;\n"
                  "if (oulg_p1s) { voulg_tag = vec4(2.1 + 1.1 * clamp((0.992 - oulg_p1_rr) / 0.006, 0.0, 1.0), oulg_p1_tl, oulg_hs); }\n");
        }
        // The InstallerX dialog carrier (ixmode 1): r x.75 decodes to kp 9 (profile 4, k 1).
        if (ix && s) {
            char *at = strstr(s, "voulg_tag = vec4(oulg_ok ? (");
            if (!at) { free(s); return NULL; }
            char *t = oulg_splice(s, (size_t) (at - s) + strlen("voulg_tag = vec4(oulg_ok ? "), 0, "(oulg_f > 0.74 && oulg_f < 0.76) ? 9.0 : ");
            free(s);
            s = t;
        }
    } else {
        s = oulg_insert_before(s, 1, OULG_VS_POS_AT,
            tonemap ? "voulg_tag = vec4(0.0);\nvoulg_vp = vec2(0.0);\nvoulg_rgain = 1.0;\n" OULG_NB_INIT
                    : "voulg_tag = vec4(0.0);\nvoulg_vp = vec2(0.0);\n" OULG_NB_INIT);
    }
    return s;
}
static inline char *oulg_rewrite_vertex_ex(const char *src, int full, int tonemap) { return oulg_rewrite_vertex_ix(src, full, tonemap, 0); }
static inline char *oulg_rewrite_vertex(const char *src, int full) { return oulg_rewrite_vertex_ex(src, full, 0); }

// Out-of-range values fall back to the profile's defaults.
// Profile i leaves its default edge diffusion (and so needs oulg_glowd). Profile 1's veil is a share
// of its rim light (no light, no veil); the others' does not depend on the light gain (optics 23),
// so sf.hulight / sf.shadelight 0 no longer switches their diffusion off.
static int oulg_diffused(const struct oulg_profile *p, int i) {
    return i == 1 ? p[i].light > 0.0f && p[i].diffuse != OULG_KG_DIFFUSE_DEFAULT : p[i].diffuse > 0.0f;
}
static void oulg_fix_params(struct oulg_profile p[OULG_PROFILES]) {
    for (int i = 0; i < OULG_PROFILES; i++) {
        const struct oulg_profile *d = &OULG_PROFILES_DEFAULT[i];
        if (!(p[i].core >= 0.0f && p[i].core <= 400.0f)) p[i].core = d->core;
        if (p[i].taps < 4 || p[i].taps > 48) p[i].taps = d->taps;
        if (!(p[i].ramp >= 0.5f && p[i].ramp <= 8.0f)) p[i].ramp = d->ramp;  // above the 0.25 ramp start: smoothstep needs edge0 < edge1
        if (!(p[i].sat >= 0.0f && p[i].sat <= 3.0f)) p[i].sat = d->sat;
        if (!(p[i].tone >= 0.0f && p[i].tone <= 0.6f)) p[i].tone = d->tone;
        if (!(p[i].rim >= 0.0f && p[i].rim <= 4.0f)) p[i].rim = d->rim;
        if (!(p[i].spec >= 0.0f && p[i].spec <= 1.0f)) p[i].spec = d->spec;
        if (!(p[i].cap >= 0.3f && p[i].cap <= 1.0f)) p[i].cap = d->cap;
        if (!(p[i].lift >= 0.0f && p[i].lift <= 0.7f)) p[i].lift = d->lift;
        if (!(p[i].flat >= 0.0f && p[i].flat <= 0.9f)) p[i].flat = d->flat;
        if (!(p[i].level >= 0.1f && p[i].level <= 0.8f)) p[i].level = d->level;
        if (!(p[i].cool >= 0.0f && p[i].cool <= 2.0f)) p[i].cool = d->cool;
        if (!(p[i].tilt >= 0.5f && p[i].tilt <= 1.55f)) p[i].tilt = d->tilt;
        if (!(p[i].line >= 0.0f && p[i].line <= 1.0f)) p[i].line = d->line;
        if (!(p[i].ccap >= 0.0f && p[i].ccap <= 400.0f)) p[i].ccap = d->ccap;
        if (!(p[i].fcap >= 0.0f && p[i].fcap <= 1.0f)) p[i].fcap = d->fcap;
        if (!(p[i].cdim >= 0.0f && p[i].cdim <= 0.5f)) p[i].cdim = d->cdim;
        if (!(p[i].glow >= 0.2f && p[i].glow <= 1.0f)) p[i].glow = d->glow;
        if (!(p[i].bloom >= 0.0f && p[i].bloom <= 4.0f)) p[i].bloom = d->bloom;
        if (!(p[i].gradient >= 0.0f && p[i].gradient <= 1.0f)) p[i].gradient = d->gradient;
        if (!(p[i].band >= 0.0f && p[i].band <= 1.0f)) p[i].band = d->band;  // the band stays within r
        if (!(p[i].lensbody >= 0.0f && p[i].lensbody <= 0.15f)) p[i].lensbody = d->lensbody;  // with A <= 0.5: Jacobian >= 0.1
        if (!(p[i].blurexp >= 1.0f && p[i].blurexp <= 4.0f)) p[i].blurexp = d->blurexp;
        if (!(p[i].edge >= 0.0f && p[i].edge <= 48.0f)) p[i].edge = d->edge;
        if (!(p[i].blur >= 0.0f && p[i].blur <= 2.0f)) p[i].blur = d->blur;
        if (!(p[i].refract >= 0.0f && p[i].refract <= 1.2f)) p[i].refract = d->refract;
        if (!(p[i].light >= 0.0f && p[i].light <= 2.0f)) p[i].light = d->light;
        if (!(p[i].lwidth >= 1.5f && p[i].lwidth <= 48.0f)) p[i].lwidth = d->lwidth;
        if (!(p[i].lfloor >= 0.0f && p[i].lfloor <= 0.5f)) p[i].lfloor = d->lfloor;
        if (!(p[i].lcap >= 0.0f && p[i].lcap <= 1.0f)) p[i].lcap = d->lcap;
        if (!(p[i].lens >= 0.0f && p[i].lens <= 0.5f)) p[i].lens = d->lens;  // the slab's fold-free bound
        if (!(p[i].body >= 0.0f && p[i].body <= 1.0f)) p[i].body = d->body;
        if (!(p[i].diffuse >= 0.0f && p[i].diffuse <= 1.0f)) p[i].diffuse = d->diffuse;
        if (!(p[i].dreach >= 1.5f && p[i].dreach <= 48.0f)) p[i].dreach = d->dreach;
    }
}

// Clear Glass (ClearGlass_Handoff/OPTICS_SPEC.md, proposal A), an experimental variant of profiles 0
// (heads-up) and 1 (lockscreen), selected per profile when a shader is compiled:
//  - mode 0: not emitted; the generated GLSL is byte for byte that of optics 11;
//  - mode 1: every card of the profile takes the clear variant;
//  - mode 2: both variants are compiled; a card takes the clear one when its tag's strength slice
//    reads s >= 0.85 (k >= 1.035; the module sends s = 11/12 and limits baseline strengths to 0.85).
// The clear field is profile 1's v0.23 slab over a band, carried to both profiles:
//   band = clamp(beta r, bevel, r), t = 1 - depth / band, G = t^2 (3 - 2 t), u = q / hs,
//   s = -R u (l0 + l2 u^2) - n A band G(t) (0 < depth < band), F = rho s,
//   A = min(k [mode 1 only], amp, amax), amax = ((1 - 0.25) / rho - l0 - 3 l2) / 1.5 >= 0,
// so the sampling map's singular values satisfy 1 >= sigma >= 1 - rho (l0 + 3 l2 + 1.5 A) >= 0.25 (no
// fold, at most 4x magnification). Blur: one curve, edge + (core - edge) S5(depth / band)^blurexp.
// Profile 0 keeps no material in the compositor; profile 1's clear material has a uniform body weight
// (saturation, highlight knee, an additive veil toward a level, a multiplicative dim, the cool tint)
// and keeps the baseline's Fresnel/contour/specular block and lighting coordinates verbatim.
// oulg_glow, the edge light and profiles 2/3 are untouched.
//
// Meniscus (heads-up only, fold > 0; 0 keeps the slab above and its text byte for byte). The slab
// forbids folds and has zero slope at the outline, so the rim shows a displaced copy at 1:1. The
// meniscus is the opposite: a convex profile whose slope is largest at the outline,
//   x = 1 - depth / band, d = a (1 - sqrt(1 - x^2)), a = min(fold band, cap R), F = rho (s_body - n d),
// cap = max(1 / max(rho, 1) - l0 - l2, 0), R = min(hs). The source depth depth + d(depth) has its
// minimum at x_f = 1 / sqrt(1 + (a / band)^2): outside it (depth < band (1 - x_f)) the rim shows the
// interior mirrored and compressed, inside it the image is stretched, without bound at the fold line.
// d and its slope vanish at depth = band (C1); every sample stays inside the card and never moves
// outward (sfhook/tools/clear_check.c, M1-M4). The lens strength k of the tag is not used.
// Heads-up clear material (hsat, scrim, scrimmax; all neutral by default, nothing emitted): the body
// is multiplied by 1 - (scrim + (scrimmax - scrim) w), w = y^2 (3 - 2y), y the backdrop's luma at the
// pixel. The weight is flat at both ends: darks and mids keep nearly the scrim floor, highlights take
// most of scrimmax (w is 0.16 at y 0.25, 0.5 at 0.5, 0.84 at 0.75). The gain is one scalar for the
// three channels, so it adds no tint. hsat fades to 1 with the same weight, so a near-white backdrop
// is not pushed toward the colour around it. w + y w' peaks at 1.6875, so scrimmax <= scrim +
// (1 - scrim) / 2 keeps the output luma increasing in y. The edge light is added after it, as before.
// Near-white, low-chroma pixels (luma above 0.55, max - min below 0.45) are also pulled toward their
// own grey, up to 75 %: white content blurred over a coloured wallpaper stops reading as a tinted
// white. Luma is kept, so the bound above is unchanged; vivid highlights are not touched.
// Heads-up adaptive blur (adapt, 0 = off, nothing emitted): the body is the usual disc A plus a
// second disc B of OULG_ADAPT_WIDE times the radius, mixed by adapt * smoothstep(LO, HI, sd), sd the
// weighted standard deviation of the luma of B's own taps. sd is a wide-scale statistic: it is high
// all around a structure the disc cannot average out and falls off smoothly away from it, so the
// weight has no fine structure of its own. The first version weighted by |yA - yB| per pixel; A and B
// cross on both flanks of every stroke, the weight fell to 0 there and the output drew extra contours
// (3 extrema across one 40 px stroke instead of 1 at this width factor, 5 at the factor 3 it shipped
// with: sfhook/tools/clear_check.c keeps that as the positive control). Where the backdrop is flat, or its detail is finer than the disc, A and B agree
// and the result is A whatever the weight. The lens is not involved: both discs are centred on the
// same refracted position. B spreads the profile's taps over WIDE^2 the area.
#define OULG_ADAPT_WIDE 2.5
#define OULG_ADAPT_LO 0.06
#define OULG_ADAPT_HI 0.22
// Heads-up body kernel (kernel, 0 = the adaptive body above, its text byte for byte; nothing else
// reads it). Kernels 1-3 keep disc A exactly (same taps, order and weights) and replace disc B:
//  - nested sampling: B reuses A's taps for its inner disc and spends its own taps on the annulus
//    [R, WIDE2 R] only, so the texture reads stay 2 x taps (A's plus B's, as kernel 0) while B is
//    sampled twice as densely. Kernel 0's B spreads the same taps over WIDE^2 = 6.25 times A's area:
//    at R = 30 px on the quarter-resolution input that is ~23 texels per tap, and its stochastic
//    error grows with the local contrast, which is exactly where the mix selects B;
//  - quadrature weights: each tap is weighted by its Gaussian value times the area it stands for
//    (inner taps pi R^2 / taps, annulus taps pi R^2 (WIDE2^2 - 1) / taps), so B is one Gaussian
//    (sigma = WIDE2 R / 2, cut at 2 sigma, as every disc here) whatever the tap density;
//  - WIDE2 = 2.0 instead of 2.5: B's reach, and with it how far a highlight next to structure
//    spreads, is 60 px instead of 75 px at R = 30;
//  - the mix statistic is B's luma deviation over all 2 x taps (the same smooth, wide-scale gate as
//    kernel 0: a gate on A's own deviation was measured and rejected, it switches between A and B
//    within a few px at A's reach and draws a step there), with lower thresholds per kernel:
//    1 = 0.035-0.14, 2 = 0.04-0.16 (closer to kernel 0 on photographic backdrops), 3 = 0.03-0.12.
// Host twin and measurements: sfhook/tools/hu_kernel_report.py (docs/clear-glass/HU_KERNEL.md).
#define OULG_NEST_WIDE 2.0
#define OULG_NEST_LO(k) ((k) == 2 ? 0.04 : (k) == 3 ? 0.03 : 0.035)
#define OULG_NEST_HI(k) ((k) == 2 ? 0.16 : (k) == 3 ? 0.12 : 0.14)
// Lockscreen meniscus (fold[1], 0 = slab): the same field text as the heads-up, with the lockscreen's
// own band, dome, blur curve and global scale. Only the shift changes: the lighting coordinates of the
// Fresnel, contour and specular block still come from oulg_shift_base, as with the slab.
// Lift (lift[i], 0 = none, nothing emitted): c -> 1 - (1 - c)^(1 + lift) per channel, after the scrim
// (heads-up) or the dim and tint (lockscreen) and before the edge block. Black and white stay fixed,
// every value between rises, no channel can clip and the map is increasing, so it adds no tone
// reversal; the gain is largest where a channel is low, which moves colours toward white, never
// toward a hue. It brightens what the blur left; it restores no detail.
// neutral (default 0): the strength of the near-white pull of the heads-up material.
#define OULG_CLEAR_M 0.25
struct oulg_clear {
    int mode[2];                                   // per profile: 0 off, 1 whole profile, 2 per card
    float band[2], amp[2], body[2], body2[2];       // beta, A cap, l0, l2
    float edge[2], core[2], blurexp[2];             // blur radius at the outline / past the band, exponent
    float veil, level, dim, knee, sat, cool;        // profile 1's material
    float fold[2];                                  // meniscus amplitude / band (0 = slab)
    float hsat, scrim, scrimmax;                    // profile 0's clear material
    float adapt;                                    // profile 0: share of the wide disc where structure survives
    float lift[2];                                  // positive tone map of the body (0 = none)
    float neutral;                                  // profile 0: near-white neutralisation strength
    int kernel;                                     // profile 0: adaptive body kernel (0 = optics 12)
    float hlneutral;                                // profile 0: highlight neutrality (0 = none, nothing emitted)
    // Unlocked-shade refraction (profile 2, optics 26; OULG_FS_SHADE_FMT below). smode 0: not emitted,
    // the generated GLSL is byte for byte that of optics 25 (profile 2 stays the tone map).
    int smode;                                      // 0 off, 1 profile 2 is the refractive shade material
    float sband, samp, sbody;                       // band / r, slab amplitude cap, body dome l0
    float sedge, score;                             // extra blur at the outline / past the band (px)
    float sdim, slight;                             // panel dim continued when the tag asks (1 - sdim); edge-light gain
    int sfilter;                                    // optics 28: 0 native (one read), 1 optics-27 disc chain
    float slong, srim;                              // optics 29: long-edge gain G (1 = 28), rim gain (0 = none)
    int qsproof;                                    // 1: Optics 29 marker, 2: DZIF grid crossfade trial
    int sdiag;                                      // 1: compile the s >= 0.7 diagnostic in (default 0: absent)
    // PR 235 R5: structure suppression on the shade blur (struct.h). sstruct 0: nothing emitted.
    float sstruct, sreach, slo;                     // strength k (0 off), middle ring reach (px), relative-contrast threshold
    int staps, stdiag;                              // taps (4, 6, 8, 12); 1: compile the weight diagnostic in
    // Optics 30: WP3 regional tonal operator (srtonemap), QS structural suppression (qsst),
    // and WP2 profile-3 crossfade emulation (qsxfade). All 0 = byte-identical optics 29 GLSL.
    int srtonemap, qsst;
    float qsxfade;
    // InstallerX operation dialog (profile 4, its own carrier: r fraction 0.75, OULG_FS_IX_*). ixmode 0:
    // nothing emitted, the generated GLSL is byte for byte that of optics 30.
    int ixmode;                                     // 0 off, 1 the r x.75 carrier is the dialog lens
    float ixlens, ixband, ixamp;                    // whole-surface dome l0, bevel band / r, slab amplitude cap
    float ixdisp, ixlift, ixsat;                    // chromatic split (share of the shift), tone lift, saturation
    float ixlight, ixlwidth;                        // edge light gain (0 = none), its veil's reach (px)
    float ixbody, ixrim, ixline, ixprism, ixspec, ixveil; // body lift, Fresnel, contour, its RGB split (px), specular, veil
    float ixundim;                                  // the system dim behind the dialog, undone inside the lens (0 = none)
    float ixabsorb;                                 // edge absorption over light backdrops (0 = none)
    // HorizonX / LiquidDroid / React Bits opt-in edge optics (all 0 = byte-identical previous GLSL):
    // disp[0..1] (hcdisp, kcdisp): 7-tap edge-only spectral dispersion on HU/KG Clear Glass.
    // srdisp: 7-tap edge-only spectral dispersion on unlocked Shade (native path).
    // srglint: backdrop-color-aware rim glint on unlocked Shade (native path).
    // srlip: quadratic dark-aware outer lip (React Bits) on unlocked Shade (native path).
    // srgleam: two-band angular rim gleam (React Bits) on unlocked Shade (native path).
    // srclear / qsclear: route Shade (profile 2) / QS (profile 3) through Lockscreen's exact oulg_clear1 stack.
    // kcpool / srpool: opt-in far-side bezel light pooling + soft facing sheen (Vaso MIT, 0 = byte-identical).
    // kctint / kchair / kcwrap: opt-in self-tinted rim, directional vertical dark hairline, and outside edge wrap (MrFruitDude/liquid-glass MIT, 0 = byte-identical).
    float disp[2];
    float srdisp, srglint, srlip, srgleam;
    int srclear, qsclear;
    float kcpool, srpool;
    float kctint, kchair, kcwrap;
};
// The approved visual defaults apply ONLY when each Clear selector opts in. Mode selectors
// remain off by default (Frosted unchanged). Valid debug.oulg.sf.* overrides take precedence.
// HU: meniscus, uniform 24px diffusion, adaptive body, sat 1.05. No lift and no near-white pull
// since 29/12/2026 (0.30 and 0.75 before): over a map the two drew a pale green (218, 247, 227) as
// grey-white. A pop-up answers for contrast with its text's colour, not by whitening its body.
// KG: meniscus, 24px diffusion; keeps the existing Clear material and neutral lift.
static const struct oulg_clear OULG_CLEAR_DEFAULT = {
    {0, 0}, {0.42f, 0.42f}, {0.40f, 0.40f}, {0.0f, 0.0f}, {0.0f, 0.0f},
    {24.0f, 24.0f}, {24.0f, 24.0f}, {2.0f, 2.0f},
    0.04f, 0.85f, 0.0f, 0.0f, 1.0f, 0.5f,
    {2.0f, 2.0f}, 1.05f, 0.0f, 0.0f,
    1.0f, {0.0f, 0.0f}, 0.0f, 0, 0.0f,
    0, 1.0f, 0.45f, 0.03f, 24.0f, 44.0f, 0.08f, 0.0f, 0, 2.0f, 0.5f, 0, 0,
    0.0f, 96.0f, 0.08f, 12, 0,
    0, 0, 0.0f,
    0, 0.25f, 0.85f, 0.30f, 0.08f, 0.35f, 1.15f, 0.50f, 16.0f,
    0.20f, 0.60f, 0.62f, 2.0f, 0.20f, 0.25f,
    0.40f, 0.18f,
    {0.0f, 0.0f}, 0.0f, 0.0f, 0.0f, 0.0f,
    0, 0,
    0.0f, 0.0f,
    0.0f, 0.0f, 0.0f};

static float oulg_in(float v, float lo, float hi, float fallback) { return v >= lo && v <= hi ? v : fallback; }
#include "struct.h"

static void oulg_fix_optics30(struct oulg_clear *c) {
    if (c->srtonemap != 1 || c->smode != 1 || c->sfilter != 0) c->srtonemap = 0;
    c->qsxfade = oulg_in(c->qsxfade, 0.0f, 1.0f, 0.0f);
}

// The dialog lens: dome l0 <= 0.6 and the slab cap min(0.5, (0.75 - l0) / 1.5) keep the radial
// Jacobian 1 - l0 R / hs - 1.5 A >= 0.25 (at most 4x magnification, no fold), as profile 1's bound.
static float oulg_ix_acap(const struct oulg_clear *c) {
    float cap = (0.75f - c->ixlens) / 1.5f;
    return cap < 0.5f ? cap : 0.5f;
}
static void oulg_fix_ix(struct oulg_clear *c) {
    const struct oulg_clear *d = &OULG_CLEAR_DEFAULT;
    if (c->ixmode != 1) c->ixmode = 0;
    c->ixlens = oulg_in(c->ixlens, 0.0f, 0.6f, d->ixlens);
    c->ixband = oulg_in(c->ixband, 0.1f, 1.0f, d->ixband);
    c->ixamp = oulg_in(c->ixamp, 0.0f, 0.5f, d->ixamp);
    if (c->ixamp > oulg_ix_acap(c)) c->ixamp = oulg_ix_acap(c);
    c->ixdisp = oulg_in(c->ixdisp, 0.0f, 0.3f, d->ixdisp);
    c->ixlift = oulg_in(c->ixlift, 0.0f, 2.0f, d->ixlift);
    c->ixsat = oulg_in(c->ixsat, 0.5f, 2.0f, d->ixsat);
    c->ixlight = oulg_in(c->ixlight, 0.0f, 2.0f, d->ixlight);
    c->ixlwidth = oulg_in(c->ixlwidth, 1.5f, 64.0f, d->ixlwidth);
    c->ixbody = oulg_in(c->ixbody, 0.0f, 0.6f, d->ixbody);
    c->ixrim = oulg_in(c->ixrim, 0.0f, 1.0f, d->ixrim);
    c->ixline = oulg_in(c->ixline, 0.0f, 1.0f, d->ixline);
    c->ixprism = oulg_in(c->ixprism, 0.0f, 4.0f, d->ixprism);
    c->ixspec = oulg_in(c->ixspec, 0.0f, 1.0f, d->ixspec);
    c->ixveil = oulg_in(c->ixveil, 0.0f, 0.6f, d->ixveil);
    c->ixundim = oulg_in(c->ixundim, 0.0f, 0.95f, d->ixundim);
    c->ixabsorb = oulg_in(c->ixabsorb, 0.0f, 0.5f, d->ixabsorb);
}

// Out-of-range values fall back to the starting values; edge > core is lowered to core, and a dome
// with l0 + 3 l2 > 0.45 reverts to the starting dome.
static void oulg_fix_clear(struct oulg_clear *c) {
    const struct oulg_clear *d = &OULG_CLEAR_DEFAULT;
    for (int i = 0; i < 2; i++) {
        if (c->mode[i] != 1 && c->mode[i] != 2) c->mode[i] = 0;
        c->band[i] = oulg_in(c->band[i], 0.42f, 1.0f, d->band[i]);
        c->amp[i] = oulg_in(c->amp[i], 0.0f, 0.5f, d->amp[i]);
        c->body[i] = oulg_in(c->body[i], 0.0f, 0.15f, d->body[i]);
        c->body2[i] = oulg_in(c->body2[i], 0.0f, 0.05f, d->body2[i]);
        if (c->body[i] + 3.0f * c->body2[i] > 0.45f) { c->body[i] = d->body[i]; c->body2[i] = d->body2[i]; }
        c->edge[i] = oulg_in(c->edge[i], 0.0f, 48.0f, d->edge[i]);
        c->core[i] = oulg_in(c->core[i], 0.0f, 48.0f, d->core[i]);
        if (c->edge[i] > c->core[i]) c->edge[i] = c->core[i];
        c->blurexp[i] = oulg_in(c->blurexp[i], 1.0f, 4.0f, d->blurexp[i]);
        c->fold[i] = oulg_in(c->fold[i], 0.0f, 3.0f, d->fold[i]);
        c->lift[i] = oulg_in(c->lift[i], 0.0f, 2.0f, d->lift[i]);
        c->disp[i] = oulg_in(c->disp[i], 0.0f, 0.3f, d->disp[i]);
    }
    c->veil = oulg_in(c->veil, 0.0f, 0.2f, d->veil);
    c->level = oulg_in(c->level, 0.1f, 0.85f, d->level);
    c->dim = oulg_in(c->dim, 0.0f, 0.3f, d->dim);
    c->knee = oulg_in(c->knee, 0.0f, 0.6f, d->knee);
    c->sat = oulg_in(c->sat, 0.9f, 1.3f, d->sat);
    c->cool = oulg_in(c->cool, 0.0f, 2.0f, d->cool);
    c->hsat = oulg_in(c->hsat, 0.9f, 2.0f, d->hsat);
    c->scrim = oulg_in(c->scrim, 0.0f, 0.6f, d->scrim);
    c->scrimmax = oulg_in(c->scrimmax, 0.0f, 0.8f, d->scrimmax);
    if (c->scrimmax < c->scrim) c->scrimmax = c->scrim;
    float top = c->scrim + (1.0f - c->scrim) / 2.0f;  // above it the output luma would fall as y rises
    if (c->scrimmax > top) c->scrimmax = top;
    c->adapt = oulg_in(c->adapt, 0.0f, 1.0f, d->adapt);
    c->neutral = oulg_in(c->neutral, 0.0f, 1.0f, d->neutral);
    if (c->kernel < 0 || c->kernel > 3) c->kernel = d->kernel;
    c->hlneutral = oulg_in(c->hlneutral, 0.0f, 1.0f, d->hlneutral);
    if (c->smode != 1) c->smode = 0;
    c->sband = oulg_in(c->sband, 0.42f, 1.0f, d->sband);
    c->samp = oulg_in(c->samp, 0.0f, 0.5f, d->samp);
    c->sbody = oulg_in(c->sbody, 0.0f, 0.15f, d->sbody);
    c->sedge = oulg_in(c->sedge, 0.0f, 64.0f, d->sedge);
    c->score = oulg_in(c->score, 0.0f, 64.0f, d->score);
    if (c->sedge > c->score) c->sedge = c->score;
    c->sdim = oulg_in(c->sdim, 0.0f, 0.3f, d->sdim);
    c->slight = oulg_in(c->slight, 0.0f, 2.0f, d->slight);
    if (c->sfilter != 1) c->sfilter = 0;
    c->slong = oulg_in(c->slong, 1.0f, 2.5f, d->slong);
    c->srim = oulg_in(c->srim, 0.0f, 1.5f, d->srim);
    c->srdisp = oulg_in(c->srdisp, 0.0f, 0.3f, d->srdisp);
    c->srglint = oulg_in(c->srglint, 0.0f, 1.5f, d->srglint);
    c->srlip = oulg_in(c->srlip, 0.0f, 1.5f, d->srlip);
    c->srgleam = oulg_in(c->srgleam, 0.0f, 1.5f, d->srgleam);
    if (c->srclear != 1) c->srclear = 0;
    if (c->qsclear != 1) c->qsclear = 0;
    c->kcpool = oulg_in(c->kcpool, 0.0f, 1.5f, d->kcpool);
    c->srpool = oulg_in(c->srpool, 0.0f, 1.5f, d->srpool);
    c->kctint = oulg_in(c->kctint, 0.0f, 2.0f, d->kctint);
    c->kchair = oulg_in(c->kchair, 0.0f, 1.5f, d->kchair);
    c->kcwrap = oulg_in(c->kcwrap, 0.0f, 1.0f, d->kcwrap);
    if (c->sdiag != 1 || c->smode != 1) c->sdiag = 0;
    oulg_fix_optics30(c);
    oulg_fix_struct(c);
    oulg_fix_ix(c);
}

// Unlocked-shade refraction (smode 1). The Notification Shade's cards draw no compositor optics in
// optics 25: with shadetone off they are untagged regions (radius debug.oulg.semradius, 0), which
// show the panel blur through the card and refract nothing. In this mode profile 2's tag selects
// a material of its own, independent of profiles 0, 1 and 3:
//  - field: the Clear Glass slab over a band with a weak paraxial dome (OULG_FS_CLEAR_FIELD_FMT with
//    l2 = 0; the same text the clear profiles use, so clear_check's invariants carry over):
//    band = clamp(sband r, bevel, r), shift = -sbody R q / hs - n A band G(t), G = t^2 (3 - 2t),
//    A = min(samp, (0.75 - sbody) / 1.5). Continuous, C1 at the end of the band; the radial
//    Jacobian stays >= 0.25 (at most 4x magnification, 1.9x at the defaults) and never folds;
//  - blur: the region's own (debug.oulg.shaderefractradius, >= 10 so RenderEngine draws one blurred
//    texture, not its crossfade with the sharp input). Optics 28, sfilter 0 (default): nothing more,
//    one bilinear read (OULG_FS_SHADE_NATIVE_FMT; the module sets the region to the panel's radius).
//    sfilter 1 (optics 27): plus a Vogel disc whose radius rises from sedge at the outline to score
//    past the band, quintic in depth / band squared (as the clear profiles);
//  - material: luma kept; one gain 1 - sdim stands in for the panel blur colour the region covers
//    (debug.oulg.paneldim, approved 0.08), so the body continues the panel around it;
//  - light: none from the compositor by default (slight 0): the module's edge optics keep owning the
//    illumination; slight > 0 adds the shared oulg_glow edge light at that gain.
// The tone map (shadetone) is not applied to a refracted card.
static int oulg_shade_on(const struct oulg_clear *c) { return c && c->smode == 1 && c->srclear != 1; }
static double oulg_shade_acap(const struct oulg_clear *c) {
    double amax = (0.75 - c->sbody) / 1.5;
    double a = c->samp < amax ? c->samp : amax;
    return a > 0.0 ? (double) (long) (a * 1e4) / 1e4 : 0.0;  // rounded down: the bound holds
}
// The profile-2 light under the shade material: its own gain, no diffusion (the module draws it).
static void oulg_shade_profiles(struct oulg_profile p[OULG_PROFILES], const struct oulg_clear *c) {
    if (!oulg_shade_on(c)) return;
    p[2].light = c->slight;
    p[2].diffuse = 0.0f;
}
// The body. Optics 27: the tag's strength channel (k = 0.1 + 1.1 s, decoded per draw in the vertex
// shader from a highp radius) carries what the module asks of this card at run time, in three levels
// that stay apart even through an fp16 radius (fractions .0625/.125/.1875 near 107 px):
//   s < 0.3        the body as sampled (the shade panel is not dimmed);
//   0.3 <= s < 0.7 gain 1 - sdim: the panel's own dim (debug.oulg.paneldim) continued inside the card,
//                  requested only while the panel's applied colour carries it;
//   s >= 0.7       diagnostic (debug.oulg.shaderefractdiag), compiled in only with debug.oulg.sf.srdiag=1
//                  (otherwise the plain gain branch below applies): red = outer band (1 - band weight), green =
//                  a grid every 16 texels of the texture actually sampled, at the refracted coordinate
//                  (straight lines in the body, bent where the field displaces; its on-screen spacing is
//                  16 texels / texels-per-pixel, the sampled texture's resolution), blue = displacement
//                  length / 24 px. 65 % over the refracted body, so a screenshot shows which draws
//                  decoded profile 2, that the field ran, where its band lies and the resolution read.
// PR 233 final round: the diagnostic block is emitted only when debug.oulg.sf.srdiag=1 (read at
// compile: restart), whatever the tags say. A program compiled without it has no grid, so no tag read
// wrongly (a scaled corner radius during an app launch, a profile change mid-collapse, a stale level)
// can draw one; the levels below 0.7 are unaffected. Device archive OULG_SHADE_B1_FINAL: a blue grid
// for a frame or two while a tapped card collapsed into its app with shaderefractdiag=false.
#define OULG_SHADE_DIAG \
    "  if (oulg_sk >= 0.7) {\n" \
    "    highp vec2 ts = vec2(textureSize(s, 0));\n" \
    "    highp vec2 w = max(vec2(length(oulg_jx * ts), length(oulg_jy * ts)) / 16.0, vec2(1e-4));\n" \
    "    highp vec2 d = abs(fract(uv * ts / 16.0 + 0.5) - 0.5) / w;\n" \
    "    mediump float line = 1.0 - clamp(min(d.x, d.y) - 0.75, 0.0, 1.0);\n" \
    "    mediump vec3 dg = vec3(1.0 - oulg_bw, line, clamp(length(oulg_sv) / 24.0, 0.0, 1.0));\n" \
    "    return vec4(mix(c.rgb, dg * c.a, 0.65), c.a);\n" \
    "  }\n"
static inline const char *oulg_shade_diag(const struct oulg_clear *c) { return c->sdiag == 1 ? OULG_SHADE_DIAG : ""; }
#define OULG_FS_SHADE_FMT \
    "mediump vec4 oulg_shade(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 c = oulg_bspline(s, uv);\n" \
    "  if (oulg_br >= 0.5) c = mix(c, oulg_disc2(s, uv), clamp(oulg_br / 6.0, 0.0, 1.0));\n" \
    "%s" \
    "  return vec4(clamp(c.rgb * (oulg_sk >= 0.3 ? %.4f : 1.0), 0.0, 1.0), c.a);\n" \
    "}\n"
// Optics 28, sfilter 0 (native): the same body, diagnostic and gain over ONE bilinear read of the region
// texture at the refracted coordinate. A2's archive showed why the disc chain could not show refraction
// and cost what it did: its oulg_br is 24..44, so the B-spline's weight in the mix is
// clamp(br / 6) = 1 everywhere and its four reads are discarded; every covered pixel ran the 32-tap
// disc (36 reads, a per-pixel rotated Vogel pattern, sqrt/exp per tap), a 24-44 px low-pass applied
// after a <= 19 px displacement of a texture already blurred at 1/4 resolution. Here the filtering is
// RenderEngine's own: with the region at the panel's radius (the module's automatic
// shaderefractradius) the card reads the image the panel shows, so at zero displacement the card is
// the panel's pixel (same texture, same coordinate, same bilinear filter) and any difference on screen
// is the field's.
#define OULG_FS_SHADE_NATIVE_FMT \
    "mediump vec4 oulg_shade(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 c = textureLod(s, uv, 0.0);\n" \
    "%s" \
    "  return vec4(clamp(c.rgb * (oulg_sk >= 0.3 ? %.4f : 1.0), 0.0, 1.0), c.a);\n" \
    "}\n"
// Texture reads per covered pixel of the shade material: native 1; disc 4 (B-spline) + 32 (disc).
static inline int oulg_shade_reads(const struct oulg_clear *c) { return c->sfilter == 0 ? 1 : 36; }
#define OULG_SHADE_TAPS 32
#define OULG_SHADE_BRANCH_AT "  if (oulg_pf > 1.5 && oulg_pf < 2.5) { oulg_br = 0.0; return vec2(0.0); }\n"
#define OULG_SHADE_BRANCH_TO "  if (oulg_pf > 1.5 && oulg_pf < 2.5) { oulg_sk = clamp((k - 0.1) / 1.1, 0.0, 1.0); oulg_sv = oulg_clear2(q, hs, r, k); return oulg_sv; }\n"
// The decoded strength and the field's displacement (px) of the current draw, for oulg_shade.
// Initialised: a program whose oulg_shift did not run for profile 2 reads 0 (the plain body), never
// whatever the driver left in the register.
#define OULG_SHADE_GLOBALS "highp float oulg_sk = 0.0;\nhighp vec2 oulg_sv = vec2(0.0);\n"
// Optics 29 (B1). Stage A3's captures showed the shade field refracting about as much at the long
// straight edges of a card as at its ends (same 19 px at the outline, mean |change| 0.054 at the top
// band vs 0.053 at the left end over the same backdrop), yet only the ends read as glass: on an arc the
// displacement turns with the normal and bends every structure that crosses the outline; on a straight
// edge it is normal to the edge, parallel to every structure that crosses it, and only compresses
// those that run along it, which under RenderEngine's blur looks like a shading band. Two changes, each
// off at 1 / 0 (the GLSL of 28):
//  - srlong G (default 2.0, 1..2.5): the long edges of an elongated card take G x the displacement of
//    its ends, by widening the band (to at most r) and then raising the amplitude (to at most the fold
//    cap (0.75 - sbody) / 1.5). The weight is m = n_s^2 x smoothstep(1.25, 2.0, aspect), n_s the
//    normal's component along the short axis: 1 on the long straight edges, 0 at the apex of the ends
//    and on the short straight sides, turning with the normal on the arcs, where it meets the straight
//    edges with zero slope (C1). A near-square card (aspect < 1.25) is unchanged. The ends (and the
//    short sides of a group card) keep the field of 28 exactly;
//  - srrim (default 0.5, 0..1.5; native path only): light the glass collects from what it shows. The
//    read colour is scaled by 1 + srrim w (a - L), w = (1 - depth / (bevel / 2))^2 near the outline:
//    hue and chroma ratios kept (no RGB fringe, no added white), nothing on black, little on light
//    backdrops (a - L -> 0), and capped so no channel passes alpha (no clipping toward white). The
//    module then stops drawing its own edge diffusion on that card (sf.clear rm:1), so the light is
//    not doubled.
#define OULG_FS_SHADE_FIELD_FMT \
    "highp vec2 oulg_clear%d(highp vec2 q, highp vec2 hs, highp float r, highp float k) {\n" \
    "  highp vec2 w = abs(q) - (hs - vec2(r));\n" \
    "  highp vec2 v = max(w, vec2(0.0));\n" \
    "  highp float l = length(v);\n" \
    "  highp float bevel = clamp(r * 0.42, 16.0, 56.0);\n" \
    "  highp float depth = r - l - min(max(w.x, w.y), 0.0);\n" \
    "  highp float band = clamp(%.4f * r, bevel, r);\n" \
    "  highp float sb = oulg_smootherstep(0.0, band, depth);\n" \
    "  oulg_bw = sb > 0.0 ? pow(sb, %.3f) : 0.0;\n" \
    "  oulg_br = mix(%.2f, %.2f, oulg_bw);\n" \
    "%s" \
    "  highp vec2 u = q / max(hs, vec2(1.0));\n" \
    "  highp vec2 s = -min(hs.x, hs.y) * u * (vec2(%.4f) + %.4f * u * u);\n" \
    "  if (l <= 0.0 || depth <= 0.0) return s;\n" \
    "  highp vec2 n = (v / l) * sign(q);\n" \
    "  highp float m = (hs.x >= hs.y ? n.y * n.y : n.x * n.x)\n" \
    "      * smoothstep(1.25, 2.0, max(hs.x, hs.y) / max(min(hs.x, hs.y), 1.0));\n" \
    "  highp float bl = min(band * %.4f, r);\n" \
    "  highp float bw = mix(band, bl, m);\n" \
    "  highp float aw = mix(%s, min(%s * %.4f * band / bl, %s), m);\n" \
    "  if (depth >= bw) return s;\n" \
    "  highp float t = 1.0 - depth / bw;\n" \
    "  return s - n * (aw * bw * t * t * (3.0 - 2.0 * t));\n" \
    "}\n"
#define OULG_SHADE_RIM_WEIGHT \
    "  highp float rq = max(1.0 - depth / (0.5 * bevel), 0.0);\n" \
    "  oulg_rw = depth > 0.0 ? rq * rq : 0.0;\n"
#define OULG_SHADE_RIM_GLOBAL "highp float oulg_rw;\n"
// The native body with the rim (srrim > 0): OULG_FS_SHADE_NATIVE_FMT plus three lines after the read.
#define OULG_FS_SHADE_RIM_FMT \
    "mediump vec4 oulg_shade(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 c = textureLod(s, uv, 0.0);\n" \
    "  mediump float rl = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));\n" \
    "  mediump float rk = 1.0 + %.4f * oulg_rw * max(c.a - rl, 0.0);\n" \
    "  c.rgb *= max(min(rk, c.a / max(max(c.r, max(c.g, c.b)), 1e-3)), 1.0);\n" \
    "%s" \
    "  return vec4(clamp(c.rgb * (oulg_sk >= 0.3 ? %.4f : 1.0), 0.0, 1.0), c.a);\n" \
    "}\n"
// Optics 29: the rim is drawn (native path, gain > 0); the module reads it from sf.clear rm:<0|1>.
static inline int oulg_shade_rim(const struct oulg_clear *c) { return c->smode == 1 && c->srclear != 1 && c->sfilter == 0 && c->srim > 0.0f; }
// Native Shade only, tm:6.
static inline int oulg_tonemap_on(const struct oulg_clear *c) { return c && c->smode == 1 && c->srclear != 1 && c->sfilter == 0 && c->srtonemap == 1; }
// The two field commands use the approved linear-light curves before rim evaluation.
#define OULG_FS_REGIONAL_TONE \
    "highp float oulg_rgain = 1.0;\n" \
    "mediump vec3 oulg_srgb_to_lin(mediump vec3 c) {\n" \
    "  mediump vec3 p = max(c, vec3(0.0));\n" \
    "  return mix(p / 12.92, pow((p + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), p));\n" \
    "}\n" \
    "mediump vec3 oulg_lin_to_srgb(mediump vec3 y) {\n" \
    "  mediump vec3 p = max(y, vec3(0.0));\n" \
    "  return mix(p * 12.92, 1.055 * pow(p, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), p));\n" \
    "}\n" \
    "mediump vec4 oulg_regional_expo(mediump vec4 c, highp float g) {\n" \
    "  if (g == 1.0 || c.a < 1e-3) return c;\n" \
    "  mediump vec3 src = oulg_srgb_to_lin(c.rgb / c.a);\n" \
    "  if (g < 0.0) {\n" \
    "    highp vec3 p = src;\n" \
    "    highp float l = dot(p, vec3(0.2126,0.7152,0.0722));\n" \
    "    if (g < -1.5) {\n" \
    "      if (l <= 0.16) return c;\n" \
    "      highp float a = l - 0.16;\n" \
    "      p *= (0.16 + a / (1.0 + 6.0*a)) / l;\n" \
    "    } else {\n" \
    "      if (l >= 0.24) return c;\n" \
    "      highp float a = 1.0 - l / 0.24;\n" \
    "      p = mix(p, vec3(1.0), 0.105*a*a/(1.0-l));\n" \
    "    }\n" \
    "    return vec4(oulg_lin_to_srgb(p)*c.a,c.a);\n" \
    "  }\n" \
    "  return c;\n" \
    "}\n"
// Apply the field across the body before evaluating the rim.
// card nothing is drawn by this program; coverage and alpha are untouched.
#define OULG_FS_SHADE_NATIVE_TM_FMT \
    "mediump vec4 oulg_shade(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 c = textureLod(s, uv, 0.0);\n" \
    "  c.rgb = clamp(c.rgb * (oulg_sk >= 0.3 ? %.4f : 1.0), 0.0, 1.0);\n" \
    "  c = oulg_regional_expo(c, oulg_rgain);\n" \
    "%s" \
    "  return vec4(clamp(c.rgb, 0.0, 1.0), c.a);\n" \
    "}\n"
#define OULG_FS_SHADE_RIM_TM_FMT \
    "mediump vec4 oulg_shade(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 c = textureLod(s, uv, 0.0);\n" \
    "  c.rgb = clamp(c.rgb * (oulg_sk >= 0.3 ? %.4f : 1.0), 0.0, 1.0);\n" \
    "  c = oulg_regional_expo(c, oulg_rgain);\n" \
    "  mediump float rl = dot(c.rgb, vec3(0.2126, 0.7152, 0.0722));\n" \
    "  mediump float rk = 1.0 + %.4f * oulg_rw * max(c.a - rl, 0.0);\n" \
    "  c.rgb *= max(min(rk, c.a / max(max(c.r, max(c.g, c.b)), 1e-3)), 1.0);\n" \
    "%s" \
    "  return vec4(clamp(c.rgb, 0.0, 1.0), c.a);\n" \
    "}\n"
// Whether oulg_rw is needed on the unlocked Shade native path (srrim, srdisp, or srglint > 0).
static inline int oulg_shade_rw_on(const struct oulg_clear *c) {
    return c && c->smode == 1 && c->srclear != 1 && c->sfilter == 0 && (c->srim > 0.0f || c->srdisp > 0.0f || c->srglint > 0.0f);
}
// Whether oulg_sn (outward normal across straight edges and corners) is needed on unlocked Shade native path (srgleam or srpool > 0).
static inline int oulg_shade_sn_on(const struct oulg_clear *c) {
    return c && c->smode == 1 && c->srclear != 1 && c->sfilter == 0 && (c->srgleam > 0.0f || c->srpool > 0.0f);
}
// The field of 28 is emitted unless the long-edge weight or a rim-weighted feature asks for the field of 29.
static inline int oulg_shade_field29(const struct oulg_clear *c) { return c->slong != 1.0f || oulg_shade_rw_on(c); }

// The meniscus amplitude cap as a share of min(hs): with it the deepest sample (the outline's, at
// rho (a + dome)) stays within min(hs) of the outline. Never negative.
static double oulg_meniscus_cap(const struct oulg_clear *c, int i, double rho) {
    double cap = 1.0 / (rho > 1.0 ? rho : 1.0) - c->body[i] - c->body2[i];
    return cap > 0.0 ? cap : 0.0;
}
static int oulg_hu_legacy_material_on(const struct oulg_clear *c) {
    return c && c->mode[0] != 0 && (c->hsat != 1.0f || c->scrimmax > 0.0f || c->lift[0] > 0.0f);
}
static int oulg_hu_material_on(const struct oulg_clear *c) {
    return oulg_hu_legacy_material_on(c) || (c && c->mode[0] != 0 && c->adapt > 0.0f && c->hlneutral > 0.0f);
}
static int oulg_hu_adapt_on(const struct oulg_clear *c) { return c && c->mode[0] != 0 && c->adapt > 0.0f; }
// Highlight neutrality needs the adaptive body: its selection uses the body's wide luma deviation.
static int oulg_hu_hl_on(const struct oulg_clear *c) { return oulg_hu_adapt_on(c) && c->hlneutral > 0.0f; }

// The clear amplitude cap for one profile: min(amp, amax), amax from the global scale rho so that
// rho (l0 + 3 l2 + 1.5 A) <= 1 - OULG_CLEAR_M. Never negative.
static double oulg_clear_acap(const struct oulg_clear *c, int i, double rho) {
    double amax = rho > 0.0 ? ((1.0 - OULG_CLEAR_M) / rho - c->body[i] - 3.0 * c->body2[i]) / 1.5 : c->amp[i];
    if (amax < 0.0) amax = 0.0;
    return amax < c->amp[i] ? amax : c->amp[i];
}

// Appends with snprintf; returns 0 once the buffer is full.
static int oulg_append(char *out, size_t cap, size_t *at, const char *fmt, ...) __attribute__((format(printf, 4, 5)));
static int oulg_append(char *out, size_t cap, size_t *at, const char *fmt, ...) {
    if (*at >= cap) return 0;
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(out + *at, cap - *at, fmt, ap);
    va_end(ap);
    if (n < 0 || (size_t) n >= cap - *at) return 0;
    *at += (size_t) n;
    return 1;
}

// The field library text exactly as optics 11 emits it (OULG_FS_FIELD_FMT with its arguments).
static int oulg_field_text(char *out, size_t cap, const struct oulg_profile p[OULG_PROFILES]) {
    size_t at = 0;
    return oulg_append(out, cap, &at, OULG_FS_FIELD_FMT, (double) p[1].gradient, (double) p[3].lens, (double) p[1].ramp, (double) p[1].core, (double) p[1].ccap,
                     (double) p[0].core, (double) p[0].ramp, (double) p[0].edge, (double) p[0].edge, (double) p[0].core, (double) p[0].ramp,
                     (double) p[1].ramp, (double) p[1].core, (double) p[1].ccap,
                     (double) p[1].band, (double) p[1].blurexp, (double) p[1].edge, (double) p[1].core, (double) p[1].ccap, (double) p[1].lensbody,
                     (0.75 - (double) p[1].lensbody) / 1.5 < 0.5 ? (0.75 - (double) p[1].lensbody) / 1.5 : 0.5,
                     (double) p[1].edge, (double) p[1].edge,
                     (double) p[0].lensbody, (double) p[0].refract, (double) p[1].refract,
                     (double) p[0].blur, (double) p[1].blur);
}

// Profile 1's material text exactly as optics 11 emits it; slot is the diagnostic line placed at the
// top of both oulg_sample overloads ("" in production).
static int oulg_lens_text(char *out, size_t cap, const struct oulg_profile p[OULG_PROFILES], const char *slot) {
    size_t at = 0;
    // The cool tint, normalised to unit luma so it shifts hue only.
    double cr = 1.0 - 0.06 * p[1].cool, cg = 1.0 - 0.01 * p[1].cool, cb = 1.0 + 0.08 * p[1].cool;
    double cl = 0.2126 * cr + 0.7152 * cg + 0.0722 * cb;
    double coreOn = p[1].core > 0.001f ? 1.0 : 0.0;
    // One material across the card when the blur is one radius too (kgedgeblur >= the core's
    // effective radius): the body weight (saturation, highlight knee, flattening, core dim) is then 1
    // from the outline to the middle. DZIF 04/11/2026: with the blur already uniform at 48 px, the
    // depth-weighted material still drew the "miolo" band. Otherwise the v0.23 depth weight.
    float coreR = p[1].core < p[1].ccap ? p[1].core : p[1].ccap;
    double uniformBody = p[1].edge + 0.001f >= coreR ? 1.0 : 0.0;
    return oulg_append(out, cap, &at, OULG_FS_LENS_FMT, uniformBody, coreOn, coreOn,
                       (double) p[1].sat, (double) p[1].tone, (double) p[1].flat, (double) p[1].fcap, (double) p[1].level, (double) p[1].cdim,
                       cr / cl, cg / cl, cb / cl, (double) p[1].glow, (double) p[1].rim, (double) p[1].tilt, (double) p[1].line,
                       (double) p[1].spec, slot, slot);
}

// Replaces the single occurrence of `from` in buf (capacity cap) with `to`; 0 if absent, repeated or
// out of room, which makes the rewrite keep the original shader.
static int oulg_replace_once(char *buf, size_t cap, const char *from, const char *to) {
    char *p = strstr(buf, from);
    if (!p || strstr(p + 1, from)) return 0;
    size_t fl = strlen(from), tl = strlen(to), total = strlen(buf);
    if (total - fl + tl + 1 > cap) return 0;
    memmove(p + tl, p + fl, total - (size_t) (p - buf) - fl + 1);
    memcpy(p, to, tl);
    return 1;
}

// Clear Glass field for one profile (index, band, blurexp, edge, core, l0, l2, amplitude expression).
#define OULG_FS_CLEAR_FIELD_FMT \
    "highp vec2 oulg_clear%d(highp vec2 q, highp vec2 hs, highp float r, highp float k) {\n" \
    "  highp vec2 w = abs(q) - (hs - vec2(r));\n" \
    "  highp vec2 v = max(w, vec2(0.0));\n" \
    "  highp float l = length(v);\n" \
    "  highp float bevel = clamp(r * 0.42, 16.0, 56.0);\n" \
    "  highp float depth = r - l - min(max(w.x, w.y), 0.0);\n" \
    "  highp float band = clamp(%.4f * r, bevel, r);\n" \
    "  highp float sb = oulg_smootherstep(0.0, band, depth);\n" \
    "  oulg_bw = sb > 0.0 ? pow(sb, %.3f) : 0.0;\n" \
    "  oulg_br = mix(%.2f, %.2f, oulg_bw);\n" \
    "  highp vec2 u = q / max(hs, vec2(1.0));\n" \
    "  highp vec2 s = -min(hs.x, hs.y) * u * (vec2(%.4f) + %.4f * u * u);\n" \
    "  if (l <= 0.0 || depth <= 0.0 || depth >= band) return s;\n" \
    "  highp float t = 1.0 - depth / band;\n" \
    "  return s - (v / l) * sign(q) * (%s * band * t * t * (3.0 - 2.0 * t));\n" \
    "}\n"
// The meniscus field of one profile (index, band, blurexp, edge, core, l0, l2, fold, cap).
#define OULG_FS_MENISCUS_FIELD_FMT \
    "highp vec2 oulg_clear%d(highp vec2 q, highp vec2 hs, highp float r, highp float k) {\n" \
    "  highp vec2 w = abs(q) - (hs - vec2(r));\n" \
    "  highp vec2 v = max(w, vec2(0.0));\n" \
    "  highp float l = length(v);\n" \
    "  highp float bevel = clamp(r * 0.42, 16.0, 56.0);\n" \
    "  highp float depth = r - l - min(max(w.x, w.y), 0.0);\n" \
    "  highp float band = clamp(%.4f * r, bevel, r);\n" \
    "  highp float sb = oulg_smootherstep(0.0, band, depth);\n" \
    "  oulg_bw = sb > 0.0 ? pow(sb, %.3f) : 0.0;\n" \
    "  oulg_br = mix(%.2f, %.2f, oulg_bw);\n" \
    "  highp vec2 u = q / max(hs, vec2(1.0));\n" \
    "  highp vec2 s = -min(hs.x, hs.y) * u * (vec2(%.4f) + %.4f * u * u);\n" \
    "  if (l <= 0.0 || depth <= 0.0 || depth >= band) return s;\n" \
    "  highp float x = 1.0 - depth / band;\n" \
    "  highp float a = min(%.4f * band, %.4f * min(hs.x, hs.y));\n" \
    "  return s - (v / l) * sign(q) * (a * (1.0 - sqrt(max(1.0 - x * x, 0.0))));\n" \
    "}\n"
// The heads-up clear material (neutral, hsat, scrim, scrimmax - scrim), the optional lift (1 + lift)
// and the tail.
#define OULG_FS_HU_MATERIAL_FMT \
    "mediump vec4 oulg_material_hu(mediump vec4 c) {\n" \
    "  mediump float a = max(c.a, 1e-3);\n" \
    "  mediump vec3 rgb = c.rgb / a;\n" \
    "  mediump float y = clamp(dot(rgb, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);\n" \
    "  mediump float w = y * y * (3.0 - 2.0 * y);\n" \
    "  mediump float ch = max(max(rgb.r, rgb.g), rgb.b) - min(min(rgb.r, rgb.g), rgb.b);\n" \
    "  mediump float n = %.2f * smoothstep(0.55, 0.90, y) * (1.0 - smoothstep(0.15, 0.45, ch));\n" \
    "  rgb = mix(vec3(y), rgb, mix(%.3f, 1.0, w) * (1.0 - n));\n" \
    "  rgb *= 1.0 - (%.3f + %.3f * w);\n"
#define OULG_FS_LIFT_FMT "  rgb = 1.0 - pow(1.0 - clamp(rgb, 0.0, 1.0), vec3(%.3f));\n"
// Highlight neutrality (hlneutral, emitted only when above 0; docs/clear-glass/HU_HIGHLIGHT_NEUTRALITY.md):
// a near-white tinted by the colour blurred into it moves toward its own grey, luma kept, by
// hlneutral x L x S x C. L: highlight (luma 0.25-0.70), S: low relative saturation ((max - min) / max,
// 1 below 0.35, 0 above 0.95), C: the pixel is a mixture, i.e. disc B saw luma structure (sd 0.10-0.22);
// a uniform pastel area has sd near 0 and keeps its colour. Linear in hlneutral; 0 is the identity.
#define OULG_FS_HU_HL_FMT \
    "  {\n" \
    "    mediump float yh = dot(rgb, vec3(0.2126, 0.7152, 0.0722));\n" \
    "    mediump float mh = max(max(rgb.r, rgb.g), rgb.b);\n" \
    "    mediump float sh = (mh - min(min(rgb.r, rgb.g), rgb.b)) / max(mh, 1e-3);\n" \
    "    rgb = mix(rgb, vec3(yh), %.3f * smoothstep(0.25, 0.70, yh) * (1.0 - smoothstep(0.35, 0.95, sh)) * smoothstep(0.10, 0.22, oulg_sd));\n" \
    "  }\n"
#define OULG_FS_HU_MATERIAL_TAIL \
    "  return vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);\n" \
    "}\n"
// The heads-up adaptive body (taps, taps, wide factor, adapt, lo, hi): disc A, then disc B with the
// luma variance of its taps, and the mix.
// Precision (R4, 17/11): a normalised kernel must return alpha 1 from opaque taps whatever their RGB
// and the A/B weight. Disc B's sum and its normaliser were of different precisions (mediump acc,
// highp wsum): on fp16 hardware that rounds toward zero the sum lost ~1.2 % (nested kernels: ~2.0 %,
// their weights sum to 83), b.a fell to ~0.98, and the region, drawn source-over, let that share of
// the sharp backdrop through wherever the mix chose B. The device probe read 1.985 % (debug 5,
// docs/clear-glass/HU_ALPHA_PROBE.md). Every sum divided by a highp weight is highp now.
#define OULG_FS_HU_BODY_FMT \
    "mediump vec4 oulg_body_hu(sampler2D s, highp vec2 uv) {\n" \
    "  const mediump vec3 w709 = vec3(0.2126, 0.7152, 0.0722);\n" \
    "  mediump vec4 a = oulg_disc0(s, uv);\n" \
    "  highp float a0 = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" \
    "  highp vec2 dir = vec2(cos(a0), sin(a0));\n" \
    "  const highp mat2 rot = mat2(-0.7373688, 0.6754903, -0.6754903, -0.7373688);\n" \
    "  highp vec4 acc = vec4(0.0);\n" \
    "  highp float wsum = 0.0, m2 = 0.0;\n" \
    "  for (int i = 0; i < %d; i++) {\n" \
    "    highp float rr = sqrt((float(i) + 0.5) / %d.0);\n" \
    "    highp vec2 o = dir * (rr * oulg_br * %.2f);\n" \
    "    mediump vec4 tap = textureLod(s, uv + oulg_jx * o.x + oulg_jy * o.y, 0.0);\n" \
    "    highp float w = exp(-2.0 * rr * rr);\n" \
    "    highp float y = dot(tap.rgb, w709);\n" \
    "    acc += w * tap;\n" \
    "    m2 += w * y * y;\n" \
    "    wsum += w;\n" \
    "    dir = rot * dir;\n" \
    "  }\n" \
    "  mediump vec4 b = acc / wsum;\n" \
    "  highp float yb = dot(b.rgb, w709);\n" \
    "  highp float sd = sqrt(max(m2 / wsum - yb * yb, 0.0));\n" \
    "  return mix(a, b, %.3f * smoothstep(%.2f, %.2f, sd));\n" \
    "}\n"
// The nested heads-up body (kernels 1-3; taps, taps, wide, adapt... see the arguments below): disc A
// verbatim, then the annulus of B, then the mix on B's luma deviation.
#define OULG_FS_HU_BODY_NESTED_FMT \
    "mediump vec4 oulg_body_hu(sampler2D s, highp vec2 uv) {\n" \
    "  const mediump vec3 w709 = vec3(0.2126, 0.7152, 0.0722);\n" \
    "  highp float a0 = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" \
    "  highp vec2 dir = vec2(cos(a0), sin(a0));\n" \
    "  const highp mat2 rot = mat2(-0.7373688, 0.6754903, -0.6754903, -0.7373688);\n" \
    "  mediump vec4 acc = vec4(0.0);\n" \
    "  highp vec4 accb = vec4(0.0);\n" \
    "  mediump float wsum = 0.0;\n" \
    "  highp float wb = 0.0, m2 = 0.0;\n" \
    "  for (int i = 0; i < %d; i++) {\n" \
    "    highp float rr = sqrt((float(i) + 0.5) / %d.0);\n" \
    "    highp vec2 o = dir * (rr * oulg_br);\n" \
    "    mediump vec4 tap = textureLod(s, uv + oulg_jx * o.x + oulg_jy * o.y, 0.0);\n" \
    "    mediump float w = exp(-2.0 * rr * rr);\n" \
    "    acc += w * tap;\n" \
    "    wsum += w;\n" \
    "    highp float v = exp(%.6f * rr * rr);\n" \
    "    highp float y = dot(tap.rgb, w709);\n" \
    "    accb += v * tap;\n" \
    "    m2 += v * y * y;\n" \
    "    wb += v;\n" \
    "    dir = rot * dir;\n" \
    "  }\n" \
    "  mediump vec4 a = acc / wsum;\n" \
    "  for (int j = 0; j < %d; j++) {\n" \
    "    highp float rb = sqrt(%.6f + %.6f * (float(j) + 0.5));\n" \
    "    highp vec2 o = dir * (rb * oulg_br * %.2f);\n" \
    "    mediump vec4 tap = textureLod(s, uv + oulg_jx * o.x + oulg_jy * o.y, 0.0);\n" \
    "    highp float v = %.6f * exp(-2.0 * rb * rb);\n" \
    "    highp float y = dot(tap.rgb, w709);\n" \
    "    accb += v * tap;\n" \
    "    m2 += v * y * y;\n" \
    "    wb += v;\n" \
    "    dir = rot * dir;\n" \
    "  }\n" \
    "  mediump vec4 b = accb / wb;\n" \
    "  highp float yb = dot(b.rgb, w709);\n" \
    "  highp float sd = sqrt(max(m2 / wb - yb * yb, 0.0));\n" \
    "  return mix(a, b, %.3f * smoothstep(%.3f, %.3f, sd));\n" \
    "}\n"
#define OULG_HU_BODY_AT "oulg_pf > 0.5 ? oulg_disc1(s, uv) : oulg_disc0(s, uv); }\n"
#define OULG_HU_BODY_TO "oulg_pf > 0.5 ? oulg_disc1(s, uv) : oulg_cl > 0.5 ? oulg_body_hu(s, uv) : oulg_disc0(s, uv); }\n"
#define OULG_HU_MATERIAL_AT "  if (oulg_pf < 0.5) return c;\n"
#define OULG_HU_MATERIAL_TO "  if (oulg_pf < 0.5) return oulg_cl > 0.5 ? oulg_material_hu(c) : c;\n"
// Profile 1's clear material (sat, knee, veil, level, 1 - dim, cool x3), then the baseline's edge
// block verbatim, then the tail.
#define OULG_FS_CLEAR_MATERIAL_FMT \
    "mediump vec4 oulg_material_clear(mediump vec4 c) {\n" \
    "  mediump float lbody = clamp(oulg_lw, 0.0, 1.0);\n" \
    "  mediump float a = max(c.a, 1e-3);\n" \
    "  mediump vec3 rgb = c.rgb / a;\n" \
    "  const mediump vec3 w709 = vec3(0.2126, 0.7152, 0.0722);\n" \
    "  mediump float y = dot(rgb, w709);\n" \
    "  rgb = mix(vec3(y), rgb, %.3f);\n" \
    "  rgb *= 1.0 - %.3f * smoothstep(0.65, 1.0, y);\n" \
    "  y = max(dot(rgb, w709), 0.0);\n" \
    "  mediump float yt = y + %.3f * (%.3f - y);\n" \
    "  const mediump vec3 scatter = vec3(0.86, 0.94, 1.06) / 0.92744;\n" \
    "  rgb = yt > y ? rgb + (yt - y) * scatter : rgb * (yt / max(y, 1e-3));\n" \
    "  rgb *= %.3f;\n" \
    "  rgb *= vec3(%.4f, %.4f, %.4f);\n"
#define OULG_FS_CLEAR_MATERIAL_TAIL \
    "  return vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);\n" \
    "}\n" \
    "mediump vec4 oulg_material(mediump vec4 c) { return oulg_cl > 0.5 && oulg_pf > 0.5 ? oulg_material_clear(c) : oulg_material_base(c); }\n"
#define OULG_EDGE_BLOCK_START "  if (oulg_t > 0.0) {\n"
#define OULG_MATERIAL_RETURN "  return vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);\n}\n"

static int oulg_clear_on(const struct oulg_clear *cl, int i) { return cl && cl->mode[i] != 0; }
static int oulg_clear_mirror(const struct oulg_clear *cl) { return cl && (cl->srclear == 1 || cl->qsclear == 1); }
static int oulg_kc_lib_on(const struct oulg_clear *cl) { return oulg_clear_on(cl, 1) || oulg_clear_mirror(cl); }

// The clear field functions, then oulg_field itself: the selection, the baseline path (renamed
// oulg_field_base, unchanged) or the clear one, which still runs oulg_shift_base for the profile,
// strength and lighting coordinates of the baseline (profile 1: the v0.22 gradient and bevel) and then
// overrides the shift and blur. oulg_dp, oulg_rad and oulg_e as in the baseline, from the final shift.
// debug 3 stores the shift (px, device axes, y down) and debug 4 the blur radius in oulg_map.
static int oulg_clear_field(char *out, size_t cap, size_t *at, int debug, const struct oulg_profile p[OULG_PROFILES],
                            const struct oulg_clear *cl) {
    for (int i = 0; i < 2; i++) {
        if (i == 0 ? !oulg_clear_on(cl, 0) : !oulg_kc_lib_on(cl)) continue;
        double acap = (double) (long) (oulg_clear_acap(cl, i, p[i].refract) * 1e4) / 1e4;  // rounded down: the bound holds
        char amp[48];
        if (cl->mode[i] == 1) snprintf(amp, sizeof amp, "min(k, %.4f)", acap);
        else snprintf(amp, sizeof amp, "%.4f", acap);
        if (cl->fold[i] > 0.0f) {
            double mcap = (double) (long) (oulg_meniscus_cap(cl, i, p[i].refract) * 1e4) / 1e4;  // rounded down
            if (!oulg_append(out, cap, at, OULG_FS_MENISCUS_FIELD_FMT, i, (double) cl->band[i], (double) cl->blurexp[i],
                             (double) cl->edge[i], (double) cl->core[i], (double) cl->body[i], (double) cl->body2[i],
                             (double) cl->fold[i], mcap)) return 0;
            continue;
        }
        if (!oulg_append(out, cap, at, OULG_FS_CLEAR_FIELD_FMT, i, (double) cl->band[i], (double) cl->blurexp[i],
                         (double) cl->edge[i], (double) cl->core[i], (double) cl->body[i], (double) cl->body2[i], amp)) return 0;
    }
    if (!oulg_append(out, cap, at, "%s",
        "highp vec2 oulg_field(highp vec2 q, highp vec2 hs, highp float r, highp float kp) {\n"
        "  highp float pf = kp >= 6.0 ? 3.0 : kp >= 4.0 ? 2.0 : kp >= 2.0 ? 1.0 : 0.0;\n"
        "  highp float k = kp - 2.0 * pf;\n"
        "  oulg_cl = 0.0;\n")) return 0;
    static const char *const sel[2] = {"pf < 0.5", "pf > 0.5 && pf < 1.5"};
    for (int i = 0; i < 2; i++)
        if (oulg_clear_on(cl, i) && !oulg_append(out, cap, at, "  if (kp > 0.0 && %s%s) oulg_cl = 1.0;\n", sel[i],
                                                 cl->mode[i] == 2 ? " && k >= 1.035" : "")) return 0;
    if (cl && cl->srclear == 1 && !oulg_append(out, cap, at, "%s", "  if (kp > 0.0 && pf > 1.5 && pf < 2.5) oulg_cl = 1.0;\n")) return 0;
    if (cl && cl->qsclear == 1 && !oulg_append(out, cap, at, "%s", "  if (kp > 0.0 && pf > 2.5 && pf < 3.5) oulg_cl = 1.0;\n")) return 0;
    if (!oulg_append(out, cap, at, "%s", "  highp vec2 s;\n  if (oulg_cl < 0.5) {\n    s = oulg_field_base(q, hs, r, kp);\n  } else {\n"
                                        "    oulg_shift_base(q, hs, r, kp);\n")) return 0;
    int both = oulg_clear_on(cl, 0) && oulg_kc_lib_on(cl);
    if (both) {
        if (!oulg_append(out, cap, at,
                         "    s = pf < 0.5 ? oulg_clear0(q, hs, r, k) * %.3f : oulg_clear1(q, hs, r, k) * %.3f;\n"
                         "    oulg_br *= pf < 0.5 ? %.3f : %.3f;\n",
                         (double) p[0].refract, (double) p[1].refract, (double) p[0].blur, (double) p[1].blur)) return 0;
    } else if (oulg_clear_on(cl, 0) || oulg_kc_lib_on(cl)) {
        int i = oulg_clear_on(cl, 0) ? 0 : 1;
        if (!oulg_append(out, cap, at, "    s = oulg_clear%d(q, hs, r, k) * %.3f;\n    oulg_br *= %.3f;\n",
                         i, (double) p[i].refract, (double) p[i].blur)) return 0;
    } else if (!oulg_append(out, cap, at, "%s", "    s = vec2(0.0);\n")) return 0;  // field maps only: no card is clear
    if (!oulg_append(out, cap, at, "%s",
        "    highp vec2 w = abs(q) - (hs - vec2(r));\n"
        "    highp vec2 v = max(w, vec2(0.0));\n"
        "    highp float l = length(v);\n"
        "    highp vec2 n = l > 0.0 ? (v / l) * sign(q) : (w.x > w.y ? vec2(sign(q.x), 0.0) : vec2(0.0, sign(q.y)));\n"
        "    oulg_dp = r - l - min(max(w.x, w.y), 0.0);\n"
        "    oulg_rad = r;\n"
        "    oulg_e = n * max(oulg_dp - 2.0, 0.0) - s;\n")) return 0;
    if (oulg_clear_mirror(cl) && !oulg_append(out, cap, at, "%s",
        "    if (pf > 1.5) {\n"
        "      highp float oulg_mb = clamp(r * 0.42, 16.0, 56.0);\n"
        "      oulg_bv = oulg_mb;\n"
        "      oulg_n = n;\n"
        "      oulg_t = oulg_dp > 0.0 && oulg_dp < oulg_mb ? 1.0 - oulg_dp / oulg_mb : 0.0;\n"
        "      oulg_k = k;\n"
        "    }\n")) return 0;
    if (!oulg_append(out, cap, at, "%s", "  }\n")) return 0;
    if (debug == 3 && !oulg_append(out, cap, at, "%s",
        "  highp vec2 mq = clamp(s / 256.0 + 0.5, 0.0, 1.0) * 255.0;\n"
        "  oulg_map = vec4(floor(mq.x) / 255.0, fract(mq.x), floor(mq.y) / 255.0, fract(mq.y));\n")) return 0;
    if (debug == 4 && !oulg_append(out, cap, at, "%s",
        "  highp float mb = clamp(oulg_br / 128.0, 0.0, 1.0) * 255.0;\n"
        "  oulg_map = vec4(floor(mb) / 255.0, fract(mb), oulg_cl, 1.0);\n")) return 0;
    return oulg_append(out, cap, at, "%s", "  return s;\n}\n");
}

// Profile 1's material with the clear variant: the baseline oulg_material renamed oulg_material_base,
// the clear material (its edge block copied from the baseline text), and the dispatching oulg_material,
// before oulg_body/oulg_lens/oulg_sample.
static int oulg_clear_lens(char *out, size_t cap, size_t *at, char *lens, size_t lensCap, const struct oulg_clear *cl) {
    if (!oulg_replace_once(lens, lensCap, "mediump vec4 oulg_material(mediump vec4 c) {\n", "mediump vec4 oulg_material_base(mediump vec4 c) {\n")) return 0;
    char *body = strstr(lens, "mediump vec4 oulg_body(");
    char *edge = strstr(lens, OULG_EDGE_BLOCK_START);
    char *ret = edge ? strstr(edge, OULG_MATERIAL_RETURN) : NULL;
    if (!body || !edge || !ret || ret > body) return 0;
    double cr = 1.0 - 0.06 * cl->cool, cg = 1.0 - 0.01 * cl->cool, cb = 1.0 + 0.08 * cl->cool;
    double cw = 0.2126 * cr + 0.7152 * cg + 0.0722 * cb;
    return oulg_append(out, cap, at, "%.*s", (int) (body - lens), lens)
        && oulg_append(out, cap, at, OULG_FS_CLEAR_MATERIAL_FMT, (double) cl->sat, (double) cl->knee, (double) cl->veil,
                       (double) cl->level, 1.0 - (double) cl->dim, cr / cw, cg / cw, cb / cw)
        && (cl->lift[1] <= 0.0f || oulg_append(out, cap, at, OULG_FS_LIFT_FMT, 1.0 + (double) cl->lift[1]))
        && oulg_append(out, cap, at, "%.*s", (int) (ret - edge), edge)
        && oulg_append(out, cap, at, "%s", OULG_FS_CLEAR_MATERIAL_TAIL)
        && oulg_append(out, cap, at, "%s", body);
}

// InstallerX operation dialog (ixmode 1). One region carries the whole dialog: r fraction 0.75
// (kp 9, pf 4), free in every band of both decoders, compiled in only when ixmode is 1. Its field is
// one continuous lens over the full surface, not a rim on a frosted body:
//  - a paraxial dome -l0 q R / hs (R = min(hs)): a constant Jacobian diag(1 - l0 R / hs), so the
//    backdrop is magnified uniformly from the centre outward, with no seam anywhere;
//  - a bevel slab -n A band G(1 - depth / band) over band = clamp(beta r, 8, r): the displaced cut
//    at the outline. With A <= (0.75 - l0) / 1.5 the radial Jacobian stays >= 0.25.
// No disc blur: the region's own blur (set by the app) is all the diffusion, so the refraction
// stays visible. The material: R and B read at -/+ disp of the texture shift (dispersion grows with
// the refraction and is 0 at the centre), saturation, the positive tone map 1 - (1 - c)^(1 + lift)
// (black and white fixed, increasing), then the body lift: luma drawn up toward 0.85 by `body` as
// the cool light a frosted slab scatters (never darkens; 0 = none). The rim is the lock screen's
// model with the dialog's own strengths, over the bevel clamp(0.42 r, 16, 56): Schlick reflectance
// toward a cool environment brighter above (`rim`, tilt 1.42), the thin contour (Gaussian sigma
// 1.6 px) split by `prism` px into R at the outline, G and B further in (the colours a glass edge
// throws sideways), and the specular band (`spec`) mid-bevel. Last, the backdrop-reactive light at
// the outline (lock screen form): a 1.8 px rim 1.1 x light x u plus a veil `veil` x min(light u,
// 0.55) linear to `lwidth` px, u the edge backdrop's luma above 0.10; black adds none, total <= 0.60.
#define OULG_IX_LADDER_AT "  oulg_pf = kp >= 6.0 ? 3.0 : kp >= 4.0 ? 2.0 : kp >= 2.0 ? 1.0 : 0.0;\n"
#define OULG_IX_LADDER_TO "  oulg_pf = kp >= 8.0 ? 4.0 : kp >= 6.0 ? 3.0 : kp >= 4.0 ? 2.0 : kp >= 2.0 ? 1.0 : 0.0;\n" \
                          "  if (oulg_pf > 3.5) return oulg_ix_field(q, hs, r);\n"
#define OULG_FS_IX_FIELD_FMT \
    "highp vec2 oulg_ix_field(highp vec2 q, highp vec2 hs, highp float r) {\n" \
    "  oulg_k = 1.0;\n" \
    "  oulg_t = 0.0;\n" \
    "  oulg_n = vec2(0.0);\n" \
    "  oulg_grad = 0.0;\n" \
    "  oulg_br = 0.0;\n" \
    "  oulg_bw = 1.0;\n" \
    "  oulg_lw = 0.0;\n" \
    "  highp vec2 w = abs(q) - (hs - vec2(r));\n" \
    "  highp vec2 v = max(w, vec2(0.0));\n" \
    "  highp float l = length(v);\n" \
    "  highp float depth = r - l - min(max(w.x, w.y), 0.0);\n" \
    "  highp float band = clamp(%.3f * r, 8.0, r);\n" \
    "  oulg_bv = band;\n" \
    "  highp vec2 s = -%.4f * q * (min(hs.x, hs.y) / max(hs, vec2(1.0)));\n" \
    "  if (l > 0.0) oulg_n = (v / l) * sign(q);\n" \
    "  if (l <= 0.0 || depth <= 0.0 || depth >= band) return s;\n" \
    "  oulg_t = 1.0 - depth / band;\n" \
    "  return s - oulg_n * (%.4f * band * oulg_t * oulg_t * (3.0 - 2.0 * oulg_t));\n" \
    "}\n"
#define OULG_FS_IX_GLOBAL "highp vec2 oulg_ixd = vec2(0.0);\n"
#define OULG_FS_IX_FMT \
    "mediump vec4 oulg_ix(sampler2D s, highp vec2 uv) {\n" \
    "  mediump vec4 c = oulg_bspline(s, uv);\n" \
    "%s" \
    "  mediump float a = max(c.a, 1e-3);\n" \
    "  mediump vec3 rgb = c.rgb / a;\n" \
    "%s" \
    "  const mediump vec3 w709 = vec3(0.2126, 0.7152, 0.0722);\n" \
    "  mediump float y = dot(rgb, w709);\n" \
    "  rgb = clamp(mix(vec3(y), rgb, %.3f), 0.0, 1.0);\n" \
    "  rgb = 1.0 - pow(1.0 - rgb, vec3(%.3f));\n" \
    "  y = dot(rgb, w709);\n" \
    "  rgb += %.3f * 1.6 * rgb * (1.0 - y);\n" \
    "  highp float dp = max(oulg_dp, 0.0);\n" \
    "  highp float bevel = clamp(0.42 * oulg_rad, 16.0, 56.0);\n" \
    "  if (dp < bevel) {\n" \
    "    highp float tg = 1.0 - dp / bevel;\n" \
    "    highp float g = tg * tg * (3.0 - 2.0 * tg);\n" \
    "    mediump float facing = dot(oulg_n, vec2(-0.4512, -0.8924));\n" \
    "    mediump vec3 env = vec3(0.90, 0.94, 1.0) * mix(0.62, 1.0, 0.5 + 0.5 * facing);\n" \
    "    rgb = mix(rgb, env, clamp(%.3f * pow(1.0 - cos(1.42 * g), 5.0), 0.0, 1.0));\n" \
    "%s" \
    "    highp vec3 o = dp - vec3(0.0, 0.5, 1.0) * %.3f;\n" \
    "    mediump vec3 line = %.3f * exp(-o * o / 5.12) * (0.7 + 0.3 * max(facing, 0.0));\n" \
    "    rgb = mix(rgb, vec3(0.97, 0.985, 1.0), clamp(line, 0.0, 1.0));\n" \
    "    mediump float band = smoothstep(0.30, 0.62, tg) * (1.0 - smoothstep(0.80, 0.95, tg));\n" \
    "    mediump float lobe = pow(max(facing, 0.0), 3.0) + 0.45 * pow(max(-facing, 0.0), 3.0);\n" \
    "    rgb += %.3f * 2.0 * band * lobe * rgb * (1.0 - rgb);\n" \
    "  }\n" \
    "  c = vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);\n" \
    "  if (%.3f <= 0.0) return c;\n" \
    "  mediump vec4 e = textureLod(s, uv + oulg_eo, 0.0);\n" \
    "  mediump vec3 er = e.rgb / max(e.a, 1e-3);\n" \
    "%s" \
    "  mediump float u = clamp((dot(er, w709) - 0.10) / 0.90, 0.0, 1.0);\n" \
    "  highp float reach = min(%.3f, max(1.5, 0.90 * oulg_rad));\n" \
    "  highp float ed = dp / 1.8;\n" \
    "  mediump float lit = 1.10 * %.3f * u * exp(-0.5 * ed * ed) + %.3f * min(%.3f * u, 0.55) * max(0.0, 1.0 - dp / reach);\n" \
    "  mediump vec3 cr = c.rgb / max(c.a, 1e-3);\n" \
    "  cr = 1.0 - (1.0 - cr) * (1.0 - min(lit, 0.60) * clamp(er, 0.0, 1.0));\n" \
    "  return vec4(cr * c.a, c.a);\n" \
    "}\n"
static int oulg_ix_on(const struct oulg_clear *cl) { return cl && cl->ixmode == 1; }

// The shared library for one program. External (camera/video) textures allow neither textureLod nor
// the filtered path: they get the globals and the field only, and keep their plain sample. With cl
// NULL or both clear modes 0 and debug <= 2 the text is exactly that of optics 11.
#define OULG_TEXT_CAP 16384
static int oulg_lib_into(char *out, size_t cap, int external, int debug, const struct oulg_profile p[OULG_PROFILES],
                         const struct oulg_clear *cl, char *tmp) {
    size_t at = 0;
    int wrap = oulg_clear_on(cl, 0) || oulg_kc_lib_on(cl) || debug >= 3;
    if (!oulg_append(out, cap, &at, "%s", OULG_FS_GLOBALS)) return 0;
    if (oulg_struct_on(cl) && !oulg_append(out, cap, &at, "%s", OULG_STRUCT_GLOBAL)) return 0;
    if (wrap && !oulg_append(out, cap, &at, "%s", "highp float oulg_cl;\nhighp vec4 oulg_map;\n")) return 0;
    if (oulg_hu_hl_on(cl) && !oulg_append(out, cap, &at, "%s", "highp float oulg_sd = 0.0;\n")) return 0;
    if (oulg_ix_on(cl) && !oulg_append(out, cap, &at, "%s", OULG_FS_IX_GLOBAL)) return 0;
    if (!external) {
        if (!oulg_append(out, cap, &at, "%s", OULG_FS_BSPLINE)) return 0;
        for (int i = 0; i < 2; i++) {
            int ok = i == 0 && p[0].bloom > 0.0f
                ? oulg_append(out, cap, &at, OULG_FS_DISC_BLOOM_FMT, i, (double) p[0].bloom, p[i].taps, p[i].taps)
                : oulg_append(out, cap, &at, OULG_FS_DISC_FMT, i, p[i].taps, p[i].taps);
            if (!ok) return 0;
        }
    }
    // WP2 crossfade state: profile 3 samples the backdrop where the untouched two-image program
    // does, so its bevel shift is 0 (lens 0 formats the profile-3 branch with a zero amplitude).
    struct oulg_profile fp[OULG_PROFILES];
    memcpy(fp, p, sizeof fp);
    if (cl->qsxfade > 0.0f) fp[3].lens = 0.0f;
    if (!oulg_field_text(tmp, OULG_TEXT_CAP, fp)) return 0;
    if (cl->qsproof == 2 && !oulg_replace_once(tmp, OULG_TEXT_CAP,
            "    oulg_br = 0.0;\n    oulg_bv = bevel;\n",
            "    oulg_br = 0.0;\n    oulg_bv = bevel;\n    if (" OULG_GRID6 ") return vec2(0.0);\n")) return 0;
    if (oulg_ix_on(cl)) {
        char ix[1536];
        int n = snprintf(ix, sizeof ix, OULG_FS_IX_FIELD_FMT "highp vec2 oulg_shift(highp vec2 q",
                         (double) cl->ixband, (double) cl->ixlens, (double) (long) (cl->ixamp * 1e4f) / 1e4);
        if (n <= 0 || (size_t) n >= sizeof ix
            || !oulg_replace_once(tmp, OULG_TEXT_CAP, OULG_IX_LADDER_AT, OULG_IX_LADDER_TO)
            || !oulg_replace_once(tmp, OULG_TEXT_CAP, "highp vec2 oulg_shift(highp vec2 q", ix)) return 0;
    }
    if (oulg_shade_on(cl)) {
        // The shade field before oulg_shift, which then returns it for profile 2.
        char field[3072], amp[24], cap[24];
        snprintf(amp, sizeof amp, "%.4f", oulg_shade_acap(cl));
        snprintf(cap, sizeof cap, "%.4f", (double) (long) ((0.75 - (double) cl->sbody) / 1.5 * 1e4) / 1e4);
        strcpy(field, OULG_SHADE_GLOBALS);
        if (oulg_shade_rw_on(cl)) strcat(field, OULG_SHADE_RIM_GLOBAL);
        if (oulg_shade_sn_on(cl)) strcat(field, "highp vec2 oulg_sn = vec2(0.0);\n");
        size_t g = strlen(field);
        int n = oulg_shade_field29(cl)
            ? snprintf(field + g, sizeof field - g, OULG_FS_SHADE_FIELD_FMT, 2, (double) cl->sband, 2.0, (double) cl->sedge,
                       (double) cl->score, oulg_shade_rw_on(cl) ? OULG_SHADE_RIM_WEIGHT : "", (double) cl->sbody, 0.0,
                       (double) cl->slong, amp, amp, (double) cl->slong, cap)
            : snprintf(field + g, sizeof field - g, OULG_FS_CLEAR_FIELD_FMT, 2, (double) cl->sband, 2.0, (double) cl->sedge,
                       (double) cl->score, (double) cl->sbody, 0.0, amp);
        if (n <= 0 || g + (size_t) n + sizeof "highp vec2 oulg_shift(highp vec2 q" >= sizeof field) return 0;
        strcat(field, "highp vec2 oulg_shift(highp vec2 q");
        if (!oulg_replace_once(tmp, OULG_TEXT_CAP, "highp vec2 oulg_shift(highp vec2 q", field)
            || !oulg_replace_once(tmp, OULG_TEXT_CAP, OULG_SHADE_BRANCH_AT, OULG_SHADE_BRANCH_TO)) return 0;
        if (oulg_shade_sn_on(cl)
            && !oulg_replace_once(tmp, OULG_TEXT_CAP,
                                  "  oulg_dp = r - l - min(max(w.x, w.y), 0.0);\n",
                                  "  oulg_sn = n;\n  oulg_dp = r - l - min(max(w.x, w.y), 0.0);\n")) return 0;
    }
    if (wrap && !(oulg_replace_once(tmp, OULG_TEXT_CAP, "highp vec2 oulg_shift(highp vec2 q", "highp vec2 oulg_shift_base(highp vec2 q")
                  && oulg_replace_once(tmp, OULG_TEXT_CAP, "highp vec2 oulg_field(highp vec2 q", "highp vec2 oulg_field_base(highp vec2 q")
                  && oulg_replace_once(tmp, OULG_TEXT_CAP, "  highp vec2 s = oulg_shift(q, hs, r, kp);\n", "  highp vec2 s = oulg_shift_base(q, hs, r, kp);\n"))) return 0;
    if (!oulg_append(out, cap, &at, "%s", tmp)) return 0;
    if (wrap && !oulg_clear_field(out, cap, &at, debug, p, cl)) return 0;
#ifdef OULG_NOWBAR_MOTION
    // Quick Tools retains the profile-1 bevel/light, but its deep body needs
    // its own optical power and blur ramp. The carrier also rounds the actual
    // compositor clip more than the decoded physical lens. Straight rails
    // coincide; arcs do not. Keep the transmitted image on the physical field
    // and place the thin light/reflectance on the visible carrier contour.
    // Compiled out of the other routes.
    if (!oulg_append(out, cap, &at, "%s",
        "highp vec2 oulg_qt_field(highp vec2 q, highp vec2 hs, highp float r) {\n"
        "  highp vec2 shift = oulg_field(q, hs, r, 2.50);\n"
        "  highp vec2 dome = -0.07 * q * (min(hs.x, hs.y) / max(hs, vec2(1.0)));\n"
        "  oulg_br = mix(4.0, 27.0, oulg_smootherstep(0.08 * r, 0.95 * r, oulg_dp));\n"
        "  highp float clipR = r * (9.0 / 8.0);\n"
        "  highp vec2 w = abs(q) - (hs - vec2(clipR));\n"
        "  highp vec2 v = max(w, vec2(0.0));\n"
        "  highp float l = length(v);\n"
        "  highp vec2 n = l > 0.0 ? (v / l) * sign(q) : (w.x > w.y ? vec2(sign(q.x), 0.0) : vec2(0.0, sign(q.y)));\n"
        "  oulg_dp = clipR - l - min(max(w.x, w.y), 0.0);\n"
        "  oulg_e = n * max(oulg_dp - 2.0, 0.0) - shift - dome;\n"
        "  highp float bevel = clamp(r * 0.42, 16.0, 56.0);\n"
        "  oulg_bv = bevel;\n"
        "  oulg_t = oulg_dp > 0.0 && oulg_dp < bevel ? 1.0 - oulg_dp / bevel : 0.0;\n"
        "  oulg_n = n;\n"
        "  return shift + dome;\n"
        "}\n")) return 0;
#endif
    if (!external && !oulg_append(out, cap, &at, OULG_FS_TONE_FMT, (double) p[2].cap, (double) p[2].lift)) return 0;
    if (!external && oulg_struct_on(cl) && !oulg_struct_text(out, cap, &at, cl)) return 0;
    if (!external && oulg_tonemap_on(cl) && !oulg_append(out, cap, &at, "%s", OULG_FS_REGIONAL_TONE)) return 0;
    size_t shadeAt = at;
    if (!external && oulg_shade_on(cl) && cl->sfilter == 0 && !oulg_shade_rim(cl)) {
        int ok = oulg_tonemap_on(cl)
            ? oulg_append(out, cap, &at, OULG_FS_SHADE_NATIVE_TM_FMT, 1.0 - (double) cl->sdim, oulg_shade_diag(cl))
            : oulg_append(out, cap, &at, OULG_FS_SHADE_NATIVE_FMT, oulg_shade_diag(cl), 1.0 - (double) cl->sdim);
        if (!ok) return 0;
    }
    if (!external && oulg_shade_rim(cl)) {
        int ok = oulg_tonemap_on(cl)
            ? oulg_append(out, cap, &at, OULG_FS_SHADE_RIM_TM_FMT, 1.0 - (double) cl->sdim, (double) cl->srim, oulg_shade_diag(cl))
            : oulg_append(out, cap, &at, OULG_FS_SHADE_RIM_FMT, (double) cl->srim, oulg_shade_diag(cl), 1.0 - (double) cl->sdim);
        if (!ok) return 0;
    }
    if (!external && oulg_shade_on(cl) && cl->sfilter == 0 && cl->srdisp > 0.0f) {
        char ds[1408];
        int n = snprintf(ds, sizeof ds,
            "  mediump vec4 c = textureLod(s, uv, 0.0);\n"
            "  if (oulg_rw > 0.0) {\n"
            "    highp vec2 oulg_dpx = oulg_sv * (%.4f * oulg_rw);\n"
            "    highp float oulg_dm = length(oulg_dpx);\n"
            "    if (oulg_dm > 3.75) oulg_dpx *= 3.75 / oulg_dm;\n"
            "    highp vec2 oulg_dv = oulg_jx * oulg_dpx.x + oulg_jy * oulg_dpx.y;\n"
            "    mediump vec3 oulg_fan = c.rgb * vec3(0.0905, 0.2330, 0.0905);\n"
            "    oulg_fan += clamp(textureLod(s, uv - oulg_dv, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.3629, 0.0581, 0.0014);\n"
            "    oulg_fan += clamp(textureLod(s, uv - oulg_dv * 0.6667, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.3110, 0.1257, 0.0077);\n"
            "    oulg_fan += clamp(textureLod(s, uv - oulg_dv * 0.3333, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.1958, 0.1997, 0.0307);\n"
            "    oulg_fan += clamp(textureLod(s, uv + oulg_dv * 0.3333, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.0307, 0.1997, 0.1958);\n"
            "    oulg_fan += clamp(textureLod(s, uv + oulg_dv * 0.6667, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.0077, 0.1257, 0.3110);\n"
            "    oulg_fan += clamp(textureLod(s, uv + oulg_dv, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.0014, 0.0581, 0.3629);\n"
            "    c.rgb = clamp(oulg_fan, vec3(0.0), vec3(c.a));\n"
            "  }\n", (double) cl->srdisp);
        if (n <= 0 || (size_t) n >= sizeof ds
            || !oulg_replace_once(out + shadeAt, cap - shadeAt, "  mediump vec4 c = textureLod(s, uv, 0.0);\n", ds)) return 0;
        at = shadeAt + strlen(out + shadeAt);
    }
    if (!external && oulg_shade_on(cl) && cl->sfilter == 0 && cl->srglint > 0.0f) {
        char gl[512];
        int n = snprintf(gl, sizeof gl,
            "  if (oulg_rw > 0.0) {\n"
            "    mediump float oulg_ga = max(c.a, 1e-3);\n"
            "    mediump vec3 oulg_gc = c.rgb / oulg_ga;\n"
            "    mediump float oulg_gy = dot(oulg_gc, vec3(0.2126, 0.7152, 0.0722));\n"
            "    oulg_gc += (%.4f * oulg_rw) * (0.176 * oulg_gc + vec3(0.147 - 0.264 * oulg_gy));\n"
            "    c.rgb = clamp(oulg_gc, 0.0, 1.0) * c.a;\n"
            "  }\n"
            "  return vec4(clamp(c.rgb", (double) cl->srglint);
        if (n <= 0 || (size_t) n >= sizeof gl
            || !oulg_replace_once(out + shadeAt, cap - shadeAt, "  return vec4(clamp(c.rgb", gl)) return 0;
        at = shadeAt + strlen(out + shadeAt);
    }
    if (!external && oulg_shade_on(cl) && cl->sfilter == 0 && cl->srlip > 0.0f) {
        char lp[512];
        int n = snprintf(lp, sizeof lp,
            "  highp float oulg_lp = clamp(1.0 - max(oulg_dp, 0.0) / 2.2, 0.0, 1.0);\n"
            "  if (oulg_dp >= 0.0 && oulg_lp > 0.0) {\n"
            "    mediump float oulg_la = max(c.a, 1e-3);\n"
            "    mediump vec3 oulg_lc = clamp(c.rgb / oulg_la, 0.0, 1.0);\n"
            "    mediump vec3 oulg_ll = oulg_lc * (0.0943 + 0.6077 * oulg_lc);\n"
            "    c.rgb = clamp(oulg_lc + (%.4f * oulg_lp) * oulg_ll, 0.0, 1.0) * c.a;\n"
            "  }\n"
            "  return vec4(clamp(c.rgb", (double) cl->srlip);
        if (n <= 0 || (size_t) n >= sizeof lp
            || !oulg_replace_once(out + shadeAt, cap - shadeAt, "  return vec4(clamp(c.rgb", lp)) return 0;
        at = shadeAt + strlen(out + shadeAt);
    }
    if (!external && oulg_shade_on(cl) && cl->sfilter == 0 && cl->srgleam > 0.0f) {
        char gm[1024];
        int n = snprintf(gm, sizeof gm,
            "  if (oulg_dp >= 0.0 && oulg_dp < 8.0) {\n"
            "    highp float oulg_ang = degrees(acos(min(abs(dot(oulg_sn, vec2(-0.6, -0.8))), 1.0)));\n"
            "    mediump float oulg_gn = max(1.0 - oulg_ang / 80.0, 0.0);\n"
            "    mediump float oulg_gf = max(1.0 - oulg_ang / 52.0, 0.0);\n"
            "    mediump float oulg_gs = 1.57 * exp(-1.35 * oulg_dp) * clamp(1.5 - oulg_dp, 0.0, 1.0);\n"
            "    mediump float oulg_gt = 0.4 * pow(max(1.0 - oulg_dp / 8.0, 0.0), 2.6);\n"
            "    mediump float oulg_gm = clamp((oulg_gs * oulg_gn * (0.82 + 0.18 * oulg_gn * oulg_gn * oulg_gn) + oulg_gt * oulg_gf) * %.4f, 0.0, 1.0);\n"
            "    if (oulg_gm > 0.0) {\n"
            "      mediump float oulg_ea = max(c.a, 1e-3);\n"
            "      mediump vec3 oulg_ec = clamp(c.rgb / oulg_ea, 0.0, 1.0);\n"
            "      mediump float oulg_ey = dot(oulg_ec, vec3(0.2126, 0.7152, 0.0722));\n"
            "      mediump vec3 oulg_eg = clamp(mix(vec3(oulg_ey), oulg_ec, 1.176) * 0.9116 + 0.1471, 0.0, 1.0);\n"
            "      c.rgb = clamp(mix(oulg_ec, oulg_eg, oulg_gm), 0.0, 1.0) * c.a;\n"
            "    }\n"
            "  }\n"
            "  return vec4(clamp(c.rgb", (double) cl->srgleam);
        if (n <= 0 || (size_t) n >= sizeof gm
            || !oulg_replace_once(out + shadeAt, cap - shadeAt, "  return vec4(clamp(c.rgb", gm)) return 0;
        at = shadeAt + strlen(out + shadeAt);
    }
    if (!external && oulg_shade_on(cl) && cl->sfilter == 0 && cl->srpool > 0.0f) {
        char pl[768];
        int n = snprintf(pl, sizeof pl,
            "  if (oulg_dp > 0.0 && oulg_bv > 0.0) {\n"
            "    highp float oulg_fc = dot(oulg_sn, vec2(-0.6, -0.8));\n"
            "    highp float oulg_sl = exp(-oulg_dp / max(oulg_bv * 0.45, 1.0));\n"
            "    highp float oulg_pl = max(-oulg_fc, 0.0) * exp(-oulg_dp / max(oulg_bv * 0.55, 1.0));\n"
            "    mediump float oulg_sh = clamp((oulg_pl + 0.35 * oulg_sl * max(oulg_fc, 0.0) * max(oulg_fc, 0.0)) * %.4f, 0.0, 1.0);\n"
            "    c.rgb = clamp(c.rgb + (vec3(c.a) - c.rgb) * (0.28 * oulg_sh), vec3(0.0), vec3(c.a));\n"
            "  }\n"
            "  return vec4(clamp(c.rgb", (double) cl->srpool);
        if (n <= 0 || (size_t) n >= sizeof pl
            || !oulg_replace_once(out + shadeAt, cap - shadeAt, "  return vec4(clamp(c.rgb", pl)) return 0;
        at = shadeAt + strlen(out + shadeAt);
    }
    if (!external && oulg_shade_on(cl) && cl->sfilter != 0
        && !(oulg_append(out, cap, &at, OULG_FS_DISC_FMT, 2, OULG_SHADE_TAPS, OULG_SHADE_TAPS)
             && oulg_append(out, cap, &at, OULG_FS_SHADE_FMT, oulg_shade_diag(cl), 1.0 - (double) cl->sdim))) return 0;
    if (!external) {
        if (!oulg_append(out, cap, &at, "%s", OULG_FS_GLOW)) return 0;
        if ((oulg_diffused(p, 0) || oulg_diffused(p, 1) || oulg_diffused(p, 2)) && !oulg_append(out, cap, &at, "%s", OULG_FS_GLOWD)) return 0;
        if (debug == 2 && !oulg_append(out, cap, &at, "%s", OULG_FS_KG_LUMA_PROBE)) return 0;
        if (!oulg_append(out, cap, &at, "%s", "mediump vec4 oulg_light(sampler2D s, highp vec2 uv, mediump vec4 c) {\n")) return 0;
        for (int i = 0; i < 3; i++) {
            if (oulg_diffused(p, i)) {
                if (!oulg_append(out, cap, &at, OULG_FS_LIGHT_CASE_D_FMT, i - 0.5, i + 0.5, (double) p[i].light, (double) p[i].lwidth,
                                 (double) p[i].lfloor, (double) p[i].lcap, (double) p[i].diffuse,
                                 (double) (i == 1 ? p[i].lwidth : p[i].dreach))) return 0;
            } else if (p[i].light > 0.0f && !oulg_append(out, cap, &at, OULG_FS_LIGHT_CASE_FMT, i - 0.5, i + 0.5, (double) p[i].light,
                                                         (double) p[i].lwidth, (double) p[i].lfloor, (double) p[i].lcap)) return 0;
        }
        if (!oulg_append(out, cap, &at, "%s", "  return c;\n}\n")) return 0;
        size_t edge_at = at;
        int edge_ok = cl->qsxfade > 0.0f
            ? oulg_append(out, cap, &at, OULG_FS_EDGE_XFADE_FMT, (double) p[3].light, (double) p[3].lwidth, (double) p[3].lfloor,
                          (double) p[3].lcap, p[3].lens > 0.0f ? (double) p[3].body : 0.0, (double) cl->qsxfade)
            : oulg_append(out, cap, &at, OULG_FS_EDGE_FMT, (double) p[3].light, (double) p[3].lwidth, (double) p[3].lfloor,
                          (double) p[3].lcap, p[3].lens > 0.0f ? (double) p[3].body : 0.0);
        if (!edge_ok) return 0;
        // The system dim (a black layer at alpha d under the dialog) is undone inside the lens: the
        // backdrop it covers is c (1 - d), so c is that over (1 - d). Nothing is emitted at d = 0.
        char undim_rgb[64] = "", undim_er[64] = "";
        if (oulg_ix_on(cl) && cl->ixundim > 0.0f) {
            double g = 1.0 / (1.0 - (double) cl->ixundim);
            snprintf(undim_rgb, sizeof undim_rgb, "  rgb = min(rgb * %.4f, vec3(1.0));\n", g);
            snprintf(undim_er, sizeof undim_er, "  er = min(er * %.4f, vec3(1.0));\n", g);
        }
        // Dispersion (sf.ixdisp): red and blue are read with the same B-spline filter as the base
        // sample (a bilinear red/blue over a B-spline green split every soft edge into colour even
        // at zero offset), and only where the surface bends: the offset follows the bevel weight
        // oulg_t (0 in the flat body, 1 at the rim), not the body's magnification shift, which spread
        // pastel fringes over the whole card. Nothing is emitted at ixdisp 0.
        char disp[192] = "";
        if (oulg_ix_on(cl) && cl->ixdisp > 0.0f)
            snprintf(disp, sizeof disp,
                     "  c.r = oulg_bspline(s, uv - %.4f * oulg_t * oulg_ixd).r;\n"
                     "  c.b = oulg_bspline(s, uv + %.4f * oulg_t * oulg_ixd).b;\n",
                     (double) cl->ixdisp, (double) cl->ixdisp);
        // Edge absorption (sf.ixabsorb): at the glass's edge light crosses the most glass, so a thin
        // band just inside the contour (centre 4 px, sigma 2.5 px; a bevel-wide ramp read as a blurred
        // edge on the device) keeps a little less of it, more on the side turned from the light. Only over a light backdrop
        // (luma 0.55 -> 0.85), where the added edge light has nothing left to brighten; colour and dark
        // backdrops keep the previous rim. Before the contour line, which stays bright on top of it.
        char absorb[320] = "";
        if (oulg_ix_on(cl) && cl->ixabsorb > 0.0f)
            snprintf(absorb, sizeof absorb,
                     "    mediump float yb = smoothstep(0.55, 0.85, dot(rgb, w709));\n"
                     "    rgb *= 1.0 - %.4f * exp(-0.08 * (dp - 4.0) * (dp - 4.0)) * (1.0 + 0.35 * max(-facing, 0.0)) * yb;\n",
                     (double) cl->ixabsorb);
        if (oulg_ix_on(cl) && !oulg_append(out, cap, &at, OULG_FS_IX_FMT, disp,
                                           undim_rgb, (double) cl->ixsat, 1.0 + (double) cl->ixlift, (double) cl->ixbody,
                                           (double) cl->ixrim, absorb, (double) cl->ixprism, (double) cl->ixline, (double) cl->ixspec,
                                           (double) cl->ixlight, undim_er, (double) cl->ixlwidth, (double) cl->ixlight,
                                           (double) cl->ixveil, (double) cl->ixlight)) return 0;
        if (cl->qsproof == 1 || cl->qsproof == 2) {
            static const char edge_head[] = "mediump vec4 oulg_edge(sampler2D s, highp vec2 uv, mediump vec4 c) {\n";
            static const char proof[] =
                "  if (abs(voulg_tag.y - 125.8125) < 0.025 && abs(voulg_tag.z * 2.0 - 1312.0) <= 3.0"
                " && abs(voulg_tag.w * 2.0 - 1372.0) <= 3.0 && oulg_dp > 12.0 && oulg_dp < 20.0"
                " && abs(voulg_vp.x) < 0.4) return vec4(0.0, 0.85, 0.2, 1.0);\n";
            size_t insert = edge_at + sizeof(edge_head) - 1;
            // Hypothesis r/10, pending device validation. Preserve premultiplied alpha.
            static const char grid[] = "  if (" OULG_GRID6 ") return c * 0.6000;\n";
            const char *arm = cl->qsproof == 2 ? grid : proof;
            size_t length = strlen(arm);
            if (at + length >= cap || memcmp(out + edge_at, edge_head, sizeof(edge_head) - 1) != 0) return 0;
            memmove(out + insert + length, out + insert, at - insert + 1);
            memcpy(out + insert, arm, length);
            at += length;
        }
        const char *slot = debug == 2 ? "if (oulg_on > 0.0 && oulg_pf > 0.5 && oulg_pf < 1.5) return oulg_kg_luma_probe(s, uv);\n"
                         : debug >= 3 ? "if (oulg_on > 0.0) return oulg_map;\n" : "";
        if (!oulg_lens_text(tmp, OULG_TEXT_CAP, p, slot)) return 0;
        if (oulg_ix_on(cl)
            && !(oulg_replace_once(tmp, OULG_TEXT_CAP, "(oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv, bias))",
                                   "(oulg_pf > 3.5 ? oulg_ix(s, uv) : oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv, bias))")
                 && oulg_replace_once(tmp, OULG_TEXT_CAP, "(oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv))",
                                      "(oulg_pf > 3.5 ? oulg_ix(s, uv) : oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv))"))) return 0;
        if (cl->qsclear == 1
            && !(oulg_replace_once(tmp, OULG_TEXT_CAP, "oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv, bias))",
                                   "oulg_pf > 2.5 ? oulg_lens(s, uv)")
                 && oulg_replace_once(tmp, OULG_TEXT_CAP, "oulg_pf > 2.5 ? oulg_edge(s, uv, texture(s, uv))",
                                      "oulg_pf > 2.5 ? oulg_lens(s, uv)"))) return 0;
        if (cl->srclear == 1
            && !(oulg_replace_once(tmp, OULG_TEXT_CAP, "oulg_pf > 1.5 ? oulg_tone(texture(s, uv, bias)) : oulg_lens(s, uv)",
                                   "oulg_lens(s, uv)")
                 && oulg_replace_once(tmp, OULG_TEXT_CAP, "oulg_pf > 1.5 ? oulg_tone(texture(s, uv)) : oulg_lens(s, uv)",
                                      "oulg_lens(s, uv)"))) return 0;
        if (oulg_shade_on(cl)
            && !(oulg_replace_once(tmp, OULG_TEXT_CAP, "oulg_tone(texture(s, uv, bias))", "oulg_shade(s, uv)")
                 && oulg_replace_once(tmp, OULG_TEXT_CAP, "oulg_tone(texture(s, uv))", "oulg_shade(s, uv)"))) return 0;
        if (oulg_struct_on(cl) && cl->srclear != 1
            && !(oulg_replace_once(tmp, OULG_TEXT_CAP, OULG_STRUCT_SAMPLE_AT, OULG_STRUCT_SAMPLE_TO)
                 && oulg_replace_once(tmp, OULG_TEXT_CAP, OULG_STRUCT_SAMPLE_BIAS_AT, OULG_STRUCT_SAMPLE_BIAS_TO))) return 0;
        if (oulg_hu_material_on(cl)) {
            if (!oulg_append(out, cap, &at, OULG_FS_HU_MATERIAL_FMT, oulg_hu_legacy_material_on(cl) ? (double) cl->neutral : 0.0, (double) cl->hsat, (double) cl->scrim,
                             (double) (cl->scrimmax - cl->scrim))) return 0;
            if (oulg_hu_hl_on(cl) && !oulg_append(out, cap, &at, OULG_FS_HU_HL_FMT, (double) cl->hlneutral)) return 0;
            if (cl->lift[0] > 0.0f && !oulg_append(out, cap, &at, OULG_FS_LIFT_FMT, 1.0 + (double) cl->lift[0])) return 0;
            if (!oulg_append(out, cap, &at, "%s", OULG_FS_HU_MATERIAL_TAIL)) return 0;
            if (!oulg_replace_once(tmp, OULG_TEXT_CAP, OULG_HU_MATERIAL_AT, OULG_HU_MATERIAL_TO)) return 0;
        }
        if (oulg_hu_adapt_on(cl)) {
            int ok;
            size_t body = at;
            if (cl->kernel == 0) {
                ok = oulg_append(out, cap, &at, OULG_FS_HU_BODY_FMT, p[0].taps, p[0].taps, OULG_ADAPT_WIDE, (double) cl->adapt,
                                 OULG_ADAPT_LO, OULG_ADAPT_HI);
            } else {
                // Inner tap i at rr R weighs exp(-2 (rr / W)^2) in B (sigma = W R / 2); annulus tap j at
                // rb W R, rb^2 uniform in [1 / W^2, 1], weighs exp(-2 rb^2) times its area relative to an
                // inner tap's, W^2 - 1 (equal tap counts).
                double w2 = OULG_NEST_WIDE * OULG_NEST_WIDE, q2 = 1.0 / w2;
                ok = oulg_append(out, cap, &at, OULG_FS_HU_BODY_NESTED_FMT, p[0].taps, p[0].taps, -2.0 / w2,
                                 p[0].taps, q2, (1.0 - q2) / p[0].taps, OULG_NEST_WIDE, w2 - 1.0,
                                 (double) cl->adapt, OULG_NEST_LO(cl->kernel), OULG_NEST_HI(cl->kernel));
            }
            if (!ok) return 0;
            // Highlight neutrality reads the body's wide luma deviation (0 where no body ran).
            if (oulg_hu_hl_on(cl)) {
                if (!oulg_replace_once(out + body, cap - body, "  return mix(a, b, ", "  oulg_sd = sd;\n  return mix(a, b, ")) return 0;
                at = body + strlen(out + body);
            }
            if (!oulg_replace_once(tmp, OULG_TEXT_CAP, OULG_HU_BODY_AT, OULG_HU_BODY_TO)) return 0;
        }
        {
            float hc_d = oulg_clear_on(cl, 0) ? cl->disp[0] : 0.0f;
            float kc_d = oulg_kc_lib_on(cl) ? cl->disp[1] : 0.0f;
            float kc_p = oulg_kc_lib_on(cl) ? cl->kcpool : 0.0f;
            float kc_t = oulg_kc_lib_on(cl) ? cl->kctint : 0.0f;
            float kc_h = oulg_kc_lib_on(cl) ? cl->kchair : 0.0f;
            float kc_w = oulg_kc_lib_on(cl) ? cl->kcwrap : 0.0f;
            if (hc_d > 0.0f || kc_d > 0.0f || kc_p > 0.0f || kc_t > 0.0f || kc_h > 0.0f || kc_w > 0.0f) {
                char ld[4096];
                int n = snprintf(ld, sizeof ld,
                    "mediump vec4 oulg_lens(sampler2D s, highp vec2 uv) {\n"
                    "  mediump vec4 c = oulg_br >= 6.0 ? oulg_body(s, uv) : oulg_bspline(s, uv);\n"
                    "  if (oulg_br < 6.0 && oulg_br >= 0.5) c = mix(c, oulg_body(s, uv), oulg_br / 6.0);\n"
                    "  if (oulg_cl > 0.5 && oulg_t > 0.0) {\n"
                    "    highp float oulg_dp0 = oulg_pf > 0.5 ? %.4f : %.4f;\n"
                    "    if (oulg_dp0 > 0.0) {\n"
                    "      highp vec2 oulg_dv = (oulg_jx * oulg_n.x + oulg_jy * oulg_n.y) * min(oulg_dp0 * 24.0 * oulg_t, 3.75);\n"
                    "      mediump vec3 oulg_fan = c.rgb * vec3(0.0905, 0.2330, 0.0905);\n"
                    "      oulg_fan += clamp(textureLod(s, uv - oulg_dv, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.3629, 0.0581, 0.0014);\n"
                    "      oulg_fan += clamp(textureLod(s, uv - oulg_dv * 0.6667, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.3110, 0.1257, 0.0077);\n"
                    "      oulg_fan += clamp(textureLod(s, uv - oulg_dv * 0.3333, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.1958, 0.1997, 0.0307);\n"
                    "      oulg_fan += clamp(textureLod(s, uv + oulg_dv * 0.3333, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.0307, 0.1997, 0.1958);\n"
                    "      oulg_fan += clamp(textureLod(s, uv + oulg_dv * 0.6667, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.0077, 0.1257, 0.3110);\n"
                    "      oulg_fan += clamp(textureLod(s, uv + oulg_dv, 0.0).rgb, vec3(0.0), vec3(c.a)) * vec3(0.0014, 0.0581, 0.3629);\n"
                    "      c.rgb = clamp(oulg_fan, vec3(0.0), vec3(c.a));\n"
                    "    }\n"
                    "    highp float oulg_kp = oulg_pf > 0.5 ? %.4f : 0.0;\n"
                    "    if (oulg_kp > 0.0 && oulg_dp > 0.0 && oulg_bv > 0.0) {\n"
                    "      highp float oulg_fc = dot(oulg_n, vec2(-0.6, -0.8));\n"
                    "      highp float oulg_sl = exp(-oulg_dp / max(oulg_bv * 0.45, 1.0));\n"
                    "      highp float oulg_pl = max(-oulg_fc, 0.0) * exp(-oulg_dp / max(oulg_bv * 0.55, 1.0));\n"
                    "      mediump float oulg_sh = clamp((oulg_pl + 0.35 * oulg_sl * max(oulg_fc, 0.0) * max(oulg_fc, 0.0)) * oulg_kp, 0.0, 1.0);\n"
                    "      c.rgb = clamp(c.rgb + (vec3(c.a) - c.rgb) * (0.28 * oulg_sh), vec3(0.0), vec3(c.a));\n"
                    "    }\n"
                    "    highp float oulg_kw = oulg_pf > 0.5 ? %.4f : 0.0;\n"
                    "    if (oulg_kw > 0.0 && oulg_dp >= 0.0 && oulg_bv > 0.0) {\n"
                    "      highp vec2 oulg_wv = (oulg_jx * oulg_n.x + oulg_jy * oulg_n.y) * min(oulg_bv * 0.45 * oulg_t, 14.0);\n"
                    "      mediump vec4 oulg_bs = textureLod(s, uv + oulg_wv, 0.0);\n"
                    "      mediump float oulg_wf = clamp(oulg_kw * 0.225 * exp(-oulg_dp / max(oulg_bv * 0.18, 2.0)) * oulg_bs.a, 0.0, 0.45);\n"
                    "      c.rgb = clamp(mix(c.rgb, clamp(oulg_bs.rgb, vec3(0.0), vec3(c.a)), oulg_wf), vec3(0.0), vec3(c.a));\n"
                    "    }\n"
                    "    highp float oulg_kt = oulg_pf > 0.5 ? %.4f : 0.0;\n"
                    "    if (oulg_kt > 0.0 && oulg_dp >= 0.0) {\n"
                    "      highp float oulg_rl = exp(-0.18 * (oulg_dp - 1.2) * (oulg_dp - 1.2));\n"
                    "      mediump float oulg_fc_t = 0.55 + 0.45 * abs(dot(oulg_n, vec2(0.0, 1.0)));\n"
                    "      mediump vec3 oulg_cn = clamp(c.rgb / max(c.a, 1e-4), vec3(0.0), vec3(1.0));\n"
                    "      mediump vec3 oulg_tr = (0.38 * oulg_rl * oulg_fc_t) * (vec3(1.0) + oulg_kt * oulg_cn) * c.a;\n"
                    "      c.rgb = clamp(c.rgb + oulg_tr * (1.0 - c.rgb * 0.5), vec3(0.0), vec3(c.a));\n"
                    "    }\n"
                    "    highp float oulg_kh = oulg_pf > 0.5 ? %.4f : 0.0;\n"
                    "    if (oulg_kh > 0.0 && oulg_dp >= 0.0) {\n"
                    "      highp float oulg_up = min(abs(dot(oulg_n, vec2(0.0, 1.0))), 1.0);\n"
                    "      highp float oulg_sm = 1.0 - pow(max(oulg_up, 1e-4), 1.18);\n"
                    "      highp float oulg_hl = exp(-0.75 * oulg_dp * oulg_dp) * oulg_sm;\n"
                    "      c.rgb *= 1.0 - clamp(oulg_kh * 0.55 * oulg_hl, 0.0, 0.85);\n"
                    "    }\n"
                    "  }\n"
                    "  return oulg_material(c);\n"
                    "}\n", (double) kc_d, (double) hc_d, (double) kc_p, (double) kc_w, (double) kc_t, (double) kc_h);
                if (n <= 0 || (size_t) n >= sizeof ld
                    || !oulg_replace_once(tmp, OULG_TEXT_CAP,
                        "mediump vec4 oulg_lens(sampler2D s, highp vec2 uv) {\n"
                        "  if (oulg_br >= 6.0) return oulg_material(oulg_body(s, uv));\n"
                        "  mediump vec4 c = oulg_bspline(s, uv);\n"
                        "  return oulg_material(oulg_br < 0.5 ? c : mix(c, oulg_body(s, uv), oulg_br / 6.0));\n"
                        "}\n", ld)) return 0;
            }
        }
        if (oulg_kc_lib_on(cl)) { if (!oulg_clear_lens(out, cap, &at, tmp, OULG_TEXT_CAP, cl)) return 0; }
        else if (!oulg_append(out, cap, &at, "%s", tmp)) return 0;
    }
    return 1;
}

static int oulg_lib(char *out, size_t cap, int external, int debug, const struct oulg_profile p[OULG_PROFILES],
                    const struct oulg_clear *cl) {
    char *tmp = malloc(OULG_TEXT_CAP);
    if (!tmp) return 0;
    int ok = oulg_lib_into(out, cap, external, debug, p, cl, tmp);
    free(tmp);
    return ok;
}

// Library capacity: optics 11's fixed 16 KiB while no clear variant, field map or edge diffusion is
// compiled (so the optics-21 text and its limit are unchanged); twice that otherwise
// (sfhook/tools/clear_check.c measures the headroom of every combination). Optics 24: the heads-up
// diffusion is on by default, and oulg_glowd took the plain library to 12.4-12.8 KiB, past the 25 %
// headroom of 16 KiB; the 32 KiB buffer is the one the clear libraries already run with.
static size_t oulg_lib_cap(int debug, const struct oulg_clear *cl, const struct oulg_profile p[OULG_PROFILES]) {
    return oulg_clear_on(cl, 0) || oulg_kc_lib_on(cl) || oulg_shade_on(cl) || debug >= 3 || oulg_ix_on(cl)
            || oulg_diffused(p, 0) || oulg_diffused(p, 1) || oulg_diffused(p, 2) ? 32768 : 16384;
}

// Diagnostic mode 5, the composition probe (docs/clear-glass/HU_ALPHA_PROBE.md). The optics are
// compiled as in production (the library is generated as for mode 0); only the program's final
// colour is replaced, on tagged fragments, by an opaque code a screenshot can read back:
//  - tiles where (floor(x/8) + floor(y/8)) is even: R = (1 - final alpha) x 12.75, G = (1 - paint
//    alpha, outputColor_S0.w) x 12.75, B = (1 - alpha of the region's blurred texture at the
//    sample) x 12.75; 0 means opaque, 1/255 is 0.03 % of transmission, 255 is 7.8 % or more;
//  - odd tiles: the program's 16-bit id (R high byte, G low byte, B = 1), logged by oulg_sf.c as
//    PROBE shader=... id=..., so the drawing program is known.
// The final alpha is what a source-over draw leaves of the backdrop (1 - a): with every term at 0
// this draw transmits nothing; any value names which factor does. Coverage (antialiasing) still
// applies at the outline. Untagged fragments and every other mode are untouched.
#define OULG_DEBUG_PROBE 5
static unsigned oulg_probe_id(const char *src) {
    unsigned h = 2166136261u;
    for (const unsigned char *c = (const unsigned char *) src; *c; c++) { h ^= *c; h *= 16777619u; }
    return (h ^ (h >> 16)) & 0xffffu;
}
static int oulg_probe_line(char *out, size_t cap, const char *src) {
    const char *paint = strstr(src, "outputColor_S0") ? "outputColor_S0.w" : "1.0";
    unsigned id = oulg_probe_id(src);
    int n = snprintf(out, cap,
        "if (oulg_on > 0.0) {\n"
        "  highp vec2 oulg_pt = floor(gl_FragCoord.xy / 8.0);\n"
        "  output_S1 = mod(oulg_pt.x + oulg_pt.y, 2.0) < 0.5\n"
        "    ? vec4(clamp((1.0 - output_S1.a) * 12.75, 0.0, 1.0), clamp((1.0 - %s) * 12.75, 0.0, 1.0),\n"
        "           clamp((1.0 - texture(uTextureSampler_0_S1, oulg_tc).a) * 12.75, 0.0, 1.0), 1.0)\n"
        "    : vec4(%u.0 / 255.0, %u.0 / 255.0, 1.0, 1.0);\n"
        "}\n", paint, id >> 8, id & 0xffu);
    return n > 0 && (size_t) n < cap;
}

// Replaces the sample's coordinates (at sampleAt in src) with oulg_tc and, unless the texture is
// external, its texture() call with oulg_sample(). Frees src.
static char *oulg_route_sample(char *src, size_t sampleAt, size_t coordsLen, int external) {
    char *t = oulg_splice(src, sampleAt, coordsLen, "oulg_tc"); free(src);
    if (!t || external) return t;
    const char *call = strstr(t, "texture(uTextureSampler_0_S1, oulg_tc");
    char *u = call ? oulg_splice(t, (size_t) (call - t), strlen("texture("), "oulg_sample(") : NULL;
    free(t);
    return u;
}

// Image reads a fragment program makes besides the sample the rewrite routes through oulg_sample()
// (texture(uTextureSampler_0_S1, ...)). RenderEngine draws a blur region whose radius is below
// 10 px as mix(original, blurred, radius / 10): a second image child, the unblurred input. The
// FillRRect match counts only the sampler-0 read, so in such a program the blurred child would get
// the lens and the original would still reach the screen at weight 1 - radius / 10, whatever the
// lens blur (docs/clear-glass/HU_RESIDUAL.md). Dither tables, read at sk_FragCoord through a matrix,
// are not images of the backdrop and are not counted. Compile-time only: oulg_sf.c reports a
// rewritten program that has any, so a device log can attest or exclude this composition.
static inline int oulg_extra_images(const char *src) {
    static const char at[] = "texture(uTextureSampler_";
    int n = 0;
    for (const char *p = strstr(src, at); p; p = strstr(p + 1, at)) {
        const char *q = p + strlen(at);
        if (!strncmp(q, "0_S1, ", 6)) continue;
        const char *comma = strchr(q, ',');
        if (!comma) continue;
        const char *c = comma + 1;
        while (*c == ' ') c++;
        const char *fc = strstr(c, "sk_FragCoord"), *end = strchr(c, ';');
        if (!strncmp(c, "mat3x2(umatrix_", 15) && fc && end && fc < end) continue;
        n++;
    }
    return n;
}

static char *oulg_rewrite_fragment_cl(const char *src, int debug, const struct oulg_profile *profiles, const struct oulg_clear *clear) {
    if (!strstr(src, "sk_FragColor") || strstr(src, "oulg_")) return NULL;
    if (oulg_count(src, OULG_FS_DECL_AT) != 1 || oulg_count(src, OULG_FS_SAMPLE) != 1 || oulg_count(src, OULG_FS_FINAL) != 1) return NULL;
    const char *call = strstr(src, OULG_FS_SAMPLE), *mainAt = strstr(src, "void main() {\n");
    const char *final = strstr(src, OULG_FS_FINAL);
    if (!mainAt || call < mainAt || final < call) return NULL;
    char coords[64];
    if (!oulg_ident_after(call + strlen("texture(uTextureSampler_0_S1, "), "vTransformedCoords_", coords, sizeof coords)) return NULL;
    struct oulg_profile p[OULG_PROFILES] = {profiles[0], profiles[1], profiles[2], profiles[3]};
    oulg_fix_params(p);
    struct oulg_clear cl = clear ? *clear : OULG_CLEAR_DEFAULT;
    oulg_fix_clear(&cl);
    oulg_shade_profiles(p, &cl);

    char block[2048];
    int n = snprintf(block, sizeof block,
        // Derivatives first, in uniform control flow.
        "highp vec2 oulg_tc = %s;\n"
        "highp vec2 oulg_tx = dFdx(%s);\n"
        "highp vec2 oulg_ty = dFdy(%s);\n"
        "highp mat2 oulg_j = mat2(dFdx(voulg_vp), dFdy(voulg_vp));\n"
        "mediump float oulg_dbg = 0.0;\n"
        "oulg_on = 0.0;\n"
        "oulg_br = 0.0;\n"
        "oulg_jx = oulg_tx;\n"
        "oulg_jy = oulg_ty;\n"
        "oulg_eo = vec2(0.0);\n"
        "if (voulg_tag.x > 0.0 && abs(determinant(oulg_j)) > 1e-12) {\n"
        "  oulg_on = 1.0;\n"
        "  oulg_dbg = %s;\n"
        // The rect's own pixel axes: q = vp * hs. A shift there is a shift of vp by s / hs, which
        // the inverse Jacobian of vp takes to screen pixels and the texture Jacobian to the texture.
        "  highp vec2 oulg_hs = voulg_tag.zw;\n"
#ifdef OULG_NOWBAR_MOTION
        "  highp vec2 oulg_axes = vec2(voulg_nb_stretch, 1.0);\n"
        "  highp vec2 oulg_q = voulg_vp * oulg_hs / oulg_axes;\n"
        "  highp vec2 oulg_s = (voulg_tag.x == " OULG_QUICK_TOOLS_K " ? "
        "oulg_qt_field(oulg_q, oulg_hs / oulg_axes, abs(voulg_tag.y)) : "
        "oulg_field(oulg_q, oulg_hs / oulg_axes, abs(voulg_tag.y), voulg_tag.x)) * oulg_axes;\n"
#else
        "  highp vec2 oulg_s = oulg_field(voulg_vp * oulg_hs, oulg_hs, voulg_tag.y, voulg_tag.x);\n"
#endif
        "  highp mat2 oulg_ij = inverse(oulg_j);\n"
        "  highp vec2 oulg_ds = oulg_ij * (oulg_s / oulg_hs);\n"
        "  oulg_tc += oulg_tx * oulg_ds.x + oulg_ty * oulg_ds.y;\n"
        "%s"
        // The edge light's offset, from the shifted sample to the outline, the same way.
#ifdef OULG_NOWBAR_MOTION
        "  highp vec2 oulg_de = oulg_ij * (oulg_e * oulg_axes / oulg_hs);\n"
#else
        "  highp vec2 oulg_de = oulg_ij * (oulg_e / oulg_hs);\n"
#endif
        "  oulg_eo = oulg_tx * oulg_de.x + oulg_ty * oulg_de.y;\n"
        "}\n",
        coords, coords, coords, debug == 1 ? "1.0" : "0.0",
        oulg_ix_on(&cl) ? "  oulg_ixd = oulg_tx * oulg_ds.x + oulg_ty * oulg_ds.y;\n" : "");
    if (n <= 0 || (size_t) n >= sizeof block) return NULL;
    int external = strstr(src, "samplerExternalOES uTextureSampler_0_S1") != NULL;
    if (oulg_struct_on(&cl)) {
        const char *sp = oulg_qs_struct_on(&cl) ? OULG_STRUCT_PANEL_VS_QS : OULG_STRUCT_PANEL_VS;
        if ((size_t) n + strlen(sp) + 1 > sizeof block) return NULL;
        strcat(block, sp);
    }
    if (!external && oulg_tonemap_on(&cl)) {
        static const char rg[] = "oulg_rgain = voulg_rgain;\n";
        if (strlen(block) + sizeof rg > sizeof block) return NULL;
        strcat(block, rg);
    }

    // Splice from the end backwards so earlier offsets stay valid.
    // Debug mode paints tagged cards magenta: proof that the tag reached this program.
    char probe[640];
    if (debug == OULG_DEBUG_PROBE && !oulg_probe_line(probe, sizeof probe, src)) return NULL;
    char *s = oulg_splice(src, (size_t) (final - src), 0, debug == OULG_DEBUG_PROBE ? probe
        : "output_S1.rgb = mix(output_S1.rgb, vec3(output_S1.a, 0.0, output_S1.a), oulg_dbg * 0.6);\n");
    if (!s) return NULL;
    char *u = oulg_route_sample(s, (size_t) (call - src) + strlen("texture(uTextureSampler_0_S1, "), strlen(coords), external);
    if (!u) return NULL;
    u = oulg_insert_after(u, 1, "void main() {\n", block);
    int libDebug = debug == OULG_DEBUG_PROBE ? 0 : debug;
    size_t libCap = oulg_lib_cap(libDebug, &cl, p);
    char *lib = malloc(libCap);
    if (!lib || !oulg_lib(lib, libCap, external, libDebug, p, &cl)) { free(lib); free(u); return NULL; }
    const char *fsDecl = oulg_tonemap_on(&cl) ? OULG_FS_DECL "flat in highp float voulg_rgain;\n" : OULG_FS_DECL;
    char *v = oulg_insert_after(u, 1, OULG_FS_DECL_AT, fsDecl);
    char *out = oulg_insert_after(v, 1, fsDecl, lib);
    free(lib);
    return out;
}

#ifdef OULG_NOWBAR_MOTION
// Decode from the uploaded float without changing the precision of Skia's own
// coverage expression. Only the injected block reads the promoted uniform.
static char *oulg_promote_clip_tag(char *src, const char *coverage, const char *name) {
    char uniform[96], alias[144], prefix[96];
    snprintf(uniform, sizeof uniform, "uniform mediump vec2 %s;", name);
    snprintf(alias, sizeof alias, "mediump vec2 oulg_native_coverage = %s;\n", name);
    snprintf(prefix, sizeof prefix, "uniform highp vec2 %s;", name);
    const char *decl = strstr(src, uniform);
    if (!decl) return src;
    size_t start = (size_t)(coverage - src);
    char *p;
    while ((p = strstr(src + start, name))) {
        size_t at = (size_t)(p - src);
        char *next = oulg_splice(src, at, strlen(name), "oulg_native_coverage");
        free(src);
        if (!next) return NULL;
        src = next;
        start = at + strlen("oulg_native_coverage");
    }
    const char *main = strstr(src, "void main() {\n");
    char *with_alias = oulg_splice(src, (size_t)(main - src) + strlen("void main() {\n"), 0, alias);
    free(src);
    if (!with_alias) return NULL;
    decl = strstr(with_alias, uniform);
    char *out = oulg_splice(with_alias, (size_t)(decl - with_alias), strlen(uniform), prefix);
    free(with_alias);
    return out;
}
#endif

// Rounded-rect clip programs (CircularRRectEffect): the radius arrives as uradiusPlusHalf (r + 0.5)
// and the rect inset by it as uinnerRect, in device pixels. The tag bands on r, [0.55, 0.70],
// [0.30, 0.45], [0.05, 0.20] and [0.80, 0.95], are [0.05, 0.20], [0.80, 0.95], [0.55, 0.70] and [0.30, 0.45]
// on the uniform. Same size check, and the same
// library as the FillRRect program: the field, the B-spline and the layered blur, in device pixels
// (the clip is axis-aligned there). Before, this path only shifted the sample, so a card drawn by it
// lost the B-spline and the body blur. Debug mode paints these cyan.
static char *oulg_rewrite_clip_cl(const char *src, int debug, const struct oulg_profile *profiles, const struct oulg_clear *clear) {
    if (!strstr(src, "sk_FragColor") || !strstr(src, "uinnerRect_S") || strstr(src, "oulg_")) return NULL;
    char rect[64], rph[64], coords[64];
    const char *d = strstr(src, "vec4 uinnerRect_S"), *e = strstr(src, "vec2 uradiusPlusHalf_S");
    int ellipse = strstr(src, "uinvRadiiXY") != NULL;
#ifdef OULG_NOWBAR_MOTION
    char inv[64], scale[64];
    if (ellipse) {
        const char *i = strstr(src, "vec2 uinvRadiiXY_S"), *v = strstr(src, "vec2 uscale_S");
        if (!i || !v || !oulg_ident_after(i + 5, "uinvRadiiXY_S", inv, sizeof inv)
                || !oulg_ident_after(v + 5, "uscale_S", scale, sizeof scale)) return NULL;
    }
#else
    if (ellipse) return NULL;
#endif
    if (!d || (!e && !ellipse)) return NULL;
    if (!oulg_ident_after(d + 5, "uinnerRect_S", rect, sizeof rect)) return NULL;
    if (!ellipse && !oulg_ident_after(e + 5, "uradiusPlusHalf_S", rph, sizeof rph)) return NULL;
    if (oulg_count(src, OULG_FS_SAMPLE) != 1 || oulg_count(src, "texture(") != 1) return NULL;
    const char *call = strstr(src, OULG_FS_SAMPLE), *mainAt = strstr(src, "void main() {\n");
    if (!oulg_ident_after(call + strlen("texture(uTextureSampler_0_S1, "), "vTransformedCoords_", coords, sizeof coords)) return NULL;
    const char *fc = strstr(src, "sk_FragCoord = vec4(");
    const char *fcEnd = fc ? strchr(fc, '\n') : NULL;
    const char *final = strstr(src, "sk_FragColor = output_S1");
    if (!mainAt || !fcEnd || fc < mainAt || !final || call < fcEnd || final < call || !strstr(src, "mediump vec4 output_S1 =")) return NULL;
    struct oulg_profile p[OULG_PROFILES] = {profiles[0], profiles[1], profiles[2], profiles[3]};
    oulg_fix_params(p);
    struct oulg_clear cl = clear ? *clear : OULG_CLEAR_DEFAULT;
    oulg_fix_clear(&cl);
    // Clip programs reconstruct geometry in fragment coordinates; they have no FillRRect varying.
    // Leave this variant executable when the FillRRect-only marker is armed.
    cl.qsproof = 0;
    oulg_shade_profiles(p, &cl);
    int flip = strstr(src, "u_skRTFlip") != NULL;
    char block[3584];
    int n;
#ifdef OULG_NOWBAR_MOTION
    if (ellipse) n = snprintf(block, sizeof block,
        "highp vec2 oulg_tc = %s;\n"
        "highp vec2 oulg_dx = dFdx(%s), oulg_dy = dFdy(%s);\n"
        "mediump float oulg_dbg = 0.0;\n"
        "oulg_on = 0.0; oulg_br = 0.0; oulg_jx = oulg_dx; oulg_jy = oulg_dy; oulg_eo = vec2(0.0);\n"
        // This inverts the exact DZIF coverage equation dxy*uscale.y, dot(z*dxy)=1.
        "highp vec2 oulg_r = inversesqrt(max(%s, vec2(1e-12))) / max(float(%s.y), 1e-5);\n"
        "highp vec2 oulg_hs = 0.5 * (%s.zw - %s.xy) + oulg_r;\n"
        "highp float oulg_xstretch = oulg_r.x / max(oulg_r.y, 1e-5);\n"
        "highp float oulg_w = oulg_hs.x / max(oulg_xstretch, 1e-5);\n"
        "highp float oulg_ratio = oulg_r.y / max(oulg_hs.y, 1.0);\n"
        "highp float oulg_nb = " OULG_NOWBAR_CODE("oulg_w", "oulg_hs.y", "oulg_ratio") ";\n"
        "highp float oulg_fixed = " OULG_NOWBAR_FIXED_CODE("oulg_r.y") ";\n"
        "bool oulg_fixed_ok = " OULG_NOWBAR_FIXED_MATCH("oulg_w", "oulg_hs.y", "oulg_r.y", "oulg_fixed") ";\n"
        "if (oulg_fixed_ok) oulg_nb = oulg_fixed;\n"
        "bool oulg_qt = " OULG_QUICK_TOOLS_MATCH("oulg_w", "oulg_hs.y", "oulg_r.y") ";\n"
        "if ((oulg_fixed_ok && oulg_xstretch > 0.5 && oulg_xstretch < 2.0) || "
            "(oulg_xstretch > 0.8 && oulg_xstretch < 1.25 && (oulg_qt || "
            OULG_NOWBAR_MATCH("oulg_w", "oulg_hs.y", "oulg_r.y", "oulg_nb") "))) {\n"
        "  oulg_on = 1.0; oulg_dbg = %s;\n"
        "  highp vec2 axes = vec2(oulg_xstretch, 1.0);\n"
        "  highp vec2 c = 0.5 * (%s.xy + %s.zw);\n"
        "  highp vec2 oulg_q = (sk_FragCoord.xy - c) / axes;\n"
        "  highp vec2 oulg_off = (oulg_qt ? "
             "oulg_qt_field(oulg_q, oulg_hs / axes, " OULG_QUICK_TOOLS_RADIUS("oulg_r.y") ") : "
             "oulg_field(oulg_q, oulg_hs / axes, " OULG_NOWBAR_FIELD_RADIUS_FOR("oulg_hs.y", "oulg_r.y", "oulg_nb")
                ", " OULG_NOWBAR_K("oulg_nb") ")) * axes;\n"
        "  oulg_e *= axes;\n"
        "%s"
        "  oulg_tc += oulg_dx * oulg_off.x + oulg_dy * oulg_off.y;\n"
        "  oulg_eo = oulg_dx * oulg_e.x + oulg_dy * oulg_e.y;\n"
        "}\n",
        coords, coords, coords, inv, scale, rect, rect, debug == 1 ? "(oulg_qt ? 2.0 : 1.0)" : "0.0",
        rect, rect, flip ? "  oulg_off.y *= u_skRTFlip.y;\n  oulg_e.y *= u_skRTFlip.y;\n" : "");
    else
#endif
    n = snprintf(block, sizeof block,
        "highp vec2 oulg_tc = %s;\n"
        "highp vec2 oulg_dx = dFdx(%s);\n"
        "highp vec2 oulg_dy = dFdy(%s);\n"
        "mediump float oulg_dbg = 0.0;\n"
        "oulg_on = 0.0;\n"
        "oulg_br = 0.0;\n"
        "oulg_jx = oulg_dx;\n"
        "oulg_jy = oulg_dy;\n"
        "oulg_eo = vec2(0.0);\n"
#ifdef OULG_NOWBAR_MOTION
        // Keep the established profile decoder at the original coverage precision.
        "mediump float oulg_legacy_rph = %s.x;\n"
        "highp float oulg_rph = float(oulg_legacy_rph);\n"
#else
        "highp float oulg_rph = float(%s.x);\n"
#endif
        "highp float oulg_f = fract(oulg_rph);\n"
        "highp vec2 oulg_full = (%s.zw - %s.xy) + vec2(2.0 * (oulg_rph - 0.5));\n"
        "highp vec2 oulg_d = abs(fract(oulg_full + 0.5) - 0.5);\n"
        "highp float oulg_kp = " OULG_DECODE("oulg_f", "0.04", "0.21", "0.05", "0.79", "0.96", "0.80", "0.54", "0.71", "0.55", "0.29", "0.46", "0.30") ";\n"
#ifdef OULG_NOWBAR_MOTION
        "highp vec2 oulg_hs = 0.5 * oulg_full;\n"
        "highp float oulg_nb_r = oulg_rph - 0.5;\n"
        "highp float oulg_nb_ratio = oulg_nb_r / max(oulg_hs.y, 1.0);\n"
        "highp float oulg_nb = " OULG_NOWBAR_CODE("oulg_hs.x", "oulg_hs.y", "oulg_nb_ratio") ";\n"
        "bool oulg_nb_ok = " OULG_NOWBAR_MATCH("oulg_hs.x", "oulg_hs.y", "oulg_nb_r", "oulg_nb") ";\n"
        "highp float oulg_raw_r = float(%s.x) - 0.5;\n"
        "highp vec2 oulg_fixed_hs = oulg_hs + vec2(oulg_raw_r - oulg_nb_r);\n"
        "highp float oulg_fixed = " OULG_NOWBAR_FIXED_CODE("oulg_raw_r") ";\n"
        "if (" OULG_NOWBAR_FIXED_MATCH("oulg_fixed_hs.x", "oulg_fixed_hs.y", "oulg_raw_r", "oulg_fixed") ") {\n"
        "  oulg_nb_ok = true; oulg_nb = oulg_fixed; oulg_hs = oulg_fixed_hs;\n"
        "}\n"
        "bool oulg_qt = " OULG_QUICK_TOOLS_MATCH("oulg_fixed_hs.x", "oulg_fixed_hs.y", "oulg_raw_r") ";\n"
        "if (oulg_nb_ok) oulg_kp = " OULG_NOWBAR_K("oulg_nb") ";\n"
        "if (oulg_qt) { oulg_kp = " OULG_QUICK_TOOLS_K "; oulg_hs = oulg_fixed_hs; }\n"
        "if (oulg_qt || (oulg_rph > 40.5 && oulg_kp > 0.0 && (oulg_nb_ok || (oulg_d.x < 0.08 && oulg_d.y < 0.08)))) {\n"
#else
        "if (oulg_rph > 40.5 && oulg_kp > 0.0 && oulg_d.x < 0.08 && oulg_d.y < 0.08) {\n"
#endif
        "  oulg_on = 1.0;\n"
        "  oulg_dbg = %s;\n"
        "  highp vec2 oulg_c = 0.5 * (%s.xy + %s.zw);\n"
#ifdef OULG_NOWBAR_MOTION
        "  highp float oulg_field_r = oulg_qt ? " OULG_QUICK_TOOLS_RADIUS("oulg_raw_r") " : oulg_nb_ok ? "
             OULG_NOWBAR_FIELD_RADIUS_FOR("oulg_hs.y", "oulg_raw_r", "oulg_nb") " : oulg_rph - 0.5;\n"
        "  highp vec2 oulg_q = sk_FragCoord.xy - oulg_c;\n"
        "  highp vec2 oulg_off = oulg_qt ? oulg_qt_field(oulg_q, oulg_hs, oulg_field_r) : "
             "oulg_field(oulg_q, oulg_hs, oulg_field_r, oulg_kp);\n"
#else
        "  highp vec2 oulg_off = oulg_field(sk_FragCoord.xy - oulg_c, 0.5 * oulg_full, oulg_rph - 0.5, oulg_kp);\n"
#endif
        // sk_FragCoord.y = a + flip * gl_FragCoord.y, and dFdy is taken along gl_FragCoord.y.
        "%s"
        "  oulg_tc += oulg_dx * oulg_off.x + oulg_dy * oulg_off.y;\n"
        "  oulg_eo = oulg_dx * oulg_e.x + oulg_dy * oulg_e.y;\n"
        "}\n",
        coords, coords, coords, rph, rect, rect,
#ifdef OULG_NOWBAR_MOTION
        rph,
#endif
        debug == 1 ? "1.0" : "0.0", rect, rect,
        flip ? "  oulg_off.y *= u_skRTFlip.y;\n  oulg_e.y *= u_skRTFlip.y;\n" : "");
    if (n <= 0 || (size_t) n >= sizeof block) return NULL;
    // The dialog carrier: r x.75 is rph x.25 here (exact in fp16 below 128).
    if (oulg_ix_on(&cl)
        && !((ellipse || oulg_replace_once(block, sizeof block, "highp float oulg_kp = (",
                                           "highp float oulg_kp = (oulg_f > 0.24 && oulg_f < 0.26) ? 9.0 : ("))
             && oulg_replace_once(block, sizeof block, "  oulg_tc += oulg_dx * oulg_off.x + oulg_dy * oulg_off.y;\n",
                                  "  oulg_tc += oulg_dx * oulg_off.x + oulg_dy * oulg_off.y;\n"
                                  "  oulg_ixd = oulg_dx * oulg_off.x + oulg_dy * oulg_off.y;\n"))) return NULL;
    n = (int) strlen(block);
    if (!ellipse && oulg_struct_on(&cl)) {
        const char *spc = oulg_qs_struct_on(&cl) ? OULG_STRUCT_PANEL_CLIP_QS : OULG_STRUCT_PANEL_CLIP;
        if ((size_t) n + strlen(spc) + 1 > sizeof block) return NULL;
        strcat(block, spc);
    }
    char probe[640];
    if (debug == OULG_DEBUG_PROBE && !oulg_probe_line(probe, sizeof probe, src)) return NULL;
    char *s = oulg_splice(src, (size_t) (final - src), 0, debug == OULG_DEBUG_PROBE ? probe
         : ellipse && debug == 1
        ? "output_S1.rgb = mix(output_S1.rgb, oulg_dbg > 1.0 ? vec3(output_S1.a, output_S1.a, 0.0) : vec3(0.0, output_S1.a, output_S1.a), min(oulg_dbg, 1.0) * 0.6);\n"
        : "output_S1.rgb = mix(output_S1.rgb, vec3(0.0, output_S1.a, output_S1.a), oulg_dbg * 0.6);\n");
    if (!s) return NULL;
    int external = strstr(src, "samplerExternalOES uTextureSampler_0_S1") != NULL;
    char *t = oulg_route_sample(s, (size_t) (call - src) + strlen("texture(uTextureSampler_0_S1, "), strlen(coords), external);
    if (!t) return NULL;
    // The block goes right after the line defining sk_FragCoord, which it reads.
    const char *fc2 = strstr(t, "sk_FragCoord = vec4(");
    const char *fe2 = fc2 ? strchr(fc2, '\n') : NULL;
    char *u = fe2 ? oulg_splice(t, (size_t) (fe2 - t) + 1, 0, block) : NULL;
    size_t coverage_offset = fe2 ? (size_t)(fe2 - t) + 1 + strlen(block) : 0;
    free(t);
    if (!u) return NULL;
#ifdef OULG_NOWBAR_MOTION
    u = oulg_promote_clip_tag(u, u + coverage_offset, ellipse ? scale : rph);
    if (!u) return NULL;
#else
    (void)coverage_offset;
#endif
    int libDebug = debug == OULG_DEBUG_PROBE ? 0 : debug;
    size_t libCap = oulg_lib_cap(libDebug, &cl, p);
    char *lib = malloc(libCap);
    if (!lib || !oulg_lib(lib, libCap, external, libDebug, p, &cl)) { free(lib); free(u); return NULL; }
    char *out = oulg_insert_before(u, 1, "void main() {\n", lib);
    free(lib);
    return out;
}

#endif
