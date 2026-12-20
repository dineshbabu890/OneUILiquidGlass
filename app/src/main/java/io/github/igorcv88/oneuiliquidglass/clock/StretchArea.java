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

    /**
     * Depth layout, shared by the lock screen (aod.fa6 input) and the editor (StretchMeasure input):
     * every digit gets the same height, the most restrictive free run of the set (subject-free
     * layout region, so only widgets, shortcuts and the movable area limit it), scaled by
     * {@code fraction} between the min and that height. The result is a band of equal rects at the
     * max rects' tops, so Samsung's solver can only return equal heights (FULL_STRETCHED when the
     * band is the max rects, else equal PARTIAL heights, else its own defaults when no digit fits
     * its min). Null inputs or mismatched rect arrays: the layout as it was.
     */
    static Region uniformLayout(Region layout, Rect[] min, Rect[] max, float fraction) {
        if (layout == null || min == null || max == null || max.length == 0 || min.length != max.length) return layout;
        float f = Math.max(0f, Math.min(1f, Float.isNaN(fraction) ? 1f : fraction));
        int h = Integer.MAX_VALUE, lo = 0;
        for (int i = 0; i < max.length; i++) {
            h = Math.min(h, Math.min(freeHeight(layout, max[i]), max[i].height()));
            lo = Math.max(lo, min[i].height());
        }
        int target = h <= lo ? Math.max(0, h) : lo + Math.round(f * (h - lo));
        Region out = new Region();
        for (Rect r : max) out.op(r.left, r.top, r.right, r.top + target, Region.Op.UNION);
        return out;
    }

    /** R19 expansion: the solver's layout, the max rects it must use, and the shared digit height. */
    record Expansion(Region layout, Rect[] max, int target, boolean beyond) {}

    /**
     * R19 (owner: 100 % must be the real usable maximum, not Samsung's maxRects). The real usable
     * height of a digit is its free run from its max rect's top down the layout region (movable
     * area minus widgets and shortcuts), not capped by the max rect. Every digit gets the same
     * height, {@code min + fraction * (usable - min)}. Above the max rects' height, the solver must be
     * given taller max rects ({@link #max}): it caps every digit at them. Null or mismatched inputs:
     * the layout as it was, Samsung's max rects.
     */
    static Expansion expand(Region layout, Rect[] min, Rect[] max, float fraction) {
        return expand(layout, min, max, fraction, 0);
    }

    /**
     * R20: the clock's top was lifted {@code lift} px above the movable area's top (padlock band
     * freed, {@link LockLayout#lift}). Samsung's layout is built for its own top, so in the clock's
     * frame every screen-fixed limit under the clock (movable bottom, widget container, shortcuts)
     * is {@code lift} px lower, and the band the clock left above is free. The expansion's 100 %
     * is the free run in that frame: the numerals grow by the freed height instead of a clock of the
     * same height being moved. {@code lift <= 0}: R19's result.
     */
    static Expansion expand(Region layout, Rect[] min, Rect[] max, float fraction, int lift) {
        return expand(layout, min, max, fraction, lift, Integer.MAX_VALUE);
    }

    /** Limit the usable digit height BEFORE interpolating the slider and running Samsung's solver. */
    static Expansion expand(Region layout, Rect[] min, Rect[] max, float fraction, int lift, int usableLimit) {
        if (layout != null && lift > 0) layout = lifted(layout, lift);
        return expandIn(layout, min, max, fraction, usableLimit);
    }

    /**
     * After editor resize DZIF can supply columns already spanning the lifted frame.
     * Their top reserves the date and their bottom already reaches the movable limit.
     * Adding lift again here can poison both native solves with the same oversized rect.
     * Preserve the native bottom exclusion before interpolating the expansion slider.
     */
    static int initialLimit(Rect movable, Region layout, Rect[] max, int lift) {
        if (lift <= 0 || movable == null || layout == null || layout.isEmpty()
                || max == null || max.length == 0) return Integer.MAX_VALUE;
        Rect bounds = layout.getBounds();
        if (bounds.top < movable.top || bounds.bottom > movable.bottom) return Integer.MAX_VALUE;
        for (Rect slot : max) {
            if (slot == null || slot.top != bounds.top || slot.bottom != movable.bottom)
                return Integer.MAX_VALUE;
        }
        return bounds.height();
    }

    /**
     * R25: Samsung may already measure its digit rects at the freed top. The first native solve
     * supplies the actual non-digit overhead in that coordinate frame, including the date and
     * inter-slot padding. Budget that overhead and the native bottom exclusion once, against the
     * real movable height; never make a too-tall result fit by trimming its saved rectangle.
     */
    static int usableLimit(Rect movable, Region nativeLayout, Rect solved, int target) {
        if (movable == null || nativeLayout == null || nativeLayout.isEmpty() || solved == null
                || target <= 0 || solved.height() < target) return Integer.MAX_VALUE;
        int overhead = solved.height() - target;
        int bottomInset = Math.max(0, movable.bottom - nativeLayout.getBounds().bottom);
        return Math.max(0, movable.height() - overhead - bottomInset);
    }

    /** {@code layout} in the frame of a clock {@code lift} px higher: limits lower, the band above free. */
    static Region lifted(Region layout, int lift) {
        if (layout.isEmpty()) return layout;
        Region out = new Region(layout);
        out.translate(0, lift);
        Rect b = layout.getBounds();
        out.op(b.left, b.top, b.right, b.top + lift, Region.Op.UNION);
        return out;
    }

    private static Expansion expandIn(Region layout, Rect[] min, Rect[] max, float fraction, int usableLimit) {
        if (layout == null || min == null || max == null || max.length == 0 || min.length != max.length)
            return new Expansion(layout, max, -1, false);
        float f = Math.max(0f, Math.min(1f, Float.isNaN(fraction) ? 1f : fraction));
        int bottom = layout.getBounds().bottom, usable = Integer.MAX_VALUE, lo = 0, cap = Integer.MAX_VALUE;
        for (int i = 0; i < max.length; i++) {
            Rect tall = new Rect(max[i].left, max[i].top, max[i].right, Math.max(max[i].bottom, bottom));
            usable = Math.min(usable, freeHeight(layout, tall));
            lo = Math.max(lo, min[i].height());
            cap = Math.min(cap, max[i].height());
        }
        usable = Math.min(usable, usableLimit);
        int target = usable <= lo ? Math.max(0, usable) : lo + Math.round(f * (usable - lo));
        boolean beyond = target > cap;
        Rect[] rects = beyond ? new Rect[max.length] : max;
        Region out = new Region();
        for (int i = 0; i < max.length; i++) {
            if (beyond) rects[i] = new Rect(max[i].left, max[i].top, max[i].right, max[i].top + target);
            out.op(max[i].left, max[i].top, max[i].right, max[i].top + target, Region.Op.UNION);
        }
        return new Expansion(out, rects, target, beyond);
    }

    /** Expansion control value (percent, 0..100) as a fraction; 1 when unset or invalid. */
    static float expansion(String raw) {
        if (raw == null) return 1f;
        try {
            double v = Double.parseDouble(raw.trim());
            return Double.isFinite(v) ? (float) Math.max(0, Math.min(100, v)) / 100f : 1f;
        } catch (NumberFormatException e) {
            return 1f;
        }
    }

    /**
     * Layout regions waiting for their solver call, bound by the identity of the semantic region
     * the solver receives and by scene. One-shot (taken once), bounded and weak: a cancelled or
     * failed pipeline leaves nothing that a later call could mistake for its own.
     */
    static final class Stash {
        private record Entry(java.lang.ref.WeakReference<Object> key, String scene, Region layout) {}

        private final java.util.ArrayDeque<Entry> entries = new java.util.ArrayDeque<>();
        private final int capacity;

        Stash(int capacity) {
            this.capacity = capacity;
        }

        synchronized void put(Object semantic, String scene, Region layout) {
            entries.removeIf(e -> e.key.get() == null || e.key.get() == semantic);
            while (entries.size() >= capacity) entries.removeFirst();
            entries.addLast(new Entry(new java.lang.ref.WeakReference<>(semantic), scene, layout));
        }

        /** The layout made for exactly this region object and scene, removed; else null. */
        synchronized Region take(Object semantic, String scene) {
            for (java.util.Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
                Entry e = it.next();
                Object k = e.key.get();
                if (k == null) {
                    it.remove();
                } else if (k == semantic) {
                    it.remove();
                    return java.util.Objects.equals(e.scene, scene) ? e.layout : null;
                }
            }
            return null;
        }

        synchronized void clear() {
            entries.clear();
        }

        synchronized int size() {
            return entries.size();
        }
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
