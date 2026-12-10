package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5 (HDR): over HDR video the SDR capture reads the app as light (the user's screenshot of
 * 09/12: light cards, dark text) while the display draws the shade's SDR body dimmed by 1 / hdrSdrRatio
 * beside the HDR highlights: dark body, dark ink on the screen. The model's displayDim judges the body
 * as it is drawn; 1 (no HDR) is the R5 model unchanged.
 */
public final class ShadeHdrContrastTest {
    private static final ShadePerceptualPolicy.Model SDR = ShadeR2ReplayTest.MODEL_FOR_TESTS;

    private static ShadePerceptualPolicy.Model hdr(float ratio) {
        ShadePerceptualPolicy.Model m = SDR;
        return new ShadePerceptualPolicy.Model(m.nativeLightInk(), m.nativeTint(), m.fill(), m.cap(), m.lift(), m.maxVeil(),
                m.bodyGain(), m.veilDrawn(), m.bodyNeutralGain(), m.bodyChromaGain(), ShadePerceptualPolicy.displayDim(ratio));
    }
    private static ShadePerceptualPolicy.Choice acquire(ShadePerceptualPolicy.Sample s, ShadePerceptualPolicy.Model m) {
        Material p = ShadeR2ReplayTest.proposal(s, null);
        return ShadePerceptualPolicy.acquire(s, p, ShadeR2ReplayTest.opposite(s, p), m, 1f);
    }
    private static ShadePerceptualPolicy.Sample grey(float luma, float p90) {
        return new ShadePerceptualPolicy.Sample(1, luma, p90, luma, luma, luma);
    }

    @Test public void noHdrIsTheSdrModel() {
        assertEquals(1f, ShadePerceptualPolicy.displayDim(1f), 0f);
        assertEquals(1f, ShadePerceptualPolicy.displayDim(1.04f), 0f);
        assertEquals(1f, ShadePerceptualPolicy.displayDim(Float.NaN), 0f);
        assertEquals(.5f, ShadePerceptualPolicy.displayDim(2f), 1e-6f);
        for (float luma = .05f; luma < 1f; luma += .05f) {
            ShadePerceptualPolicy.Sample s = grey(luma, Math.min(1f, luma + .1f));
            ShadePerceptualPolicy.Choice a = acquire(s, SDR), b = acquire(s, hdr(1f));
            assertEquals(a.material().swap, b.material().swap);
            assertEquals(a.material().veil, b.material().veil);
            assertEquals(a.proposalMargin(), b.proposalMargin(), 0f);
        }
    }

    /** The screenshot's light video frame: dark ink in SDR; with HDR headroom the dimmed body takes white ink. */
    @Test public void lightVideoUnderHdrTakesLightInk() {
        ShadePerceptualPolicy.Sample s = grey(.72f, .85f);
        assertTrue("SDR: dark ink", acquire(s, SDR).material().swap);
        for (float ratio : new float[] {3f, 4f}) {
            ShadePerceptualPolicy.Choice c = acquire(s, hdr(ratio));
            assertFalse(ratio + " " + c.describe(), c.material().swap);
            assertTrue(c.describe(), ShadePerceptualPolicy.margin(s, c.material(), hdr(ratio),
                    BodyLift.adaptiveWeight(s.mean(), s.bright()), 1f) >= 0f);
        }
    }

    /** Dark ink is never kept on a body the HDR model predicts below shadelift; the choice is never worse than the proposal. */
    @Test public void neverDarkInkOnADarkBody() {
        for (float ratio : new float[] {1.5f, 2f, 3f, 5f, 8f})
            for (float luma = .05f; luma <= .95f; luma += .01f) {
                ShadePerceptualPolicy.Sample s = grey(luma, Math.min(1f, luma + .08f));
                ShadePerceptualPolicy.Model m = hdr(ratio);
                ShadePerceptualPolicy.Choice c = acquire(s, m);
                float w = BodyLift.adaptiveWeight(s.mean(), s.bright());
                float mc = ShadePerceptualPolicy.margin(s, c.material(), m, w, 1f);
                float mp = ShadePerceptualPolicy.margin(s, ShadeR2ReplayTest.proposal(s, null), m, w, 1f);
                assertTrue(ratio + "/" + luma + " " + c.describe(), mc >= Math.min(0f, mp) - 1e-6f);
                if (c.material().swap) assertTrue(ratio + "/" + luma + " " + c.describe(), mc >= 0f);
            }
    }

    @Test public void dimmingIsMonotonicAndBounded() {
        float last = 1f;
        for (float d = 1f; d >= .1f; d -= .05f) {
            float v = ShadePerceptualPolicy.hdrDimmed(.8f, d);
            assertTrue(v <= last + 1e-6f);
            assertTrue(v >= 0f);
            last = v;
        }
        assertEquals(.8f, ShadePerceptualPolicy.hdrDimmed(.8f, 1f), 0f);
    }

    /**
     * Material coherence (dark body + dark ink cannot be produced by the module's own layer): a
     * dark-ink material never carries a black veil, a light-ink one never a white veil, for every
     * proposal, opposite and acquisition over a sweep, SDR and HDR.
     */
    @Test public void inkAndVeilNeverFight() {
        for (float ratio : new float[] {1f, 2f, 4f})
            for (float luma = 0f; luma <= 1f; luma += .01f)
                for (float spread : new float[] {0f, .1f, .3f}) {
                    ShadePerceptualPolicy.Sample s = grey(luma, Math.min(1f, luma + spread));
                    Material p = ShadeR2ReplayTest.proposal(s, null);
                    Material o = ShadeR2ReplayTest.opposite(s, p);
                    for (Material m : new Material[] {p, o, acquire(s, hdr(ratio)).material()}) {
                        boolean lightInk = SDR.nativeLightInk() != m.swap;
                        int a = m.veil >>> 24, rgb = m.veil & 0xffffff;
                        if (a == 0) continue;
                        String at = ratio + "/" + luma + " " + m.style() + "/" + Integer.toHexString(m.veil);
                        if (lightInk) assertTrue(at, rgb != 0xffffff);
                        else assertTrue(at, rgb != 0);
                    }
                }
    }
}
