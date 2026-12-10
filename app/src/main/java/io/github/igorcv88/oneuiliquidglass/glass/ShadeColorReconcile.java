package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Colour-mode reconciliation for the open unlocked shade (R5e edge addendum).
 *
 * <p>Evidence (gen 66 of the 10/12 edge collection): the shade sampled the compositor's active
 * colour mode once, when it opened (7, sRGB), and kept that mode for every card until it closed.
 * The display switched to Display P3 (9) when an app came to the front behind the shade, but no
 * route was updated: no P3_EDGE_ROUTE, MATERIAL_ROUTE or P3_EDGE_DRAW_STATE between the first
 * P3 sample and the close, 5.1 s later. So the cards kept the additive SDR edge (mode 0) while
 * the display was P3. The approved heads-up path does not lose its edge because a 33 ms watcher
 * re-samples the same physical signal while a pop-up is visible and re-routes the view in place.
 * That watcher is gated to a collapsed shade, so nothing samples the expanded shade.
 *
 * <p>This class holds the decisions of the shade's own watcher. It has the heads-up's cadence and
 * signal, runs on the same worker, and runs only while the unlocked shade is expanded, so the two
 * never run together. The heads-up path is not changed.
 * <ul>
 * <li>A result of an earlier watch (generation) is dropped.</li>
 * <li>An unknown mode (a failed query, -1) changes nothing: the cache and every card keep the
 *     last valid mode, so a transient failure never removes a valid edge.</li>
 * <li>Every glass card whose last applied mode differs is routed again with the current mode.
 *     That includes cards bound, recycled or reused after the last change, not only the ones
 *     present at the change.</li>
 * </ul>
 */
public final class ShadeColorReconcile {
    /** The heads-up's production cadence (P3EdgeSelection), shared on purpose. */
    public static final long INTERVAL_MS = P3EdgeSelection.POPUP_WATCH_INTERVAL_MS;
    public static final long MIN_GAP_MS = P3EdgeSelection.POPUP_WATCH_MIN_GAP_MS;

    public enum Outcome { STALE, UNKNOWN, SAME, CHANGED }

    private ShadeColorReconcile() {}

    /** Watch only the open unlocked shade with compatibility on and something to sample through. */
    public static boolean watch(boolean compatEnabled, boolean expanded, boolean unlocked,
                                boolean anchor) {
        return compatEnabled && expanded && unlocked && anchor;
    }

    /** What a sample means for the shade's cache. */
    public static Outcome accept(boolean watching, int sampleGeneration, int generation,
                                 int mode, int cached) {
        if (!watching || sampleGeneration != generation) return Outcome.STALE;
        if (mode < 0) return Outcome.UNKNOWN;
        return mode == cached ? Outcome.SAME : Outcome.CHANGED;
    }

    /** The mode the shade keeps after a sample: the last valid one on an unknown or stale result. */
    public static int next(Outcome outcome, int mode, int cached) {
        return outcome == Outcome.SAME || outcome == Outcome.CHANGED ? mode : cached;
    }

    /** A card under the shade, as the watcher sees it. */
    public interface Card {
        boolean hasGlass();
        /** The mode last applied to this card's edge; -1 none. */
        int lastMode();
        /** Route the edge in place for {@code mode} (no release, no re-creation). */
        void apply(int mode);
    }

    /**
     * Route every glass card whose edge does not follow {@code mode}. Returns how many were
     * routed; none for an unknown mode.
     */
    public static int reconcile(Iterable<? extends Card> cards, int mode) {
        if (mode < 0) return 0;
        int routed = 0;
        for (Card c : cards) {
            if (c == null || !c.hasGlass() || c.lastMode() == mode) continue;
            c.apply(mode);
            routed++;
        }
        return routed;
    }
}
