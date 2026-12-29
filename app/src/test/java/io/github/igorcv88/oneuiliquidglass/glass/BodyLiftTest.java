package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * BodyLift against sf.kclift's transform over synthetic blurred backdrops (dark, light, coloured,
 * heterogeneous), with the window's real composition out = rgb + (1 - alpha) * blur.
 */
public final class BodyLiftTest {
    private static float[] d(float[] body, float k, boolean lightText, float cap) {
        float[] out = new float[3];
        BodyLift.delta(body, k, lightText, cap, out);
        return out;
    }

    @Test public void zeroIsExactlyTheApprovedMaterial() {
        float[] z = d(new float[] {0.3f, 0.4f, 0.5f}, 0f, false, 1f);
        assertEquals(0f, z[0], 0f); assertEquals(0f, z[1], 0f); assertEquals(0f, z[2], 0f);
        z = d(new float[] {0.3f, Float.NaN, 0.5f}, 1f, false, 1f);
        assertEquals(0f, z[0] + z[1] + z[2], 0f);
        z = d(null, 1f, false, 1f);
        assertEquals(0f, z[0] + z[1] + z[2], 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectBodyLift(true, false, false, true, 0f), 0f);
        assertEquals("0.25", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("shadebodylift").defaultValue);
    }

    @Test public void blackAndWhiteStayAndMidTonesRiseMonotonically() {
        for (float k = 0.05f; k <= 2f; k += 0.05f) {
            assertEquals(0f, d(new float[] {0f, 0f, 0f}, k, false, 1f)[0], 0f);
            assertEquals(0f, d(new float[] {1f, 1f, 1f}, k, false, 1f)[0], 0f);
        }
        float[] mid = {0.25f, 0.25f, 0.25f};
        float previous = 0f;
        for (float k = 0.05f; k <= 2.0001f; k += 0.05f) {
            float v = d(mid, k, false, 1f)[0];
            assertTrue("monotonic in lift at " + k, v > previous);
            previous = v;
        }
        // Equal to sf.kclift's own curve on the mean: 1 - (1 - 0.25)^(1 + k) - 0.25.
        assertEquals((float) (1 - Math.pow(0.75, 1.5) - 0.25), d(mid, 0.5f, false, 1f)[0], 1e-6f);
        // Over 0..1 the result never decreases and never passes white.
        float last = -1f;
        for (float c = 0f; c <= 1f; c += 0.01f) {
            float out = c + d(new float[] {c, c, c}, 1f, false, 1f)[0];
            assertTrue(out >= last - 1e-6f && out <= 1f + 1e-6f);
            last = out;
        }
    }

    @Test public void eachChannelMovesAsTheCompositorWouldMoveIt() {
        float[] blue = {0.10f, 0.20f, 0.70f};
        float[] delta = d(blue, 0.5f, false, 1f);
        for (int i = 0; i < 3; i++) assertEquals(BodyLift.lift(blue[i], 0.5f) - blue[i], delta[i], 1e-6f);
        assertTrue(delta[2] > delta[0]);
    }

    @Test public void bodyIsTheBackdropUnderTheDrawnVeilAndFill() {
        float[] out = new float[3];
        BodyLift.body(new float[] {0.5f, 0.5f, 0.5f}, new int[] {0x40000000, 0}, out);
        assertEquals(0.5f * (1f - 64f / 255f), out[0], 1e-6f);
        BodyLift.body(new float[] {0.2f, 0.3f, 0.4f}, new int[] {0, 0}, out);
        assertEquals(0.3f, out[1], 0f);
    }

