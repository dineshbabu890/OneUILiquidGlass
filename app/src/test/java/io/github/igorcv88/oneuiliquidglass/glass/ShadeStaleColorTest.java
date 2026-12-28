package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import org.junit.Test;

/** The shade cards' light must leave a saturated backdrop's colour behind with the backdrop (video, 28/12). */
public class ShadeStaleColorTest {
    /** The app of the video: a flat #ff6f1c. */
    private static final float R = 1f, G = .435f, B = .11f, ORANGE = BodyLift.luma(R, G, B);

    private static ShadePerceptualPolicy.Sample orange(long at) {
        return new ShadePerceptualPolicy.Sample(at, ORANGE, ORANGE, R, G, B);
    }
    private static ShadePerceptualPolicy.Sample grey(long at, float v) {
        return new ShadePerceptualPolicy.Sample(at, v, v, v, v, v);
    }
    private static ShadePerceptualPolicy over(ShadePerceptualPolicy.Sample first) {
        ShadePerceptualPolicy p = new ShadePerceptualPolicy();
        p.trackOptics(true);
        p.start(first, Material.ink(false, false));
        return p;
    }

    @Test public void aGreyOfTheSameLumaReplacesTheOrange() {
        ShadePerceptualPolicy p = over(orange(0));
        assertFalse(p.observe(grey(250, ORANGE)));
        assertTrue(p.observe(grey(350, ORANGE)));
        assertEquals(ORANGE, p.opticalBasis().r(), 0f);
        assertTrue(p.opticsFast());
    }

    @Test public void theVideosDarkAppIsTakenOnTheSecondSettledCapture() {
        ShadePerceptualPolicy p = over(orange(0));
        p.taskChanged(1000);
        // The orange window still sliding away, then the dark app.
        assertFalse(p.observe(new ShadePerceptualPolicy.Sample(1100, .20f, .53f, .35f, .17f, .10f)));
        assertFalse(p.observe(grey(1200, .07f)));
        assertTrue(p.observe(grey(1300, .07f)));
    }

    @Test public void aCaptureFromBeforeTheTaskEventDoesNotConfirm() {
        ShadePerceptualPolicy p = over(grey(0, .1f));
        assertFalse(p.observe(grey(950, .5f)));
        p.taskChanged(1000);
        assertFalse(p.observe(grey(1050, .5f)));
        assertTrue(p.observe(grey(1250, .5f)));
        assertFalse(p.opticsFast());
    }

    @Test public void oneTransientFrameStillMovesNothing() {
        ShadePerceptualPolicy p = over(orange(0));
        p.taskChanged(200);
        assertFalse(p.observe(grey(250, .9f)));
        assertFalse(p.observe(orange(350)));
        assertFalse(p.observe(grey(450, .9f)));
        assertEquals(0, p.opticalRevision());
    }

    @Test public void aBackdropThatNeverRepeatsDoesNotHoldTheFirstColour() {
        ShadePerceptualPolicy p = over(orange(0));
        boolean applied = false;
        for (int i = 1; i <= 12 && !applied; i++) applied = p.observe(grey(i * 100L, i % 2 == 0 ? .2f : .8f));
        assertTrue(applied);
        assertTrue(p.opticalBasis().captured() <= 100 + ShadePerceptualPolicy.OPTICAL_MAX_WAIT_MS);
    }

    @Test public void aReleasedBasisComesBackWithTheSameBackdrop() {
        ShadePerceptualPolicy p = over(orange(0));
        assertTrue(p.releaseOptics());
        assertFalse("only once", p.releaseOptics());
        assertFalse(p.observe(orange(2000)));
        assertTrue(p.observe(orange(2300)));
        assertEquals(R, p.opticalBasis().r(), 0f);
    }

    @Test public void theReleasedGridKeepsLuminanceWithoutColour() {
        ToneGrid g = new ToneGrid(0, 10, new float[] {ORANGE}, new float[] {ORANGE}, new float[] {R, G, B}, 3, 100);
        ToneGrid n = g.withoutColor(900);
        assertFalse(n.wholeColor(new float[3]));
        assertEquals(g.whole(), n.whole(), 0f);
        assertEquals(3, n.generation);
        assertEquals(900, n.takenAt);
    }

    @Test public void captureFailuresPauseInsteadOfDisabling() {
        assertEquals(0, CaptureScheduler.failureBackoff(4));
        assertEquals(CaptureScheduler.FAILURE_BACKOFF_MS, CaptureScheduler.failureBackoff(5));
        assertEquals(2 * CaptureScheduler.FAILURE_BACKOFF_MS, CaptureScheduler.failureBackoff(6));
        assertEquals(CaptureScheduler.FAILURE_BACKOFF_MAX_MS, CaptureScheduler.failureBackoff(10_000));
    }
}
