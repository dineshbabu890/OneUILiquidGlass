package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Exact-field jobs per effective contour (round 12).
 *
 * <p>Round 11 physical log: hours and colon exact, both minute slots flat at rest. The old path
 * submitted only when a slot's Shape changed; a full worker queue (prewarm of ten glyphs per new
 * shape, many owners, weights and HEGT steps) or a null/failed raster dropped the job, and nothing
 * asked again. Here:</p>
 * <ul>
 *   <li>every request ends in exactly one completion (result, null or exception), on the main thread;</li>
 *   <li>a failed contour is retried with a bounded backoff, and again after a cool-down, whenever a
 *   flat slot asks for it on any draw, independent of a Shape change;</li>
 *   <li>visible slots go first; prewarm is a separate, bounded, droppable lane, so it can never
 *   starve or reject a visible glyph;</li>
 *   <li>state is per contour, so a stale completion for another contour never lands on a slot.</li>
 * </ul>
 * Main-thread state; the worker runs only the raster.
 */
final class GeometryJobs {
    static final long[] BACKOFF_MS = {0, 100, 400, 1600};
    static final long COOLDOWN_MS = 10_000L;
    static final int PREWARM_LIMIT = 64;

    interface Listener {
        /** A contour's field is ready (main thread). */
        void delivered(Contour key, GlyphGlass.Geometry geometry, long queuedAt, int attempt, boolean visible);
        /** A raster failed or returned nothing; it may be retried later (main thread). */
        void failed(Contour key, int attempt, String reason);
    }

    /** One single-thread worker with two lanes: visible jobs always run before prewarm. */
    interface Lanes {
        /** Queues on a lane; false when the lane refuses (prewarm full). Never refuses a visible job. */
        boolean execute(boolean visible, Runnable job);
    }

    private static final class State {
        int failures;
        long nextAt;
        boolean pending;
        boolean visible;
        long queuedAt;
    }

    private final Map<Contour, State> states = new HashMap<>();
    private final Lanes lanes;
    private final Consumer<Runnable> main;
    private final Function<Path, GlyphGlass.Geometry> raster;
    private final LongSupplier clock;
    private final Listener listener;

    /**
     * Whether a contour is still shown flat by some slot (read on the worker, so thread-safe). Round
     * 14: drag/resize and minute changes queued up to 80 jobs; contours no longer on screen were
     * rastered before the ones shown, so the current slots stayed flat for seconds (2266 ms).
     */
    private final java.util.function.Predicate<Contour> wanted;
    static final String STALE = "stale";

    GeometryJobs(Lanes lanes, Consumer<Runnable> main, Function<Path, GlyphGlass.Geometry> raster, LongSupplier clock,
            Listener listener) {
        this(lanes, main, raster, clock, listener, k -> true);
    }

    GeometryJobs(Lanes lanes, Consumer<Runnable> main, Function<Path, GlyphGlass.Geometry> raster, LongSupplier clock,
            Listener listener, java.util.function.Predicate<Contour> wanted) {
        this.wanted = wanted;
        this.lanes = lanes;
        this.main = main;
        this.raster = raster;
        this.clock = clock;
        this.listener = listener;
    }

    boolean pending(Contour key) {
        State s = states.get(key);
        return s != null && s.pending;
    }

    int failures(Contour key) {
        State s = states.get(key);
        return s == null ? 0 : s.failures;
    }

    /**
     * Asks for a contour's field. A no-op while one is pending or while a failed contour waits for
     * its backoff; a visible request upgrades nothing already queued but is never refused by the
     * worker. Returns true when a job was queued now.
     */
    boolean request(Contour key, Supplier<Path> path, boolean visible) {
        State s = states.computeIfAbsent(key, k -> new State());
        if (s.pending) return false;
        long now = clock.getAsLong();
        if (now < s.nextAt) return false;
        s.pending = true;
        s.visible = visible;
        s.queuedAt = now;
        int attempt = s.failures + 1;
        boolean queued;
        try {
            queued = lanes.execute(visible, () -> {
                GlyphGlass.Geometry result = null;
                String reason = null;
                try {
                    if (visible && !wanted.test(key)) {
                        main.accept(() -> complete(key, null, STALE, attempt));
                        return;
                    }
                    Path p = path.get();
                    if (p == null || p.isEmpty()) reason = "emptyPath";
                    else {
                        result = raster.apply(p);
                        if (result == null) reason = "nullRaster";
                    }
                } catch (RuntimeException | OutOfMemoryError e) {
                    reason = "raster:" + e.getClass().getSimpleName();
                }
                GlyphGlass.Geometry done = result;
                String why = reason;
                main.accept(() -> complete(key, done, why, attempt));
            });
        } catch (RuntimeException e) {
            queued = false;
        }
        if (!queued) {
            // Only prewarm can be refused: forget it, a visible slot will ask again.
            s.pending = false;
            if (!visible) states.remove(key);
            else fail(key, s, "rejected", attempt);
        }
        return queued;
    }

    private void complete(Contour key, GlyphGlass.Geometry geometry, String reason, int attempt) {
        State s = states.get(key);
        if (s == null) return;
        s.pending = false;
        if (geometry != null) {
            states.remove(key);
            listener.delivered(key, geometry, s.queuedAt, attempt, s.visible);
        } else if (STALE.equals(reason)) {
            // No slot shows it any more: not a failure, no backoff; asked again if shown again.
            states.remove(key);
        } else {
            fail(key, s, reason, attempt);
        }
    }

    private void fail(Contour key, State s, String reason, int attempt) {
        s.failures++;
        long delay = s.failures < BACKOFF_MS.length ? BACKOFF_MS[s.failures] : COOLDOWN_MS;
        s.nextAt = clock.getAsLong() + delay;
        if (s.failures >= BACKOFF_MS.length) s.failures = BACKOFF_MS.length - 1; // keep cooling down
        listener.failed(key, attempt, reason);
    }

    /** Forgets everything (configuration or loader change). */
    void clear() {
        states.clear();
    }

    /** The production lanes: one daemon thread, visible FIFO first, bounded prewarm FIFO second. */
    static final class Worker implements Lanes {
        private final ArrayDeque<Runnable> visible = new ArrayDeque<>(), prewarm = new ArrayDeque<>();
        private final Thread thread;

        Worker(String name) {
            thread = new Thread(this::loop, name);
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            thread.start();
        }

        @Override public synchronized boolean execute(boolean isVisible, Runnable job) {
            if (isVisible) visible.add(job);
            else if (prewarm.size() >= PREWARM_LIMIT) return false;
            else prewarm.add(job);
            notifyAll();
            return true;
        }

        /** Newest visible request first (the contour on screen now), then prewarm in order. */
        synchronized Runnable next() throws InterruptedException {
            while (visible.isEmpty() && prewarm.isEmpty()) wait();
            return !visible.isEmpty() ? visible.pollLast() : prewarm.poll();
        }

        synchronized int queued() {
            return visible.size() + prewarm.size();
        }

        private void loop() {
            while (true) {
                Runnable job;
                try {
                    job = next();
                } catch (InterruptedException e) {
                    return;
                }
                try {
                    job.run();
                } catch (Throwable ignored) {
                    // Jobs complete themselves; nothing may kill the worker.
                }
            }
        }
    }
}
