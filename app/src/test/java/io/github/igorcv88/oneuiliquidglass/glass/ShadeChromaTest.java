package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;

import static org.junit.Assert.*;

/** Round R3: the neutral / colourful share and the gains of the unlocked shade's body and edge. */
public final class ShadeChromaTest {
    private static final ShadePerceptualPolicy.Model R2 = ShadeR2ReplayTest.MODEL_FOR_TESTS;

    private static ShadePerceptualPolicy.Model gains(float neutral, float chroma) {
        return new ShadePerceptualPolicy.Model(R2.nativeLightInk(), R2.nativeTint(), R2.fill(), R2.cap(), R2.lift(),
                R2.maxVeil(), R2.bodyGain(), R2.veilDrawn(), neutral, chroma);
    }

    @Test public void neutralsReadZeroWhateverTheirLuminance() {
        for (float v : new float[] {0f, .02f, .1f, .35f, .5f, .8f, 1f})
            assertEquals("grey " + v, 0f, ShadeChroma.share(v, v, v), 0f);
        // The R2 run's warm greys (0.674/0.662/0.651, 0.123/0.111/0.101) stay neutral.
        assertEquals(0f, ShadeChroma.share(.674f, .662f, .651f), 0f);
        assertEquals(0f, ShadeChroma.share(.123f, .111f, .101f), 0f);
    }

    @Test public void saturatedColoursReadOneWhiteIsNotAColour() {
        assertEquals(1f, ShadeChroma.share(.1f, .2f, .8f), 1e-6f);   // saturated blue (dark luma)
        assertEquals(1f, ShadeChroma.share(.8f, .1f, .1f), 1e-6f);   // red
        assertEquals(1f, ShadeChroma.share(.1f, .7f, .2f), 1e-6f);   // green
        assertEquals(0f, ShadeChroma.share(1f, 1f, 1f), 0f);         // white: high luma, low chroma
        assertEquals(0f, ShadeChroma.share(.97f, .98f, 1f), 0f);     // near white
    }

    @Test public void nearBlackIsProtected() {
        // A dark noisy pixel: large relative chroma, no perceived hue, no division by ~0.
        assertEquals(0f, ShadeChroma.share(0f, 0f, .02f), 0f);
        assertTrue(ShadeChroma.share(0f, 0f, .06f) < .5f);
        assertTrue(Float.isFinite(ShadeChroma.share(0f, 0f, 1e-9f)));
        assertEquals(0f, ShadeChroma.share(Float.NaN, 0f, 0f), 0f);
        assertEquals(0f, ShadeChroma.share(null), 0f);
    }

    @Test public void shareIsContinuousAlongAGreyToColourPath() {
        float prev = ShadeChroma.share(.5f, .5f, .5f);
        for (int i = 1; i <= 400; i++) {
            float t = i / 400f;
            float s = ShadeChroma.share(.5f - .4f * t, .5f - .2f * t, .5f + .3f * t);
            assertTrue("monotone at " + t, s >= prev - 1e-6f);
            assertTrue("no jump at " + t + ": " + prev + " -> " + s, s - prev < .02f);
            prev = s;
        }
        assertEquals(1f, prev, 1e-6f);
    }

    @Test public void defaultsAreExactlyOneAndUnknownTakesNeutral() {
        assertEquals(1f, ShadeChroma.gain(new float[] {.1f, .2f, .8f}, 1f, 1f), 0f);
        assertEquals(1f, ShadeChroma.gain(null, 1f, 1f), 0f);
        assertEquals(.5f, ShadeChroma.gain(null, .5f, 2f), 0f);
        assertEquals(2f, ShadeChroma.gain(new float[] {.4f, .4f, .4f}, 2f, 0f), 0f);
        assertEquals(0f, ShadeChroma.gain(new float[] {.1f, .2f, .8f}, 2f, 0f), 1e-6f);
        assertEquals(2f, ShadeChroma.gain(new float[] {.4f, .4f, .4f}, 9f, 1f), 0f);   // clamped to 0-2
    }

