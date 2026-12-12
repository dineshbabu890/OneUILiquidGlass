package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5e: the opening's panel dim against the device R5d trace (PANEL_BLUR_POLICY nativeRadius,
 * SHADE_ACQUIRE, FIRST_VISIBLE_MATERIAL, PANEL_DIM_RAMP), times in ms from SHADE_OPEN_BEGIN. R5d ran
 * the dim 240 ms from the decision: gen 12 whole at +276 ms, gen 18 at +327 ms, while SystemUI's blur
 * was settled (52 px) by +63 ms. The coupled dim follows the native reveal instead.
 */
public class OpeningDimReplayTest {
    private static final int RAMP = DimRamp.DEFAULT_MS;
    private static final float PANEL_DIM = 0.17f;

    /** Gen 12: native radius samples {t, px}; decision +30 ms (shared-commit, age 21), first card drawn +45 ms. */
    private static final int[][] GEN12 = { {0, 0}, {11, 6}, {18, 22}, {27, 42}, {35, 48}, {58, 51}, {63, 52} };
    /** Gen 18: native radius samples; first card drawn +50 ms (native material), decision +86 ms. */
    private static final int[][] GEN18 = { {0, 0}, {21, 22}, {35, 40}, {44, 48}, {89, 52} };

    private static int radiusAt(int[][] samples, long t) {
        int r = 0;
        for (int[] s : samples) if (s[0] <= t) r = s[1];
        return r;
    }
    private static float reveal(int[][] samples, long t) { return DimRamp.reveal(radiusAt(samples, t), DimRamp.NATIVE_FULL_RADIUS); }

    /** First time (ms, 1 ms steps) the opening's dim is whole, evaluated as every frame would. */
    private static long wholeAt(DimRamp.Opening o, int[][] samples, long from) {
        for (long t = from; t < 2000; t++) if (o.level(t, reveal(samples, t), RAMP) >= 1f) return t;
        return -1;
    }

    @Test public void gen12IsCoupledAndWholeWithTheNativeRevealNotAfterIt() {
        DimRamp.Opening o = new DimRamp.Opening(30, reveal(GEN12, 30), false);
        assertTrue("decided before any card was drawn", o.coupled);
        assertTrue("cards take their level at the decision, before their first draw (+45)", o.cardsDimmed(0f));
        float atDrawn = o.level(45, reveal(GEN12, 45), RAMP);
        assertTrue("dim already rising with the reveal at the first drawn card: " + atDrawn, atDrawn > 0.2f);
        long whole = wholeAt(new DimRamp.Opening(30, reveal(GEN12, 30), false), GEN12, 30);
        assertTrue("whole " + whole + " ms after open (R5d: 276)", whole > 0 && whole <= 30 + DimRamp.CATCH_UP_MS);
        assertEquals("the settled dim is R5d's (0x2b)", 0x2b, DimRamp.alpha(PANEL_DIM, 1f));
    }

    @Test public void gen18AsRecordedIsLateAndKeepsTheR5Ramp() {
        // The capture arrived 36 ms after the first card was drawn with native material: the foreground
        // changes too, and the dim keeps R5's time ramp (no step).
        DimRamp.Opening o = new DimRamp.Opening(86, reveal(GEN18, 86), true);
        assertFalse(o.coupled);
        for (long t = 86; t <= 86 + RAMP; t += 8)
            assertEquals(DimRamp.level(t, 86, RAMP), o.level(t, reveal(GEN18, t), RAMP), 1e-6f);
        DimRamp.Opening p = new DimRamp.Opening(86, reveal(GEN18, 86), true);
        assertFalse("cards at the midpoint, as R5d", p.cardsDimmed(0.4f));
        assertTrue(p.cardsDimmed(0.5f));
    }

    @Test public void gen18WithAFreshPreviewIsDecidedAtTheOpeningAndFollowsTheReveal() {
        // R5e: the closed shade's preview is captured again (CaptureHub, no window surface to exclude),
        // so the opening adopts it at SHADE_OPEN_BEGIN (shared-live) with the reveal at 0.
        DimRamp.Opening o = new DimRamp.Opening(0, reveal(GEN18, 0), false);
        assertTrue(o.coupled);
        for (int[] s : GEN18) {
            float l = new DimRamp.Opening(0, 0f, false).level(s[0], reveal(GEN18, s[0]), RAMP);
            assertEquals("level = native reveal at +" + s[0], s[1] / 52f, l, 1e-6f);
        }
        long whole = wholeAt(o, GEN18, 0);
        assertEquals("whole when SystemUI's blur is settled (R5d: 327)", 89, whole);
    }

    @Test public void theCoupledLevelNeverStepsBackWhileTheRevealRises() {
        for (long decided : new long[] { 0, 11, 30 }) {
            DimRamp.Opening o = new DimRamp.Opening(decided, reveal(GEN12, decided), false);
            float last = 0f, maxStep = 0f;
            for (long t = decided; t <= 200; t++) {
                float l = o.level(t, reveal(GEN12, t), RAMP);
                assertTrue("no second transition: level fell at +" + t, l >= last - 1e-6f);
                maxStep = Math.max(maxStep, l - last);
                last = l;
            }
            assertEquals(1f, last, 0f);
            // The largest per-ms rise is the native reveal's own (or the short catch-up's), never a whole step.
            assertTrue("decided +" + decided + ": max step " + maxStep, maxStep < 0.45f);
        }
    }

    @Test public void onceWholeTheClosingKeepsTheDimAsR4() {
        DimRamp.Opening o = new DimRamp.Opening(0, 0f, false);
        assertEquals(1f, o.level(70, 1f, RAMP), 0f);
        assertTrue(o.whole());
        for (int r : new int[] { 51, 48, 34, 9, 1, 0 })
            assertEquals("closing radius " + r, 1f, o.level(2000, DimRamp.reveal(r, 52), RAMP), 0f);
    }

    @Test public void aReversalBeforeTheDimIsWholeFollowsTheBlurDown() {
        DimRamp.Opening o = new DimRamp.Opening(0, 0f, false);
        assertEquals(40 / 52f, o.level(30, DimRamp.reveal(40, 52), RAMP), 1e-6f);
        assertEquals(10 / 52f, o.level(60, DimRamp.reveal(10, 52), RAMP), 1e-6f);
        assertFalse(o.whole());
    }

    @Test public void aStalledRevealIsCompletedByTheRampAfterTheStall() {
        DimRamp.Opening o = new DimRamp.Opening(0, 0f, false);
        assertEquals(0.5f, o.level(DimRamp.STALL_MS, 0.5f, RAMP), 1e-6f);
        assertEquals(1f, o.level(DimRamp.STALL_MS + RAMP, 0.5f, RAMP), 0f);
    }

    @Test public void rampZeroKeepsTheR4Step() {
        assertEquals(1f, new DimRamp.Opening(0, 0f, false).level(0, 0f, 0), 0f);
        assertEquals(1f, new DimRamp.Opening(0, 0f, true).level(0, 0f, 0), 0f);
    }

    @Test public void revealIsTheNativeRadiusShare() {
        assertEquals(0f, DimRamp.reveal(0, 52), 0f);
        assertEquals(0f, DimRamp.reveal(-1, 52), 0f);
        assertEquals(0.5f, DimRamp.reveal(26, 52), 1e-6f);
        assertEquals(1f, DimRamp.reveal(60, 52), 0f);
        assertEquals(0f, DimRamp.reveal(30, 0), 0f);
    }

    @Test public void aDecisionAfterTheRevealIsCompleteIsLate() {
        assertFalse(new DimRamp.Opening(100, 1f, false).coupled);
    }
}
