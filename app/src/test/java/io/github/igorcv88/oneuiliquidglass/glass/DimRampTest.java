package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** PR 235 R5: the panel dim's onset (gen 20: 0 -> 0x2b000000 in one blur update over a light app). */
public class DimRampTest {
    private static final float DIM = 0.17f; // approved paneldim: alpha 0x2b

    @Test public void zeroRampIsTheR4Step() {
        assertEquals(1f, DimRamp.level(1000, 1000, 0), 0f);
        assertEquals(0x2b, DimRamp.alpha(DIM, DimRamp.level(1000, 1000, 0)));
    }

    @Test public void startsAtZeroEndsWholeAndNeverOvershoots() {
        assertEquals(0, DimRamp.alpha(DIM, DimRamp.level(1000, 1000, 240)));
        assertEquals(0x2b, DimRamp.alpha(DIM, DimRamp.level(1240, 1000, 240)));
        assertEquals(0x2b, DimRamp.alpha(DIM, DimRamp.level(5000, 1000, 240)));
        assertEquals(0, DimRamp.alpha(DIM, DimRamp.level(900, 1000, 240))); // clock before start
    }

    /** Monotonic in time: a late or repeated blur call (cancel, reversal) never takes the dim back. */
    @Test public void monotonicAndSmallStepsAt120Hz() {
        int last = 0, maxStep = 0;
        for (long t = 1000; t <= 1300; t += 8) {
            int a = DimRamp.alpha(DIM, DimRamp.level(t, 1000, 240));
            assertTrue(a >= last);
            maxStep = Math.max(maxStep, a - last);
            last = a;
        }
        assertEquals(0x2b, last);
        // The R4 step was 43/255 of black in one update; the ramp's largest per-frame step
        // is 3/255 (peak smoothstep slope 1.5/240 ms x 43 x 8 ms, rounded).
        assertTrue("step " + maxStep, maxStep <= 3);
    }

    @Test public void smoothstepEnds() {
        float early = DimRamp.level(1012, 1000, 240), late = DimRamp.level(1228, 1000, 240);
        assertTrue(early < 0.01f);
        assertTrue(late > 0.99f);
        assertEquals(0.5f, DimRamp.level(1120, 1000, 240), 1e-6f);
    }

    /** The cards' discrete profile-2 dim level switches when the panel's dim is half way. */
    @Test public void cardsSwitchAtTheMidpoint() {
        assertFalse(DimRamp.cardsDimmed(DimRamp.level(1110, 1000, 240)));
        assertTrue(DimRamp.cardsDimmed(DimRamp.level(1120, 1000, 240)));
        assertTrue(DimRamp.cardsDimmed(DimRamp.level(1000, 1000, 0)));
    }

    @Test public void noDimNoAlpha() {
        assertEquals(0, DimRamp.alpha(0f, 1f));
        assertEquals(1, DimRamp.alpha(DIM, 0.001f));
    }
}
