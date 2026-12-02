package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NotificationPlacementTest {
    private static final float H = 3120;

    /** R17c N1 numbers: stackY 1214, content 696; head 1100..1480 (screenshot), plugin floor 2700. */
    @Test public void theStackStartsBelowTheHeadWhenItFits() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 1100, 1480);
        float start = 1214 + p.shift();
        assertEquals("belowHead", p.why());
        assertEquals(1480 + NotificationPlacement.MARGIN * H, start, .5f);
        assertTrue(start + 696 <= 2700);
    }

    @Test public void tooManyCardsGoLowestAndOfferOnlyTheRoomBelowTheHead() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 1600, H, 2700, 1100, 1480);
        assertEquals("overflow", p.why());
        assertEquals("never past the floor", 0f, p.shift(), 0f); // 1214 + 1600 > 2700 already
        float room = 2700 - (1480 + NotificationPlacement.MARGIN * H);
        assertEquals(room, p.room(), .5f);
    }

    @Test public void aHeadAboveSamsungsStartLeavesTheStackAlone() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 300, 900);
        assertEquals("clear", p.why());
        assertEquals(0f, p.shift(), 0f);
        assertEquals(-1f, p.room(), 0f);
    }

    @Test public void withoutASubjectItBehavesLikeInferiorToTheFloor() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, Float.NaN, Float.NaN);
        assertEquals("noSubject", p.why());
        assertEquals(2700 - 1214 - 696, p.shift(), 0f);
    }

    @Test public void atLeastOneCardStaysReachable() {
        NotificationPlacement.Plan p = NotificationPlacement.plan(1214, 696, H, 2700, 1100, 2650);
        assertTrue(p.room() >= NotificationPlacement.MIN_ROOM * H);
    }

    @Test public void nothingToPlace() {
        assertEquals("none", NotificationPlacement.plan(1214, 0, H, 2700, 1100, 1480).why());
    }

    /** A portrait profile: hair → head (≈340 px) → neck (≈200) → shoulders (≈800). */
    @Test public void theHeadEndsAtTheNeckNotAtTheBodysBottom() {
        int[] w = {120, 220, 300, 330, 340, 340, 335, 320, 290, 250, 210, 200, 205, 400, 700, 800, 820, 830, 830};
        float bottom = NotificationPlacement.headBottom(w, 1100, 40);
        assertEquals(1100 + 11 * 40, bottom, 0f);
    }

    @Test public void withoutANeckTheHeadIsCappedAtOneAndAHalfWidths() {
        int[] w = new int[40];
        java.util.Arrays.fill(w, 300);
        float bottom = NotificationPlacement.headBottom(w, 1000, 20);
        assertEquals(1000 + 1.5f * 300, bottom, 0f);
    }

    @Test public void anEmptyProfileHasNoHead() {
        assertTrue(Float.isNaN(NotificationPlacement.headBottom(new int[5], 0, 10)));
        assertTrue(Float.isNaN(NotificationPlacement.headBottom(null, 0, 10)));
    }
}