    /**
     * Synthetic smooth backdrops (a blur): the additive term keeps the structure's amplitude exactly
     * (alpha and the veil unchanged), and its mean matches sf.kclift applied pixel by pixel within
     * the second-order error of a smooth field.
     */
    @Test public void structureIsPreservedAndTheMeanFollowsTheCompositorLift() {
        float veilA = 0.20f, k = 0.5f;
        float[][] fields = {
                field(0.08f, 0.04f), field(0.85f, 0.06f), field(0.45f, 0.20f), field(0.30f, 0.12f)};
        for (float[] f : fields) {
            double mean = 0;
            for (float v : f) mean += v;
            mean /= f.length;
            float body = (float) ((1 - veilA) * mean);
            float add = d(new float[] {body, body, body}, k, false, 1f)[0];
            double exact = 0, ours = 0, sdIn = 0, sdOut = 0;
            for (float v : f) {
                float b = (1 - veilA) * v;
                exact += BodyLift.lift(b, k);
                ours += Math.min(1f, b + add);
            }
            exact /= f.length; ours /= f.length;
            for (float v : f) {
                float b = (1 - veilA) * v;
                sdIn += (b - (1 - veilA) * mean) * (b - (1 - veilA) * mean);
                float o = Math.min(1f, b + add);
                sdOut += (o - ours) * (o - ours);
            }
            assertEquals(Math.sqrt(sdIn), Math.sqrt(sdOut), 1e-3);
            assertEquals(exact, ours, 0.02);
        }
    }

    @Test public void lightTextKeepsTheBodyUnderTheCap() {
        float[] body = {0.40f, 0.40f, 0.40f};
        float[] lifted = d(body, 2f, true, 0.55f);
        float luma = BodyLift.luma(0.4f + lifted[0], 0.4f + lifted[1], 0.4f + lifted[2]);
        assertTrue(luma <= 0.55f + 1e-5f);
        // Already above the cap: nothing is added under light text.
        assertEquals(0f, d(new float[] {0.7f, 0.7f, 0.7f}, 1f, true, 0.55f)[0], 0f);
        // Dark text (light glass) is not held.
        assertTrue(d(new float[] {0.7f, 0.7f, 0.7f}, 1f, false, 0.55f)[0] > 0f);
    }

