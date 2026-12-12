package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5d: the eight direct openings of the R5c CONTRAST stage (gens 21-28, SHADE_ACQUIRE_CHOICE,
 * swapGain 0.92, hdrRatio 1.0) replayed on the validated configuration (ShadeR2ReplayTest's model).
 *
 * <p>The device's gen 28 opened over 0.4909/0.5467 with dark ink at 0.0631 of margin (dim gain 0.92),
 * then every revision of the same backdrop measured 0.1077 (deficit -0.1077, no gain): the revision
 * judged a body 0.045 lighter than the one drawn. Acquisition and revision now share bodyGain: the
 * revision of the opening's own backdrop sees the opening's margin, and nothing changes while it holds.
 */
public final class ShadeR5dContrastReplayTest {
    private static final ShadePerceptualPolicy.Model M = ShadeR2ReplayTest.MODEL_FOR_TESTS;
    private static final float GAIN = .92f;
    /** gen, mean, p90, device ink (true: dark ink = swapped palette), device marginProposal, marginOther. */
    private static final Object[][] GENS = {
            {21, .508456f, .565110f, true, -.0231f, .0754f},
            {22, .120153f, .167762f, false, .3113f, -.2107f},
            {23, .872235f, .951813f, true, .3617f, -.1580f},
            {24, .493355f, .547270f, true, -.0079f, .0650f},
            {25, .356571f, .402904f, false, .0793f, -.0084f},
            {26, .473701f, .526228f, false, .0000f, .0511f},
            {27, .473583f, .528772f, false, .0000f, .0509f},
            {28, .490858f, .546708f, true, -.0065f, .0631f},
    };

    private static ShadePerceptualPolicy.Sample grey(long at, float mean, float p90) {
        return new ShadePerceptualPolicy.Sample(at, mean, p90, mean, mean, mean);
    }
    private static ShadePerceptualPolicy.Choice acquire(ShadePerceptualPolicy.Sample s) {
        Material p = ShadeR2ReplayTest.proposal(s, null);
        return ShadePerceptualPolicy.acquire(s, p, ShadeR2ReplayTest.opposite(s, p), M, GAIN);
    }
    private static ShadePerceptualPolicy started(ShadePerceptualPolicy.Sample s, Material m) {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(true); policy.trackOptics(true); policy.preferInk(true);
        policy.panelDim(false, GAIN);
        policy.start(s, m, M);
        // adoptGrid: the swapped palette turns the panel dim on.
        policy.panelDim(m.swap, GAIN);
        return policy;
    }

    /** The model reproduces the device's eight choices and their logged margins. */
    @Test public void eightOpeningsReproduceTheDeviceChoice() {
        for (Object[] g : GENS) {
            ShadePerceptualPolicy.Choice c = acquire(grey(1000, (float) g[1], (float) g[2]));
            String at = "gen " + g[0] + ": " + c.describe();
            assertEquals(at, (boolean) g[3], c.material().swap);
            assertEquals(at, (float) g[4], c.proposalMargin(), .002f);
            assertEquals(at, (float) g[5], c.otherMargin(), .002f);
        }
    }

    /**
     * Revisions of the opening's own backdrop: the deficit they log is the opening's margin (gen 28:
     * 0.0631, not 0.1077) and the choice holds, dim on or off.
     */
    @Test public void revisionSeesTheOpeningsMargin() {
        for (Object[] g : GENS) {
            float mean = (float) g[1], p90 = (float) g[2];
            ShadePerceptualPolicy.Sample first = grey(1000, mean, p90);
            ShadePerceptualPolicy.Choice c = acquire(first);
            Material current = c.material();
            ShadePerceptualPolicy policy = started(first, current);
            float opening = ShadePerceptualPolicy.margin(first, current, M, BodyLift.adaptiveWeight(mean, p90), GAIN);
            for (long t = 1250; t <= 6000; t += 250) {
                ShadePerceptualPolicy.Sample s = grey(t, mean, p90);
                Material accepted = policy.offer(s, ShadeR2ReplayTest.proposal(s, current.light),
                        ShadeR2ReplayTest.opposite(s, current), M);
                assertNull("gen " + g[0] + " at " + t, accepted);
                ShadePerceptualPolicy.Trace tr = policy.lastTrace();
                if (!Float.isFinite(tr.deficit())) continue;
                // The opening's weight and the revision's re-weighed one are the same sample's.
                if (!"veil".equals(c.reason())) assertEquals("gen " + g[0] + " " + tr.describe(), opening, -tr.deficit(), .003f);
            }
        }
    }

    /** Without the dim (cards not refracting, gain 1) the behaviour is the previous one: no gain anywhere. */
    @Test public void gainOneIsTheIdentity() {
        Material m = new Material(0, true, true);
        assertEquals(1f, ShadePerceptualPolicy.bodyGain(m, true, 1f), 0f);
        assertEquals(1f, ShadePerceptualPolicy.bodyGain(new Material(0, false, false), false, GAIN), 0f);
        assertEquals(GAIN, ShadePerceptualPolicy.bodyGain(new Material(0, false, false), true, GAIN), 0f);
        assertEquals(GAIN, ShadePerceptualPolicy.bodyGain(m, false, GAIN), 0f);
    }

    /**
     * One shade session through the band and back (dark, intermediate, light, intermediate, dark),
     * each held 4 s: legible where the model can be, at most one change per held backdrop, never a
     * change back within a hold (no oscillation), and the held intermediate converges to the same
     * ink from both sides when one ink has PREFER_GAIN over the other.
     */
    @Test public void bothDirectionsConvergeWithoutOscillation() {
        float[][] path = {{.12f, .17f}, {.4909f, .5467f}, {.8722f, .9518f}, {.4909f, .5467f}, {.12f, .17f},
                {.4737f, .5262f}, {.8722f, .9518f}, {.4737f, .5262f}};
        ShadePerceptualPolicy.Sample first = grey(1000, path[0][0], path[0][1]);
        Material current = acquire(first).material();
        ShadePerceptualPolicy policy = started(first, current);
        long t = 1000;
        Boolean[] heldInk = new Boolean[path.length];
        for (int i = 0; i < path.length; i++) {
            int changes = 0;
            Boolean last = null;
            for (long end = t + 4000; t < end; t += 250) {
                ShadePerceptualPolicy.Sample s = grey(t + 250, path[i][0], path[i][1]);
                Material accepted = policy.offer(s, ShadeR2ReplayTest.proposal(s, current.light),
                        ShadeR2ReplayTest.opposite(s, current), M);
                if (accepted != null) {
                    if (accepted.swap != current.swap) {
                        changes++;
                        assertTrue("back and forth at " + path[i][0], last == null || last != accepted.swap || changes == 1);
                        last = accepted.swap;
                    }
                    current = accepted;
                    policy.panelDim(policy.dimOn() || current.swap, GAIN);
                }
            }
            assertTrue("ink changed " + changes + " times over " + path[i][0], changes <= 1);
            ShadePerceptualPolicy.Sample s = grey(t, path[i][0], path[i][1]);
            float w = BodyLift.adaptiveWeight(s.mean(), s.bright());
            float g = ShadePerceptualPolicy.bodyGain(current, policy.dimOn(), GAIN);
            float body = ShadePerceptualPolicy.predictedLuma(s, current, M, w) * g;
            boolean lightInk = M.nativeLightInk() != current.swap;
            float margin = lightInk ? M.cap() - body : body - M.lift();
            assertTrue("illegible after holding " + path[i][0] + ": " + margin + " " + current.style(), margin >= -.005f);
            heldInk[i] = current.swap;
        }
        // 0.4909 (gen 28): dark ink has PREFER_GAIN over white with the dim on; both visits end dark.
        assertEquals(heldInk[1], heldInk[3]);
        assertTrue(heldInk[1]);
    }
}
