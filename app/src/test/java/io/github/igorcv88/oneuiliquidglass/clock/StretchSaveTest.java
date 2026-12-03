package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Rect;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * R21 (L4: "skip invalid stretch save clockRect=Rect(96, 306 - 1344, 1323), movableArea=Rect(96,
 * 306 - 1344, 1164)"): the expansion must be accepted by Samsung's manager (aod.ws3), not only
 * returned by the solver.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class StretchSaveTest {
    private static final Rect SAMSUNG = new Rect(96, 306, 1344, 1164);

    @After public void clear() {
        LockLayout.resetArea();
    }

    @Test public void theR20ResultIsRejectedBySamsungsRule() {
        assertFalse(StretchSave.accepted(new Rect(96, 306, 1344, 1323), SAMSUNG));
    }

    @Test public void theMovableAreaStartsAtTheFreedTopAsANewRect() {
        Rect area = LockLayout.area(SAMSUNG, 178);
        assertEquals(new Rect(96, 128, 1344, 1164), area);
        assertNotSame(SAMSUNG, area);
        assertEquals("Samsung's rect untouched", 306, SAMSUNG.top);
        assertEquals(178, LockLayout.freed(area.top));
        assertEquals("never lifted twice", 128, LockLayout.area(new Rect(area), 178).top);
    }

    @Test public void withoutAFreedHeightSamsungsAreaStays() {
        assertSame(SAMSUNG, LockLayout.area(SAMSUNG, 0));
        assertEquals(0, LockLayout.freed(306));
    }

    /** 100 %: the clock solved 1017 px tall from Samsung's top is placed from the freed top. */
    @Test public void theFullExpansionIsAcceptedOnceInTheFreedFrame() {
        Rect area = LockLayout.area(SAMSUNG, 178);
        StretchSave.Placed placed = StretchSave.place(new Rect(96, 306, 1344, 1323), area, 178);
        assertEquals(new Rect(96, 128, 1344, 1145), placed.clock());
        assertTrue("Samsung's manager saves it", StretchSave.accepted(placed.clock(), area));
        assertEquals((1164 - 1145) / (float) (1164 - 128), placed.bottomRatio(), 1e-6);
        assertTrue("the numerals grew: 1017 > Samsung's 858", placed.clock().height() > SAMSUNG.height());
    }

    @Test public void aClockTallerThanTheFreedRunIsStillRejected() {
        Rect area = LockLayout.area(SAMSUNG, 178);
        StretchSave.Placed placed = StretchSave.place(new Rect(96, 306, 1344, 1400), area, 178);
        assertFalse("Samsung's validation stays", StretchSave.accepted(placed.clock(), area));
        assertEquals(0f, placed.bottomRatio(), 0f);
    }

    @Test public void nothingFreedLeavesTheResultAsSamsungsSolverGaveIt() {
        Rect k = new Rect(96, 306, 1344, 1100);
        StretchSave.Placed placed = StretchSave.place(k, SAMSUNG, 0);
        assertEquals(k, placed.clock());
        assertTrue(StretchSave.accepted(placed.clock(), SAMSUNG));
    }
}
