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
    private static final Rect LIFTED = new Rect(96, 128, 1344, 1164);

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

    /**
     * R21 L5, 50 %: ut0 returned [96,302][1344,1112] in the lifted area; R21 moved it up by the
     * freed height again (124 < 128, rejected). Its top goes where the clock is drawn, the area's
     * top, with its height kept.
     */
    @Test public void r21HalfExpansionIsPlacedOnceAtTheDrawnTop() {
        StretchSave.Placed placed = StretchSave.place(new Rect(96, 302, 1344, 1112), LIFTED);
        assertEquals(new Rect(96, 128, 1344, 938), placed.clock());
        assertTrue(placed.valid());
        assertTrue("Samsung's manager saves it", StretchSave.accepted(placed.clock(), LIFTED));
        assertEquals((1164 - 938) / 1036f, placed.bottomRatio(), 1e-6);
    }

    /**
     * R21 L5, 100 %: ut0 returned [96,144][1344,1164], already inside the lifted area; R21 made it
     * [96,-34][1344,986] (39 rejections). It stays a 1020 px clock: taller than 50 %'s 810 and than
     * Samsung's whole 858 px movable run, its bottom within Samsung's bottom limit.
     */
    @Test public void r21FullExpansionIsATallerClockNotAMovedOne() {
        StretchSave.Placed half = StretchSave.place(new Rect(96, 302, 1344, 1112), LIFTED);
        StretchSave.Placed full = StretchSave.place(new Rect(96, 144, 1344, 1164), LIFTED);
        assertEquals(new Rect(96, 128, 1344, 1148), full.clock());
        assertTrue(full.valid());
        assertTrue(StretchSave.accepted(full.clock(), LIFTED));
        assertEquals("height kept", 1020, full.clock().height());
        assertTrue("100 % is taller than 50 %", full.clock().height() > half.clock().height());
        assertEquals("same top: the extra height goes down to the limit", half.clock().top, full.clock().top);
        assertTrue("bottom limit kept", full.clock().bottom <= LIFTED.bottom);
        assertTrue("uses the freed band", full.clock().height() > SAMSUNG.height());
    }

    @Test public void aRectAlreadyAtTheDrawnTopIsNeverMovedAgain() {
        Rect k = new Rect(96, 128, 1344, 1148);
        StretchSave.Placed once = StretchSave.place(k, LIFTED);
        assertEquals(k, StretchSave.place(once.clock(), LIFTED).clock());
        assertNotSame(k, once.clock());
    }

    @Test public void aClockAsTallAsTheAreaFillsItExactly() {
        StretchSave.Placed placed = StretchSave.place(new Rect(96, 302, 1344, 1338), LIFTED);
        assertEquals(LIFTED, placed.clock());
        assertTrue(placed.valid());
        assertEquals(0f, placed.bottomRatio(), 0f);
    }

    @Test public void aClockTallerThanTheWholeAreaStaysSamsungsAndIsRejected() {
        Rect k = new Rect(96, 100, 1344, 1200);
        StretchSave.Placed placed = StretchSave.place(k, LIFTED);
        assertFalse(placed.valid());
        assertEquals(k, placed.clock());
        assertFalse("Samsung's validation stays", StretchSave.accepted(placed.clock(), LIFTED));
    }

    /** computed, valid, persisted and applied are separate stages; a rejected rect never confirms. */
    @Test public void theStagesAreKeptApart() {
        StretchSave.Ledger l = new StretchSave.Ledger();
        java.util.List<Float> h = java.util.List.of(2.13f);
        assertEquals(StretchSave.Stage.REJECTED, l.solved("s", h, new Rect(96, -34, 1344, 986), LIFTED));
        assertEquals("a rejected solve is never persisted", StretchSave.Stage.REJECTED, l.persisted("s", h));
        assertEquals(null, l.solved("s", java.util.List.of(), new Rect(96, 128, 1344, 1148), LIFTED));
        assertEquals(StretchSave.Stage.VALID, l.solved("s", h, new Rect(96, 128, 1344, 1148), LIFTED));
        assertEquals("not drawn before it is saved", StretchSave.Stage.VALID, l.drawn(128));
        assertEquals("another scene's save", StretchSave.Stage.VALID, l.persisted("t", h));
        assertEquals(StretchSave.Stage.PERSISTED, l.persisted("s", h));
        assertEquals("drawn elsewhere", StretchSave.Stage.PERSISTED, l.drawn(302));
        assertEquals(StretchSave.Stage.APPLIED, l.drawn(128));
    }
}
