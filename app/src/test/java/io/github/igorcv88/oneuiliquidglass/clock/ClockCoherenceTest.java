package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ClockCoherenceTest {
    @Test public void aReadySlotWaitsForItsFlatSiblings() {
        assertTrue(ClockCoherence.hold(false, 1, 0));
        assertTrue(ClockCoherence.hold(false, 4, 182));
    }

    @Test public void nothingIsHeldWithoutAFlatSiblingOrForAFlatSlot() {
        assertFalse("static photo: every field cached", ClockCoherence.hold(false, 0, -1));
        assertFalse("the flat slot itself is already transmission-only", ClockCoherence.hold(true, 2, 10));
    }

    @Test public void aSlowRasterNeverHoldsTheClockPastTheLimit() {
        assertFalse(ClockCoherence.hold(false, 1, ClockCoherence.LIMIT_MS));
        assertFalse(ClockCoherence.hold(false, 1, 10_000));
        assertEquals(400, ClockCoherence.remaining(100));
        assertEquals(0, ClockCoherence.remaining(900));
    }
}
