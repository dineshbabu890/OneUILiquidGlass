// Host check for WP2 (PR239): the crossfade diagnostic state (xfade_diag.h) and the equivalence of
// the single-image emulation (c * k, src-over) with RenderEngine's two-image crossfade
// (vec4(mix(original, blurred, k).rgb, 1) * paint alpha, src-over) for k 0..1 and paint alpha 0..1.
#include <assert.h>
#include <math.h>
#include <stdio.h>
#include "../xfade_diag.h"

static float srcover(float src, float src_a, float dst) { return src + dst * (1.0f - src_a); }

static void equivalence(void) {
    const float ks[] = { 0.0f, 0.25f, 0.5f, 0.6f, 0.75f, 0.8f, 1.0f };
    const float alphas[] = { 0.0f, 0.3f, 0.7f, 1.0f };
    float worst = 0.0f;
    for (unsigned i = 0; i < sizeof ks / sizeof ks[0]; i++)
        for (unsigned j = 0; j < sizeof alphas / sizeof alphas[0]; j++)
            for (int o = 0; o <= 8; o++)
                for (int b = 0; b <= 8; b++) {
                    float k = ks[i], a = alphas[j], orig = o / 8.0f, blur = b / 8.0f;
                    // Two-image route: mixed colour, alpha 1, times paint alpha, over the original.
                    float mixed = orig + (blur - orig) * k;
                    float two = srcover(mixed * a, a, orig);
                    // Single-image route: c = blurred * a (opaque blurred backdrop), emulated as c * k.
                    float one = srcover(blur * a * k, a * k, orig);
                    float d = fabsf(two - one);
                    if (d > worst) worst = d;
                }
    assert(worst < 1e-6f);
    // A translucent blurred texel (alpha < 1) is the one case the two routes can differ: the
    // emulation keeps the texel's own coverage. Bounded and reported, never hidden.
    float k = 0.8f, bt = 0.5f, rgb = 0.4f * bt, orig = 0.9f;
    float two = srcover(orig + (rgb / bt - orig) * k, 1.0f, orig);
    float one = srcover(rgb * k, bt * k, orig);
    printf("xfade_diag: translucent texel (a=0.5) deviation %.4f (documented limitation)\n", fabsf(two - one));
}

static void diagnostic(void) {
    struct xfd_state s;
    xfd_init(&s);
    // Unknown program, no location: nothing tracked.
    xfd_bind(&s, 7);
    assert(s.current == -1);
    assert(!xfd_uniform(&s, 3, 0.8f, 0));
    // Attach + link: generation 1 with the mix location.
    assert(xfd_attach(&s, 7) == 0);
    assert(xfd_attach(&s, 7) == 0);
    xfd_linked(&s, 7, 3);
    assert(s.p[0].gen == 1 && s.p[0].loc == 3);
    xfd_bind(&s, 7);
    assert(s.current == 0);
    // Other uniforms of the program are ignored; the first mix value is logged.
    assert(!xfd_uniform(&s, 4, 0.5f, 10));
    assert(xfd_uniform(&s, 3, 0.8f, 10));
    // Same value: counted, not logged; a real change: logged.
    assert(!xfd_uniform(&s, 3, 0.8015f, 11));
    assert(xfd_uniform(&s, 3, 0.6f, 12));
    assert(s.p[0].draws == 3 && fabsf(s.p[0].kmin - 0.6f) < 1e-6f && fabsf(s.p[0].kmax - 0.8015f) < 1e-6f);
    // Relink of a reused id: new generation, new location, the first value is logged again.
    xfd_linked(&s, 7, 5);
    assert(s.p[0].gen == 2);
    xfd_bind(&s, 7);
    assert(!xfd_uniform(&s, 3, 0.6f, 20));
    assert(xfd_uniform(&s, 5, 0.6f, 20));
    // Binding a non-crossfade program stops tracking.
    xfd_bind(&s, 9);
    assert(!xfd_uniform(&s, 5, 0.3f, 21));
    // Line budget: at most XFD_LINES_PER_S lines per second, the rest dropped (counted).
    xfd_bind(&s, 7);
    int lines = 0;
    for (int i = 0; i < 100; i++) lines += xfd_uniform(&s, 5, 0.01f * (float) i, 2000 + i);
    assert(lines == XFD_LINES_PER_S && s.dropped == 100u - XFD_LINES_PER_S);
    // Summary: due after a second with draws, then reset.
    assert(xfd_summary_due(&s, 2500));
    xfd_summary_reset(&s, 2500);
    assert(!xfd_summary_due(&s, 2600));
    assert(s.p[0].draws == 0 && s.dropped == 0);
    // Table is bounded.
    for (unsigned id = 100; id < 100 + 2 * XFD_PROGRAMS; id++) xfd_attach(&s, id);
    assert(s.count == XFD_PROGRAMS);
    // Skia's generated names for RenderEngine's mixFactor.
    assert(xfd_is_mix_name("umixFactor_S1"));
    assert(xfd_is_mix_name("mixFactor"));
    assert(!xfd_is_mix_name("uinvRadiiXY_S1"));
    assert(!xfd_is_mix_name("ublurSize"));
}

int main(void) {
    equivalence();
    diagnostic();
    printf("xfade_diag: crossfade equivalence (k 0..1, alpha 0..1) + uniform tracking PASS\n");
    return 0;
}
