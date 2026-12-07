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
            assertFalse(e.program());
            assertSame(e, MaterialResolver.edge(selected, compat, 0f));
            assertSame(MaterialResolver.HDR, MaterialResolver.edge(selected, compat, 1.5f));
            assertSame(MaterialResolver.PREMULTIPLIED, MaterialResolver.edge(selected, compat, 1f));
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
     * The surface x chroma matrix at the default edge mode (0), for cards whose backdrop the shared
     * program draws (the compositor blur, the shade's panel blur): the approved additive route only
     * on the sRGB shade and pop-ups; the shared premultiplied program in Display P3 (exposure 1), in
     * HDR (the display's gain) and on the lock screen in every colour mode (exposure 1, never HDR:
     * bar 1 keeps the compositor's HDR handling).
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
            Surface surface = MaterialResolver.surface(bar, false, (Boolean) c[1], (Boolean) c[2]);
            assertSame(c[3], surface);
            Edge e = route(bar, surface, chroma);
            boolean keyguard = surface == Surface.KEYGUARD;
            switch (chroma) {
                case SRGB:
                    if (keyguard) assertSame(MaterialResolver.PREMULTIPLIED, e);
                    else {
                        assertEquals(0, e.mode);
                        assertSame(Composition.ADDITIVE, e.composition);
                    }
                    break;
                case P3:
                    assertSame(MaterialResolver.PREMULTIPLIED, e);
                    assertSame(Composition.PREMULTIPLIED_OVER, e.composition);
                    break;
                case HDR:
                    assertSame(keyguard ? MaterialResolver.PREMULTIPLIED : MaterialResolver.HDR, e);
                    break;
            }
            // Locking never changes the route of the shade: same chroma, same edge.
            if (surface == Surface.SHADE) assertSame(e, route(Eligibility.BAR_SHADE, surface, chroma));
        }
        // Pills never take P3 or HDR.
        assertFalse(MaterialResolver.p3Compat(Eligibility.BAR_SHADE, true, true, 9));
        assertEquals(1f, MaterialResolver.hdrRatio(Eligibility.BAR_SHADE, true, 3f), 0f);
    }

    private static Edge route(Integer bar, Surface surface, Chroma chroma) {
        int mode = chroma == Chroma.SRGB ? 7 : 9;
        float display = chroma == Chroma.HDR ? 2f : 1f;
        boolean compat = MaterialResolver.p3Compat(bar, false, true, mode);
        float hdrGain = LiquidGlassShader.hdrEdgeGain(MaterialResolver.hdrRatio(bar, false, display));
        float gain = MaterialResolver.programGain(0, compat, surface == Surface.KEYGUARD, hdrGain);
        return MaterialResolver.edge(0, compat, gain);
    }

    /**
     * The wake defect (device, t=25295804..25296026): the lock screen card went mode 0 (display
     * mode 7) and then mode 3 (mode 9, 222 ms later). Its route no longer depends on the mode.
     */
    @Test public void lockScreenRouteIgnoresTheColourModeSwitch() {
        int bar = Eligibility.BAR_KEYGUARD;
        float before = MaterialResolver.programGain(0, MaterialResolver.p3Compat(bar, false, true, -1), true, 0f);
        float displayOn = MaterialResolver.programGain(0, MaterialResolver.p3Compat(bar, false, true, 7), true, 0f);
        float settled = MaterialResolver.programGain(0, MaterialResolver.p3Compat(bar, false, true, 9), true, 0f);
        assertEquals(1f, before, 0f);
        assertEquals(before, displayOn, 0f);
        assertEquals(before, settled, 0f);
    }

    /** Explicit edgepremul diagnostics keep their SOURCE route outside HDR. */
    @Test public void diagnosticModesKeepTheirRoute() {
        for (int selected = 1; selected <= 4; selected++) {
            assertEquals(0f, MaterialResolver.programGain(selected, true, true, 0f), 0f);
            assertEquals(1.5f, MaterialResolver.programGain(selected, true, true, 1.5f), 0f);
        }
        assertEquals(0f, MaterialResolver.programGain(0, false, false, 0f), 0f);
    }

    /** The physical P3 calibration (1.5x under PLUS) is the exact composition for DEFAULT_UNDER. */
    @Test public void defaultUnderIsTheCalibratedP3Gain() {
        float u = MaterialResolver.DEFAULT_UNDER, e = 0.2f;
        // PLUS with alpha raised to the light: the screen gains 1.5 e (1 - u).
        assertEquals(e, 1.5f * e * (1f - u), 1e-6f);
        float[] out = new float[3];
        float a = MaterialResolver.exactLight(new float[] {e, e, e}, new float[] {u, u, u}, new float[3], 0f, out);
        assertEquals(1.5f * e, out[0], 1e-6f);
        assertEquals(1.5f * e, a, 1e-6f);
    }

    /** Old lensSurface / popupSurface / configSurface, for every input. */
    @Test public void backdropSurfaceIsIdenticalToTheFormerSelectors() {
        for (Integer bar : BARS) for (Boolean exp : TRI) for (Boolean kg : TRI) for (boolean pill : new boolean[] {false, true}) {
            boolean lens = !pill && Eligibility.lens(bar, exp, kg);
            boolean popup = lens && bar != null && bar == Eligibility.BAR_SHADE;
            String config = pill || !popup && lens ? "keyguard" : popup ? "headsup" : "shade";
            Surface s = MaterialResolver.backdropSurface(bar, pill, exp, kg);
            assertEquals(lens, s == Surface.POPUP || s == Surface.KEYGUARD);
            assertEquals(popup, s == Surface.POPUP);
            assertEquals(config, MaterialResolver.configKey(s));
        }
    }

    /** Where the backdrop surface and the optics profile differ: only the two documented cases. */
    @Test public void backdropAndOpticsSurfacesDifferOnlyWhereDocumented() {
        for (Integer bar : BARS) for (Boolean hu : TRI) for (Boolean exp : TRI) {
            // The row's keyguard flag follows the bar on a settled device.
            Boolean kg = bar == null ? null : bar != Eligibility.BAR_SHADE;
            Surface backdrop = MaterialResolver.backdropSurface(bar, false, exp, kg);
            Surface optics = MaterialResolver.surface(bar, false, hu, exp);
            if (backdrop == optics) continue;
            boolean collapsedHeadsUpAtBar2 = bar != null && bar == Eligibility.BAR_SHADE_LOCKED
                    && !Boolean.TRUE.equals(exp) && Boolean.TRUE.equals(hu);
            boolean unknownBar = bar == null;
            assertTrue("bar=" + bar + " hu=" + hu + " exp=" + exp, collapsedHeadsUpAtBar2 || unknownBar);
        }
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
        // The whole light (edge, diffusion, body) is composed exactly, not only the body.
        assertTrue(h.contains("float3 light = (sdr + bodyLight) * cover;"));
        assertTrue(h.contains("float a = absorption * cover;"));
        assertTrue(h.contains("float3 fixedA = (light - under * a) / (1.0 - under);"));
        assertTrue(h.contains("min(light + under * (coverA - a), float3(1.0))"));
        // Exposure 1 reproduces the SDR edge: no far-side shoulder.
        assertTrue(h.contains("float hdrShoulder = hdrLightGain > 1.0 ? 1.0 : 0.0;"));
        assertTrue(h.contains("shoulder * hairGain * decor * hdrShoulder"));
        assertFalse(LiquidGlassShader.REFRACT_SOURCE.contains("bodyUnder"));
    }
}
