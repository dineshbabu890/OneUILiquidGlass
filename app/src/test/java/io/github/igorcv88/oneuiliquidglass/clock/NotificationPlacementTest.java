package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NotificationPlacementTest {
    private static final float H = 3120, STEP = 8;

    @Test public void theStackStartsAtTheClearLineWhenItFits() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 934, 1830);
        assertEquals("belowHead", p.why());
        assertEquals(1830, 1214 + p.shift(), .5f);
    }

    @Test public void tooManyCardsGoLowestAndOfferOnlyTheRoomBelowTheCollar() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 1600, H, 2700, 934, 1830);
        assertEquals("overflow", p.why());
        assertEquals(0f, p.shift(), 0f);
        assertEquals(2700 - 1830, p.room(), .5f);
    }

    @Test public void aRegionAboveSamsungsStartLeavesTheStackAlone() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 300, 900);
        assertEquals("clear", p.why());
        assertEquals(0f, p.shift(), 0f);
    }

    @Test public void withoutASubjectItGoesToTheFloor() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, Float.NaN, Float.NaN);
        assertEquals("noSubject", p.why());
        assertEquals(2700 - 1214 - 696, p.shift(), 0f);
    }

    @Test public void atLeastOneCardStaysReachable() {
        assertTrue(NotificationPlacement.plan(1214, 696, H, 2700, 934, 2690).room() >= NotificationPlacement.MIN_ROOM * H);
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
