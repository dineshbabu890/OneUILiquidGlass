package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * R5f: the refraction tag of a closing shade card while the stack scales (R5e EXIT, gen 21: a card
 * 216 px high with 108 px corners, ancestor scale 1 -> 0.92). The tag rides on a radius capped to
 * the scaled rectangle; it is rebuilt only when the cap moves. Comparing whole pixels missed the
 * half-pixel steps of the cap, and the encoded corner (102.125) stood above the half side the
 * compositor received (102): tagSafe=false on 30 of 35 cards at row alpha .5.
 */
public class ShadeExitTagReplayTest {
    private static final int SHORT = 216;
    private static final float CORNER = 108f;
    private static final int LEVEL_DIM = 1;

    /** The corner the bridge sends for a cap (update(): min(radius, cap), then the level tag). */
    private static float sent(float cap) {
        return SemBlurBridge.shadeTag(Math.min(CORNER, cap), LEVEL_DIM);
    }

    private interface Rule { boolean rebuild(float before, float after); }

    /** Scales a card from 1 to 0.92 in small steps; counts frames whose sent corner overflows. */
    private static int unsafeFrames(Rule rule, float step) {
        float scale = 1f;
        float builtCap = BackgroundBlurBridge.tagCap(SHORT, scale);
        float corner = sent(builtCap);
        int unsafe = 0;
        while (scale > 0.92f) {
            float next = scale - step;
            float before = BackgroundBlurBridge.tagCap(SHORT, scale), after = BackgroundBlurBridge.tagCap(SHORT, next);
            if (rule.rebuild(before, after)) { builtCap = after; corner = sent(builtCap); }
            scale = next;
            if (!BackgroundBlurBridge.tagFits(corner, SHORT, scale)) unsafe++;
        }
        return unsafe;
    }

    @Test public void theR5eRuleLostTheTagOnHalfPixelSteps() {
        Rule wholePixel = (b, a) -> Math.floor(Math.min(b, 1e4f)) != Math.floor(Math.min(a, 1e4f));
        assertTrue(unsafeFrames(wholePixel, 0.0007f) > 20);
        // The logged frame: cap built at 102.5 (sent 102.125), scale .9515 -> cap 102.0, half side 102.
        assertEquals(102.125f, sent(102.5f), 0f);
        assertFalse(BackgroundBlurBridge.tagFits(102.125f, SHORT, 0.9515f));
        assertFalse("whole pixels did not see the move", wholePixel.rebuild(102.5f, 102.0f));
    }

    @Test public void everyHalfPixelMoveRebuildsAndTheTagAlwaysFits() {
        for (float step : new float[] {0.0003f, 0.0007f, 0.002f, 0.005f, 0.013f}) {
            assertEquals("step " + step, 0, unsafeFrames(BackgroundBlurBridge::capMoved, step));
        }
        assertTrue(BackgroundBlurBridge.capMoved(102.5f, 102.0f));
        assertFalse(BackgroundBlurBridge.capMoved(102.0f, 102.0f));
        assertFalse("unscaled", BackgroundBlurBridge.capMoved(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY));
    }

    @Test public void theEncodedCornerNeverExceedsItsCapAndKeepsTheLevel() {
        for (float scale = 1f; scale > 0.70f; scale -= 0.0011f) {
            float cap = BackgroundBlurBridge.tagCap(SHORT, scale);
            float c = sent(cap);
            assertTrue(c <= Math.min(CORNER, cap));
            assertTrue(BackgroundBlurBridge.tagFits(c, SHORT, scale));
            if (c > 42f) assertEquals(SemBlurBridge.SHADE_LEVEL_FRACTION[LEVEL_DIM], c - (float) Math.floor(c), 1e-4f);
        }
    }

    @Test public void anUnscaledCardIsUnchanged() {
        assertTrue(Float.isInfinite(BackgroundBlurBridge.tagCap(SHORT, 1f)));
        assertEquals(SemBlurBridge.shadeTag(CORNER, LEVEL_DIM), sent(Float.POSITIVE_INFINITY), 0f);
        assertTrue(BackgroundBlurBridge.tagFits(sent(Float.POSITIVE_INFINITY), SHORT, 1f));
    }
}