    /** Defaults: the policy's prediction is the R2 prediction bit for bit (8-argument model = gains 1). */
    @Test public void defaultModelPredictsAsR2() {
        ShadePerceptualPolicy.Model one = gains(1f, 1f);
        for (float l : new float[] {.05f, .2f, .35f, .49f, .66f, .9f}) {
            ShadePerceptualPolicy.Sample s = new ShadePerceptualPolicy.Sample(1, l, Math.min(1f, l + .06f), l * .5f, l, l * 1.2f > 1f ? 1f : l * 1.2f);
            Material m = ShadeR2ReplayTest.proposal(s, null);
            float w = BodyLift.adaptiveWeight(s.mean(), s.bright());
            assertEquals(Float.floatToIntBits(ShadePerceptualPolicy.predictedLuma(s, m, R2, w)),
                    Float.floatToIntBits(ShadePerceptualPolicy.predictedLuma(s, m, one, w)));
        }
    }

    /** Each body gain changes its own component: neutral over grey, colourful over a saturated colour. */
    @Test public void bodyGainsAreIsolatedAndObservable() {
        ShadePerceptualPolicy.Sample grey = new ShadePerceptualPolicy.Sample(1, .25f, .3f, .25f, .25f, .25f);
        float bl = BodyLift.luma(.15f, .2f, .7f);
        ShadePerceptualPolicy.Sample blue = new ShadePerceptualPolicy.Sample(1, bl, bl + .05f, .15f, .2f, .7f);
        Material g = ShadeR2ReplayTest.proposal(grey, null), b = ShadeR2ReplayTest.proposal(blue, null);
        float wg = BodyLift.adaptiveWeight(grey.mean(), grey.bright()), wb = BodyLift.adaptiveWeight(blue.mean(), blue.bright());
        float greyR2 = ShadePerceptualPolicy.predictedLuma(grey, g, R2, wg), blueR2 = ShadePerceptualPolicy.predictedLuma(blue, b, R2, wb);
        // Neutral gain: moves grey, not the saturated blue.
        assertTrue(ShadePerceptualPolicy.predictedLuma(grey, g, gains(2f, 1f), wg) > greyR2 + .002f);
        assertTrue(ShadePerceptualPolicy.predictedLuma(grey, g, gains(0f, 1f), wg) < greyR2 - .002f);
        assertEquals(blueR2, ShadePerceptualPolicy.predictedLuma(blue, b, gains(2f, 1f), wb), 0f);
        // Colourful gain: moves the blue, not grey.
        assertTrue(ShadePerceptualPolicy.predictedLuma(blue, b, gains(1f, 2f), wb) > blueR2 + .002f);
        assertTrue(ShadePerceptualPolicy.predictedLuma(blue, b, gains(1f, 0f), wb) < blueR2 - .002f);
        assertEquals(greyR2, ShadePerceptualPolicy.predictedLuma(grey, g, gains(1f, 2f), wg), 0f);
    }

    /** Gain 2 keeps the cap and the highlight ceiling: the body stays within BodyLift's bounds. */
    @Test public void gainKeepsCapAndHighlightCeiling() {
        float[] body = {.3f, .3f, .3f}, out = new float[3];
        BodyLift.delta(body, .15f * 2f, true, .32f, out);
        assertTrue(BodyLift.luma(body[0] + out[0], body[1] + out[1], body[2] + out[2]) <= .32f + 1e-5f);
        float[] hi = {.2f, .2f, .2f};
        BodyLift.delta(hi, 2f, false, 1f, hi);
        BodyLift.limitHighlights(hi, .9f);
        assertTrue(BodyLift.luma(hi[0], hi[1], hi[2]) <= BodyLift.HIGHLIGHT_CEIL - .9f + 1e-5f);
    }

    /** Over white the body lift is already zero: a white body gain would be a slider without effect. */
    @Test public void whiteTakesNoBodyLiftWhateverTheGain() {
        float[] out = new float[3];
        BodyLift.delta(new float[] {1f, 1f, 1f}, .15f * 2f, false, 1f, out);
        assertEquals(0f, out[0] + out[1] + out[2], 0f);
        assertEquals(0f, BodyLift.adaptiveWeight(.95f, .98f), 0f);
    }
}
