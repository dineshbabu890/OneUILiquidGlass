package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5: the opening judges both inks on its own sample (ShadePerceptualPolicy.acquire), on the
 * validated configuration of ShadeR2ReplayTest (dark theme, shadecap 0.55, shadelift 0.45, veilmax
 * 0.25, stylelo 0.48, stylehi 0.62). Gains: 1 (cards not refracting) and 0.92 (refracting cards
 * continue the panel dim as 1 - srdim 0.08).
 */
public final class ShadeAcquireChoiceTest {
    private static final ShadePerceptualPolicy.Model M = ShadeR2ReplayTest.MODEL_FOR_TESTS;
    private static final float[] GAINS = {1f, .92f};

    private static ShadePerceptualPolicy.Sample grey(float luma, float p90) {
        return new ShadePerceptualPolicy.Sample(1, luma, p90, luma, luma, luma);
    }
    private static ShadePerceptualPolicy.Choice acquire(ShadePerceptualPolicy.Sample s, float gain) {
        Material p = ShadeR2ReplayTest.proposal(s, null);
        return ShadePerceptualPolicy.acquire(s, p, ShadeR2ReplayTest.opposite(s, p), M, gain);
    }
    private static float margin(ShadePerceptualPolicy.Sample s, Material m, float gain) {
        return ShadePerceptualPolicy.margin(s, m, M, BodyLift.adaptiveWeight(s.mean(), s.bright()), gain);
    }

    /** Device R5 direct openings that kept white ink past shadecap: now legible on the same sample. */
    @Test public void deviceIntermediateOpeningsAreLegible() {
        float[][] device = {{.4933f, .5473f}, {.5081f, .5649f}, {.4059f, .6400f}};
        for (float gain : GAINS) for (float[] c : device) {
            ShadePerceptualPolicy.Sample s = grey(c[0], c[1]);
            Material proposal = ShadeR2ReplayTest.proposal(s, null);
            assertTrue("device proposal short", margin(s, proposal, gain) < 0f);
            ShadePerceptualPolicy.Choice choice = acquire(s, gain);
            assertTrue(c[0] + " gain " + gain + ": " + choice.describe(), margin(s, choice.material(), gain) >= 0f);
        }
        // gen 23 and gen 27: the other ink, with at least RELEVANT of margin.
        for (float gain : GAINS) for (float[] c : new float[][] {{.4933f, .5473f}, {.5081f, .5649f}}) {
            ShadePerceptualPolicy.Choice choice = acquire(grey(c[0], c[1]), gain);
            assertTrue(choice.material().swap);
            assertTrue(choice.describe(), choice.otherMargin() >= ShadePerceptualPolicy.RELEVANT);
        }
    }

    /**
     * Both histories: gen 23's backdrop reached from a light opening holds dark ink (R3, margin ~0.11);
     * the direct opening over it now takes the same ink instead of white at its limit.
     */
    @Test public void directOpeningMatchesTheLightHistory() {
        ShadePerceptualPolicy.Sample light = new ShadePerceptualPolicy.Sample(1000, .75f, .85f, .75f, .75f, .75f);
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(true); policy.trackOptics(true); policy.preferInk(true);
        Material current = ShadeR2ReplayTest.proposal(light, null);
        policy.start(light, current, M);
        for (long t = 1250; t <= 4000; t += 250) {
            ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(t, .4933f, .5473f, .4933f, .4933f, .4933f);
            Material accepted = policy.offer(s, ShadeR2ReplayTest.proposal(s, current.light), ShadeR2ReplayTest.opposite(s, current), M);
            if (accepted != null) current = accepted;
        }
        for (float gain : GAINS) assertEquals(current.swap, acquire(grey(.4933f, .5473f), gain).material().swap);
    }

    /** The opening's choice is not undone by the policy's own next samples of the same backdrop. */
    @Test public void choiceIsStableUnderTheRevisionRules() {
        for (float[] c : new float[][] {{.4933f, .5473f}, {.5081f, .5649f}, {.4059f, .64f}, {.47f, .50f}}) {
            ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
            policy.reweighOnRevision(true); policy.trackOptics(true); policy.preferInk(true);
            ShadePerceptualPolicy.Sample first = new ShadePerceptualPolicy.Sample(1000, c[0], c[1], c[0], c[0], c[0]);
            Material current = acquire(first, 1f).material();
            policy.start(first, current, M);
            for (long t = 1250; t <= 6000; t += 250) {
                ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(t, c[0], c[1], c[0], c[0], c[0]);
                assertNull(c[0] + " at " + t, policy.offer(s, ShadeR2ReplayTest.proposal(s, current.light),
                        ShadeR2ReplayTest.opposite(s, current), M));
            }
        }
    }

