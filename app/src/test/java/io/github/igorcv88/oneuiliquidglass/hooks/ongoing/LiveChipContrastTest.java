package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import static org.junit.Assert.*;

import org.junit.Test;

/** P0A: polarity of the chip's foreground over the composed backdrop (device numbers of 14/12). */
public class LiveChipContrastTest {
    private static final int SAMSUNG_INK = 0xff252525;
    /** InstallerX's declared fill at the CHIP region alpha (0.52). */
    private static final int REGION_TINT = (Math.round(255 * 0.52f) << 24) | 0xafd18c;

    private static float[] backdrop(float code) { return new float[] {code, code, code, code, code}; }

    @Test public void deviceContrastFiguresAreReproduced() {
        float ink = LiveChipContrast.luminance(SAMSUNG_INK);
        assertEquals(1.37f, LiveChipContrast.contrast(ink, LiveChipContrast.luminance(0xff000000)), 0.02f);
        assertEquals(9.0f, LiveChipContrast.contrast(ink, LiveChipContrast.luminance(0xffafd18c)), 0.4f);
    }

    @Test public void darkInkOverBlackAppSwapsToLight() {
        float[] composed = LiveChipContrast.composed(backdrop(0f), REGION_TINT);
        assertTrue(LiveChipContrast.swap(SAMSUNG_INK, composed, false));
        assertEquals(0xffffffff, LiveChipContrast.opposite(SAMSUNG_INK));
        // Tint as observed on device (not shown): white reaches full contrast.
        assertTrue(LiveChipContrast.worst(0xffffffff, new float[] {composed[0], composed[1]}) >= LiveChipContrast.TARGET);
        // Bracketed against "tint shown at its full region alpha" white still wins the maximin
        // (about 3.1:1 against 1.37:1); no ink can guarantee 4.5:1 without knowing the tint.
        assertTrue(LiveChipContrast.worst(0xffffffff, composed) > 2f * LiveChipContrast.worst(SAMSUNG_INK, composed));
    }

    @Test public void darkInkOverLightWallpaperStaysNative() {
        float[] composed = LiveChipContrast.composed(backdrop(0.85f), REGION_TINT);
        assertFalse(LiveChipContrast.swap(SAMSUNG_INK, composed, false));
        assertTrue(LiveChipContrast.worst(SAMSUNG_INK, composed) >= LiveChipContrast.TARGET);
    }

    @Test public void lightInkOverLightBackdropSwapsToDark() {
        float[] composed = LiveChipContrast.composed(backdrop(0.95f), 0x85ffffff);
        assertTrue(LiveChipContrast.swap(0xfff2f2f2, composed, false));
        assertEquals(0xff000000, LiveChipContrast.opposite(0xfff2f2f2));
    }

    @Test public void undeclaredTintIsBracketedNotTrusted() {
        // The declared tint alone would make the dark ink pass; the bracket keeps "tint not shown".
        float[] composed = LiveChipContrast.composed(backdrop(0.05f), 0xffafd18c);
        assertTrue(LiveChipContrast.worst(SAMSUNG_INK, new float[] {composed[2]}) > LiveChipContrast.TARGET);
        assertTrue(LiveChipContrast.swap(SAMSUNG_INK, composed, false));
    }

    @Test public void boundaryHasHysteresisInBothDirections() {
        // Walk from dark to light: the native ink takes over only when it is at least as good as
        // the opposite ink, while a fresh decision swaps only when the opposite is GAIN better.
        float swapEdge = -1, held = -1;
        for (int i = 0; i <= 1000; i++) {
            float[] c = LiveChipContrast.composed(backdrop(i / 1000f), 0);
            float own = LiveChipContrast.worst(SAMSUNG_INK, c), other = LiveChipContrast.worst(0xffffffff, c);
            if (swapEdge < 0 && other < own * LiveChipContrast.GAIN) swapEdge = i / 1000f;
            if (held < 0 && other < own * 1.1f) { held = i / 1000f; break; }
        }
        assertTrue(swapEdge > 0 && held > swapEdge);
        float[] dark = LiveChipContrast.composed(backdrop(swapEdge - 0.01f), 0);
        float[] between = LiveChipContrast.composed(backdrop(held), 0);
        assertTrue(LiveChipContrast.swap(SAMSUNG_INK, dark, false));
        assertFalse("not enough gain for a fresh swap", LiveChipContrast.swap(SAMSUNG_INK, between, false));
        assertTrue("a swapped chip stays swapped", LiveChipContrast.swap(SAMSUNG_INK, between, true));
        // Samples alternating across the swap edge flip a settled decision at most once.
        boolean state = false;
        int flips = 0;
        for (int i = 0; i < 20; i++) {
            boolean next = LiveChipContrast.swap(SAMSUNG_INK, i % 2 == 0 ? dark : between, state);
            if (next != state) flips++;
            state = next;
        }
        assertEquals(1, flips);
        // Clearly light: back to native.
        assertFalse(LiveChipContrast.swap(SAMSUNG_INK, LiveChipContrast.composed(backdrop(0.9f), 0), true));
    }

    @Test public void unreadableReadingKeepsTheCurrentDecision() {
        assertNull(LiveChipContrast.composed(null, REGION_TINT));
        assertNull(LiveChipContrast.composed(new float[] {Float.NaN, 0, 0, 0, 0}, REGION_TINT));
        assertTrue(LiveChipContrast.swap(SAMSUNG_INK, null, true));
        assertFalse(LiveChipContrast.swap(SAMSUNG_INK, null, false));
    }

    @Test public void colouredForegroundIsNotAPolarityInk() {
        assertTrue(LiveChipContrast.neutral(SAMSUNG_INK));
        assertTrue(LiveChipContrast.neutral(0xffffffff));
        assertFalse(LiveChipContrast.neutral(0xffe53935)); // recording red
        assertFalse(LiveChipContrast.neutral(0xffafd18c)); // the declared fill itself
    }
}
