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

    /** R20: the composition's top is fixed by the movable area's top, not by the moving clock. */
    @Test public void compositionTopFromTheMovableArea() {
        assertEquals(128, LockLayout.composition(306, 128, -1, true, 1f));
        assertEquals(217, LockLayout.composition(306, 128, -1, true, .5f));
        assertEquals(306, LockLayout.composition(306, 128, -1, true, 0f));
        assertEquals(306, LockLayout.composition(306, 128, -1, false, 1f));
        assertEquals(178, LockLayout.lift(306, 128, -1, true, 1f));
        assertEquals(0, LockLayout.lift(-1, 128, -1, true, 1f));
    }

    /**
     * Samsung anchors the clock's bottom (L3: top 306 at height 841, 372 at 775): a clock grown by
     * the lift already has its top at the composition's; it is not lifted a second time.
     */
    @Test public void grownClockIsNotLiftedTwice() {
        int composition = LockLayout.composition(306, 128, -1, true, .5f);
        assertEquals("native height: lifted to the composition", 217, LockLayout.place(306, composition));
        assertEquals("grown by the lift: already there", 217, LockLayout.place(217, composition));
        assertEquals("a shorter clock (expansion < 100 %) keeps the chosen top", 217, LockLayout.place(372, composition));
        assertEquals("never moved down", 150, LockLayout.place(150, composition));
    }
}
