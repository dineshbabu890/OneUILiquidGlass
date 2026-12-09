package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public final class NotificationEdgeLineGainTest {
    @Test public void eachNotificationSurfaceReceivesOnlyItsOwnGain() {
        assertEquals(1.30f, NotificationEdgeLineGain.select(true, true, false, 1.30f, 0.80f, 1.30f), 0.00001f);
        assertEquals(0.80f, NotificationEdgeLineGain.select(true, false, true, 1.30f, 0.80f, 1.30f), 0.00001f);
        assertEquals(1.30f, NotificationEdgeLineGain.select(true, false, false, 1.30f, 0.80f, 1.30f), 0.00001f);
    }

    @Test public void neverChangesOverflowOrOtherLiveSurfaces() {
        assertEquals(1f, NotificationEdgeLineGain.select(false, true, false, 1.30f, 0.80f, 1.30f), 0f);
        assertEquals(1f, NotificationEdgeLineGain.select(false, false, true, 1.30f, 0.80f, 1.30f), 0f);
        assertEquals(1f, NotificationEdgeLineGain.select(false, false, false, 1.30f, 0.80f, 1.30f), 0f);
    }

    @Test public void neutralTuningCanRestoreEveryOriginalLine() {
        for (boolean popup : new boolean[] {false, true})
            for (boolean lock : new boolean[] {false, true})
                assertEquals(1f, NotificationEdgeLineGain.select(true, popup, lock, 1f, 1f, 1f), 0f);
    }

    @Test public void basalBrightnessIsPerSurfaceAndAbsentElsewhere() {
        assertEquals(0.10f, NotificationEdgeLineGain.selectBase(true, true, false, 0.10f, 0.20f, 0.30f), 0f);
        assertEquals(0.20f, NotificationEdgeLineGain.selectBase(true, false, true, 0.10f, 0.20f, 0.30f), 0f);
        assertEquals(0.30f, NotificationEdgeLineGain.selectBase(true, false, false, 0.10f, 0.20f, 0.30f), 0f);
        for (boolean popup : new boolean[] {false, true})
            for (boolean lock : new boolean[] {false, true})
                assertEquals(0f, NotificationEdgeLineGain.selectBase(false, popup, lock, 0.1f, 0.2f, 0.3f), 0f);
    }

    @Test public void basalBrightnessIsClampedAndDefaultsToZero() {
        assertEquals(0f, Tuning.lineBase(0f), 0f);
        assertEquals(0f, Tuning.lineBase(-1f), 0f);
        assertEquals(0.40f, Tuning.lineBase(3f), 0f);
        assertEquals(0f, Tuning.lineBase(Float.NaN), 0f);
        for (String key : new String[] {"popuplinebase", "kglinebase", "shadelinebase"})
            assertEquals("0", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get(key).defaultValue);
    }

    /**
     * Mirrors edge(): added = directional + basal * (1 - clamp(directional)). The basal term is a
     * uniform floor: over a dark perimeter (directional 0) it adds exactly its value; at the lit
     * peak it adds nothing, so peaks and light direction are preserved; with 0 the line is
     * bit-identical to the approved one.
     */
    @Test public void basalFloorPreservesPeaksAndDirection() {
        float line = 1f, base = 0.2f;
        float[] directional = {0f, 0.1f, 0.5f, 1f, 1.4f};
        float previous = -1f;
        for (float d : directional) {
            float withBase = d + line * base * (1f - Math.max(0f, Math.min(1f, d)));
            float without = d + line * 0f * (1f - Math.max(0f, Math.min(1f, d)));
            assertEquals(d, without, 0f);
            org.junit.Assert.assertTrue(withBase >= d);
            org.junit.Assert.assertTrue("monotonic in directional light", withBase > previous);
            previous = withBase;
            if (d >= 1f) assertEquals(d, withBase, 0f);
        }
        assertEquals(base, 0f + line * base, 0f);
    }

    @Test public void theRefractingCardHandsItsDiffusionToTheCompositorRimOnly() {
        // sfrefract + shadetone 1: profile 2 as the tone map owns the diffusion, card by card or not.
        assertTrue(NotificationEdgeLineGain.compositorShadeLight(true, true, false, false));
        // Optics 29: only a card the refraction tagged, and only while the rim is compiled.
        assertTrue(NotificationEdgeLineGain.compositorShadeLight(true, false, true, true));
        assertFalse(NotificationEdgeLineGain.compositorShadeLight(true, false, true, false));
        assertFalse(NotificationEdgeLineGain.compositorShadeLight(true, false, false, true));
        assertFalse(NotificationEdgeLineGain.compositorShadeLight(false, false, false, false));
        // So the Java diffusion is drawn exactly where the compositor draws no light of its own.
        assertEquals(0f, NotificationEdgeLineGain.selectDiffusion(true, false, false,
                NotificationEdgeLineGain.compositorShadeLight(true, false, true, true), 0.10f), 0f);
        assertEquals(0.10f, NotificationEdgeLineGain.selectDiffusion(true, false, false,
                NotificationEdgeLineGain.compositorShadeLight(true, false, true, false), 0.10f), 0f);
    }

    @Test public void diffusionOnlyOnShadeCardsTheCompositorDoesNotTag() {
        assertEquals(0.12f, NotificationEdgeLineGain.selectDiffusion(true, false, false, false, 0.12f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectDiffusion(true, false, false, true, 0.12f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectDiffusion(true, true, false, false, 0.12f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectDiffusion(true, false, true, false, 0.12f), 0f);
        assertEquals(0f, NotificationEdgeLineGain.selectDiffusion(false, false, false, false, 0.12f), 0f);
        // Physically approved shade defaults: 10 % diffusion reaching 48 px.
        assertEquals("0.10", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("shadediffuse").defaultValue);
        assertEquals("48", io.github.igorcv88.oneuiliquidglass.config.SettingsRegistry.get("shadediffreach").defaultValue);
    }

    /**
     * Mirrors LiquidGlassShader.diffusion(): (1 - depth / reach)^2 times the facing weight. It
     * is gain at the outline, decreases strictly inward, ends at the reach with slope 0, grows
     * with gain and reach, and never vanishes on the side opposite the light.
     */
    @Test public void diffusionProfileIsSmoothMonotonicAndBounded() {
        float reach = 16f;
        float previous = Float.MAX_VALUE;
        for (float depth = 0f; depth <= 20f; depth += 0.5f) {
            float v = diffusion(0.2f, reach, depth, 1f);
            org.junit.Assert.assertTrue(v <= previous);
            previous = v;
            if (depth >= reach) assertEquals(0f, v, 0f);
        }
        assertEquals(0.2f, diffusion(0.2f, reach, 0f, 1f), 1e-6f);
        // Slope at the reach: one step before it the drop is second order.
        org.junit.Assert.assertTrue(diffusion(0.2f, reach, reach - 0.1f, 1f) < 0.2f * 0.0001f);
        org.junit.Assert.assertTrue(diffusion(0.2f, 24f, 8f, 1f) > diffusion(0.2f, 16f, 8f, 1f));
        org.junit.Assert.assertTrue(diffusion(0.2f, 16f, 8f, 1f) > diffusion(0.1f, 16f, 8f, 1f));
        org.junit.Assert.assertTrue(diffusion(0.2f, 16f, 4f, -1f) > 0.5f * diffusion(0.2f, 16f, 4f, 1f));
        assertEquals(0f, diffusion(0f, 16f, 4f, 1f), 0f);
    }

    private static float diffusion(float gain, float reach, float depth, float facing) {
        float x = Math.max(0f, Math.min(1f, depth / reach));
        float t = Math.max(0f, Math.min(1f, (facing + 0.35f) / 1.35f));
        float lit = t * t * (3f - 2f * t);
        return gain * (0.55f + 0.45f * lit) * (1f - x) * (1f - x);
    }
}
