package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongToDoubleFunction;

import static org.junit.Assert.*;

/**
 * Calibration round, stage 2: the heads-up's revisions on the shade's perceptual rules, against the
 * side gate (ToneGate) it replaces when debug.oulg.hupolicy=1. Dark theme (light native ink),
 * shadecap 0.55, shadelift 0.45, veilmax 0.25, stylelo 0.48, stylehi 0.62, lightglass 0.75.
 * Samples arrive on the pop-up's cadence: 50 ms while pending, the policy's 250 ms otherwise, plus a
 * 30 ms capture latency. MODEL is the device's route (sfrefract, live=false): the veil is not drawn
 * into the body, so only an ink change repairs it; LIVE is the APK-only route that draws it.
 */
public final class HeadsUpPerceptualPolicyTest {
    private static final float CAP = .55f, LIFT = .45f, MAX = .25f, LO = .48f, HI = .62f;
    private static final int LIGHT_GLASS = Math.round(255f * .75f) << 24 | 0xffffff;
    private static final int DARK_GLASS = 0x1cffffff;
    private static final ShadePerceptualPolicy.Model MODEL =
            new ShadePerceptualPolicy.Model(true, 0, 0, CAP, LIFT, MAX, 0f, false);
    private static final ShadePerceptualPolicy.Model LIVE =
            new ShadePerceptualPolicy.Model(true, 0, 0, CAP, LIFT, MAX, 0f, true);

    private static ShadePerceptualPolicy.Sample sample(long at, float v) {
        return new ShadePerceptualPolicy.Sample(at, v, Math.min(1f, v + .04f), v, v, v);
    }

    private static Material proposal(float luma, Boolean scene) {
        return VeilMath.material(luma, scene, true, CAP, LIFT, MAX, LO, HI, LIGHT_GLASS, DARK_GLASS);
    }

    private static Material opposite(float luma, Material current) {
        return VeilMath.side(VeilMath.oppositeSide(current.swap, true), luma, true, CAP, LIFT, MAX, LIGHT_GLASS, DARK_GLASS);
    }

    private static final class Run {
        final HeadsUpPerceptualPolicy policy = new HeadsUpPerceptualPolicy();
        ShadePerceptualPolicy.Model model = MODEL;
        Material current;
        Boolean scene;
        final List<long[]> changes = new ArrayList<>();
        final List<Material> materials = new ArrayList<>();

        /** Acquires the arrival's look on {@code luma} at t = 0. */
        Run(float luma) {
            current = proposal(luma, null);
            scene = current.light;
            policy.acquired(sample(0, luma), current);
        }

        Run play(long from, long to, LongToDoubleFunction luma) { return play(from, to, luma, t -> true); }

        Run play(long from, long to, LongToDoubleFunction luma, java.util.function.LongPredicate settled) {
            for (long t = from; t <= to; t += policy.nextSampleMs() + 30) {
                float l = (float) luma.applyAsDouble(t);
                Material decision = policy.offer(sample(t, l), settled.test(t), proposal(l, scene), opposite(l, current), model);
                if (decision != null) {
                    current = decision;
                    scene = decision.light;
                    changes.add(new long[] {t});
                    materials.add(decision);
                }
            }
            return this;
        }
    }

    @Test public void stableBackdropsNeverIntervene() {
        assertTrue(new Run(.12f).play(100, 6000, t -> .12f).changes.isEmpty());
        assertTrue(new Run(.85f).play(100, 6000, t -> .85f).changes.isEmpty());
        assertTrue(new Run(.40f).play(100, 6000, t -> .40f).changes.isEmpty());
    }

    @Test public void smallOscillationsNeverIntervene() {
        // A scrolling feed around a mid tone, and around each style threshold.
        for (float centre : new float[] {.30f, .45f, LO, HI, .70f}) {
            Run run = new Run(centre).play(100, 6000, t -> centre + .03 * Math.sin(t * .013));
            assertTrue("centre " + centre, run.changes.isEmpty());
        }
    }

    @Test public void aSingleBrightFrameNeverSwapsTheInk() {
        // One sample of a white image passing under a dark-backdrop pop-up.
        Run run = new Run(.10f).play(100, 3000, t -> t >= 1000 && t < 1060 ? .95f : .10f);
        assertTrue(run.changes.isEmpty());
        // The gate it replaces swaps on that one reading (strong: |0.95 - 0.55| >= 0.2).
        ToneGate gate = new ToneGate(100, 220);
        gate.offer(false, 0);
        assertTrue("ToneGate flips on one strong sample", gate.offer(true, 1000, ToneGate.strong(.95f, (LO + HI) / 2f)));
    }

    @Test public void aBriefFlashShorterThanTheExtremeConfirmationIsIgnored() {
        Run run = new Run(.10f).play(100, 3000, t -> t >= 1000 && t < 1110 ? .95f : .10f);
        assertTrue(run.changes.isEmpty());
    }

    @Test public void anExtremeSustainedChangeSwapsWithinTheExtremeConfirmation() {
        Run run = new Run(.10f).play(100, 3000, t -> t >= 1000 ? .92f : .10f);
        assertEquals(1, run.changes.size());
        Material m = run.materials.get(0);
        assertTrue("light glass, dark ink", m.swap && m.light);
        long latency = run.changes.get(0)[0] - 1000;
        // 150 ms confirmation; the onset is seen by the next idle sample (<= 280 ms later).
        assertTrue("latency " + latency, latency >= 150 && latency <= 280 + 150 + 80 + 30);
    }

