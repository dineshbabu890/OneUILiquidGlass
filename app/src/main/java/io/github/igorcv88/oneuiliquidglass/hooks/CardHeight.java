package io.github.igorcv88.oneuiliquidglass.hooks;

/**
 * Policy for the shape of a notification card: minimum height (debug.oulg.cardminheight) and corner
 * radius (debug.oulg.cardradius), in dp. Samsung's radius is half of the 216 px single-row card, which
 * makes it a capsule. The defaults (240 and 81 px at density 3) keep the owner's reference proportion,
 * radius/height 0.34; height alone needs 312 px for it, which was rejected on the device as too tall.
 * No Android dependency; {@link CardHeightHooks} and {@link CardRadiusHooks} apply it.
 */
public final class CardHeight {
    private CardHeight() {}
    public static final float MAX_DP = 120f;
    /** Text lines a collapsed card may show; the title is one more. */
    public static final int LINES = 3;
    /** Height an expanded card keeps above the collapsed one, at most (see {@link #expanded}). */
    public static final float STEP_DP = 2.5f;

    /** Below this the compositor tag, and with it the lens, is lost (SemBlurBridge.reliableTag). */
    public static final float MIN_RADIUS_DP = 16f;

    /** The radius to use: never above the native one; 0 or an unknown density keeps it. */
    public static float radius(float nativePx, float dp, float density) {
        if (!(dp > 0f) || !(density > 0f)) return nativePx;
        return Math.min(nativePx, Math.round(Math.max(MIN_RADIUS_DP, dp) * density));
    }

    public static int px(float dp, float density) {
        if (!(dp > 0f) || !(density > 0f)) return 0;
        return Math.round(Math.min(dp, MAX_DP) * density);
    }

    /** Never shorter than the content: the card is only ever raised. */
    public static int raised(int natural, int min) { return Math.max(natural, min); }

    /**
     * The expanded height. SystemUI compares it with the collapsed one: at equal heights it drops the
     * expand button and always shows the expanded layout. A pair that differed natively must
     * therefore keep differing after the collapsed one is raised; a pair that was equal stays equal.
     */
    public static int expanded(int natural, int collapsedNatural, int collapsedRaised, int min, int step) {
        int out = raised(natural, min);
        if (natural <= collapsedNatural) return out;
        return Math.max(out, collapsedRaised + Math.min(natural - collapsedNatural, Math.max(1, step)));
    }

    /**
     * One content root's vertical padding: the native pair and the pair this module wrote. If someone
     * else has written the padding since, theirs is kept and becomes native.
     */
    public static final class Ledger {
        private int top, bottom, wroteTop, wroteBottom;
        private boolean active;

        /** Native padding {top, bottom} to write back, or null when ours is not on the view. */
        public int[] strip(int currentTop, int currentBottom) {
            boolean ours = active && currentTop == wroteTop && currentBottom == wroteBottom;
            active = false;
            return ours ? new int[]{top, bottom} : null;
        }
        /** Padding {top, bottom} that adds extra px around the content, centred. */
        public int[] add(int currentTop, int currentBottom, int extra) {
            top = currentTop; bottom = currentBottom;
            wroteTop = top + extra / 2; wroteBottom = bottom + extra - extra / 2;
            active = true;
            return new int[]{wroteTop, wroteBottom};
        }
    }
}
