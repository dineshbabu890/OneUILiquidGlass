package io.github.igorcv88.oneuiliquidglass.diagnostics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight per-surface runtime cost tracker (P-TEL MVP).
 *
 * <p>Records hook activation counts, skipped frames, average and peak duration in microseconds.
 * Deliberately excludes uncalibrated power ({@code mWh}) estimates. Updated only while
 * {@link Perf#enabled} is true so normal operation incurs zero extra cost.</p>
 */
public final class SurfaceCostTracker {
    public static final class Sample {
        public final long activations;
        public final long skipped;
        public final long avgUs;
        public final long maxUs;

        Sample(long activations, long skipped, long avgUs, long maxUs) {
            this.activations = activations;
            this.skipped = skipped;
            this.avgUs = avgUs;
            this.maxUs = maxUs;
        }
    }

    private static final class Bucket {
        long activations;
        long skipped;
        long totalUs;
        long maxUs;

        Sample snapshot() {
            long avg = activations > 0 ? totalUs / activations : 0L;
            return new Sample(activations, skipped, avg, maxUs);
        }
    }

    private static final Map<String, Bucket> BUCKETS = new LinkedHashMap<>();

    private SurfaceCostTracker() {}

    /** Records one completed hook invocation duration in nanoseconds. */
    public static synchronized void record(String surface, long durationNs) {
        if (surface == null || surface.isEmpty()) return;
        long us = Math.max(0L, durationNs / 1_000L);
        Bucket b = BUCKETS.computeIfAbsent(surface, ignored -> new Bucket());
        b.activations++;
        b.totalUs += us;
        if (us > b.maxUs) b.maxUs = us;
    }

    /** Records a skipped frame / early-exit for the given surface. */
    public static synchronized void recordSkipped(String surface) {
        if (surface == null || surface.isEmpty()) return;
        BUCKET_GET(surface).skipped++;
    }

    private static Bucket BUCKET_GET(String surface) {
        return BUCKETS.computeIfAbsent(surface, ignored -> new Bucket());
    }

    public static synchronized Map<String, Sample> snapshot() {
        if (BUCKETS.isEmpty()) return Collections.emptyMap();
        Map<String, Sample> copy = new LinkedHashMap<>(BUCKETS.size());
        for (Map.Entry<String, Bucket> e : BUCKETS.entrySet()) {
            copy.put(e.getKey(), e.getValue().snapshot());
        }
        return Collections.unmodifiableMap(copy);
    }

    public static synchronized String formatSummary() {
        if (BUCKETS.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Bucket> e : BUCKETS.entrySet()) {
            Sample s = e.getValue().snapshot();
            if (sb.length() > 0) sb.append('\n');
            sb.append(String.format(Locale.ROOT,
                    "%s: %d calls · avg %d us · max %d us%s",
                    e.getKey(), s.activations, s.avgUs, s.maxUs,
                    s.skipped > 0 ? " · skipped " + s.skipped : ""));
        }
        return sb.toString();
    }

    public static synchronized void reset() {
        BUCKETS.clear();
    }
}
