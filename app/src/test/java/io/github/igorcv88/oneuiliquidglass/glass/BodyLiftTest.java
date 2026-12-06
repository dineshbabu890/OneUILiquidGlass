package io.github.igorcv88.oneuiliquidglass.glass;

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
        assertEquals("0", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("shadebodylift").defaultValue);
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

    @Test public void shaderAddsBodyLightWithoutAlpha() {
        String s = LiquidGlassShader.SOURCE;
        assertTrue(s.contains("uniform float3 bodyLight;"));
        assertTrue(s.contains("optics.rgb = min(optics.rgb + half3(bodyLight) * half(cover), half3(1.0));"));
        // Added after the premultiplied-safe alpha, so it never raises alpha.
        assertTrue(s.indexOf("optics.a = max(optics.a, litAlpha);") < s.indexOf("half3(bodyLight)"));
        assertTrue(LiquidGlassShader.HDR_EDGE_SOURCE.contains("lit * cover + bodyLight * cover"));
        assertTrue(LiquidGlassShader.HDR_EDGE_SOURCE.contains("half(alpha * cover)"));
        assertTrue(!LiquidGlassShader.REFRACT_SOURCE.contains("bodyLight"));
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

    /** A smooth 1-D field (blur-like): mean m, sinusoidal deviation of amplitude a. */
    private static float[] field(float m, float a) {
        float[] f = new float[512];
        for (int i = 0; i < f.length; i++)
            f[i] = Math.max(0f, Math.min(1f, m + a * (float) (Math.sin(i * 0.031) + 0.5 * Math.sin(i * 0.11 + 1))));
        return f;
    }
}
