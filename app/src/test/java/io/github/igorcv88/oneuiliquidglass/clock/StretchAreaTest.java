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

    @Test public void editorCropIsWholeInCropSpace() {
        Region r = StretchArea.wholeCrop(new Rect(37, 80, 37 + 720, 80 + 1560));
        assertEquals(new Rect(0, 0, 720, 1560), r.getBounds());
        assertEquals(1, StretchArea.rects(r));
        assertNull(StretchArea.wholeCrop(null));
        assertTrue(StretchArea.editorFreeStage("Stretch__wallpaperCropRectProcess"));
        assertTrue(StretchArea.editorFreeStage("Stretch__BgRegionCropRectProcess"));
        assertFalse(StretchArea.editorFreeStage("Stretch__ObjectRegionProcess"));
        assertFalse(StretchArea.editorFreeStage("Stretch__ExclusiveRegionProcess"));
    }

    @Test public void logsCarryGeometryOnly() {
        Region r = new Region(0, 0, 10, 10);
        r.op(new Rect(20, 0, 30, 10), Region.Op.UNION);
        assertEquals("[0,0][30,10]/2", StretchArea.describe(r));
        assertEquals("null", StretchArea.describe((Region) null));
        assertEquals("[120,600][1280,900]x5 h0=300", StretchArea.describe(MIN));
    }
}