    /** Extremes keep the luma-classified proposal, untouched. */
    @Test public void extremesKeepTheProposal() {
        for (float gain : GAINS) for (float[] c : new float[][] {{.02f, .05f}, {.08f, .12f}, {.30f, .40f}, {.75f, .85f}, {.95f, .98f}}) {
            ShadePerceptualPolicy.Sample s = grey(c[0], c[1]);
            ShadePerceptualPolicy.Choice choice = acquire(s, gain);
            Material proposal = ShadeR2ReplayTest.proposal(s, null);
            assertEquals(c[0] + " " + choice.describe(), proposal.swap, choice.material().swap);
            assertEquals(proposal.veil, choice.material().veil);
        }
    }

    /** p90 decides at one mean: bright highlights take the other ink, a flat backdrop keeps white. */
    @Test public void highlightsDecideAtOneMean() {
        assertFalse(acquire(grey(.44f, .47f), 1f).material().swap);
        assertTrue(acquire(grey(.44f, .90f), 1f).material().swap);
    }

    /** Saturated backdrops: the choice is never less legible than the proposal. */
    @Test public void saturatedColourNeverWorse() {
        float[][] rgb = {{.9f, .1f, .1f}, {.1f, .8f, .1f}, {.1f, .2f, .9f}, {.95f, .85f, .1f}, {.1f, .7f, .7f}, {.7f, .2f, .7f}};
        for (float gain : GAINS) for (float[] c : rgb) for (float lift : new float[] {0f, .05f}) {
            float luma = BodyLift.luma(c[0], c[1], c[2]);
            ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(1, luma, Math.min(1f, luma + lift), c[0], c[1], c[2]);
            Material proposal = ShadeR2ReplayTest.proposal(s, null);
            ShadePerceptualPolicy.Choice choice = acquire(s, gain);
            assertTrue(choice.describe(), margin(s, choice.material(), gain) >= Math.min(0f, margin(s, proposal, gain)) - 1e-6f);
        }
    }

    /** A sweep of grey backdrops: legible everywhere it can be, and the ink changes side once. */
    @Test public void sweepIsLegibleAndChangesInkOnce() {
        for (float gain : GAINS) {
            int flips = 0;
            Boolean last = null;
            for (float luma = .20f; luma <= .80f; luma += .002f) {
                ShadePerceptualPolicy.Sample s = grey(luma, Math.min(1f, luma + .04f));
                ShadePerceptualPolicy.Choice choice = acquire(s, gain);
                assertTrue(luma + " " + choice.describe(), margin(s, choice.material(), gain) >= 0f);
                if (last != null && last != choice.material().swap) flips++;
                last = choice.material().swap;
            }
            assertEquals("gain " + gain, 1, flips);
        }
    }

    /** Without a valid sample or a second ink (textswap off), the proposal is the choice. */
    @Test public void singleInkKeepsTheProposal() {
        ShadePerceptualPolicy.Sample s = grey(.4933f, .5473f);
        Material p = ShadeR2ReplayTest.proposal(s, null);
        assertEquals("sameInk", ShadePerceptualPolicy.acquire(s, p, p, M, 1f).reason());
        assertEquals("single", ShadePerceptualPolicy.acquire(s, p, null, M, 1f).reason());
        ShadePerceptualPolicy.Sample invalid = new ShadePerceptualPolicy.Sample(1, Float.NaN, .5f, .5f, .5f, .5f);
        assertEquals("single", ShadePerceptualPolicy.acquire(invalid, p, p, M, 1f).reason());
    }

    /** The initial() veil trim still applies to the swapped light candidate. */
    @Test public void swappedCandidateKeepsItsTrimmedVeil() {
        ShadePerceptualPolicy.Sample s = grey(.5081f, .5649f);
        Material p = ShadeR2ReplayTest.proposal(s, null);
        Material o = ShadeR2ReplayTest.opposite(s, p);
        assertEquals(ShadePerceptualPolicy.initial(s, o, M).veil, acquire(s, 1f).material().veil);
    }
}
