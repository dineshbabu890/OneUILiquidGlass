package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NotificationAnchorTest {
    private static final int I = NotificationAnchor.INFERIOR, S = NotificationAnchor.SAMSUNG;

    @Test public void samsungModeNeverMovesTheStack() {
        assertEquals(0f, NotificationAnchor.offset(S, 900, 600, 3000, 400, 0, 0, 0), 0f);
    }

    @Test public void inferiorEndsTheStackAtSamsungsBottomMargin() {
        // Stack 900..1500, limit 3000 - 400 = 2600: moved down by 1100, ending at 2600.
        float shift = NotificationAnchor.offset(I, 900, 600, 3000, 400, 0, 0, 0);
        assertEquals(1100f, shift, 0f);
        assertEquals(2600f, 900 + shift + 600, 0f);
    }

    @Test public void aStackThatAlreadyFillsTheRoomStaysWhereSamsungPutIt() {
        assertEquals(0f, NotificationAnchor.offset(I, 900, 1800, 3000, 400, 0, 0, 0), 0f);
        assertEquals("never upward", 0f, NotificationAnchor.offset(I, 900, 2000, 3000, 400, 0, 0, 0), 0f);
    }

    @Test public void noNotificationsOrNoKeyguardMarginMeansNoShift() {
        assertEquals(0f, NotificationAnchor.offset(I, 900, 0, 3000, 400, 0, 0, 0), 0f);
        assertEquals("off keyguard Samsung writes -1", 0f, NotificationAnchor.offset(I, 900, 600, 3000, -1, 0, 0, 0), 0f);
        assertEquals(0f, NotificationAnchor.offset(I, 900, 600, 0, 400, 0, 0, 0), 0f);
    }

    @Test public void theShiftFadesContinuouslyIntoTheShadeAodAndQs() {
        assertEquals(550f, NotificationAnchor.offset(I, 900, 600, 3000, 400, 0, .5f, 0), 1e-3f);
        assertEquals(0f, NotificationAnchor.offset(I, 900, 600, 3000, 400, 0, 1, 0), 0f);
        assertEquals("AOD", 0f, NotificationAnchor.offset(I, 900, 600, 3000, 400, 1, 0, 0), 0f);
        assertEquals("QS", 0f, NotificationAnchor.offset(I, 900, 600, 3000, 400, 0, 0, 1), 0f);
        assertEquals(275f, NotificationAnchor.offset(I, 900, 600, 3000, 400, .5f, 0, .5f), 1e-3f);
        assertEquals("NaN is not resting", 0f, NotificationAnchor.offset(I, 900, 600, 3000, 400, Float.NaN, 0, 0), 0f);
    }

    @Test public void modeParsesTheSavedValue() {
        assertEquals(S, NotificationAnchor.mode((String) null));
        assertEquals(S, NotificationAnchor.mode("0"));
        assertEquals(I, NotificationAnchor.mode("1"));
        assertEquals(I, NotificationAnchor.mode("1.0"));
        assertEquals(NotificationAnchor.ADAPTIVE, NotificationAnchor.mode("2"));
        assertEquals(S, NotificationAnchor.mode("7"));
        assertEquals(S, NotificationAnchor.mode("x"));
    }

    /**
     * R21: the wake descent follows Samsung's doze animation eased (smoothstep): it starts and
     * settles gently instead of linearly. No animator of its own; the drags stay linear.
     */
    @Test public void theWakeDescentIsEasedOnSamsungsDozeAnimation() {
        assertEquals(0f, NotificationAnchor.rest(1f, 0f, 0f), 0f);
        assertEquals(1f, NotificationAnchor.rest(0f, 0f, 0f), 0f);
        assertEquals(.5f, NotificationAnchor.rest(.5f, 0f, 0f), 1e-6);
        assertTrue("slow start", NotificationAnchor.rest(.9f, 0f, 0f) < .1f * .5f);
        assertTrue("gentle settle", 1f - NotificationAnchor.rest(.1f, 0f, 0f) < .1f * .5f);
        float previous = 0f;
        for (int i = 0; i <= 100; i++) {
            float r = NotificationAnchor.rest(1f - i / 100f, 0f, 0f);
            assertTrue("monotonic", r >= previous);
            assertTrue("no step larger than linear's twice", r - previous <= .0151f);
            previous = r;
        }
        assertEquals("a drag stays linear", .3f, NotificationAnchor.rest(0f, .7f, 0f), 1e-6);
    }
}
