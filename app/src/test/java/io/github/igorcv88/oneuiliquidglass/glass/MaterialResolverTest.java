package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.Chroma;
import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.Composition;
import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.Edge;
import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.Surface;
import io.github.igorcv88.oneuiliquidglass.hooks.Eligibility;
import org.junit.Test;

/**
 * The single material resolution (docs/architecture/MATERIAL_RESOLUTION.md): equivalence with the
 * decisions it replaced, the surface x chroma matrix, and the exact body-light composition.
 */
public final class MaterialResolverTest {
    private static final Integer[] BARS = {null, Eligibility.BAR_SHADE, Eligibility.BAR_KEYGUARD,
            Eligibility.BAR_SHADE_LOCKED};
    private static final Boolean[] TRI = {null, Boolean.FALSE, Boolean.TRUE};

    /** The per-site computation GlassDrawable carried until round 5 (edgeUniforms, logs). */
    @Test public void edgeRouteIsIdenticalToTheFormerPerSiteComputation() {
        for (int selected = 0; selected <= 4; selected++) for (boolean compat : new boolean[] {false, true}) {
            int legacy = P3EdgeSelection.effectiveMode(selected, compat);
            Edge e = MaterialResolver.edge(selected, compat);
            assertEquals(legacy, e.mode);
            assertEquals(legacy > 0, e.premulSafe);
            assertEquals(legacy == 3 ? 1.5f : (legacy == 4 ? 1.40f : 1f), e.brightness, 0f);
            assertEquals(legacy >= 2, e.plus);
            assertEquals(legacy >= 2 ? "PLUS" : "SRC_OVER", e.blendName());
            assertFalse(e.hdr);
            assertSame(e, MaterialResolver.edge(selected, compat, false));
            assertSame(MaterialResolver.HDR, MaterialResolver.edge(selected, compat, true));
        }
    }

    /** HeadsUpHooks' applyP3Mode / applyHdrEdge / cardCreate rules, for every input. */
    @Test public void chromaEligibilityIsIdenticalToEligibility() {
        int[] modes = {-1, 0, 7, 9};
        float[] ratios = {Float.NaN, 1f, 1.01f, 1.5f, 4f};
        for (Integer bar : BARS) for (boolean pill : new boolean[] {false, true}) {
            for (boolean on : new boolean[] {false, true}) for (int mode : modes)
                assertEquals(P3EdgeSelection.eligible(Eligibility.p3Notification(bar, pill), on, mode),
                        MaterialResolver.p3Compat(bar, pill, on, mode));
            for (float r : ratios) {
                boolean legacy = Eligibility.hdrEdge(bar, pill) && Float.isFinite(r) && r > 1.01f;
                assertEquals(legacy ? r : 1f, MaterialResolver.hdrRatio(bar, pill, r), 0f);
            }
        }
    }

    /** One surface per card; the keyguard profile is exactly the KEYGUARD surface. */
    @Test public void surfaceFollowsTheKeyguardOpticsRule() {
        for (Integer bar : BARS) for (Boolean hu : TRI) for (Boolean exp : TRI) {
            Surface s = MaterialResolver.surface(bar, false, hu, exp);
            assertEquals(Eligibility.keyguardOptics(bar, hu, exp), s == Surface.KEYGUARD);
            assertSame(Surface.PILL, MaterialResolver.surface(bar, true, hu, exp));
        }
        // The shade is one surface, locked or not.
        assertSame(Surface.SHADE, MaterialResolver.surface(Eligibility.BAR_SHADE, false, false, true));
        assertSame(Surface.SHADE, MaterialResolver.surface(Eligibility.BAR_SHADE_LOCKED, false, false, true));
        // SHADE_OPEN fires on the idle keyguard (shadeExpanded true at bar 1): still the lock screen.
        assertSame(Surface.KEYGUARD, MaterialResolver.surface(Eligibility.BAR_KEYGUARD, false, false, true));
        assertSame(Surface.POPUP, MaterialResolver.surface(Eligibility.BAR_SHADE, false, true, false));
    }

