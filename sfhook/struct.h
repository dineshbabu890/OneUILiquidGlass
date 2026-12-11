// PR 235 R5: structure suppression on the unlocked shade's blur (panel and refracting cards).
// Included by refract.h; nothing here is emitted unless debug.oulg.sf.srstruct > 0, so with it at 0
// every generated program is byte for byte the optics-29 text.
//
// Problem (R4/R5 device frames): at the approved panel radius (34 px) small text is already gone, but
// a large high-contrast structure behind the shade (a 15:46 clock in an app, slanted bars) stays
// recognisable, in the panel between the cards and inside the cards. A larger global radius removes it
// only by spreading every colour of the backdrop (docs/shade-blur-feasibility-r4.md, section 2).
//
// Operator (R5e; host model: tools/shade_card_struct_sim.py `operate`), on RenderEngine's blurred texture
// at the panel's radius, the only image a region program receives:
//  - a broad local luma mean m: the pixel and N point-symmetric taps on three rings (reach / 2, reach,
//    2 x reach, weights 1, 1/2, 1/4; screen px through the texture Jacobian oulg_jx / oulg_jy);
//  - w = k smoothstep(0, lo, |l0 - m| / (m + 0.06)): the full strength k wherever the pixel differs from
//    its context by more than the relative contrast lo, falling to 0 only on a uniform area or a smooth
//    gradient (where the symmetric mean equals the pixel and nothing would move anyway);
//  - the pixel's luma moves toward m by w; the same offset is added to R, G and B (bounded by 0 and the
//    alpha), so the chroma the blur left is kept and no colour is carried from one place to another.
// R5c/R5d weighted the move by the local deviation d of the taps instead. Over the core of a structure
// larger than the rings (a clock numeral after the native blur) every tap saw the same luma, so d, w
// and m - l0 were ~0: the core kept its full brightness while the flanks, where d peaks, were pulled
// to the mean, a bright sharp centre inside a spread rim (R5d device verdict: "pérola"). With w set
// by the pixel's own contrast to a context twice as wide, the core and the flanks are attenuated by the
// same factor: the structure keeps its shape and loses contrast, a heavier blur of the luma alone.
// A mix of positive-weight low-passes cannot create a new extremum; it cannot erase a uniform object
// much larger than 2 x reach either (its core sees itself in every tap): that limit is documented.
// Reads: 1 + N per covered pixel (12 by default: 13 against the native 1, the disc path's 36).
//
// Where it runs:
//  - refracting shade cards (profile 2, native path, shaderefract 1 + srfilter 0): in oulg_shade, right
//    after the read at the refracted coordinate, before the rim and the dim gain;
//  - the shade panel: the module tags the panel's own blur (its SemBlurInfo background corner radius)
//    with OULG_STRUCT_PANEL_R only in the unlocked notification shade with Quick Settings collapsed. A
//    draw of that program whose rounded rect has exactly that corner radius, whole-pixel sides and no
//    profile tag sets oulg_sp; oulg_sample's untagged branch then applies the same operator. Profiles
//    0-3 and every untagged draw (QS included) keep the plain texture() read.
//  Both read the same blurred texture (the card regions run at the panel's radius), so at an equal
//  screen position the two compute the same value: the cards continue the panel.
#ifndef OULG_STRUCT_H
#define OULG_STRUCT_H

// The panel's tag: a corner radius no card uses (fraction 0.25 lies between profile 2's band, which
// ends at 0.21, and profile 1's, from 0.29); exact in fp16 (1/32 steps between 32 and 64 px), and so
// its clip uniform r + 0.5 = 44.75.
#define OULG_STRUCT_PANEL_R 44.25
#define OULG_STRUCT_QS_R 46.25
#define OULG_STRUCT_GLOBAL "highp float oulg_sp = 0.0;\n"
// The panel decode, appended to main()'s block of each program family (oulg_on: no card tag).
#define OULG_STRUCT_PANEL_VS \
    "oulg_sp = oulg_on < 0.5 && abs(voulg_tag.y - 44.25) < 0.03" \
    " && all(lessThan(abs(fract(voulg_tag.zw * 2.0 + 0.5) - 0.5), vec2(0.02))) ? 1.0 : 0.0;\n"
#define OULG_STRUCT_PANEL_VS_QS \
    "oulg_sp = oulg_on < 0.5 && (abs(voulg_tag.y - 44.25) < 0.03 || abs(voulg_tag.y - 46.25) < 0.03)" \
    " && all(lessThan(abs(fract(voulg_tag.zw * 2.0 + 0.5) - 0.5), vec2(0.02))) ? 1.0 : 0.0;\n"
#define OULG_STRUCT_PANEL_CLIP \
    "oulg_sp = oulg_on < 0.5 && abs(oulg_rph - 44.75) < 0.03 && oulg_d.x < 0.02 && oulg_d.y < 0.02 ? 1.0 : 0.0;\n"
