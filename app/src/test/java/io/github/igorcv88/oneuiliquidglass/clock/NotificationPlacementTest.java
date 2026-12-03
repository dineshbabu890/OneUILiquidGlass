package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NotificationPlacementTest {
    private static final float H = 3120;

    /** One full card (221 px, R3 ROW_FRAME), the overflow shelf and the gaps between them. */
    private static final float NEED = 221 + 64 + 2 * 12;

    @Test public void theStackStartsAtTheClearLineWhenItFits() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 934, 1830, NEED);
        assertEquals("belowHead", p.why());
        assertEquals(1830, 1214 + p.shift(), .5f);
    }

    @Test public void tooManyCardsStartBelowTheCollarAndOverflow() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 1600, H, 2700, 934, 1830, NEED);
        assertEquals("overflow", p.why());
        assertEquals("below the collar, not on the head", 1830, 1214 + p.shift(), .5f);
        assertEquals(2700 - 1830, p.room(), .5f);
    }

    @Test public void aRegionAboveSamsungsStartLeavesTheStackAlone() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 300, 900, NEED);
        assertEquals("clear", p.why());
        assertEquals(0f, p.shift(), 0f);
    }

    /** R20 (P3: plan=noSubject shift=785 room=-1): no identified region keeps Samsung's position. */
    @Test public void withoutASubjectSamsungsPositionStays() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(943, 456, H, 2184, Float.NaN, Float.NaN, NEED);
        assertEquals("noSubject", p.why());
        assertEquals(0f, p.shift(), 0f);
        assertEquals(-1f, p.room(), 0f);
    }

    /**
     * R20: the second notification turned every card into a minimized one: 8 % of the height did
     * not hold a full card plus the shelf. The room is never under one card + shelf + gaps; when the
     * region below the subject is shorter, the stack starts just high enough (least overlap).
     */
    @Test public void oneFullCardAndTheShelfAlwaysFit() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 2 * 221, H, 2700, 934, 2600, NEED);
        assertEquals("capacity", p.why());
        assertEquals(NEED, p.room(), .5f);
        assertEquals("ends at the floor", 2700 - NEED, 1214 + p.shift(), .5f);
        assertTrue("the start never goes above Samsung's", p.shift() >= 0);
    }

    @Test public void whenEvenSamsungsStartCannotHoldACardSamsungsCapacityStays() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(2500, 221, H, 2700, 934, 2690, NEED);
        assertEquals(0f, p.shift(), 0f);
        assertEquals(-1f, p.room(), 0f);
    }

    @Test public void unknownCardHeightFallsBackToSamsung() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 934, 1830, Float.NaN);
        assertEquals(0f, p.shift(), 0f);
        assertEquals(-1f, p.room(), 0f);
    }
}
