package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Regression cases from the DZIF Now Bar trace; no global shade threshold changes. */
public class NowBarGroupToneTest {
    @Test public void observedWallpaperLumasNeverSelectBlack() {
        for (double luma : new double[]{0.0, 0.24, 0.44, 0.57, 0.58, 0.84}) {
            assertFalse(NowBarGroupTone.blackInkForLuma(luma, false));
            assertFalse(NowBarGroupTone.blackInkForLuma(luma, true));
        }
    }

    @Test public void nearlyWhiteBackdropCanSelectBlack() {
        assertFalse(NowBarGroupTone.blackInkForLuma(0.899, false));
        assertTrue(NowBarGroupTone.blackInkForLuma(0.90, false));
        assertTrue(NowBarGroupTone.blackInkForLuma(1.0, false));
    }

    @Test public void nearWhiteHysteresisAvoidsChatter() {
        assertFalse(NowBarGroupTone.blackInkForLuma(0.87, false));
        assertTrue(NowBarGroupTone.blackInkForLuma(0.87, true));
        assertTrue(NowBarGroupTone.blackInkForLuma(0.85, true));
        assertFalse(NowBarGroupTone.blackInkForLuma(0.849, true));
    }

    @Test public void mixedWallpaperKeepsWhiteEvenWithABrightMajority() {
        int[] pixels = new int[100];
        java.util.Arrays.fill(pixels, 0xffffffff);
        assertTrue(NowBarGroupTone.blackInkForLuma(NowBarGroupTone.lowerLuma(pixels), false));
        java.util.Arrays.fill(pixels, 0, 6, 0xff30476a);
        assertFalse(NowBarGroupTone.blackInkForLuma(NowBarGroupTone.lowerLuma(pixels), false));
        pixels[0] = 0;
        assertTrue(Double.isNaN(NowBarGroupTone.lowerLuma(pixels)));
    }

    @Test public void invalidSamplesKeepCommittedInk() {
        for (double luma : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -0.01, 1.01}) {
            assertFalse(NowBarGroupTone.blackInkForLuma(luma, false));
            assertTrue(NowBarGroupTone.blackInkForLuma(luma, true));
        }
    }
}
