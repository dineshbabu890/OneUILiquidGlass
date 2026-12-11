package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Calibration round, stage 1: Body brightness follows the luminance of the backdrop an in-session
 * revision was accepted on (shadelightadapt), on the device's validated configuration (dark theme,
 * shadecap 0.55, shadelift 0.45, veilmax 0.25, stylelo 0.48, stylehi 0.62, shadelightglass 0.05,
 * shadedarkglass 0.14, shadebodylift 0.15).
 */
public final class ShadeLightCalibrationTest {
    private static final float CAP = .55f, LIFT = .45f, MAX = .25f, LO = .48f, HI = .62f, GAIN = .15f;
    private static final int LIGHT_GLASS = Math.round(255f * .05f) << 24 | 0xffffff;
    private static final int DARK_GLASS = MaterialMath.shadeDarkOpacity(0x1cffffff, .14f);
    private static final ShadePerceptualPolicy.Model MODEL =
            new ShadePerceptualPolicy.Model(true, 0x00ffffff, 0x14ffffff, CAP, LIFT, MAX, GAIN);

    private static ShadePerceptualPolicy.Sample sample(long at, float v) {
        return new ShadePerceptualPolicy.Sample(at, v, Math.min(1f, v + .04f), v, v, v);
    }

    private static Material proposal(ShadePerceptualPolicy.Sample s, boolean scene) {
        Material m = VeilMath.material(s.mean(), scene, true, CAP, LIFT, MAX, LO, HI, LIGHT_GLASS, DARK_GLASS);
        return ShadePerceptualPolicy.initial(s, m, MODEL);
    }

    private static Material opposite(ShadePerceptualPolicy.Sample s, Material current) {
        Material m = VeilMath.side(VeilMath.oppositeSide(current.swap, true), s.mean(), true, CAP, LIFT, MAX,
                LIGHT_GLASS, DARK_GLASS);
        return ShadePerceptualPolicy.initial(s, m, MODEL);
    }

    /** Opens over {@code open}, then holds {@code then} until the policy revises; returns the policy. */
    private static ShadePerceptualPolicy revise(float open, float then, boolean reweigh, Material[] out) {
        ShadePerceptualPolicy policy = new ShadePerceptualPolicy();
        policy.reweighOnRevision(reweigh);
        ShadePerceptualPolicy.Sample first = sample(0, open);
        Material current = proposal(first, VeilMath.classify(open, null, LO, HI));
        policy.start(first, current, MODEL);
        for (long t = 100; t < 5000; t += policy.nextSampleMs()) {
            ShadePerceptualPolicy.Sample s = sample(t, then);
            Material accepted = policy.offer(s, proposal(s, current.light), opposite(s, current), MODEL);
            if (accepted != null) { out[0] = accepted; return policy; }
        }
        fail("no revision from " + open + " to " + then);
        return null;
    }

    /** Luma of the body the card would show for {@code m} over {@code s} with {@code weight}. */
    private static float shown(ShadePerceptualPolicy.Sample s, Material m, float weight) {
        return ShadePerceptualPolicy.predictedLuma(s, m, MODEL, weight);
    }

    @Test public void darkOpeningRevisedToLightDropsTheDarkBackdropsLift() {
        Material[] m = new Material[1];
        ShadePerceptualPolicy adapted = revise(.10f, .72f, true, m);
        assertTrue("swapped to light glass", m[0].swap && m[0].light);
        float opening = BodyLift.adaptiveWeight(.10f, .14f);
        assertEquals(1f, opening, 1e-6f);
        // The weight an opening over the new backdrop would take: nearly none over 0.72.
        assertEquals(BodyLift.adaptiveWeight(.72f, .76f), adapted.bodyWeight(), 1e-6f);
        assertTrue(adapted.bodyWeight() < .02f);

        ShadePerceptualPolicy frozen = revise(.10f, .72f, false, new Material[1]);
        assertEquals("off keeps PR 233's weight", opening, frozen.bodyWeight(), 1e-6f);

        // The light glass shows less added white than with the frozen weight, and stays legible.
        ShadePerceptualPolicy.Sample s = sample(0, .72f);
        float withAdapted = shown(s, m[0], adapted.bodyWeight()), withFrozen = shown(s, m[0], frozen.bodyWeight());
        assertTrue(withAdapted + .03f < withFrozen);
        assertTrue("dark ink keeps its floor", withAdapted >= LIFT);
    }

