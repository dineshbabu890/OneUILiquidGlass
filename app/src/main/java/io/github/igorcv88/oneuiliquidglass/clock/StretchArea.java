package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Rect;
import android.graphics.Region;
import android.graphics.RegionIterator;
import java.util.ArrayList;
import java.util.List;

/**
 * Where Samsung's Adaptive Stretch may grow the clock, and what its solver does with it (round 17).
 *
 * <p><b>Contract, read in AOD 8.9.67.3 and Dressroom 3.0.10.38 (jadx 1.5.7).</b>
 * {@code GetClockMovableAreaRegionUseCase.b} ({@code aod.bt2}) builds the solver's region as the
 * wallpaper background region (free space: where the subject is not) intersected with the clock's
 * movable area, from the top of the default rects down to the movable area's bottom minus the
 * clock's bottom paddings and the widget container, minus the shortcut area. Every caller of
 * {@code bt2.b} ({@code ys3}/{@code ws3} lock, {@code lp7} sub-launcher, {@code fu3}/{@code vr3})
 * hands the result to {@code RunStretchMeasureProcessUseCase.a} ({@code aod.fa6}), whose
 * {@code o97.a} is {@link #solve}: the clock's {@code maxRects} are the ceiling; a digit gets the
 * free height of its max rect ({@code vi1.E}, {@link #freeHeight}) or falls back to its min rect.
 * Heights are {@code (result - pad*scale) / (min - pad*scale)} ({@code ee5}, {@link #heights}).
 * The editor (Dressroom {@code mb.b} "StretchMeasureProcess") runs the same algorithm on its own
 * pipeline ({@code EditorStretchAreaMediatorImpl}).</p>
 *
 * <p><b>Why the clock was short with Depth (rounds 12–16).</b> The Depth layout gave the solver the
 * bounding box of {@code bt2}'s output. That box is the subject-avoiding region's envelope, whose
 * bottom stops where the photo's free space stops: every max rect got the same free height (the
 * uniform {@code [1.37×5]}, {@code [2.66×5]} of R14), capped by a box the subject still shaped, and
 * the box ignored the shortcut holes. Here, with Depth, {@code bt2} receives the whole display as
 * background, so its output is exactly the movable area minus widgets and shortcuts, with no
 * subject; the solver then grows up to the max rects within that area.</p>
 */
final class StretchArea {
    /** Editor pipeline stages whose output is the free region in crop space (Dressroom). */
    static final String EDITOR_OBJECT_CROP = "Stretch__wallpaperCropRectProcess";
    static final String EDITOR_BG_CROP = "Stretch__BgRegionCropRectProcess";
    static final String EDITOR_MEASURE = "Stretch__StretchMeasureProcess";

    static final String FULL = "FULL_STRETCHED", PARTIAL = "PARTIALLY_STRETCHED",
            NO_SPACE = "DEFAULT_NO_SPACE", PARTIAL_NO_SPACE = "PARTIALLY_NO_SPACE_PARTIALLY_STRETCHED";

    record Solve(String type, Rect[] result) {}

    /** Background for {@code bt2} with Depth: the whole display is free (the subject is occluded). */
    static Region wholeDisplay(int width, int height) {
        return new Region(0, 0, Math.max(0, width), Math.max(0, height));
    }

    /** Editor: the whole crop is free (crop space starts at 0,0, as Samsung's crop stages give it). */
    static Region wholeCrop(Rect crop) {
        return crop == null ? null : new Region(0, 0, Math.max(0, crop.width()), Math.max(0, crop.height()));
    }

    /** Whether an editor stage's output is the free region the Depth layout replaces. */
    static boolean editorFreeStage(String tag) {
        return EDITOR_OBJECT_CROP.equals(tag) || EDITOR_BG_CROP.equals(tag);
    }

    /** {@code aod.vi1.E}: height of the first run of {@code rect ∩ region}. */
    static int freeHeight(Region region, Rect rect) {
        Region r = new Region(rect);
        r.op(region, Region.Op.INTERSECT);
        if (!r.isEmpty() && !r.isComplex()) return r.getBounds().height();
        Rect first = new Rect();
        new RegionIterator(r).next(first);
        return first.height();
    }

    /** {@code aod.o97.a} / Dressroom {@code mb.b} case 4, as decompiled. */
    static Solve solve(Region region, Rect[] min, Rect[] max, Rect[] defaults) {
        Rect column = new Rect(max[0].left, max[0].top, max[max.length - 1].right, max[max.length - 1].bottom);
        if (freeHeight(region, column) == column.height()) return new Solve(FULL, max);
        Rect[] available = new Rect[max.length];
        for (int i = 0; i < max.length; i++) {
            int free = freeHeight(region, max[i]);
            available[i] = free < min[i].height() ? new Rect(min[i])
                    : new Rect(max[i].left, max[i].top, max[i].right, max[i].top + Math.min(free, max[i].height()));
        }
        int base = min[0].height(), atMin = 0;
        for (Rect r : available) if (r.height() <= base) atMin++;
        if (atMin == 0) return new Solve(PARTIAL, available);
        return new Solve(atMin < min.length ? PARTIAL_NO_SPACE : NO_SPACE, defaults);
    }

    /** {@code ee5.calculateStretchHeightList}. */
    static List<Float> heights(Rect[] min, Rect[] result, int pad, float scale) {
        List<Float> out = new ArrayList<>(result.length);
        float p = pad * scale;
        for (int i = 0; i < result.length; i++) {
            float base = min == null || i >= min.length ? 1f : min[i].height() - p;
            out.add((result[i].height() - p) / base);
        }
        return out;
    }

    // ---- Logs: geometry only (bounds, counts, sizes) ----

    static int rects(Region region) {
        if (region == null || region.isEmpty()) return 0;
        RegionIterator it = new RegionIterator(region);
        Rect r = new Rect();
        int n = 0;
        while (it.next(r)) n++;
        return n;
    }

    static String describe(Region region) {
        if (region == null) return "null";
        return region.getBounds().toShortString() + "/" + rects(region);
    }

    static Rect union(Iterable<Rect> rects) {
        Rect u = new Rect();
        if (rects != null) for (Rect r : rects) if (r != null) u.union(r);
        return u;
    }

    static Rect union(Rect[] rects) {
        return rects == null ? new Rect() : union(java.util.Arrays.asList(rects));
    }

    /** Union, count and the first rect's height: enough to see a ceiling without listing rects. */
    static String describe(Rect[] rects) {
        if (rects == null) return "null";
        return union(rects).toShortString() + "x" + rects.length + " h0=" + (rects.length == 0 ? 0 : rects[0].height());
    }

    static String describe(List<Rect> rects) {
        return rects == null ? "null" : describe(rects.toArray(new Rect[0]));
    }

    private StretchArea() {}
}
