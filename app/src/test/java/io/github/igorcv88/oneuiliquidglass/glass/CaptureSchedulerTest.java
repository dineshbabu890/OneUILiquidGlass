package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CaptureSchedulerTest {
    @Test public void classifiesClientsByRequestShape() {
        // Prefetch one-shot (60 Hz, evenHidden, fullDisplay) -> ACQUISITION
        assertEquals(CaptureScheduler.CaptureClass.ACQUISITION,
                CaptureScheduler.classify(true, true, 60, 0.125f));
        // Card measurement one-shot (30 Hz, evenHidden, local) -> ACQUISITION
        assertEquals(CaptureScheduler.CaptureClass.ACQUISITION,
                CaptureScheduler.classify(true, false, 30, 0.5f));
        // R5g 8 Hz full-display low-res preview -> PREVIEW
        assertEquals(CaptureScheduler.CaptureClass.PREVIEW,
                CaptureScheduler.classify(true, true, PreviewGate.HZ, 0.125f));
        // Local high-Hz lens -> LENS
        assertEquals(CaptureScheduler.CaptureClass.LENS,
                CaptureScheduler.classify(false, false, 80, 0.5f));
    }

    @Test public void acquisitionAlwaysWinsAndIsNeverDeferred() {
        assertEquals(CaptureScheduler.CaptureClass.ACQUISITION,
                CaptureScheduler.pickDue(1000L, true, 8, 950L, 80, 990L, true, true));
    }

    @Test public void previewDeferralDuringQsAnimationIsBoundedToOnePeriod() {
        // Last preview 80 ms ago (< 125 ms) during QS animation -> deferred
        assertTrue(CaptureScheduler.shouldDeferPreview(true, true, 1080L, 1000L));
        // Last preview 125 ms ago (>= 125 ms) -> NOT deferred (preserves R5g freshness)
        assertFalse(CaptureScheduler.shouldDeferPreview(true, true, 1125L, 1000L));
        // First preview ever (lastServedAt == 0) -> NOT deferred
        assertFalse(CaptureScheduler.shouldDeferPreview(true, true, 1000L, 0L));
        // Kill-switch off -> NOT deferred
        assertFalse(CaptureScheduler.shouldDeferPreview(false, true, 1080L, 1000L));
    }

    @Test public void lensAndPreviewKeepSeparateCadencesWithoutCrossInflation() {
        // At t=1020: preview served at 1000 (not due until 1125), lens served at 1000 (due at 1012 for 80 Hz)
        assertEquals(CaptureScheduler.CaptureClass.LENS,
                CaptureScheduler.pickDue(1020L, false, 8, 1000L, 80, 1000L, true, false));
        // During QS animation, lens is deferred so RenderThread copyImageInto doesn't block animation frames
        assertNull(CaptureScheduler.pickDue(1020L, false, 8, 1000L, 80, 1000L, true, true));
        // At t=1125: preview is due and wins priority over lens
        assertEquals(CaptureScheduler.CaptureClass.PREVIEW,
                CaptureScheduler.pickDue(1125L, false, 8, 1000L, 80, 1100L, true, false));
    }

    /** PR239 WP4: a long QS animation defers LENS at most MAX_LENS_DEFER_MS (no starvation). */
    @Test public void lensDeferralDuringQsAnimationIsBounded() {
        long last = 1000L;
        assertTrue(CaptureScheduler.shouldDeferLens(true, true, last + 50L, last));
        assertFalse(CaptureScheduler.shouldDeferLens(true, true, last + CaptureScheduler.MAX_LENS_DEFER_MS, last));
        assertEquals(CaptureScheduler.CaptureClass.LENS,
                CaptureScheduler.pickDue(last + 100L, false, 0, 0L, 80, last, true, true));
        // Never served yet: not deferred (first frame of the lens is not held back).
        assertFalse(CaptureScheduler.shouldDeferLens(true, true, 5L, 0L));
        // Kill-switch off: never deferred.
        assertFalse(CaptureScheduler.shouldDeferLens(false, true, last + 20L, last));
        // Fake clock over a 1 s animation at 80 Hz: served at least every 100 ms + one tick.
        long t = last, served = last, worst = 0L;
        while (t < last + 1000L) {
            long d = CaptureScheduler.nextTickDelayMs(t, false, 0, 0L, 80, served, true, true, 500L);
            t += d;
            if (CaptureScheduler.pickDue(t, false, 0, 0L, 80, served, true, true) == CaptureScheduler.CaptureClass.LENS) {
                worst = Math.max(worst, t - served);
                served = t;
            }
        }
        assertTrue("worst gap " + worst, worst <= CaptureScheduler.MAX_LENS_DEFER_MS + CaptureScheduler.MIN_TICK_MS);
        assertTrue("served during the animation", served > last);
    }

    @Test public void latenessIsMeasuredFromTheClassDeadline() {
        assertEquals(0L, CaptureScheduler.latenessMs(1100L, 1000L, 8));
        assertEquals(25L, CaptureScheduler.latenessMs(1150L, 1000L, 8));
        assertEquals(0L, CaptureScheduler.latenessMs(1150L, 0L, 8));
        assertEquals(0L, CaptureScheduler.latenessMs(1150L, 1000L, 0));
    }

    @Test public void mergeRequiresLensAreaAtLeastHalfDisplay() {
        long display = 1440L * 3120L;
        assertFalse(CaptureScheduler.shouldMergePreviewAndLens(display / 4, display));
        assertTrue(CaptureScheduler.shouldMergePreviewAndLens(display / 2, display));
    }
}