#define OULG_STRUCT_PANEL_CLIP_QS \
    "oulg_sp = oulg_on < 0.5 && (abs(oulg_rph - 44.75) < 0.03 || abs(oulg_rph - 46.75) < 0.03) && oulg_d.x < 0.02 && oulg_d.y < 0.02 ? 1.0 : 0.0;\n"
#define OULG_STRUCT_READ_AT "  mediump vec4 c = textureLod(s, uv, 0.0);\n"
#define OULG_STRUCT_READ_TO "  mediump vec4 c = textureLod(s, uv, 0.0);\n  c = oulg_struct(s, uv, c);\n"
#define OULG_STRUCT_SAMPLE_AT ": texture(s, uv);\n"
#define OULG_STRUCT_SAMPLE_TO ": (oulg_sp > 0.5 ? oulg_struct(s, uv, texture(s, uv)) : texture(s, uv));\n"
#define OULG_STRUCT_SAMPLE_BIAS_AT ": texture(s, uv, bias);\n"
#define OULG_STRUCT_SAMPLE_BIAS_TO ": (oulg_sp > 0.5 ? oulg_struct(s, uv, texture(s, uv, bias)) : texture(s, uv, bias));\n"

struct oulg_clear;
static int oulg_append(char *out, size_t cap, size_t *at, const char *fmt, ...) __attribute__((format(printf, 4, 5)));

// R5c: point-symmetric taps. R5b's Vogel disc (one tap per (i + 0.5) / N area step at the golden angle, the centre
// excluded) was a one-sided, sparse sample: with 4 taps at 64 px over RenderEngine's 40 px blur (sigma
// ~24 px) the local mean m was the average of 4 shifted copies of the structure and the deviation d an
// estimate from 4 values, so where a clock crossed the disc the operator pulled each pixel toward a
// different mixture of displaced digits: dark holes, bright blotches and duplicate contours, which the
// card's field then magnifies (tools/shade_card_struct_sim.py reproduces them; the device frames of R5b
// show them inside the card over the 15:46 clock). Now:
//  - point-symmetric pairs (a tap at +o has its mirror at -o): the mean is a zero-phase low-pass, it
//    never moves a structure, it only spreads it symmetrically;
//  - two rings, half the pairs at reach / 2 with weight 1 and half at reach with weight 1/2, a coarse
//    Gaussian-like falloff, and the centre (the read the caller already made) in the statistics with
//    weight 1: m is a weighted low-pass of the texture around the pixel, smooth in position.
// Rows {x, y, weight} on the unit reach; generated (tools/shade_card_struct_sim.py design_rings), so the
// library needs no libm. Reads stay 1 + N (the centre is the caller's read).
// R5e: three rings (reach / 2, reach, 2 x reach) with pairs split 1/1/0 (4 taps), 1/1/1 (6), 2/1/1 (8),
// 2/2/2 (12) and weights 1, 1/2, 1/4: the outer ring gives the context of a structure wider than the
// R5c rings, the inner ones keep the mean smooth in position.
static const double OULG_STRUCT_RING4[4][3] = {{0.353553, 0.353553, 1.0}, {-0.353553, -0.353553, 1.0}, {-0.258819, 0.965926, 0.5}, {0.258819, -0.965926, 0.5}};
static const double OULG_STRUCT_RING6[6][3] = {{0.353553, 0.353553, 1.0}, {-0.353553, -0.353553, 1.0}, {-0.258819, 0.965926, 0.5}, {0.258819, -0.965926, 0.5}, {-1.931852, 0.517638, 0.25}, {1.931852, -0.517638, 0.25}};
static const double OULG_STRUCT_RING8[8][3] = {{0.461940, 0.191342, 1.0}, {-0.461940, -0.191342, 1.0}, {-0.191342, 0.461940, 1.0}, {0.191342, -0.461940, 1.0}, {-0.258819, 0.965926, 0.5}, {0.258819, -0.965926, 0.5}, {-1.931852, 0.517638, 0.25}, {1.931852, -0.517638, 0.25}};
static const double OULG_STRUCT_RING12[12][3] = {{0.461940, 0.191342, 1.0}, {-0.461940, -0.191342, 1.0}, {-0.191342, 0.461940, 1.0}, {0.191342, -0.461940, 1.0}, {0.608761, 0.793353, 0.5}, {-0.608761, -0.793353, 0.5}, {-0.793353, 0.608761, 0.5}, {0.793353, -0.608761, 0.5}, {0.261052, 1.982890, 0.25}, {-0.261052, -1.982890, 0.25}, {-1.982890, 0.261052, 0.25}, {1.982890, -0.261052, 0.25}};
// The centre's weight in m.
#define OULG_STRUCT_CENTRE_W 1.0
static int oulg_struct_taps_ok(int n) { return n == 4 || n == 6 || n == 8 || n == 12; }

