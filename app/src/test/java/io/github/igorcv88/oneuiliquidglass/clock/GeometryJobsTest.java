package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round-11 regression: both minute slots stayed flat at rest. Every request must complete, a failed
 * or refused contour must be asked again without a Shape change, and prewarm must never refuse or
 * delay a visible slot.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GeometryJobsTest {
    static Path square(float x) {
        Path p = new Path();
        p.addRect(x, 0, x + 20, 40, Path.Direction.CW);
        return p;
    }

    /** Lanes run when the test says so; main posts run at once. */
    static final class Manual implements GeometryJobs.Lanes {
        final List<Runnable> visible = new ArrayList<>(), prewarm = new ArrayList<>();
        boolean refuseVisible;
        @Override public boolean execute(boolean isVisible, Runnable job) {
            if (isVisible && refuseVisible) throw new java.util.concurrent.RejectedExecutionException();
            (isVisible ? visible : prewarm).add(job);
            return true;
        }
        void runAll() {
            while (!visible.isEmpty()) visible.remove(0).run();
            while (!prewarm.isEmpty()) prewarm.remove(0).run();
        }
    }

    static final class Record implements GeometryJobs.Listener {
        final List<String> events = new ArrayList<>();
        @Override public void delivered(Contour key, GlyphGlass.Geometry g, long queuedAt, int attempt, boolean v) {
            events.add("ok#" + attempt);
        }
        @Override public void failed(Contour key, int attempt, String reason) {
            events.add("fail#" + attempt + ":" + reason);
        }
    }

    @Test public void failuresAreRetriedWithBackoffWithoutAShapeChange() {
        long[] now = {1000};
        AtomicInteger calls = new AtomicInteger();
        Manual lanes = new Manual();
        Record rec = new Record();
        GeometryJobs jobs = new GeometryJobs(lanes, Runnable::run, p -> {
            int n = calls.incrementAndGet();
            if (n == 1) return null;                       // null raster
            if (n == 2) throw new IllegalStateException(); // exception in the worker
            return GlyphGlass.rasterize(p);
        }, () -> now[0], rec);
        Path path = square(0);
        Contour key = Contour.of(path);
        assertTrue(jobs.request(key, () -> path, true));
        assertFalse("one job per contour at a time", jobs.request(key, () -> path, true));
        lanes.runAll();
        assertEquals(List.of("fail#1:nullRaster"), rec.events);
        assertFalse(jobs.pending(key));
        assertFalse("inside the backoff", jobs.request(key, () -> path, true));
        now[0] += GeometryJobs.BACKOFF_MS[1];
        assertTrue("same contour, no Shape change: asked again", jobs.request(key, () -> path, true));
        lanes.runAll();
        assertEquals("fail#2:raster:IllegalStateException", rec.events.get(1));
        now[0] += GeometryJobs.BACKOFF_MS[2];
        assertTrue(jobs.request(key, () -> path, true));
        lanes.runAll();
        assertEquals("ok#3", rec.events.get(2));
        assertFalse(jobs.pending(key));
    }

    @Test public void aRefusedVisibleJobIsAFailureThatComesBackNotADroppedContour() {
        long[] now = {0};
        Manual lanes = new Manual();
        lanes.refuseVisible = true;
        Record rec = new Record();
        GeometryJobs jobs = new GeometryJobs(lanes, Runnable::run, GlyphGlass::rasterize, () -> now[0], rec);
        Path path = square(5);
        Contour key = Contour.of(path);
        assertFalse(jobs.request(key, () -> path, true));
        assertEquals(List.of("fail#1:rejected"), rec.events);
        lanes.refuseVisible = false;
        now[0] += GeometryJobs.BACKOFF_MS[1];
        assertTrue(jobs.request(key, () -> path, true));
        lanes.runAll();
        assertEquals("ok#2", rec.events.get(1));
    }

    @Test public void exhaustedContoursCoolDownAndAreAskedAgain() {
        long[] now = {0};
        Manual lanes = new Manual();
        Record rec = new Record();
        GeometryJobs jobs = new GeometryJobs(lanes, Runnable::run, p -> null, () -> now[0], rec);
        Path path = square(9);
        Contour key = Contour.of(path);
        for (int i = 0; i < 6; i++) {
            now[0] += GeometryJobs.COOLDOWN_MS;
            assertTrue("attempt " + i, jobs.request(key, () -> path, true));
            lanes.runAll();
        }
        assertEquals(6, rec.events.size());
        assertFalse("never pending forever", jobs.pending(key));
    }

    @Test public void staleCompletionsNeverLandOnAnotherContour() {
        Manual lanes = new Manual();
        List<Contour> delivered = new ArrayList<>();
        GeometryJobs jobs = new GeometryJobs(lanes, Runnable::run, GlyphGlass::rasterize, () -> 0L,
                new GeometryJobs.Listener() {
                    @Override public void delivered(Contour key, GlyphGlass.Geometry g, long q, int a, boolean v) {
                        delivered.add(key);
                    }
                    @Override public void failed(Contour key, int attempt, String reason) {}
                });
        Path a = square(0), b = square(100);
        Contour ka = Contour.of(a), kb = Contour.of(b);
        assertNotEquals(ka, kb);
        jobs.request(ka, () -> a, true);
        jobs.request(kb, () -> b, true);
        lanes.runAll();
        assertEquals(List.of(ka, kb), delivered);
    }

    @Test public void contourKeySeesPathChangesWithEqualBounds() {
        Path a = new Path();
        a.addRect(0, 0, 40, 40, Path.Direction.CW);
        Path b = new Path(a);
        b.addRect(10, 10, 30, 30, Path.Direction.CCW); // same bounds, a counter inside
        assertNotEquals(Contour.of(a), Contour.of(b));
    }

    @Test public void visibleJobsRunBeforePrewarmAndPrewarmIsBounded() throws Exception {
        GeometryJobs.Worker worker = new GeometryJobs.Worker("test-fields");
        CountDownLatch gate = new CountDownLatch(1), done = new CountDownLatch(1);
        List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());
        worker.execute(true, () -> {
            try {
                gate.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        });
        Thread.sleep(50);
        int refused = 0;
        for (int i = 0; i < GeometryJobs.PREWARM_LIMIT + 10; i++) {
            int n = i;
            if (!worker.execute(false, () -> order.add("p" + n))) refused++;
        }
        assertEquals("prewarm lane bounded", 10, refused);
        assertTrue("visible never refused", worker.execute(true, () -> order.add("visible")));
        worker.execute(false, done::countDown);
        gate.countDown();
        // The last prewarm was refused (lane full); wait for the queue to drain instead.
        long until = System.currentTimeMillis() + 5000;
        while (worker.queued() > 0 && System.currentTimeMillis() < until) Thread.sleep(10);
        Thread.sleep(50);
        assertEquals("visible first", "visible", order.get(0));
        assertEquals(GeometryJobs.PREWARM_LIMIT + 1, order.size());
    }

    /** Round 14: a contour no slot shows any more is not rastered, and is not a failure. */
    @Test public void staleVisibleJobsAreSkippedWithoutBackoff() {
        Manual lanes = new Manual();
        Record rec = new Record();
        java.util.Set<Contour> wanted = new java.util.HashSet<>();
        AtomicInteger rasters = new AtomicInteger();
        GeometryJobs jobs = new GeometryJobs(lanes, Runnable::run, p -> {
            rasters.incrementAndGet();
            return GlyphGlass.rasterize(p);
        }, () -> 0L, rec, wanted::contains);
        Path old = square(0), now = square(30);
        Contour ko = Contour.of(old), kn = Contour.of(now);
        wanted.add(ko);
        assertTrue(jobs.request(ko, () -> old, true));
        // The slot moved on (resize step / minute change) before the worker reached the job.
        wanted.remove(ko);
        wanted.add(kn);
        assertTrue(jobs.request(kn, () -> now, true));
        lanes.runAll();
        assertEquals("only the shown contour is rastered", 1, rasters.get());
        assertEquals(List.of("ok#1"), rec.events);
        assertFalse(jobs.pending(ko));
        assertEquals("stale is not a failure", 0, jobs.failures(ko));
        // Shown again later: asked at once, no backoff.
        wanted.add(ko);
        assertTrue(jobs.request(ko, () -> old, true));
    }

    @Test public void newestVisibleRequestRunsFirst() throws Exception {
        GeometryJobs.Worker worker = new GeometryJobs.Worker("test-lifo");
        CountDownLatch gate = new CountDownLatch(1);
        List<String> order = java.util.Collections.synchronizedList(new ArrayList<>());
        worker.execute(true, () -> {
            try {
                gate.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        });
        Thread.sleep(50);
        for (int i = 0; i < 5; i++) {
            int n = i;
            worker.execute(true, () -> order.add("v" + n));
        }
        gate.countDown();
        long until = System.currentTimeMillis() + 5000;
        while (order.size() < 5 && System.currentTimeMillis() < until) Thread.sleep(10);
        assertEquals("the contour on screen now goes first", "v4", order.get(0));
    }
}