    @Test public void chromaIsOneDecision() {
        assertSame(Chroma.SRGB, MaterialResolver.chroma(7, 1f));
        assertSame(Chroma.SRGB, MaterialResolver.chroma(-1, 1f));
        assertSame(Chroma.P3, MaterialResolver.chroma(9, 1f));
        assertSame(Chroma.HDR, MaterialResolver.chroma(9, 2f));
        assertSame(Chroma.HDR, MaterialResolver.chroma(7, 2f));
        assertSame(Chroma.SRGB, MaterialResolver.chroma(7, Float.NaN));
    }

    /**
     * The surface x chroma matrix at the default edge mode (0): what each card draws. The sRGB
     * route everywhere in sRGB; P3 compat mode 3 on every notification surface in P3; the HDR
     * program where the shade's HDR edge applies (shade, locked or not, and pop-ups over apps),
     * never on the bare lock screen (the compositor's light) nor on pills.
     */
    @Test public void surfaceByChromaMatrix() {
        Object[][] cases = {
                // bar, headsUp, expanded, surface
                {Eligibility.BAR_SHADE, true, false, Surface.POPUP},
                {Eligibility.BAR_KEYGUARD, false, true, Surface.KEYGUARD},
                {Eligibility.BAR_SHADE, false, true, Surface.SHADE},
                {Eligibility.BAR_SHADE_LOCKED, false, true, Surface.SHADE},
        };
        for (Object[] c : cases) for (Chroma chroma : Chroma.values()) {
            Integer bar = (Integer) c[0];
            assertSame(c[3], MaterialResolver.surface(bar, false, (Boolean) c[1], (Boolean) c[2]));
            int mode = chroma == Chroma.SRGB ? 7 : 9;
            float display = chroma == Chroma.HDR ? 2f : 1f;
            boolean compat = MaterialResolver.p3Compat(bar, false, true, mode);
            float ratio = MaterialResolver.hdrRatio(bar, false, display);
            boolean hdrDrawn = LiquidGlassShader.hdrEdgeGain(ratio) > 0f; // shared blur backdrops
            Edge e = MaterialResolver.edge(0, compat, hdrDrawn);
            boolean bareLock = bar == Eligibility.BAR_KEYGUARD;
            switch (chroma) {
                case SRGB:
                    assertEquals(0, e.mode);
                    assertSame(Composition.ADDITIVE, e.composition);
                    break;
                case P3:
                    assertEquals(3, e.mode);
                    assertSame(Composition.PREMULTIPLIED_PLUS, e.composition);
                    break;
                case HDR:
                    if (bareLock) {
                        assertEquals(3, e.mode);
                    } else {
                        assertSame(MaterialResolver.HDR, e);
                        assertSame(Composition.PREMULTIPLIED_OVER, e.composition);
                    }
                    break;
            }
            // Locking never changes the route of the shade: same chroma, same edge.
            if (c[3] == Surface.SHADE) {
                assertSame(e, MaterialResolver.edge(0,
                        MaterialResolver.p3Compat(Eligibility.BAR_SHADE, false, true, mode),
                        LiquidGlassShader.hdrEdgeGain(MaterialResolver.hdrRatio(Eligibility.BAR_SHADE, false, display)) > 0f));
            }
        }
        // Pills never take P3 or HDR.
        assertFalse(MaterialResolver.p3Compat(Eligibility.BAR_SHADE, true, true, 9));
        assertEquals(1f, MaterialResolver.hdrRatio(Eligibility.BAR_SHADE, true, 3f), 0f);
    }

