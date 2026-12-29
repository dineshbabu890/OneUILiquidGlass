package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TopFeatherGradientTest {
    @Test public void curveAnchorsAtTopAndFeathersSmoothlyToFloor() {
        assertEquals(0.68f, TopFeatherGradient.defaultAlpha(0f), 1e-4f);
        assertEquals(0.68f, TopFeatherGradient.defaultAlpha(0.08f), 1e-4f);
        assertEquals(0.0f, TopFeatherGradient.defaultAlpha(0.32f), 1e-4f);
        assertEquals(0.0f, TopFeatherGradient.defaultAlpha(1.0f), 1e-4f);

        float prev = TopFeatherGradient.defaultAlpha(0.08f);
        for (int i = 9; i <= 32; i++) {
            float y = i / 100f;
            float cur = TopFeatherGradient.defaultAlpha(y);
            assertTrue("monotonic at y=" + y, cur <= prev + 1e-6f);
            prev = cur;
        }
        float mid = TopFeatherGradient.defaultAlpha(0.20f);
        assertTrue("midpoint strictly between floor and start: " + mid, mid > 0.05f && mid < 0.60f);
    }

    @Test public void stopsAreSortedAndEndAtFloorAlpha() {
        float[] pos = TopFeatherGradient.positions(
                TopFeatherGradient.DEFAULT_STOPS,
                TopFeatherGradient.DEFAULT_ANCHOR_FRAC,
                TopFeatherGradient.DEFAULT_FEATHER_FRAC);
        int[] argb = TopFeatherGradient.argbStops(
                pos,
                TopFeatherGradient.DEFAULT_START_OPACITY,
                TopFeatherGradient.DEFAULT_FLOOR_OPACITY,
                TopFeatherGradient.DEFAULT_ANCHOR_FRAC,
                TopFeatherGradient.DEFAULT_FEATHER_FRAC,
                TopFeatherGradient.DEFAULT_EXPONENT);
        assertEquals(TopFeatherGradient.DEFAULT_STOPS, pos.length);
        assertEquals(pos.length, argb.length);
        assertEquals(0f, pos[0], 1e-6f);
        assertEquals(0.32f, pos[pos.length - 1], 1e-4f);
        for (int i = 1; i < pos.length; i++) {
            assertTrue("strictly non-decreasing", pos[i] >= pos[i - 1]);
            assertEquals("RGB must stay pure black", 0, argb[i] & 0x00ffffff);
        }
        assertEquals(Math.round(0.68f * 255f), (argb[0] >>> 24) & 0xff);
        assertEquals(0, (argb[argb.length - 1] >>> 24) & 0xff);
    }

    @Test public void visibilityGuardRespectsShadeStateAndBlurCap() {
        assertTrue(TopFeatherGradient.shouldShow(true, 0, 1f));
        assertTrue(TopFeatherGradient.shouldShow(true, 12, 0.5f));
        assertFalse(TopFeatherGradient.shouldShow(false, 0, 1f));
        assertFalse(TopFeatherGradient.shouldShow(true, 13, 1f));
        assertFalse(TopFeatherGradient.shouldShow(true, 36, 1f));
        assertFalse(TopFeatherGradient.shouldShow(true, 0, 0f));
        assertFalse(TopFeatherGradient.shouldShow(true, 0, Float.NaN));
    }

    @Test public void handlesClampedAndDegenerateInputs() {
        assertEquals(0f, TopFeatherGradient.alpha(0.5f, Float.NaN, 0f, 0.1f, 0.2f, 1.5f), 1e-6f);
        assertEquals(0.2f, TopFeatherGradient.alpha(0.2f, 0.5f, 0.2f, 0.1f, 0f, 1.5f), 1e-6f);
        assertEquals(0.5f, TopFeatherGradient.alpha(0.1f, 0.5f, 0.2f, 0.1f, 0f, 1.5f), 1e-6f);
    }
}
