package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class IxBackdropTest {
    private static int[] fill(int argb, int n) { int[] a = new int[n]; java.util.Arrays.fill(a, argb); return a; }

    @Test public void reduceGivesMedianMeanAndPercentiles() {
        float[] white = IxBackdropContract.reduce(fill(0xffffffff, 100), 100);
        assertEquals(1f, white[0], 1e-3f);
        assertEquals(1f, white[1], 1e-3f);
        float[] black = IxBackdropContract.reduce(fill(0xff000000, 100), 100);
        assertEquals(0f, black[0], 1e-3f);
        // 80 grey pixels with 20 white text pixels: the median stays on the glass.
        int[] mixed = fill(0xff808080, 100);
        for (int i = 0; i < 20; i++) mixed[i] = 0xffffffff;
        float[] s = IxBackdropContract.reduce(mixed, 100);
        assertEquals(128 / 255f, s[0], 1e-3f);
        assertEquals(1f, s[3], 1e-3f);
        assertNull(IxBackdropContract.reduce(null, 0));
    }

    @Test public void onlyInstallerXMayAskForAPlausibleRect() {
        assertTrue(IxBackdropContract.allowed(IxProbe.PACKAGE));
        assertTrue(IxBackdropContract.allowed(IxProbe.TEST_PACKAGE));
        assertFalse(IxBackdropContract.allowed("com.example"));
        assertFalse(IxBackdropContract.allowed(null));
        assertTrue(IxBackdropContract.plausible(new int[]{150, 700, 1290, 1960}, 1440, 3120));
        assertFalse(IxBackdropContract.plausible(new int[]{-1, 700, 1290, 1960}, 1440, 3120));
        assertFalse(IxBackdropContract.plausible(new int[]{150, 700, 1500, 1960}, 1440, 3120));
        assertFalse(IxBackdropContract.plausible(new int[]{150, 700, 160, 1960}, 1440, 3120));
        assertFalse(IxBackdropContract.plausible(null, 1440, 3120));
    }

    @Test public void inkFollowsTheEffectivePlateLuma() {
        // MiXplorer white under the glass, Files grey, Chrome dark (effective plate medians).
        assertEquals(IxInk.DARK_INK, IxInk.decide(new float[]{0.78f, 0.75f, 0.6f, 0.9f}));
        assertEquals(IxInk.DARK_INK, IxInk.decide(new float[]{0.55f, 0.5f, 0.3f, 0.7f}));
        assertEquals(IxInk.LIGHT_INK, IxInk.decide(new float[]{0.42f, 0.45f, 0.3f, 0.8f}));
        assertEquals(IxInk.LIGHT_INK, IxInk.decide(new float[]{0.12f, 0.15f, 0.05f, 0.4f}));
        assertEquals(IxInk.UNKNOWN, IxInk.decide(null));
        assertEquals(IxInk.UNKNOWN, IxInk.decide(new float[]{Float.NaN}));
    }

    @Test public void separatorsFollowTheDecisionElseTheFill() {
        assertEquals(0x38000000, IxInk.separator(IxInk.DARK_INK, 0xff202020));
        assertEquals(0x48ffffff, IxInk.separator(IxInk.LIGHT_INK, 0xffeeeeee));
        assertEquals(0x35000000, IxInk.separator(IxInk.UNKNOWN, 0xffeeeeee));
        assertEquals(0x40ffffff, IxInk.separator(IxInk.UNKNOWN, 0xff202020));
    }
}
