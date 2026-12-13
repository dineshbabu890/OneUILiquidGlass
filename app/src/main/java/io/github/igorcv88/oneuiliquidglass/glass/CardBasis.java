package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * The one spatial basis a shade card's material is read from (round 8, alternatives C and B).
 *
 * <p>Before round 8 a shade card read its colour, luminance class, veil, text side and the lift's
 * colour from the whole capture, and the lift's weight from the view's rows, which run below the
 * rows the background draws (the view is 403 px, the background 216). Over the lock screen the
 * three disagreed: the whole wallpaper read as dark (0.462: white text, no swap), the rows the card
 * covers as light (0.710: 2.22:1 for that white text) and the lift weight came from neither
 * (MATERIAL_BASIS, R7B, generation 19).</p>
 *
 * <p>C: every quantity is read from the same rows, the rows the backgrounds actually draw
 * ({@link #drawnRows}: mActualHeight less the clips). With debug.oulg.shadelocal=0 (default) the
 * rows are those of the whole visible stack ({@link #union}), so every card of an opening takes
 * one material, as the whole-screen reading did; with shadelocal=1 each card's own drawn rows.</p>
 *
 * <p>B: a card in motion (the stack sliding in on an opening, a scroll) does not commit a reading
 * from where it happens to pass: until it has been still for {@link #SETTLE_MS} the opening keeps
 * the whole capture as its provisional basis (as before), and once a card has settled it keeps
 * its last reading while it moves again. A card at rest is read every frame, so later resamples of
 * the backdrop keep adapting it (the class thresholds and BodyLift.HOLD keep that from flickering).</p>
 *
 * <p>No state of the shade (locked or not) enters any of this: the same rules run on both.</p>
 */
public final class CardBasis {
    private CardBasis() {}

    /** How long a card must hold its position before its rows are read. */
    public static final long SETTLE_MS = 150L;
    /** A band another card published longer ago than this is not part of the stack any more. */
    public static final long FRESH_MS = 250L;
    /** Moves up to this many pixels count as still (sub-pixel layout rounding). */
    public static final int STILL_PX = 2;

    /**
     * The screen rows [out[0], out[1]) a card's background draws: from its top clip to its actual
     * height less its bottom clip, at least one row. actual <= 0 (unknown): the view's height.
     */
    /**
     * WP3a §4.2: the height a stack row adds to the shade's text region. The drawn height
     * (mActualHeight) when known, never more than the layout height; a collapsed card laid out at
     * 923-1074 px but drawn at 216 px adds 216. The row's alpha is not read: it is the opening's fade
     * (PR239 C: at the acquisition every row was still transparent, rows=0, basis=whole).
     */
    public static int stackRowHeight(int viewH, int actual) {
        if (viewH <= 0) return 0;
        return actual > 0 ? Math.min(actual, viewH) : viewH;
    }

    /**
     * Which rows make the stack region: the VISIBLE ones; when none is VISIBLE yet (the acquisition
     * before the first frame), every laid-out row of this session, with its drawn height.
     */
    public static boolean stackRowEligible(boolean visible, boolean anyVisible) {
        return visible || !anyVisible;
    }

    /**
     * True when the laid-out rows are stacked/overlapping (e.g. collapsed at ty=4, 144, 144, 144
     * before the opening animation runs). Two consecutive rows whose tops are closer than half the
     * previous row's drawn height are not yet at their resting positions.
     */
    public static boolean rowsOverlapping(int[] rowTops, int[] rowHeights, int count) {
        if (count < 2) return false;
        for (int i = 1; i < count; i++) {
            int minStep = Math.max(1, rowHeights[i - 1] / 2);
            if (rowTops[i] - rowTops[i - 1] < minStep) return true;
        }
        return false;
    }

    /**
     * WP3 resting stack geometry from the native stack algorithm's parameters:
     * {@code stackOrigin + topPadding} for the first row, advancing by {@code drawnHeight + gap}
     * per row (including leading media rows, which push the text rows down without joining the
     * text band). Returns {@code [top, bottom]} clipped to {@code containerBottom}, or {@code null}
     * if no text row fits. Independent of transient opening translations and prior sessions.
     */
    public static int[] restingStackBand(int stackOrigin, int topPadding, int gap,
                                         int[] drawnHeights, boolean[] isMedia, int count,
                                         int containerBottom) {
        return restingStackBand(new Rest(stackOrigin, topPadding, 0, gap, 0), null, drawnHeights, isMedia, count,
                containerBottom);
    }

    /**
     * The resting text band from the native walk ({@link #restingRowTops(Rest, boolean[], int[], int, int[])}):
     * {@code [top, bottom]} of the non-media rows, clipped to {@code containerBottom}, or null.
     */
    public static int[] restingStackBand(Rest rest, boolean[] beginsSection, int[] drawnHeights, boolean[] isMedia,
                                         int count, int containerBottom) {
        if (count <= 0) return null;
        int[] tops = new int[count];
        restingRowTops(rest, beginsSection, drawnHeights, count, tops);
        return textBand(tops, drawnHeights, isMedia, count, containerBottom);
    }

    /** The text band {@code [top, bottom]} of rows at {@code tops} (media rows excluded), clipped; or null. */
    public static int[] textBand(int[] tops, int[] drawnHeights, boolean[] isMedia, int count, int containerBottom) {
        if (count <= 0) return null;
        int textTop = Integer.MAX_VALUE;
        int textBottom = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            int h = Math.max(0, drawnHeights[i]);
            if (h <= 0 || isMedia[i]) continue;
            if (textTop == Integer.MAX_VALUE) textTop = tops[i];
            textBottom = Math.max(textBottom, tops[i] + h);
        }
        if (textTop == Integer.MAX_VALUE || textBottom <= textTop) return null;
        int clippedBottom = containerBottom > textTop ? Math.min(containerBottom, textBottom) : textBottom;
        return clippedBottom > textTop ? new int[]{textTop, clippedBottom} : null;
    }

    /**
     * The native stack walk's parameters at rest (expansion 1), all read from SystemUI, never
     * calibrated: {@code origin} the stack's untranslated screen top, {@code topPadding} the ambient
     * top padding (the stack's resting Y), {@code firstInset} the padding the walk adds before the
     * first row on an unlocked shade (StackScrollAlgorithm.mNotificationScrimPadding), {@code gap}
     * between rows (mPaddingBetweenElements) and {@code sectionGap} added before a row that begins a
     * section (mGapHeight; e.g. the media section's end). R2 gen 14: 386 + 4, gap 24, section gap 36
     * gave the resting 390 / 900 / 1140 / 1395 the device drew; the walk without the inset and the
     * section gap put every text row 40 px too high.
     */
    public record Rest(int origin, int topPadding, int firstInset, int gap, int sectionGap) {
        public Rest {
            topPadding = Math.max(0, topPadding);
            firstInset = Math.max(0, firstInset);
            gap = Math.max(0, gap);
            sectionGap = Math.max(0, sectionGap);
        }
    }

    /**
     * PR240 R3: the section boundaries SystemUI's own layout shows. Over rows already laid out by the
     * stack algorithm ({@code tops}: their places, e.g. at rest, or before the first draw when the
     * opening only offsets the whole stack), each row after a row with height should start at the
     * previous bottom plus {@code gap}; a larger step is a section gap. {@code boundaries}: how many;
     * {@code sectionGap}: their common value (-1: none seen); {@code flagsAgree}: whether
     * {@code beginsSection} (SystemUI's provider or the structural fallback) flags exactly those
     * rows. Null when the layout is not a resting one (a step shorter than height + gap: rows still
     * collapsed or overlapping) or the gaps disagree by more than 1 px.
     */
    public record SectionObservation(int sectionGap, int boundaries, boolean flagsAgree) { }

    public static SectionObservation observeSections(int[] tops, int[] heights, boolean[] beginsSection, int count, int gap) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE, n = 0, prev = -1;
        boolean agree = true;
        for (int i = 0; i < count; i++) {
            if (heights[i] <= 0) continue;
            if (prev < 0) { prev = i; continue; }
            int extra = tops[i] - (tops[prev] + heights[prev]) - Math.max(0, gap);
            boolean flagged = beginsSection != null && beginsSection[i];
            if (extra < -1) return null;
            if (extra > 1) { n++; min = Math.min(min, extra); max = Math.max(max, extra); if (!flagged) agree = false; }
            else if (flagged) agree = false;
            prev = i;
        }
        if (n == 0) return new SectionObservation(-1, 0, agree);
        if (max - min > 1) return null;
        return new SectionObservation((min + max) / 2, n, agree);
    }

    /**
     * PR240 R3: the resting tops when SystemUI has already laid the rows out (an {@link
     * #observeSections} resting layout): the first row at the native walk's first top, the others
     * at their laid-out distance from it. Exact gaps and section gaps, nothing read from fields.
     */
    public static void layoutRowTops(Rest rest, int[] laidOut, int[] drawnHeights, int count, int[] tops) {
        int first = -1;
        for (int i = 0; i < count; i++) if (drawnHeights[i] > 0) { first = i; break; }
        int anchor = rest.origin() + rest.topPadding() + rest.firstInset();
        for (int i = 0; i < count; i++) tops[i] = first < 0 ? anchor : anchor + (laidOut[i] - laidOut[first]);
    }

    /**
     * PR239 WP3: each row's resting top (the same walk as {@link #restingStackBand}), written into
     * {@code tops[0..count)}: the projected place of every card, media rows included, before the
     * opening animation has moved them there. A row with no height keeps the cursor.
     */
    public static void restingRowTops(int stackOrigin, int topPadding, int gap, int[] drawnHeights, int count, int[] tops) {
        restingRowTops(new Rest(stackOrigin, topPadding, 0, gap, 0), null, drawnHeights, count, tops);
    }

    /**
     * The native walk at rest: the first row at {@code origin + topPadding + firstInset}; each next
     * row after the previous drawn height plus {@code gap}, plus {@code sectionGap} where
     * {@code beginsSection[i]} (null: no section boundary known). Rows with no height keep the cursor
     * and never begin a section.
     */
    public static void restingRowTops(Rest rest, boolean[] beginsSection, int[] drawnHeights, int count, int[] tops) {
        int cursor = rest.origin() + rest.topPadding() + rest.firstInset();
        boolean any = false;
        for (int i = 0; i < count; i++) {
            int h = Math.max(0, drawnHeights[i]);
            if (h > 0 && any && beginsSection != null && beginsSection[i]) cursor += rest.sectionGap();
            tops[i] = cursor;
            if (h > 0) { cursor += h + rest.gap(); any = true; }
        }
    }

    /**
     * A projected rectangle clipped to the visible viewport rows {@code [first, last)}: null when no
     * row of it is visible (an offscreen card does not vote; it is not an unknown card either).
     */
    public static int[] visible(int[] rect, int first, int last) {
        if (rect == null) return null;
        int top = Math.max(rect[1], first), bottom = Math.min(rect[3], last);
        return bottom > top && rect[2] > rect[0] ? new int[]{rect[0], top, rect[2], bottom} : null;
    }

    public static void drawnRows(int y, int viewH, int actual, int clipTop, int clipBottom, int[] out) {
        int h = actual > 0 ? actual : viewH;
        int top = Math.max(0, clipTop);
        out[0] = y + top;
        out[1] = y + Math.max(top + 1, h - Math.max(0, clipBottom));
    }

    /** Widens acc ([y0, y1), empty when y1 <= y0) to cover [y0, y1). Returns false for an empty band. */
    public static boolean union(int[] acc, int y0, int y1) {
        if (y1 <= y0) return false;
        if (acc[1] <= acc[0]) { acc[0] = y0; acc[1] = y1; return true; }
        acc[0] = Math.min(acc[0], y0);
        acc[1] = Math.max(acc[1], y1);
        return true;
    }

    /** Whether a band published at {@code at} for opening {@code open} still describes the stack. */
    public static boolean fresh(int open, long at, int currentOpen, long now) {
        return open == currentOpen && at > 0 && now - at <= FRESH_MS;
    }

    /** Intersects drawn rows with the visible viewport. */
    public static boolean clip(int[] rows, int first, int last) {
        rows[0] = Math.max(rows[0], first);
        rows[1] = Math.min(rows[1], last);
        return rows[1] > rows[0];
    }

    /** Motion of the visible envelope, including height and clipping changes. */
    public static final class Geometry {
        private final Tracker top = new Tracker();
        private final Tracker bottom = new Tracker();

        public boolean observe(int opening, int first, int last, long now) {
            boolean topStill = top.observe(opening, first, now);
            boolean bottomStill = bottom.observe(opening, last, now);
            return last > first && topStill && bottomStill;
        }

        public long left(long now) { return Math.max(top.left(now), bottom.left(now)); }
    }

    /** One card's motion within an opening. */
    public static final class Tracker {
        private int open = Integer.MIN_VALUE;
        private int y0;
        private long stillSince;
        private boolean committed;

        /**
         * A pre-draw of the card at drawn top {@code y0}. Returns whether it has been still for
         * SETTLE_MS (a new opening starts unsettled).
         */
        public boolean observe(int open, int y0, long now) {
            if (open != this.open) {
                this.open = open; this.y0 = y0; stillSince = now; committed = false;
            } else if (Math.abs(y0 - this.y0) > STILL_PX) {
                this.y0 = y0; stillSince = now;
            }
            return now - stillSince >= SETTLE_MS;
        }
        /** Time left until the card counts as still (0 once it does). */
        public long left(long now) { return Math.max(0L, SETTLE_MS - (now - stillSince)); }
        /** The card has read its rows at least once in this opening. */
        public boolean committed() { return committed; }
        public void commit() { committed = true; }
    }
}