    @Test public void lightOpeningRevisedToDarkRegainsTheApprovedDarkLift() {
        Material[] m = new Material[1];
        ShadePerceptualPolicy adapted = revise(.72f, .10f, true, m);
        assertFalse("native ink over dark", m[0].swap);
        // Same weight as an opening over the dark backdrop: the approved dark look.
        assertEquals(1f, adapted.bodyWeight(), 1e-6f);
        ShadePerceptualPolicy frozen = revise(.72f, .10f, false, new Material[1]);
        assertTrue(frozen.bodyWeight() < .02f);
    }

    @Test public void revisedWeightEqualsAnOpeningOnTheSameSample() {
        // Pairs whose change is an illegible ink (a revision happens); 0.08 -> 0.35, say, stays legible.
        for (float then : new float[] {.05f, .10f, .15f, .65f, .72f, .85f, .95f}) {
            for (float open : new float[] {.08f, .90f}) {
                if (Math.abs(open - then) < .4f) continue;
                Material[] m = new Material[1];
                ShadePerceptualPolicy adapted = revise(open, then, true, m);
                ShadePerceptualPolicy opened = new ShadePerceptualPolicy();
                opened.start(sample(0, then), m[0], MODEL);
                assertEquals(open + "->" + then, opened.bodyWeight(), adapted.bodyWeight(), 1e-6f);
                assertEquals(open + "->" + then, opened.baseline(), adapted.baseline(), 1e-6f);
            }
        }
    }

    @Test public void bodyLightIsAContinuousFunctionOfLuminance() {
        // No step between regimes: 0.005 of luma never moves the weight by more than 0.02, and the
        // added light of the body (light ink and dark ink) never jumps.
        float previousWeight = BodyLift.adaptiveWeight(0f, .04f);
        float[] before = new float[3], light = new float[3];
        float previousAdded = Float.NaN;
        for (int i = 1; i <= 200; i++) {
            float l = i / 200f;
            float w = BodyLift.adaptiveWeight(l, Math.min(1f, l + .04f));
            assertTrue("weight step at " + l, Math.abs(w - previousWeight) <= .02f);
            assertTrue("non-increasing at " + l, w <= previousWeight + 1e-6f);
            previousWeight = w;
            before[0] = before[1] = before[2] = l;
            BodyLift.delta(before, GAIN * w, false, CAP, light);
            float added = BodyLift.luma(light[0], light[1], light[2]);
            if (Float.isFinite(previousAdded)) assertTrue("light step at " + l, Math.abs(added - previousAdded) <= .004f);
            previousAdded = added;
        }
        // Extremely light backdrops add (almost) nothing: no white saturation.
        assertTrue(previousAdded < 1e-3f);
    }

    @Test public void shadeClockIsThePr233Constants() {
        assertEquals(ShadePerceptualPolicy.SAMPLE_MS, ShadePerceptualPolicy.SHADE.persistentMs());
        assertEquals(ShadePerceptualPolicy.EXTREME_CONFIRM_MS, ShadePerceptualPolicy.SHADE.extremeMs());
        assertEquals(ShadePerceptualPolicy.RELAX_CONFIRM_MS, ShadePerceptualPolicy.SHADE.relaxMs());
        assertEquals(ShadePerceptualPolicy.MIN_SAMPLE_MS, ShadePerceptualPolicy.SHADE.minSampleMs());
        assertEquals(ShadePerceptualPolicy.SAMPLE_MS, ShadePerceptualPolicy.SHADE.idleSampleMs());
        assertSame(ShadePerceptualPolicy.SHADE, new ShadePerceptualPolicy().timing());
        for (float s = 0f; s < .2f; s += .005f) {
            long expected = s <= .05f ? 900 : s >= .12f ? 300 : Math.round(900 + (s - .05f) / .07f * (300 - 900));
            assertEquals(expected, ShadePerceptualPolicy.confirmMs(s));
        }
    }
}
