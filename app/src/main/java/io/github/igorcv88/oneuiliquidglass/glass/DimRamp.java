package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * PR 235 R5: the panel dim's onset (debug.oulg.paneldimramp). Device R5 gen 20: the opening's
 * acquisition decided the light palette 61 ms after the shade opened, and the panel's applied colour
 * went from 0 to 0x2b000000 (paneldim 0.17) in one blur update, a global step over a light app. The
 * dim now rises over rampMs from the decision, a smoothstep in time (zero slope at both ends, so no
 * visible start or stop), re-applied every frame until it is whole. The decision itself is not
 * delayed: the foreground and the cards' material take it at once; only the panel colour eases in.
 *
 * <p>The refracting cards continue the panel's dim through a discrete level of profile 2's strength
 * channel (gain 1 - srdim, compiled): they switch at the ramp's midpoint, when the panel's dim is
 * half way, so neither surface leads the other by more than half the ramp.
 *
 * <p>PR 235 R5e: that ramp ran from the decision, independently of the shade's own animation. Device
 * R5d gen 12 (decision +30 ms, before any card was drawn) finished the dim at +276 ms and gen 18 at
 * +327 ms, while SystemUI's blur radius went 0 to 52 px between +11 and +63 ms: a second, corrective
 * transition after the opening. A decision taken before the native reveal is complete and before any
 * card of the opening was drawn is now {@link Opening#coupled coupled}: the dim follows the native
 * blur's reveal (its radius over the settled radius), so it is part of the native animation and whole
 * when the blur is; the cards take their dim level at the decision, before their first draw. Only a
 * decision after a card was drawn (no fresh capture in time) keeps the R5 time ramp: its foreground
 * changes too, and the ramp keeps the dim from being one step. Closing is unchanged: once whole, the
 * level stays 1 until the dim is turned off (R4 exit continuity).
 */
public final class DimRamp {
    private DimRamp() {}

    /** Default onset in ms; 0 restores the R4 step. */
    public static final int DEFAULT_MS = 240;
    public static final int MAX_MS = 600;

    /** The share of the dim applied {@code now} for a ramp that started at {@code start}. */
    public static float level(long now, long start, int rampMs) {
        if (rampMs <= 0) return 1f;
        if (now <= start) return 0f;
        float t = Math.min(1f, (now - start) / (float) rampMs);
        return t * t * (3f - 2f * t);
    }

    /** The panel dim's alpha (0-255) at a level: rounded, never above the target, 0 only at level 0. */
    public static int alpha(float dim, float level) {
        if (dim <= 0f || level <= 0f) return 0;
        int full = Math.round(255f * dim);
        return Math.max(1, Math.min(full, Math.round(full * level)));
    }

    /** Whether the refracting cards take their dim level (profile 2's strength channel) at this level. */
    public static boolean cardsDimmed(float level) { return level >= 0.5f; }

    /** SystemUI's settled shade blur radius on the reference device (R5d/R5e traces: 52 px). */
    public static final int NATIVE_FULL_RADIUS = 52;
    /** A coupled decision taken part-way through the reveal joins it over at most this long. */
    public static final int CATCH_UP_MS = 48;
    /** Reveal share at or below which a coupled decision needs no catch-up (the blur is not yet visible). */
    public static final float CATCH_UP_FROM = 0.05f;
    /** A coupled reveal that stalls (a slow pull) is completed by the time ramp from this long after the decision. */
    public static final int STALL_MS = 600;

    /** The native reveal's share: SystemUI's current blur radius over its settled radius, 0-1. */
    public static float reveal(int nativeRadius, int fullRadius) {
        if (nativeRadius <= 0 || fullRadius <= 0) return 0f;
        return Math.min(1f, nativeRadius / (float) fullRadius);
    }

    /** One opening's dim: coupled to the native reveal, or the R5 time ramp for a late decision. */
    public static final class Opening {
        public final long decidedAt;
        public final float revealAtDecision;
        public final boolean coupled;
        private boolean whole;
        private long wholeAt = -1;

        public Opening(long decidedAt, float revealAtDecision, boolean cardDrawn) {
            this.decidedAt = decidedAt;
            this.revealAtDecision = revealAtDecision;
            this.coupled = !cardDrawn && revealAtDecision < 1f;
        }

        /** The dim's share at {@code now} with the native reveal at {@code reveal}; latched at 1 once whole. */
        public float level(long now, float reveal, int rampMs) {
            if (whole) return 1f;
            float l;
            if (rampMs <= 0) l = 1f;
            else if (!coupled) l = DimRamp.level(now, decidedAt, rampMs);
            else {
                float catchUp = revealAtDecision <= CATCH_UP_FROM ? 1f : DimRamp.level(now, decidedAt, CATCH_UP_MS);
                l = Math.max(Math.max(0f, Math.min(1f, reveal)) * catchUp, DimRamp.level(now, decidedAt + STALL_MS, rampMs));
            }
            if (l >= 1f) { whole = true; wholeAt = now; }
            return l;
        }

        /** The cards' dim level: at the decision when coupled (before their first draw), else at the midpoint. */
        public boolean cardsDimmed(float level) { return coupled || whole || DimRamp.cardsDimmed(level); }

        public boolean whole() { return whole; }
        /** When the dim became whole (uptime ms), -1 before. */
        public long wholeAt() { return wholeAt; }
    }
}
