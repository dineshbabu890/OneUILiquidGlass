package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * Round R2 of PR 235: Body brightness tracked independently of polarity, and the detection cadence
 * separated from the confirmation clock. Validated configuration as in {@link ShadeR2ReplayTest}.
 */
public class ShadeR2PolicyTest {
    private static ShadePerceptualPolicy.Sample s(long at, float mean, float p90) {
        return new ShadePerceptualPolicy.Sample(at, mean, p90, mean, mean, mean);
    }

    private static ShadePerceptualPolicy tracked(ShadePerceptualPolicy.Sample first, Material[] current) {
        ShadePerceptualPolicy p = new ShadePerceptualPolicy();
        p.reweighOnRevision(true);
        p.trackOptics(true);
        current[0] = ShadeR2ReplayTest.proposal(first, null);
        p.start(first, current[0], ShadeR2ReplayTest.MODEL_FOR_TESTS);
        return p;
    }

    private static Material offer(ShadePerceptualPolicy p, Material[] current, ShadePerceptualPolicy.Sample x) {
        Material a = p.offer(x, ShadeR2ReplayTest.proposal(x, current[0].light),
                ShadeR2ReplayTest.opposite(x, current[0]), ShadeR2ReplayTest.MODEL_FOR_TESTS);
        if (a != null) current[0] = a;
        return a;
    }

    @Test public void holdWithinTheSameClassRetargetsTheLightWithoutChangingInk() {
        Material[] m = new Material[1];
        ShadePerceptualPolicy p = tracked(s(0, .11f, .14f), m);
        assertEquals(1f, p.bodyWeight(), 0f);
        int before = p.opticalRevision();
        Material ink = m[0];
        // 0.49/0.53 for one second: still native ink (legible), the light goes to its own weight.
        for (long t = 250; t <= 1250; t += 250) assertNull(offer(p, m, s(t, .4902f, .5282f)));
        assertSame(ink, m[0]);
        assertEquals(BodyLift.adaptiveWeight(.4902f, .5282f), p.bodyWeight(), 1e-6f);
        assertEquals(before + 1, p.opticalRevision());
        assertEquals(.4902f, p.opticalBasis().mean(), 0f);
    }

    @Test public void aSingleBrightFrameMovesNothing() {
        Material[] m = new Material[1];
        ShadePerceptualPolicy p = tracked(s(0, .11f, .14f), m);
        offer(p, m, s(250, .90f, .95f));
        assertTrue(p.opticsPending());
        offer(p, m, s(500, .11f, .14f));
        assertFalse(p.opticsPending());
        assertEquals("suppressed:returned", p.opticsNote());
        offer(p, m, s(750, .11f, .14f));
        assertEquals(1f, p.bodyWeight(), 0f);
        assertEquals(0, p.opticalRevision());
    }

    @Test public void anInconsistentCandidateRestarts() {
        Material[] m = new Material[1];
        ShadePerceptualPolicy p = tracked(s(0, .11f, .14f), m);
        offer(p, m, s(100, .40f, .44f));
        offer(p, m, s(350, .49f, .53f));
        assertEquals("candidate:restart", p.opticsNote());
        offer(p, m, s(600, .49f, .53f));
        assertEquals(1f, p.bodyWeight(), 0f);
        offer(p, m, s(700, .49f, .53f));
        assertTrue(p.opticsNote().startsWith("applied"));
    }

    @Test public void staleOrRepeatedCapturesAreIgnored() {
        Material[] m = new Material[1];
        ShadePerceptualPolicy p = tracked(s(1000, .11f, .14f), m);
        offer(p, m, s(1500, .49f, .53f));
        offer(p, m, s(1500, .49f, .53f));
        offer(p, m, s(900, .49f, .53f));
        assertEquals("candidate", p.opticsNote());
        assertEquals(1f, p.bodyWeight(), 0f);
    }

    @Test public void trackingOffIsTheAcceptedRevisionsPath() {
        ShadePerceptualPolicy p = new ShadePerceptualPolicy();
        p.reweighOnRevision(true);
        ShadePerceptualPolicy.Sample first = s(0, .11f, .14f);
        Material[] m = {ShadeR2ReplayTest.proposal(first, null)};
        p.start(first, m[0], ShadeR2ReplayTest.MODEL_FOR_TESTS);
        for (long t = 250; t <= 2000; t += 250) offer(p, m, s(t, .4902f, .5282f));
        assertEquals(1f, p.bodyWeight(), 0f);
        assertEquals("off", p.opticsNote());
    }

