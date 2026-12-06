package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

/** Locked shade fallback (device, generation 50): only the clock's measurement of the scene shown now. */
public class LockWallpaperToneTest {
    private static final int COLS = 12, ROWS = 26, H = 2600;

    private static float[] cells() {
        float[] c = new float[COLS * ROWS];
        for (int r = 0; r < ROWS; r++) for (int i = 0; i < COLS; i++) c[r * COLS + i] = r == 3 ? (i == 11 ? 0.9f : 0.2f) : 0.3f;
        return c;
    }

    private static float[] rows() {
        float[] c = new float[3 * ROWS];
        for (int r = 0; r < ROWS; r++) { c[3 * r] = 0.1f; c[3 * r + 1] = 0.2f; c[3 * r + 2] = 0.6f; }
        return c;
    }

    @After public void clear() { LockWallpaperTone.clearForTest(); }

    @Test public void refusesWithoutAMatchingFreshMeasurement() {
        assertEquals("none", LockWallpaperTone.refusal("s1", 0));
        LockWallpaperTone.publish("s1", "capture:belowSystemUi", cells(), rows(), COLS, ROWS, H, 1000);
        assertEquals("noScene", LockWallpaperTone.refusal(null, 1000));
        assertEquals("otherScene", LockWallpaperTone.refusal("s2", 1000));
        assertNull(LockWallpaperTone.grid("s2", 7, 1000));
        assertTrue(LockWallpaperTone.refusal("s1", 1000 + LockWallpaperTone.MAX_AGE_MS + 1).startsWith("stale"));
        assertTrue(LockWallpaperTone.refusal("s1", 999).startsWith("stale"));
        assertNull(LockWallpaperTone.refusal("s1", 1000 + LockWallpaperTone.MAX_AGE_MS));
    }

    @Test public void incompleteMeasurementsAreIgnored() {
        LockWallpaperTone.publish("s1", "r", new float[5], rows(), COLS, ROWS, H, 0);
        assertEquals("none", LockWallpaperTone.refusal("s1", 0));
    }

    @Test public void bandsCarryMeanP90AndColour() {
        LockWallpaperTone.publish("s1", "r", cells(), rows(), COLS, ROWS, H, 1000);
        ToneGrid g = LockWallpaperTone.grid("s1", 7, 1500);
        assertNotNull(g);
        assertEquals(7, g.generation);
        assertEquals(1000, g.takenAt);
        assertEquals(0, g.top);
        assertEquals(100, g.band);
        // Row 3: eleven cells at 0.2, one at 0.9.
        assertEquals((11 * 0.2f + 0.9f) / 12f, g.luma(300, 400), 1e-5f);
        assertEquals(0.2f, g.bright(300, 400), 1e-6f); // p90 of 12 cells: the 11th value
        assertEquals(0.3f, g.luma(0, 100), 1e-6f);
        float[] rgb = new float[3];
        assertTrue(g.color(0, 100, rgb));
        assertEquals(0.6f, rgb[2], 1e-6f);
    }

    @Test public void publishedArraysAreCopied() {
        float[] c = cells();
        LockWallpaperTone.publish("s1", "r", c, rows(), COLS, ROWS, H, 0);
        java.util.Arrays.fill(c, 1f);
        assertEquals(0.3f, LockWallpaperTone.grid("s1", 1, 0).luma(0, 100), 1e-6f);
    }
}
