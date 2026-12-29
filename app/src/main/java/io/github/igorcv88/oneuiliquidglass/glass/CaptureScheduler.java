package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * WP4: per-class capture scheduling and grouping for {@link CaptureHub}.
 *
 * <p>Replaces the global {@code max(hz) x max(scale) x union(crop)} aggregation that let a high-Hz
 * local lens client inflate an 8 Hz 0.125-scale full-display preview into a full-display 0.5-scale
 * capture at 80 Hz. Preserves the R5g 8 Hz preview cadence, 100 ms acceptance gate, and top-edge
 * touch acquisition one-shots without regression.</p>
 */
public final class CaptureScheduler {
    private CaptureScheduler() { }

    /** Capture priority order: ACQUISITION (1) > PREVIEW (2) > LENS (3). */
    public enum CaptureClass {
        /** One-shot opening prefetch / card measurement: never deferred. */
        ACQUISITION("A"),
        /** R5g 8 Hz full-display low-res preview (scale <= 0.125). */
        PREVIEW("P"),
        /** Local-crop glass lens / rim (scale 0.5). */
        LENS("L");

        public final String tag;
        CaptureClass(String tag) { this.tag = tag; }
    }

    /** Kill-switch for QS animation deferral (default on; 0 disables deferral). */
    public static final String QS_DEFER_PROP = "debug.oulg.previewqsdefer";
    /** Maximum bounded deferral for PREVIEW during QS animation (one 8 Hz period). */
    public static final long MAX_PREVIEW_DEFER_MS = 125L;
    /**
     * PR239 WP4 fairness: LENS is deferred during QS animation only while its last capture is
     * younger than this, so a long animation cannot starve the local glass (about 10 Hz floor).
     */
    public static final long MAX_LENS_DEFER_MS = 100L;
    /** Minimum delay between ticks when waiting for the next class deadline. */
    public static final long MIN_TICK_MS = 8L;

    /** Classifies a client by its request shape without allocating. */
    public static CaptureClass classify(boolean evenHidden, boolean fullDisplay, int hz, float scale) {
        if (evenHidden && (!fullDisplay || hz > PreviewGate.HZ)) return CaptureClass.ACQUISITION;
        if (fullDisplay && scale <= 0.25f) return CaptureClass.PREVIEW;
        return CaptureClass.LENS;
    }

    /** Period in ms for a class's declared max Hz (0 when no active client). */
    public static long periodMs(int maxHz) {
        return maxHz <= 0 ? Long.MAX_VALUE : Math.max(1L, 1000L / maxHz);
    }

    /** Remaining ms until a class is due (0 when due now). */
    public static long dueInMs(long now, long lastServedAt, int maxHz) {
        if (maxHz <= 0) return Long.MAX_VALUE;
        if (lastServedAt <= 0L) return 0L;
        long next = lastServedAt + periodMs(maxHz);
        return Math.max(0L, next - now);
    }

    /**
     * Whether PREVIEW should be deferred for one frame during active QS animation. Never defers if
     * no valid preview exists yet or if the last preview is already older than {@link #MAX_PREVIEW_DEFER_MS}
     * (preserving the 250 ms live freshness budget and R5g 100 ms gate).
     */
    public static boolean shouldDeferPreview(boolean deferEnabled, boolean qsAnimating,
                                             long now, long lastPreviewServedAt) {
        if (!deferEnabled || !qsAnimating || lastPreviewServedAt <= 0L) return false;
        return (now - lastPreviewServedAt) < MAX_PREVIEW_DEFER_MS;
    }

    /** Whether LENS should wait one frame of the QS animation (bounded by {@link #MAX_LENS_DEFER_MS}). */
    public static boolean shouldDeferLens(boolean deferEnabled, boolean qsAnimating, long now, long lastLensServedAt) {
        if (!deferEnabled || !qsAnimating || lastLensServedAt <= 0L) return false;
        return (now - lastLensServedAt) < MAX_LENS_DEFER_MS;
    }

    /** How late a class is served past its deadline (0 when on time or never served). */
    public static long latenessMs(long now, long lastServedAt, int maxHz) {
        if (maxHz <= 0 || lastServedAt <= 0L) return 0L;
        return Math.max(0L, now - (lastServedAt + periodMs(maxHz)));
    }

    /**
     * Whether a simultaneous due PREVIEW + LENS can share one full-display 0.5-scale capture:
     * only when the lens union already covers at least 50% of the display area.
     */
    public static boolean shouldMergePreviewAndLens(long lensAreaPx, long displayAreaPx) {
        return displayAreaPx > 0L && lensAreaPx * 2L >= displayAreaPx;
    }

    /** Picks the highest-priority class due at {@code now}, or {@code null} if none is due. */
    public static CaptureClass pickDue(long now,
                                       boolean hasAcq,
                                       int previewHz, long lastPreviewAt,
                                       int lensHz, long lastLensAt,
                                       boolean deferEnabled, boolean qsAnimating) {
        if (hasAcq) return CaptureClass.ACQUISITION;
        if (previewHz > 0 && dueInMs(now, lastPreviewAt, previewHz) == 0L) {
            if (!shouldDeferPreview(deferEnabled, qsAnimating, now, lastPreviewAt)) {
                return CaptureClass.PREVIEW;
            }
        }
        if (lensHz > 0 && dueInMs(now, lastLensAt, lensHz) == 0L) {
            if (!shouldDeferLens(deferEnabled, qsAnimating, now, lastLensAt)) {
                return CaptureClass.LENS;
            }
        }
        return null;
    }

    /** Earliest next tick delay across all active classes, bounded below by {@link #MIN_TICK_MS}. */
    public static long nextTickDelayMs(long now,
                                       boolean hasAcq,
                                       int previewHz, long lastPreviewAt,
                                       int lensHz, long lastLensAt,
                                       boolean deferEnabled, boolean qsAnimating,
                                       long idlePollMs) {
        if (hasAcq) return MIN_TICK_MS;
        long best = Long.MAX_VALUE;
        if (previewHz > 0) {
            long d = dueInMs(now, lastPreviewAt, previewHz);
            if (d == 0L && shouldDeferPreview(deferEnabled, qsAnimating, now, lastPreviewAt)) d = 16L;
            best = Math.min(best, d);
        }
        if (lensHz > 0) {
            long d = dueInMs(now, lastLensAt, lensHz);
            if (d == 0L && shouldDeferLens(deferEnabled, qsAnimating, now, lastLensAt))
                d = Math.min(16L, Math.max(1L, MAX_LENS_DEFER_MS - (now - lastLensAt)));
            best = Math.min(best, d);
        }
        if (best == Long.MAX_VALUE) return idlePollMs;
        return Math.max(MIN_TICK_MS, best);
    }

    static boolean qsDeferEnabled() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String v = (String) props.getMethod("get", String.class, String.class)
                    .invoke(null, QS_DEFER_PROP, "");
            return !"0".equals(v);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return true;
        }
    }

    static final int MAX_CONSECUTIVE_FAILURES = 5;
    static final long FAILURE_BACKOFF_MS = 3000, FAILURE_BACKOFF_MAX_MS = 60_000;
    /** The pause after {@code failures} consecutive failures (0: none yet); each further one doubles it, up to the cap. */
    static long failureBackoff(int failures) {
        int over = failures - MAX_CONSECUTIVE_FAILURES;
        return over < 0 ? 0 : Math.min(FAILURE_BACKOFF_MAX_MS, FAILURE_BACKOFF_MS << Math.min(over, 5));
    }
}
