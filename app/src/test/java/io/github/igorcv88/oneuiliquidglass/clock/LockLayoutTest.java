package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LockLayoutTest {
    @Test public void zeroKeepsSamsungsTop() {
        assertEquals(520, LockLayout.top(520, 110, 300, false, 0f));
    }

    @Test public void hiddenIconFreesItsBandUpToTheStatusBar() {
        assertEquals(110, LockLayout.top(520, 110, 300, true, 1f));
        assertEquals(315, LockLayout.top(520, 110, 300, true, .5f));
    }

    @Test public void visibleIconIsNeverCovered() {
        assertEquals(300, LockLayout.top(520, 110, 300, false, 1f));
        assertEquals("unknown icon extent: Samsung's", 520, LockLayout.top(520, 110, -1, false, 1f));
    }

    @Test public void neverMovesDown() {
        assertEquals(100, LockLayout.top(100, 110, -1, true, 1f));
        assertEquals(250, LockLayout.top(250, 110, 300, false, 1f));
    }
}
