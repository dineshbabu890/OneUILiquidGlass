package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Rect;
import android.graphics.Region;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round 17: the stretch solver as decompiled ({@code aod.o97}, {@code vi1.E}, {@code ee5}) and the
 * Depth area policy. Five slots (HH:MM as Samsung measures them), min 300 px, max 1200 px tall,
 * on a 1440x3120 display; the movable area ends at 2400 (widgets below).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class StretchAreaTest {
    static final int W = 1440, H = 3120, TOP = 600;
    static final Rect MOVABLE = new Rect(0, TOP, W, 2400);

    static Rect[] slots(int height) {
        Rect[] r = new Rect[5];
        for (int i = 0; i < 5; i++) r[i] = new Rect(120 + i * 240, TOP, 120 + i * 240 + 200, TOP + height);
        return r;
    }

    static final Rect[] MIN = slots(300), MAX = slots(1200), DEF = slots(400);

    /** bt2.b as decompiled: background ∩ movable area, minus the shortcut area. */
    static Region bt2(Region background, Rect shortcut) {
        Region exclusive = new Region(0, 0, W, H);
        exclusive.op(MOVABLE, Region.Op.DIFFERENCE);
        if (shortcut != null) exclusive.op(shortcut, Region.Op.UNION);
        Region out = new Region(background);
        out.op(exclusive, Region.Op.DIFFERENCE);
        return out;
    }

    /** A subject under the clock: Samsung's background region is the display minus the subject. */
    static Region backgroundWithSubject() {
        Region bg = new Region(0, 0, W, H);
        bg.op(new Rect(400, 1100, 1040, H), Region.Op.DIFFERENCE); // person under the middle digits
        return bg;
    }

    static List<Float> solveHeights(Region region) {
        StretchArea.Solve s = StretchArea.solve(region, MIN, MAX, DEF);
        return StretchArea.heights(MIN, s.result(), 0, 1f);
    }

    @Test public void freeHeightIsTheIntersectionRun() {
        Region r = new Region(0, 0, W, 1500);
        assertEquals(900, StretchArea.freeHeight(r, MAX[0]));
        assertEquals(1200, StretchArea.freeHeight(new Region(0, 0, W, H), MAX[0]));
    }

    @Test public void wholeAreaReachesTheMaxRects() {
        StretchArea.Solve s = StretchArea.solve(new Region(0, 0, W, H), MIN, MAX, DEF);
        assertEquals(StretchArea.FULL, s.type());
        for (float h : StretchArea.heights(MIN, s.result(), 0, 1f)) assertEquals(4f, h, 1e-4);
    }

    @Test public void samsungLayoutAvoidsTheSubjectPerDigit() {
        Region samsung = bt2(backgroundWithSubject(), null);
        assertEquals(StretchArea.PARTIAL, StretchArea.solve(samsung, MIN, MAX, DEF).type());
        List<Float> h = solveHeights(samsung);
        // Outer digits grow to the max rect; the ones over the subject stop at its top (1100).
        assertEquals(4f, h.get(0), 1e-4);
        assertEquals(500f / 300f, h.get(2), 1e-4);
        assertEquals(4f, h.get(4), 1e-4);
    }

    @Test public void envelopeLayoutWasCappedByTheEnvelope() {
        // Rounds 12–16: the solver got the bounds of bt2's output. A background whose free space
        // ends above the subject's top (1100) gives a box ending there: uniform, short heights.
        Region bg = new Region(0, 0, W, 1100);
        Region envelope = new Region(bt2(bg, null).getBounds());
        List<Float> h = solveHeights(envelope);
        for (float v : h) assertEquals(500f / 300f, v, 1e-4);
    }

    @Test public void depthAreaFillsTheMovableAreaWhateverTheSubject() {
        // Round 17: with Depth, bt2 gets the whole display as background.
        Region depth = bt2(StretchArea.wholeDisplay(W, H), null);
        assertEquals(MOVABLE, depth.getBounds());
        List<Float> h = solveHeights(depth);
        for (float v : h) assertEquals(4f, v, 1e-4);
        // Same result with or without a subject: the background no longer carries it.
        assertEquals(h, solveHeights(bt2(StretchArea.wholeDisplay(W, H), null)));
    }

    @Test public void depthAreaStopsAtWidgets() {
        Rect[] max = slots(2000); // ceiling below the movable area's bottom (2400 - 600 = 1800)
        Region depth = bt2(StretchArea.wholeDisplay(W, H), null);
        StretchArea.Solve s = StretchArea.solve(depth, MIN, max, DEF);
        assertEquals(StretchArea.PARTIAL, s.type());
        for (float v : StretchArea.heights(MIN, s.result(), 0, 1f)) assertEquals(1800f / 300f, v, 1e-4);
    }

    @Test public void depthAreaKeepsShortcutsAsObstacles() {
        // A shortcut overlapping the last slot from 1500 down: that digit stops above it; a box
        // (the old envelope) would have ignored the hole.
        Region depth = bt2(StretchArea.wholeDisplay(W, H), new Rect(1080, 1500, W, 2400));
        List<Float> h = solveHeights(depth);
        assertEquals(4f, h.get(0), 1e-4);
        assertEquals(900f / 300f, h.get(4), 1e-4);
        List<Float> boxed = solveHeights(new Region(depth.getBounds()));
        assertEquals(4f, boxed.get(4), 1e-4);
    }

    @Test public void heightsSubtractTheScaledPadding() {
        List<Float> h = StretchArea.heights(new Rect[] {new Rect(0, 0, 10, 300)}, new Rect[] {new Rect(0, 0, 10, 1200)}, 50, 2f);
        assertEquals((1200f - 100f) / (300f - 100f), h.get(0), 1e-4);
    }

    @Test public void editorFreeStagesAreNamedByTag() {
        assertTrue(StretchArea.editorFreeStage("Stretch__wallpaperCropRectProcess"));
        assertTrue(StretchArea.editorFreeStage("Stretch__BgRegionCropRectProcess"));
        assertFalse(StretchArea.editorFreeStage("Stretch__ObjectRegionProcess"));
        assertFalse(StretchArea.editorFreeStage("Stretch__ExclusiveRegionProcess"));
    }

    /** Depth layout: whatever the free region, the solver can only answer equal heights. */
    @Test public void uniformLayoutGivesEveryDigitTheMostRestrictiveHeight() {
        // Shortcut box under the last digit at 1500: that digit has 900 free, the others 1200.
        Region layout = bt2(new Region(0, 0, W, H), new Rect(1080, 1500, W, H));
        List<Float> native_ = solveHeights(layout);
        assertNotEquals("Samsung alone: unequal", native_.get(0), native_.get(4));
        List<Float> h = solveHeights(StretchArea.uniformLayout(layout, MIN, MAX, 1f));
        for (Float v : h) assertEquals(900f / 300f, v, 1e-4);
    }

    @Test public void fullExpansionWithRoomIsSamsungsFullStretch() {
        Region layout = bt2(new Region(0, 0, W, H), null);
        StretchArea.Solve s = StretchArea.solve(StretchArea.uniformLayout(layout, MIN, MAX, 1f), MIN, MAX, DEF);
        assertEquals(StretchArea.FULL, s.type());
    }

    @Test public void expansionScalesBetweenMinAndTheSharedHeight() {
        Region layout = bt2(new Region(0, 0, W, H), null);
        List<Float> half = solveHeights(StretchArea.uniformLayout(layout, MIN, MAX, .5f));
        for (Float v : half) assertEquals((300f + 450f) / 300f, v, 1e-4);
        StretchArea.Solve none = StretchArea.solve(StretchArea.uniformLayout(layout, MIN, MAX, 0f), MIN, MAX, DEF);
        assertEquals("0%: Samsung's defaults, equal for all", StretchArea.NO_SPACE, none.type());
    }

    @Test public void theSubjectNeverShapesTheDepthLayout() {
        // The layout is subject-free by construction; the uniform cap keeps it equal even if a
        // caller passed the semantic (subject) region by mistake: no per-digit subject heights.
        List<Float> h = solveHeights(StretchArea.uniformLayout(bt2(backgroundWithSubject(), null), MIN, MAX, 1f));
        for (Float v : h) assertEquals(h.get(0), v, 1e-4);
    }

    @Test public void expansionValueParsesPercent() {
        assertEquals(1f, StretchArea.expansion(null), 0f);
        assertEquals(.35f, StretchArea.expansion("35"), 1e-6);
        assertEquals(1f, StretchArea.expansion("x"), 0f);
        assertEquals(0f, StretchArea.expansion("-5"), 0f);
    }

    @Test public void stashIsBoundByIdentityAndSceneAndTakenOnce() {
        StretchArea.Stash stash = new StretchArea.Stash(2);
        Region semantic = new Region(0, 0, 10, 10), equalButOther = new Region(0, 0, 10, 10);
        Region layout = new Region(0, 0, 20, 20);
        stash.put(semantic, "scene-a", layout);
        assertNull("equal is not the same call", stash.take(equalButOther, "scene-a"));
        assertNull("another scene", stash.take(semantic, "scene-b"));
        stash.put(semantic, "scene-a", layout);
        assertSame(layout, stash.take(semantic, "scene-a"));
        assertNull("one-shot", stash.take(semantic, "scene-a"));
        stash.put(new Region(), "1", layout);
        stash.put(new Region(), "2", layout);
        stash.put(new Region(), "3", layout);
        assertEquals("bounded", 2, stash.size());
    }

    @Test public void logsCarryGeometryOnly() {
        Region r = new Region(0, 0, 10, 10);
        r.op(new Rect(20, 0, 30, 10), Region.Op.UNION);
        assertEquals("[0,0][30,10]/2", StretchArea.describe(r));
        assertEquals("null", StretchArea.describe((Region) null));
        assertEquals("[120,600][1280,900]x5 h0=300", StretchArea.describe(MIN));
    }

    /** R19: 100 % is the real usable height (free run below the max rects' tops), not Samsung's max rects. */
    @Test public void fullExpansionGoesBeyondTheMaxRectsUpToTheFreeRun() {
        // A shortcut under the last digit from 2200: every digit gets that digit's free run.
        Region layout = bt2(new Region(0, 0, W, H), new Rect(1080, 2200, W, H));
        StretchArea.Expansion e = StretchArea.expand(layout, MIN, MAX, 1f);
        assertTrue("beyond", e.beyond());
        assertEquals(2200 - MAX[0].top, e.target());
        StretchArea.Solve s = StretchArea.solve(e.layout(), MIN, e.max(), DEF);
        for (float v : StretchArea.heights(MIN, s.result(), 0, 1f)) assertEquals((float) e.target() / MIN[0].height(), v, 1e-4);
        StretchArea.Expansion half = StretchArea.expand(layout, MIN, MAX, .5f);
        assertEquals(MIN[0].height() + Math.round(.5f * (e.target() - MIN[0].height())), half.target());
        assertSame("within the max rects: Samsung's own", MAX, StretchArea.expand(layout, MIN, MAX, 0f).max());
    }

    @Test public void expansionWithMismatchedRectsKeepsTheLayout() {
        Region layout = new Region(0, 0, W, H);
        assertSame(layout, StretchArea.expand(layout, new Rect[1], MAX, 1f).layout());
    }

    /**
     * R20 (L3: movable=[96,306][1344,1164], clock top lifted 306 -> 128, target stayed 641): the
     * height freed above the clock reaches the solver. In the clock's own frame the screen-fixed
     * limits below it (movable bottom, widgets, shortcuts) sit {@code lift} px lower.
     */
    @Test public void liftedClockGrowsByTheFreedHeight() {
        Region layout = bt2(new Region(0, 0, W, H), new Rect(1080, 2200, W, H));
        StretchArea.Expansion native_ = StretchArea.expand(layout, MIN, MAX, 1f, 0);
        StretchArea.Expansion lifted = StretchArea.expand(layout, MIN, MAX, 1f, 178);
        assertEquals("the freed band, all of it", native_.target() + 178, lifted.target());
        assertTrue(lifted.beyond());
        StretchArea.Solve s = StretchArea.solve(lifted.layout(), MIN, lifted.max(), DEF);
        for (Rect r : s.result()) assertEquals(lifted.target(), r.height());
        // The shortcut hole moved with the screen: a digit above it is not given the hole's band.
        Region probe = new Region(lifted.layout());
        assertFalse(probe.contains(1100, 2200 + 178 + 10));
        assertEquals("partial expansion spans the new range",
                MIN[0].height() + Math.round(.5f * (lifted.target() - MIN[0].height())),
                StretchArea.expand(layout, MIN, MAX, .5f, 178).target());
        assertEquals("no lift: R19's result", native_.target(), StretchArea.expand(layout, MIN, MAX, 1f).target());
        assertEquals("negative lift ignored", native_.target(), StretchArea.expand(layout, MIN, MAX, 1f, -50).target());
    }

    @Test public void r24AlreadyLiftedFrameBudgetsTheDateAndBottomOnce() {
        Rect movable = new Rect(96, 128, 1344, 1164);
        Rect solved = new Rect(96, 128, 1344, 1322);
        Region raw = new Region(96, 325, 1344, 1144);
        assertEquals(819, StretchArea.usableLimit(movable, raw, solved, 997));
        Rect[] min = {new Rect(96, 325, 1344, 724)};
        Rect[] max = {new Rect(96, 325, 1344, 1025)};
        int last = 0;
        for (int pct : new int[] {25, 60, 85, 95, 100}) {
            StretchArea.Expansion e = StretchArea.expand(raw, min, max, pct / 100f, 178, 819);
            assertTrue(e.target() > last);
            assertTrue(e.target() + 197 + 20 <= movable.height());
            last = e.target();
        }
        assertEquals(819, last);
    }

    @Test public void r24NativeFrameRetainsApprovedFullHeight() {
        Rect movable = new Rect(96, 128, 1344, 1164);
        Region raw = new Region(96, 499, 1344, 1148);
        assertEquals(823, StretchArea.usableLimit(movable, raw, new Rect(96,144,1344,1164), 823));
        assertEquals(Integer.MAX_VALUE, StretchArea.usableLimit(movable, raw, null, 823));
    }

    @Test public void dzifResizeCountsLiftOnceAndKeepsBottomExclusion() {
        Rect movable = new Rect(96, 146, 1344, 1164);
        Region layout = new Region(96, 343, 1344, 1144);
        Rect[] min = {new Rect(96, 343, 1341, 741)};
        Rect[] max = {new Rect(96, 343, 1341, 1164)};
        int limit = StretchArea.initialLimit(movable, layout, max, 160);
        assertEquals(801, limit);
        assertEquals(961, StretchArea.expand(layout, min, max, 1f, 160).target());
        StretchArea.Expansion full = StretchArea.expand(layout, min, max, 1f, 160, limit);
        assertFalse(full.beyond());
        assertEquals(801, full.target());
        assertEquals(600, StretchArea.expand(layout, min, max, .5f, 160, limit).target());
        assertEquals(Integer.MAX_VALUE, StretchArea.initialLimit(movable, layout, max, 0));
        max[0].bottom = 1154;
        assertEquals(Integer.MAX_VALUE, StretchArea.initialLimit(movable, layout, max, 160));
    }
}
