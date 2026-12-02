package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NotificationPlacementTest {
    private static final float H = 3120, STEP = 8;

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

    /** A3: subject 1146 px wide, "head" 8 px tall (top 822, chin 830): a stray top row, not a head. */
    @Test public void aHeadFromAStrayTopRowIsRejected() {
        int[] w = new int[300];
        w[0] = 10; // a thin strand at the very top
        for (int i = 2; i < w.length; i++) w[i] = 1100;
        NotificationPlacement.Region r = NotificationPlacement.region(w, 822, STEP, H);
        assertEquals("the strand is not the subject's top", 822 + 2 * STEP, r.top(), 0f);
        assertTrue("head height from the real head: " + (r.chin() - r.top()), r.chin() - r.top() > 500);
    }

    @Test public void aHeadTooSmallToBeCredibleIsNoRegion() {
        int[] w = new int[200];
        java.util.Arrays.fill(w, 20);
        assertFalse(NotificationPlacement.region(w, 822, STEP, H).valid());
    }

    /** Widths per STEP rows from top: piecewise (y from the subject top, width). */
    private static int[] profile(float[][] segments, int total) {
        int[] w = new int[(int) (total / STEP)];
        for (int i = 0; i < w.length; i++) {
            float y = i * STEP;
            float[] last = segments[0];
            for (float[] seg : segments) if (y >= seg[0]) last = seg;
            w[i] = Math.round(last[1]);
        }
        return w;
    }

    /** R18 obelisk photo: head 476 wide from 934, chin at 1494, collar ~1775, shoulders 1716. */
    @Test public void obeliskTheCardsStartBelowTheCollarNotOnTheChin() {
        int[] w = profile(new float[][] {{0, 300}, {40, 420}, {120, 476}, {400, 440}, {520, 330}, {560, 300},
                {640, 340}, {782, 760}, {900, 900}}, 2186);
        NotificationPlacement.Region r = NotificationPlacement.region(w, 934, STEP, H);
        assertEquals(1494, r.chin(), 40);
        assertTrue("collar at or below the shirt's neckline: " + r.collar(), r.collar() >= 1740 && r.collar() <= 1900);
        assertTrue("margin scales with the head", r.bottom() - r.collar() >= 50);
    }

    /** R18 sea photo: hair, beard and shoulders widen monotonically (the old rule took the shoulders as the head). */
    @Test public void seaTheShouldersAreNotMistakenForTheHead() {
        int[] w = profile(new float[][] {{0, 330}, {60, 440}, {200, 470}, {560, 400}, {640, 330}, {700, 700},
                {800, 900}, {1100, 1000}}, 2410);
        NotificationPlacement.Region r = NotificationPlacement.region(w, 710, STEP, H);
        assertEquals(1350, r.chin(), 60);
        assertTrue("well above the old 2309: " + r.bottom(), r.bottom() < 1950);
        assertTrue(r.collar() > r.chin());
    }

    @Test public void withoutANeckTheChinIsAtOnePointThreeHeadWidths() {
        int[] w = new int[300];
        java.util.Arrays.fill(w, 300);
        NotificationPlacement.Region r = NotificationPlacement.region(w, 1000, STEP, H);
        assertEquals(1000 + 1.3f * 300, r.chin(), STEP);
    }

    @Test public void anEmptyProfileHasNoRegion() {
        assertFalse(NotificationPlacement.region(new int[5], 0, 10, H).valid());
        assertFalse(NotificationPlacement.region(null, 0, 10, H).valid());
    }
}
