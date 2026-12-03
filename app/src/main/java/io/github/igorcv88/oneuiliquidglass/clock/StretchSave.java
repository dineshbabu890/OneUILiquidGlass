package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Rect;

/**
 * What Samsung's stretch manager saves, in one coordinate system with what is drawn.
 *
 * <p>Confirmed in the AOD decompile (names checked in the dex):
 * <ul>
 *   <li>{@code aod.gs0.b} is the single movable area. From R21 it starts at the freed top
 *       ({@link LockLayout#area}), and getTopMargin draws the clock's top there.</li>
 *   <li>{@code aod.fa6.a} hands the union of the solved rects to {@code aod.ut0.a}. ut0 renders the
 *       rect from that union's top ({@code ft0.a}); it is no longer in Samsung's old frame (R21 L5
 *       100 %: [96,144][1344,1164], already inside [96,128][1344,1164]; 50 %: [96,302][1344,1112]).
 *   </li>
 *   <li>{@code aod.ws3} saves only when {@code rt0.k} lies inside that area. The save itself is
 *       {@code aod.yc6.a(scene, gravity, hMargin, bottomRatio, heights, ...)}.</li>
 * </ul>
 * R21 moved the result up by the freed height a second time (100 %: [96,-34][1344,986], rejected
 * 39 times). Now the solved height is kept and the rect starts where the clock is drawn: the area's
 * top. Its bottom never passes Samsung's bottom limit. So 100 % is a taller clock that fills the
 * freed run down to the limit, not the same clock moved.
 */
final class StretchSave {
    record Placed(Rect clock, float bottomRatio, boolean valid) {}

    /** aod.ws3: rect7 == null || rect7 inside rect6 (each edge). */
    static boolean accepted(Rect clock, Rect movable) {
        return clock == null || (clock.left >= movable.left && clock.top >= movable.top && clock.right <= movable.right
                && clock.bottom <= movable.bottom);
    }

    /**
     * The solved clock (its height as Samsung's solver gave it) with its top at the lifted area's
     * top, where getTopMargin draws it; its bottom then stays within Samsung's bottom limit. A clock
     * taller than the whole area cannot fit: Samsung's result stays, and Samsung's validation
     * refuses it. The returned rect is always a new one.
     */
    static Placed place(Rect solved, Rect movable) {
        int height = solved.height();
        if (height <= 0 || height > movable.height()) return new Placed(new Rect(solved), ratio(solved, movable), false);
        Rect clock = new Rect(solved.left, movable.top, solved.right, movable.top + height);
        return new Placed(clock, ratio(clock, movable), accepted(clock, movable));
    }

    /** ut0: (movable.bottom - clock.bottom) / movable.height, clamped to 0..1. */
    static float ratio(Rect clock, Rect movable) {
        if (movable.height() <= 0) return 0f;
        return Math.max(0f, Math.min(1f, (movable.bottom - clock.bottom) / (float) movable.height()));
    }

    /**
     * The life of one solve, kept apart:
     * <ul>
     *   <li>computed: the solver returned heights;</li>
     *   <li>valid: its rect passes ws3's rule;</li>
     *   <li>persisted: yc6 saved it;</li>
     *   <li>applied: the clock was drawn at its top.</li>
     * </ul>
     * Only a valid result confirms the scene's layout.
     */
    enum Stage { COMPUTED, REJECTED, VALID, PERSISTED, APPLIED }

    static final class Ledger {
        private String scene;
        private Rect clock;
        private java.util.List<?> heights;
        private Stage stage;

        synchronized Stage solved(String scene, java.util.List<?> heights, Rect clock, Rect movable) {
            this.scene = scene;
            this.heights = heights;
            this.clock = clock == null ? null : new Rect(clock);
            boolean computed = heights != null && !heights.isEmpty();
            stage = !computed ? null : clock != null && movable != null && accepted(clock, movable) ? Stage.VALID : Stage.REJECTED;
            return stage;
        }

        /** yc6 saved {@code heights} for {@code scene}: the last valid solve, if it is that one. */
        synchronized Stage persisted(String scene, java.util.List<?> heights) {
            if (stage == Stage.VALID && java.util.Objects.equals(this.scene, scene)
                    && java.util.Objects.equals(this.heights, heights)) stage = Stage.PERSISTED;
            return stage;
        }

        /** The clock drawn with its top at {@code top}: applied when that is the persisted rect's top. */
        synchronized Stage drawn(int top) {
            if (stage == Stage.PERSISTED && clock != null && Math.abs(clock.top - top) <= 1) stage = Stage.APPLIED;
            return stage;
        }

        synchronized Stage stage() {
            return stage;
        }

        synchronized String describe() {
            return "stage=" + (stage == null ? "none" : stage.name().toLowerCase(java.util.Locale.ROOT))
                    + " clock=" + (clock == null ? "null" : clock.toShortString());
        }
    }

    static final Ledger LEDGER = new Ledger();

    private StretchSave() {}
}