    /** Detecting four times as often confirms on the same capture timestamps, not earlier. */
    @Test public void fasterDetectionDoesNotConfirmEarlier() {
        long[] acceptedAt = new long[2];
        long[] idle = {900, 250};
        for (int k = 0; k < 2; k++) {
            ShadePerceptualPolicy p = new ShadePerceptualPolicy(
                    new ShadePerceptualPolicy.Timing(900, 300, 1800, 100, idle[k]));
            Material[] m = new Material[1];
            ShadePerceptualPolicy.Sample first = s(0, .11f, .14f);
            m[0] = ShadeR2ReplayTest.proposal(first, null);
            p.start(first, m[0], ShadeR2ReplayTest.MODEL_FOR_TESTS);
            // The backdrop turns light at t = 1000; the first sample that sees it comes on the clock.
            long t = 0;
            while (acceptedAt[k] == 0 && t < 10_000) {
                t += p.nextSampleMs();
                float v = t >= 1000 ? .67f : .11f;
                if (offer(p, m, s(t, v, v + .05f)) != null) acceptedAt[k] = t;
            }
            ShadePerceptualPolicy.Trace tr = p.lastTrace();
            assertEquals("accept", tr.decision());
            assertTrue("confirmed over >= 300 ms of captures: " + tr.pendingMs(), tr.pendingMs() >= 300);
        }
        assertTrue("faster detection reaches the accept sooner: " + acceptedAt[1] + " vs " + acceptedAt[0],
                acceptedAt[1] <= acceptedAt[0]);
    }

    @Test public void idleCadenceIsTheTimingsAndPendingIsFaster() {
        ShadePerceptualPolicy p = new ShadePerceptualPolicy(new ShadePerceptualPolicy.Timing(900, 300, 1800, 100, 250));
        Material[] m = new Material[1];
        ShadePerceptualPolicy.Sample first = s(0, .11f, .14f);
        m[0] = ShadeR2ReplayTest.proposal(first, null);
        p.start(first, m[0], ShadeR2ReplayTest.MODEL_FOR_TESTS);
        assertEquals(250, p.nextSampleMs());
        offer(p, m, s(250, .67f, .72f));
        assertTrue(p.pending());
        assertEquals(100, p.nextSampleMs());
        p.retime(ShadePerceptualPolicy.SHADE);
        assertEquals("pending start kept on retime", 100, p.nextSampleMs());
        assertTrue(p.pending());
    }

    @Test public void approvedConfirmationClockIsUnchanged() {
        assertEquals(900, ShadePerceptualPolicy.SHADE.persistentMs());
        assertEquals(300, ShadePerceptualPolicy.SHADE.extremeMs());
        assertEquals(1800, ShadePerceptualPolicy.SHADE.relaxMs());
        assertEquals(900, ShadePerceptualPolicy.SHADE.idleSampleMs());
        // The heads-up's clock is its own and untouched by this round.
        assertEquals(new ShadePerceptualPolicy.Timing(450, 150, 900, 50, 250), HeadsUpPerceptualPolicy.TIMING);
    }

    /** Endpoints: a very light backdrop goes to no lift, a dark one to the full lift, past the small band. */
    @Test public void endpointsAreReachedExactly() {
        assertTrue(ShadePerceptualPolicy.weightDiffers(0f, .035f));
        assertFalse(ShadePerceptualPolicy.weightDiffers(.55f, .58f));
        assertTrue(ShadePerceptualPolicy.weightDiffers(1f, .99f) == (Math.abs(1f - .99f) > ShadePerceptualPolicy.OPTICAL_ENDPOINT_BAND));
    }

    /** Different histories over the same sustained sample end with the same optics (polarity may differ). */
    @Test public void historyIndependentOptics() {
        float[][] histories = {{.11f, .14f}, {.67f, .72f}, {.88f, .95f}};
        Float weight = null;
        for (float[] h : histories) {
            Material[] m = new Material[1];
            ShadePerceptualPolicy p = tracked(s(0, h[0], h[1]), m);
            for (long t = 1000; t <= 4000; t += 250) offer(p, m, s(t, .4902f, .5282f));
            if (weight == null) weight = p.bodyWeight();
            assertEquals("from " + h[0], weight, p.bodyWeight(), 1e-6f);
            assertEquals(BodyLift.adaptiveWeight(.4902f, .5282f), p.bodyWeight(), 1e-6f);
        }
    }
}