    @Test public void theWayBackIsSymmetric() {
        Run run = new Run(.90f).play(100, 3000, t -> t >= 1000 ? .08f : .90f);
        assertEquals(1, run.changes.size());
        assertFalse("native light ink over dark", run.materials.get(0).swap);
    }

    @Test public void aModerateWorseningWaitsForThePersistentConfirmation() {
        // Native light ink over 0.61: deficit 0.06, legible enough to wait, then repaired or swapped.
        Run run = new Run(.20f).play(100, 4000, t -> t >= 1000 ? .61f : .20f);
        assertFalse(run.changes.isEmpty());
        long latency = run.changes.get(0)[0] - 1000;
        assertTrue("latency " + latency, latency >= 300 && latency <= 450 + 280 + 80);
    }

    @Test public void aLegibleDriftAcrossTheStyleThresholdChangesNothing() {
        // 0.20 -> 0.50: past stylelo but native light ink still under shadecap.
        assertTrue(new Run(.20f).play(100, 5000, t -> t >= 1000 ? .50f : .20f).changes.isEmpty());
    }

    @Test public void samplesWhileMovingDecideNothingAndDropAPendingChange() {
        // The backdrop turns white while the pop-up is dragged: nothing changes during the drag.
        Run run = new Run(.10f).play(100, 3000, t -> t >= 1000 ? .95f : .10f, t -> t < 900 || t > 2600);
        assertFalse(run.changes.isEmpty());
        assertTrue("decided only once still again", run.changes.get(0)[0] > 2600);
        // A pending change is cancelled by motion.
        HeadsUpPerceptualPolicy p = new HeadsUpPerceptualPolicy();
        Material dark = proposal(.10f, null);
        p.acquired(sample(0, .10f), dark);
        assertNull(p.offer(sample(100, .95f), true, proposal(.95f, false), opposite(.95f, dark), MODEL));
        assertTrue(p.pending());
        assertNull(p.offer(sample(160, .95f), false, proposal(.95f, false), opposite(.95f, dark), MODEL));
        assertFalse(p.pending());
        assertTrue(p.describe(), p.describe().contains("motion-cancelled"));
    }

    @Test public void aLookAcquiredMidSlideIsRepairedOnceSettled() {
        // Acquired over the status-bar region (dark) while sliding in; settled over a white app.
        Run run = new Run(.08f).play(300, 2000, t -> .93f);
        assertEquals(1, run.changes.size());
        assertTrue(run.changes.get(0)[0] - 300 <= 150 + 80 + 30);
    }

    @Test public void onTheCompositorRouteOnlyTheInkRepairs() {
        // The veil is not drawn there: a repair by veil would change nothing on screen.
        Run run = new Run(.20f).play(100, 3000, t -> t >= 1000 ? .61f : .20f);
        assertEquals(1, run.changes.size());
        assertTrue(run.materials.get(0).swap);
        // Hysteresis: back to native light ink only once dark ink is predicted illegible (< 0.42).
        run.play(3100, 6000, t -> .44f);
        assertEquals(1, run.changes.size());
        run.play(6100, 9000, t -> .30f);
        assertEquals(2, run.changes.size());
        assertFalse(run.current.swap);
    }

    @Test public void anUnneededCorrectionIsRemovedAfterTheRelaxConfirmation() {
        // Live route: a small veil (<= 24/255) repairs native light ink over 0.58 (effective luma 0.60
        // with its p90), and goes once unneeded. Over 0.60 the repair would need 29/255: the ink changes.
        Run run = new Run(.20f);
        run.model = LIVE;
        run.play(100, 2500, t -> t >= 1000 ? .58f : .20f);
        assertEquals(1, run.changes.size());
        Material corrected = run.current;
        assertFalse("repaired by veil, not by ink", corrected.swap);
        assertTrue((corrected.veil >>> 24) > 0);
        run.play(2600, 6000, t -> .20f);
        assertEquals(2, run.changes.size());
        long relaxed = run.changes.get(1)[0] - 2600;
        assertTrue("relax after " + relaxed, relaxed >= HeadsUpPerceptualPolicy.TIMING.relaxMs());
        assertEquals(0, run.current.veil >>> 24);
    }

    @Test public void nothingStartsWithoutAnAcquisition() {
        HeadsUpPerceptualPolicy p = new HeadsUpPerceptualPolicy();
        assertNull(p.offer(sample(100, .95f), true, proposal(.95f, null), proposal(.95f, null), MODEL));
        assertFalse(p.started());
        p.acquired(sample(0, .1f), proposal(.1f, null));
        p.reset();
        assertFalse(p.acquired());
    }

    @Test public void headsUpClockIsShorterThanTheShades() {
        ShadePerceptualPolicy.Timing hu = HeadsUpPerceptualPolicy.TIMING, sh = ShadePerceptualPolicy.SHADE;
        assertTrue(hu.persistentMs() < sh.persistentMs());
        assertTrue(hu.extremeMs() < sh.extremeMs());
        assertTrue(hu.relaxMs() < sh.relaxMs());
        // At least two samples at the pending cadence for every confirmation.
        assertTrue(hu.extremeMs() >= 2 * hu.minSampleMs());
    }
}