    @Test public void bodyUnderFollowsTheCompositionLaw() {
        float[] backdrop = {0.6f, 0.62f, 0.64f}, body = {0.4f, 0.41f, 0.42f}, out = new float[3];
        MaterialResolver.bodyUnder(MaterialResolver.edge(0, false), backdrop, body, out);
        assertEquals(0f, out[0] + out[1] + out[2], 0f);
        MaterialResolver.bodyUnder(MaterialResolver.edge(0, true), backdrop, body, out);
        assertEquals(0.62f, out[1], 0f);
        MaterialResolver.bodyUnder(MaterialResolver.edge(1, false), backdrop, body, out);
        assertEquals(0.41f, out[1], 0f);
        MaterialResolver.bodyUnder(MaterialResolver.HDR, backdrop, body, out);
        assertEquals(0.42f, out[2], 0f);
        MaterialResolver.bodyUnder(MaterialResolver.HDR, backdrop, new float[] {Float.NaN, 0f, 0f}, out);
        assertEquals(0f, out[0], 0f);
    }

    /**
     * Screen = rgb + U (1 - A). The premultiplied routes must gain exactly the light the additive
     * route adds (L) over the same under colour, keep rgb <= alpha, and change nothing without light.
     */
    @Test public void premultipliedRoutesAddExactlyTheSrgbLight() {
        float[] us = {0f, 0.2f, 0.489f, 0.631f, 0.9f};
        float[] ls = {0f, 0.0068f, 0.043f, 0.12f};
        float[] as = {0f, 0.05f, 0.3f};
        for (float u0 : us) for (float l0 : ls) for (float a : as) for (float e0 : new float[] {0f, 0.5f}) {
            float[] under = {u0, Math.min(0.95f, u0 + 0.05f), Math.max(0f, u0 - 0.1f)};
            float[] light = {l0, l0 * 0.8f, l0 * 1.1f};
            float[] edge = {Math.min(a, e0), Math.min(a, e0 * 0.5f), 0f}; // premultiplied: E <= a
            float[] out = new float[3];
            float alpha = MaterialResolver.exactLight(light, under, edge, a, out);
            if (l0 == 0f) {
                assertEquals(a, alpha, 0f);
                for (int i = 0; i < 3; i++) assertEquals(0f, out[i], 0f);
                continue;
            }
            assertTrue(alpha >= a);
            if (alpha >= 1f) continue; // saturated: no exact equivalence possible
            for (int i = 0; i < 3; i++) {
                float withLight = edge[i] + out[i] + under[i] * (1f - alpha);
                float reference = edge[i] + light[i] + under[i] * (1f - a);
                assertEquals(reference, withLight, 1e-5f);
                assertTrue(edge[i] + out[i] <= alpha + 1e-5f);
            }
        }
    }

    /** Round 4's covered light lost B L of the light: the measured gen 9/10 case lifts again. */
    @Test public void roundFourAttenuationIsRemoved() {
        float u = 0.631f, l = 0.007f;
        float[] out = new float[3];
        float a = MaterialResolver.exactLight(new float[] {l, l, l}, new float[] {u, u, u}, new float[3], 0f, out);
        float before = l * (1f - u);
        float now = out[0] + u * (1f - a) - u;
        assertEquals(l, now, 1e-6f);
        assertNotEquals(before, now, 1e-4f);
    }

    @Test public void shadersCarryTheExactComposition() {
        String s = LiquidGlassShader.SOURCE;
        assertTrue(s.contains("uniform float3 bodyUnder;"));
        assertTrue(s.contains("float3 fixedA = (float3(optics.rgb) + light - under * a) / (1.0 - under);"));
        assertTrue(s.contains("optics.rgb = half3(min(float3(optics.rgb) + light + under * (coverA - a), float3(1.0)));"));
        // The approved sRGB route (mode 0) keeps its exact line.
        assertTrue(s.contains("optics.rgb = min(optics.rgb + half3(bodyLight) * half(cover), half3(1.0));"));
        String h = LiquidGlassShader.HDR_EDGE_SOURCE;
        assertTrue(h.contains("uniform float3 bodyUnder;"));
        assertTrue(h.contains("float3 fixedA = (light - under * a) / (1.0 - under);"));
        assertTrue(h.contains("light = light + under * (coverA - a);"));
        assertFalse(LiquidGlassShader.REFRACT_SOURCE.contains("bodyUnder"));
    }
}
