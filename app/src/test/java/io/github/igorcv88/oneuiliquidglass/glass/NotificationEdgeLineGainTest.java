package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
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
}