    @Test public void onlyMeasuredShadeCards() {
        assertEquals(0.5f, NotificationEdgeLineGain.selectBodyLift(true, false, false, true, 0.5f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectBodyLift(true, true, false, true, 0.5f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectBodyLift(true, false, true, true, 0.5f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectBodyLift(false, false, false, true, 0.5f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectBodyLift(true, false, false, false, 0.5f), 0f);
        assertEquals(2f, NotificationEdgeLineGain.selectBodyLift(true, false, false, true, 9f), 0f);
    }

    @Test public void shaderAddsBodyLightPremultipliedOnlyOnThePremultipliedRoutes() {
        String s = LiquidGlassShader.SOURCE;
        assertTrue(s.contains("uniform float3 bodyLight;"));
        String add = "optics.rgb = min(optics.rgb + half3(bodyLight) * half(cover), half3(1.0));";
        assertTrue(s.contains(add));
        // The edge's premultiplied alpha comes first; after the body light, the premultiplied
        // route (edgePremulSafe, P3 modes: the locked shade's mode 9) covers it again. Mode 0
        // (sRGB, the approved unlocked shade) leaves alpha untouched.
        int edgeAlpha = s.indexOf("optics.a = max(optics.a, litAlpha);");
        int exact = s.indexOf("if (edgePremulSafe > 0.5 && max(max(light.r, light.g), light.b) > 0.0)");
        int body = s.indexOf(add);
        int cover = s.indexOf("optics.a = max(optics.a, max(max(optics.r, optics.g), optics.b));");
        assertTrue(edgeAlpha >= 0 && edgeAlpha < exact && exact < body && body < cover);
        assertTrue(s.substring(body, cover).contains("if (edgePremulSafe > 0.5)"));
        String hdr = LiquidGlassShader.HDR_EDGE_SOURCE;
        assertTrue(hdr.contains("float3 light = (sdr + bodyLight) * cover;"));
        assertTrue(hdr.contains("float coverA = min(max(a, max(max(fixedA.r, fixedA.g), fixedA.b)), 1.0);"));
        assertTrue(!LiquidGlassShader.REFRACT_SOURCE.contains("bodyLight"));
    }

    /**
     * Window over blur, premultiplied (SurfaceFlinger): with alpha raised only to the light L the
     * card added L (1 - B) over a backdrop B (round 4). The light the premultiplied routes now write,
     * L' = L / (1 - B) at A = L' (MaterialResolver.exactLight), adds exactly L, as the sRGB route.
     */
    @Test public void coveredBodyLightAddsTheSrgbLight() {
        for (float b : new float[] {0f, 0.3f, 0.63f, 0.9f}) for (float l : new float[] {0f, 0.0068f, 0.047f}) {
            float screened = l + b * (1f - l);
            assertEquals(l * (1f - b), screened - b, 1e-6f);
            float[] out = new float[3];
            float a = MaterialResolver.exactLight(new float[] {l, l, l}, new float[] {b, b, b},
                    new float[3], 0f, out);
            assertEquals(l, out[0] + b * (1f - a) - b, 1e-6f);
        }
    }

    @Test public void gridKeepsTheMeanColourOfEachBand() {
        ToneGrid g = new ToneGrid(0, 100, new float[] {0.2f, 0.6f}, new float[] {0.3f, 0.7f},
                new float[] {0.1f, 0.2f, 0.3f, 0.5f, 0.6f, 0.7f}, 1, 0);
        float[] out = new float[3];
        assertTrue(g.color(0, 100, out));
        assertEquals(0.2f, out[1], 1e-6f);
        assertTrue(g.wholeColor(out));
        assertEquals(0.4f, out[1], 1e-6f);
        assertTrue(g.forGeneration(4).color(100, 200, out));
        assertEquals(0.7f, out[2], 1e-6f);
        assertTrue(!new ToneGrid(0, 100, new float[] {0.5f}, new float[] {0.5f}, -1, 0).color(0, 100, out));
    }

    // Adaptive body brightness.

    @Test public void darkAndMidColouredBackdropsTakeAllOfIt() {
        // Deep blue wallpaper (sRGB 0.10/0.20/0.55: luma ~0.20) and a mid green (luma ~0.30).
        float blue = BodyLift.luma(0.10f, 0.20f, 0.55f), green = BodyLift.luma(0.20f, 0.35f, 0.15f);
        assertEquals(1f, BodyLift.adaptiveWeight(blue, blue + 0.05f), 1e-6f);
        assertTrue(BodyLift.adaptiveWeight(green, green + 0.08f) > 0.95f);
    }

    @Test public void brightBackdropsTakeLittle() {
        assertTrue(BodyLift.adaptiveWeight(0.65f, 0.85f) < 0.05f);
        assertEquals(0f, BodyLift.adaptiveWeight(0.90f, 0.95f), 1e-6f);
    }

    @Test public void weightFallsMonotonicallyAndContinuouslyWithLuma() {
        float prev = 2f;
        for (int i = 0; i <= 1000; i++) {
            float l = i / 1000f, w = BodyLift.adaptiveWeight(l, l);
            assertTrue(w <= prev + 1e-6f);
            if (prev <= 1f) assertTrue("step at " + l, prev - w < 0.004f);
            prev = w;
        }
    }

    @Test public void brightRegionsOfAHeterogeneousBandReduceIt() {
        // Same mean: uniform vs a band with a bright window (p90 high).
        float uniform = BodyLift.adaptiveWeight(0.40f, 0.42f), mixed = BodyLift.adaptiveWeight(0.40f, 0.90f);
        assertTrue(mixed < uniform - 0.3f);
        // A p90 below the mean (malformed) or unknown reads as the mean.
        assertEquals(BodyLift.adaptiveWeight(0.4f, 0.4f), BodyLift.adaptiveWeight(0.4f, 0.1f), 0f);
        assertEquals(BodyLift.adaptiveWeight(0.4f, 0.4f), BodyLift.adaptiveWeight(0.4f, Float.NaN), 0f);
        assertEquals(0f, BodyLift.adaptiveWeight(Float.NaN, 0.5f), 0f);
    }

    @Test public void decidedByLumaNotSaturation() {
        // A saturated and a grey backdrop of the same luma take the same share.
        float sat = BodyLift.luma(0.9f, 0.1f, 0.1f);
        assertEquals(BodyLift.adaptiveWeight(sat, sat), BodyLift.adaptiveWeight(BodyLift.luma(sat, sat, sat), sat), 1e-6f);
    }

    @Test public void holdIgnoresSmallChangesButReachesTheEnds() {
        assertEquals(0.6f, BodyLift.hold(Float.NaN, 0.6f), 0f);
        assertEquals(0.6f, BodyLift.hold(0.6f, 0.63f), 0f);
        assertEquals(0.7f, BodyLift.hold(0.6f, 0.7f), 0f);
        assertEquals(1f, BodyLift.hold(0.98f, 1f), 0f);
        assertEquals(0f, BodyLift.hold(0.02f, 0f), 0f);
        assertEquals(0.6f, BodyLift.hold(0.6f, Float.NaN), 0f);
    }

    @Test public void aFlickeringVideoDoesNotPulse() {
        // A video around luma 0.5 whose frames move the band mean by +-0.01 per resample: the held
        // weight changes at most once, by less than 0.1 of the lift.
        float held = Float.NaN, first = Float.NaN;
        int changes = 0;
        for (int i = 0; i < 200; i++) {
            float m = 0.50f + 0.01f * (float) Math.sin(i * 1.7), p = m + 0.15f;
            float next = BodyLift.hold(held, BodyLift.adaptiveWeight(m, p));
            if (Float.isFinite(held) && next != held) changes++;
            if (!Float.isFinite(first)) first = next;
            held = next;
        }
        assertTrue("changes " + changes, changes <= 1);
        assertTrue(Math.abs(held - first) < 0.1f);
    }

    @Test public void highlightsAreNotPushedIntoWhite() {
        float[] d = {0.20f, 0.20f, 0.20f};
        BodyLift.limitHighlights(d, 0.85f);
        assertEquals(0.07f, BodyLift.luma(d[0], d[1], d[2]), 1e-5f);
        assertEquals(d[0], d[1], 0f); // proportional: hue of the term kept
        float[] e = {0.05f, 0.04f, 0.10f};
        BodyLift.limitHighlights(e, 0.30f);
        assertArrayEquals(new float[] {0.05f, 0.04f, 0.10f}, e, 0f);
        BodyLift.limitHighlights(e, 0.99f);
        assertArrayEquals(new float[] {0f, 0f, 0f}, e, 0f);
    }

    @Test public void adaptiveLiftIsMaxOverDarkAndReducedOverBright() {
        // Body brightness 1 over a dark coloured backdrop through the dark veil vs a bright video.
        float[] dark = new float[3], bright = new float[3], out = new float[3];
        BodyLift.body(new float[] {0.10f, 0.15f, 0.40f}, new int[] {0x66000000}, dark);
        BodyLift.body(new float[] {0.70f, 0.70f, 0.65f}, new int[] {0x66000000}, bright);
        BodyLift.delta(dark, 1f * BodyLift.adaptiveWeight(0.15f, 0.22f), false, 0.55f, out);
        float darkAdded = BodyLift.luma(out[0], out[1], out[2]);
        BodyLift.delta(bright, 1f * BodyLift.adaptiveWeight(0.70f, 0.85f), false, 0.55f, out);
        float brightAdded = BodyLift.luma(out[0], out[1], out[2]);
        assertTrue(darkAdded > 0.06f);
        assertTrue(brightAdded < 0.01f);
    }

    @Test public void headsUpPostScrimAndLiftMatchesCompositor() {
        // Neutral parameters leave raw luma and RGB unchanged.
        assertEquals(0.42f, BodyLift.headsUpLuma(0.42f, 0f, 0f, 0f), 1e-6f);
        float[] rgbOut = new float[3];
        BodyLift.headsUpRgb(new float[] {0.3f, 0.5f, 0.7f}, 0f, 0f, 0f, rgbOut);
        assertArrayEquals(new float[] {0.3f, 0.5f, 0.7f}, rgbOut, 1e-6f);

        // Lift brightens mid tones past the ink threshold: 1 - (1 - 0.42)^1.40 ~= 0.533.
        assertEquals(0.5334f, BodyLift.headsUpLuma(0.42f, 0f, 0f, 0.40f), 1e-3f);

        // Dark Glass scrim darkens bright backdrops before lift (w(0.65) = 0.65^2 * 1.7 = 0.71825).
        float expectedScrim = 0.65f * (1f - (0.12f + (0.24f - 0.12f) * (0.65f * 0.65f * (3f - 2f * 0.65f))));
        float expectedDark = BodyLift.lift(expectedScrim, 0.06f);
        assertEquals(expectedDark, BodyLift.headsUpLuma(0.65f, 0.12f, 0.24f, 0.06f), 1e-5f);
        assertTrue(expectedDark < 0.65f);

        // scrimMax above oulg_fix_clear's monotonic cap s + (1 - s)/2 is clamped identically.
        assertEquals(BodyLift.headsUpLuma(0.8f, 0.2f, 0.6f, 0f),
                BodyLift.headsUpLuma(0.8f, 0.2f, 0.8f, 0f), 1e-6f);
        assertEquals(BodyLift.headsUpLuma(0.5f, 0.2f, 0.2f, 0f),
                BodyLift.headsUpLuma(0.5f, 0.2f, 0.05f, 0f), 1e-6f);
        assertTrue(Float.isNaN(BodyLift.headsUpLuma(Float.NaN, 0.1f, 0.2f, 0.3f)));

        // RGB transform applies scalar scrim gain before per-channel lift.
        BodyLift.headsUpRgb(new float[] {0.5f, 0.5f, 0.5f}, 0.12f, 0.24f, 0.06f, rgbOut);
        float grey = BodyLift.headsUpLuma(0.5f, 0.12f, 0.24f, 0.06f);
        assertArrayEquals(new float[] {grey, grey, grey}, rgbOut, 1e-6f);
    }

    @Test public void keyguardPostDimAndLiftMatchesCompositor() {
        assertEquals(0.42f, BodyLift.keyguardLuma(0.42f, 0f, 0.85f, 0f, 0f, 0f), 1e-6f);
        // Dark glass dim pulls mid-bright backdrop down even with subtle scatter veil & lift.
        float darkKg = BodyLift.keyguardLuma(0.70f, 0.02f, 0.52f, 0.14f, 0.10f, 0.04f);
        assertTrue(darkKg < 0.70f);
        assertEquals(0.70f * (1f - 0.14f), BodyLift.keyguardLuma(0.70f, 0f, 0.85f, 0.14f, 0f, 0f), 1e-6f);
        assertTrue(Float.isNaN(BodyLift.keyguardLuma(Float.NaN, 0.04f, 0.85f, 0.1f, 0f, 0f)));
    }

    @Test public void tuningParsesCompiledClearModeAndLift() {
        String state = "hu:1,kg:2,hl:0.400,kl:0.040,o:31,t:1,sr:1,rf:0,rm:1";
        assertEquals(1, Tuning.compiledClearMode(state, "hu"));
        assertEquals(2, Tuning.compiledClearMode(state, "kg"));
        assertEquals(0, Tuning.compiledClearMode("o:31", "hu"));
        assertEquals(0.40f, Tuning.compiledClearLift(state, "hl"), 1e-6f);
        assertEquals(0.04f, Tuning.compiledClearLift(state, "kl"), 1e-6f);
        assertEquals(0f, Tuning.compiledClearLift("hu:1,kg:1", "hl"), 1e-6f);
        assertEquals(0f, Tuning.compiledClearLift("hl:NaN", "hl"), 1e-6f);
    }

    /** A smooth 1-D field (blur-like): mean m, sinusoidal deviation of amplitude a. */
    private static float[] field(float m, float a) {
        float[] f = new float[512];
        for (int i = 0; i < f.length; i++)
            f[i] = Math.max(0f, Math.min(1f, m + a * (float) (Math.sin(i * 0.031) + 0.5 * Math.sin(i * 0.11 + 1))));
        return f;
    }
}
