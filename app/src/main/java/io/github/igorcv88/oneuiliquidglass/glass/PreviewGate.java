package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * PR 235 R5g: which shared captures the closed-shade preview reduces to a grid.
 *
 * <p>The preview asks CaptureHub for {@link #HZ} captures a second. A capture's time is its request
 * on the main thread, after the tick has walked the clients' views, so two consecutive ticks can be
 * stamped 124 ms apart although they were posted 125 ms apart. Up to R5f the preview kept a capture
 * only if it came at least 125 ms after the last one it kept: such a capture was dropped and the
 * preview waited a whole extra period, up to ~290 ms old (gen 19 of the R5f EXIT collection opened
 * with a 283 ms preview, above ShadeTone.LIVE_MAX_AGE_MS). The spacing now allows a fifth of a period of
 * jitter: at 8 Hz every capture is kept, and a hub driven faster by another client (a heads-up band,
 * an opening's 60 Hz prefetch) still yields at most one reduction per 100 ms.</p>
 */
public final class PreviewGate {
    private PreviewGate() {}

    /** The preview's requested rate with the shade closed: the R5e policy, fixed (R5f's 2 Hz idle is gone). */
    public static final int HZ = 8;
    /** Smallest spacing between two reduced captures: four fifths of a period (100 ms at 8 Hz). */
    public static final long MIN_SPACING_MS = 1000L / HZ * 4 / 5;

    /** Whether a capture stamped {@code capturedAt} is reduced after the last one, stamped {@code lastAccepted}. */
    public static boolean accept(long capturedAt, long lastAccepted) {
        return capturedAt - lastAccepted >= MIN_SPACING_MS;
    }
}