// Out of range: the defaults (off, 96 px, 0.08, 12 taps; R5e). The operator needs the refracting native
// path (shaderefract 1, srfilter 0): elsewhere the cards would show the panel blur without it and
// break the continuity, so it is not emitted.
static void oulg_fix_struct(struct oulg_clear *c) {
    c->sstruct = oulg_in(c->sstruct, 0.0f, 1.0f, 0.0f);
    c->sreach = oulg_in(c->sreach, 16.0f, 96.0f, 96.0f);
    c->slo = oulg_in(c->slo, 0.02f, 0.30f, 0.08f);
    if (!oulg_struct_taps_ok(c->staps)) c->staps = 12;
    if (c->smode != 1 || c->sfilter != 0) c->sstruct = 0.0f;
    if (c->stdiag != 1 || c->sstruct <= 0.0f) c->stdiag = 0;
    if (c->qsst != 1 || c->sstruct <= 0.0f) c->qsst = 0;
}

static inline int oulg_struct_on(const struct oulg_clear *c) { return c && c->sstruct > 0.0f; }
static inline int oulg_qs_struct_on(const struct oulg_clear *c) { return oulg_struct_on(c) && c->qsst == 1; }
static inline int oulg_struct_reads(const struct oulg_clear *c) { return oulg_struct_on(c) ? 1 + c->staps : 1; }

// The operator: N unrolled taps at compile-time offsets (no per-pixel trigonometry, no loop).
static int oulg_struct_text(char *out, size_t cap, size_t *at, const struct oulg_clear *c) {
    if (!oulg_append(out, cap, at,
            "mediump float oulg_sl(mediump vec4 t) { return dot(t.rgb, vec3(0.2126, 0.7152, 0.0722)) / max(t.a, 1e-3); }\n"
            "mediump vec4 oulg_struct(sampler2D s, highp vec2 uv, mediump vec4 c) {\n"
            "  mediump float l0 = oulg_sl(c), l;\n"
            "  mediump float m = %.4f * l0;\n", OULG_STRUCT_CENTRE_W)) return 0;
    double total = OULG_STRUCT_CENTRE_W;
    for (int i = 0; i < c->staps; i++) {
        const double *u = c->staps == 4 ? OULG_STRUCT_RING4[i] : c->staps == 6 ? OULG_STRUCT_RING6[i]
                        : c->staps == 12 ? OULG_STRUCT_RING12[i] : OULG_STRUCT_RING8[i];
        total += u[2];
        if (!oulg_append(out, cap, at,
                "  l = oulg_sl(textureLod(s, uv + oulg_jx * %.3f + oulg_jy * %.3f, 0.0)); m += %.4f * l;\n",
                c->sreach * u[0], c->sreach * u[1], u[2])) return 0;
    }
    double inv = 1.0 / total;
    if (!oulg_append(out, cap, at,
            "  m *= %.6f;\n"
            "  mediump float w = %.4f * smoothstep(0.0, %.4f, abs(l0 - m) / (m + 0.06));\n"
            "  c.rgb = clamp(c.rgb + (m - l0) * w * c.a, vec3(0.0), vec3(c.a));\n",
            inv, (double) c->sstruct, (double) c->slo)) return 0;
    // Diagnostic (srstructdiag 1): red = w / k (where the operator acts), blue = the panel decode.
    if (c->stdiag == 1 && !oulg_append(out, cap, at, "  return vec4(mix(c.rgb, vec3(w / %.4f, 0.0, oulg_sp) * c.a, 0.6), c.a);\n",
                                       (double) c->sstruct)) return 0;
    return oulg_append(out, cap, at, "%s", "  return c;\n}\n");
}

// Card side: the read of oulg_shade (native or rim body, just appended at out + from) goes through
// the operator first.
static int oulg_struct_patch_shade(char *out, size_t cap, size_t *at, size_t from) {
    char *p = strstr(out + from, OULG_STRUCT_READ_AT);
    if (!p || strstr(p + 1, OULG_STRUCT_READ_AT)) return 0;
    size_t add = strlen(OULG_STRUCT_READ_TO) - strlen(OULG_STRUCT_READ_AT);
    if (*at + add + 1 > cap) return 0;
    size_t tail = *at - (size_t) (p - out) - strlen(OULG_STRUCT_READ_AT);
    memmove(p + strlen(OULG_STRUCT_READ_TO), p + strlen(OULG_STRUCT_READ_AT), tail + 1);
    memcpy(p, OULG_STRUCT_READ_TO, strlen(OULG_STRUCT_READ_TO));
    *at += add;
    return 1;
}

#endif
