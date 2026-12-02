package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;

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
}
