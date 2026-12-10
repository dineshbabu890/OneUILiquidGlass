package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.igorcv88.oneuiliquidglass.hooks.Eligibility;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/**
 * PR 235 R5g: replay of the closed-shade preview that serves the first frame of an opening.
 *
 * <p>Model of the device path (CaptureHub tick, ShadeTone.Preview gate, worker reduction, main-thread
 * publish): a tick is posted 125 ms after the previous one started, runs late by the main thread's
 * load, and stamps its capture after walking the clients (0-3 ms, whole milliseconds). The capture is
 * ready after the R5f distribution (P50 ~8 ms, P95 ~42 ms, max ~64 ms) and published after the
 * reduction plus the main thread's queue. An opening uses the preview if it is at most
 * LIVE_MAX_AGE_MS old (ShadeTone.live), else the pre-open capture of its gesture.</p>
 */
public class OpeningPreviewReplayTest {
    private static final long R5F_SPACING_MS = 125;

    /** Publish times and stamps of the preview's grids over {@code ms}, with the given gate spacing. */
    private static List<long[]> run(long spacing, long ms, int maxLateMs, long seed) {
        Random r = new Random(seed);
        List<long[]> published = new ArrayList<>();
        long lastAccepted = Long.MIN_VALUE / 2, busyUntil = 0;
        double tick = 0;
        while (tick < ms) {
            double start = tick + r.nextInt(maxLateMs + 1);
            long stamp = (long) Math.floor(start + 0.2 + r.nextDouble() * 2.8);
            tick = start + 125;
            double ready = readiness(r);
            long arrive = stamp + (long) Math.ceil(ready);
            // previewWorking: a capture arriving while the previous one is still being reduced is dropped.
            if (arrive < busyUntil || stamp - lastAccepted < spacing) continue;
            lastAccepted = stamp;
            long publish = arrive + 4 + r.nextInt(maxLateMs + 1);
            busyUntil = publish;
            published.add(new long[] {publish, stamp});
        }
        return published;
    }

    /** Capture readiness: P50 ~8, P95 ~42, capped at 64 ms (R5f CAPTURE_STATS). */
    private static double readiness(Random r) {
        double u = r.nextDouble();
        return u < 0.5 ? 4 + 8 * u : u < 0.95 ? 8 + (u - 0.5) / 0.45 * 34 : 42 + (u - 0.95) / 0.05 * 22;
    }

    /** Age of the newest published grid at {@code t} (-1: none yet). */
    private static long ageAt(List<long[]> published, long t) {
        long stamp = -1;
        for (long[] p : published) { if (p[0] > t) break; stamp = p[1]; }
        return stamp < 0 ? -1 : t - stamp;
    }

    private static long[] ages(long spacing, int maxLateMs, long seed) {
        List<long[]> published = run(spacing, 120_000, maxLateMs, seed);
        long max = 0, misses = 0, n = 0;
        for (long t = 1000; t < 119_000; t += 7) {
            long age = ageAt(published, t);
            n++;
            max = Math.max(max, age);
            if (age > ShadeTone.LIVE_MAX_AGE_MS) misses++;
        }
        return new long[] {max, misses, n};
    }

    @Test public void theR5fGateDropsJitteredTicksAndLetsThePreviewAgeBeyondTheLimit() {
        long[] old = ages(R5F_SPACING_MS, 2, 1);
        assertTrue("R5f gate max age " + old[0], old[0] > ShadeTone.LIVE_MAX_AGE_MS);
        assertTrue(old[1] > 0);
    }

    @Test public void theR5gGateKeepsEveryTickAndThePreviewWithinTheLimit() {
        for (int late : new int[] {0, 2, 10, 20}) {
            long[] now = ages(PreviewGate.MIN_SPACING_MS, late, 2 + late);
            assertEquals("late " + late + " max " + now[0], 0, now[1]);
        }
        assertEquals(8, PreviewGate.HZ);
        assertTrue(1000 / PreviewGate.HZ <= ShadeTone.LIVE_MAX_AGE_MS);
    }

    @Test public void theGateStillLimitsAFasterHubToOneReductionPer100Ms() {
        assertFalse(PreviewGate.accept(1033, 1000));
        assertFalse(PreviewGate.accept(1099, 1000));
        assertTrue(PreviewGate.accept(1100, 1000));
        assertTrue(PreviewGate.accept(1124, 1000));
    }

    /**
     * Gen 19 (R5f EXIT): preview 283 ms old at SHADE_OPEN_BEGIN, preAge=-1; the next preview,
     * stamped 7 ms before the opening, published at +95 ms, after the first draw at +50.
     * R5f served it late; with the pre-open capture asked at touch-down (no longer skipped when the
     * preview was current then) the opening has a capture of its own gesture before its first draw.
     */
    @Test public void gen19IsServedByThePreOpenCaptureOfItsGesture() {
        long open = 292_787_251L, firstDraw = open + 50;
        long previewStamp = open - 283;
        assertTrue(open - previewStamp > ShadeTone.LIVE_MAX_AGE_MS);
        long nextPublish = open + 95;
        assertTrue(nextPublish > firstDraw);
        for (long touchToOpen : new long[] {60, 120, 200, 300}) {
            long down = open - touchToOpen;
            for (long requestMs : new long[] {27, 42, 64}) {
                long landed = down + requestMs, stamp = down + 1;
                boolean ready = landed <= open;
                boolean adoptedInFlight = !ready && landed <= firstDraw;
                boolean valid = Eligibility.preOpenValid(down, down, false, 0, open - stamp, 250, 1500);
                assertTrue(valid);
                assertTrue("touch " + touchToOpen + " request " + requestMs, ready || adoptedInFlight);
            }
        }
    }

    /** After an app switch the preview is invalid until a newer capture: the gesture's own capture is newer. */
    @Test public void afterAnAppSwitchTheGesturesCaptureIsNewerThanTheChange() {
        long change = 10_000, down = change + 40, stamp = down + 1, open = down + 150;
        assertTrue(stamp > change);
        assertTrue(Eligibility.preOpenValid(down, down, true, 30, open - stamp, 250, 1500));
        // A new touch in between belongs to another gesture: its capture is not reused.
        assertFalse(Eligibility.preOpenValid(down, down + 500, false, 0, open - stamp, 250, 1500));
    }
}
