package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.Test;

/**
 * PR 236 R5j: the common material decided on the stack's typical area (shadeveilshare 0.50) instead of
 * its brightest fifth (R5i, 0.80). Device (R5i, colourful wallpaper, 21:20 captures): every card drawn
 * at 0.74-0.78 of the panel's luma by a common veil that most of the stack did not need.
 *
 * <p>Replays the same cases as {@link ShadeR5iSpatialContrastTest}: the ink of every generation is
 * unchanged, the common veil falls from 0.25 to at most 0.075, and every card still reaches the
 * model's threshold, with its own plate behind its text where its part of the backdrop is brighter
 * (or darker) than the stack's typical area.</p>
 */
public final class ShadeR5jVeilShareTest {
    private static final ShadePerceptualPolicy.Model M = ShadeR2ReplayTest.MODEL_FOR_TESTS;
    private static final float EPS = 1e-3f;

    private static List<ShadeSpatialContrast.Reading> cards(float[][] gen) {
        List<ShadeSpatialContrast.Reading> out = new ArrayList<>();
        for (int k = 1; k < gen.length; k++) out.add(ShadeR5iSpatialContrastTest.grey(gen[k][0], gen[k][1], gen[k][2], gen[k][3]));
        return out;
    }
    private static ShadePerceptualPolicy.Sample whole(float[][] gen) {
        return new ShadePerceptualPolicy.Sample(1000, gen[0][1], gen[0][2], gen[0][1], gen[0][1], gen[0][1]);
    }
    private static float veil(Material m) { return (m.veil >>> 24) / 255f; }

    /**
     * Every R5h generation at 0.50: the R5i ink, a common veil of at most 0.075 (R5i: 0.25 in five of
     * six), and every card legible at the model's threshold after its plate (at most PLATE_MAX).
     */
    @Test public void typicalAreaKeepsTheInkDropsTheCommonVeilAndKeepsEveryCardLegible() {
        StringBuilder report = new StringBuilder();
        for (float[][] gen : ShadeR5iSpatialContrastTest.R5H) {
            int id = (int) gen[0][0];
            List<ShadeSpatialContrast.Reading> cards = cards(gen);
            ShadePerceptualPolicy.Sample whole = whole(gen);
            ShadePerceptualPolicy.Choice r5i = ShadeR5iSpatialContrastTest.acquire(whole.with(ShadeSpatialContrast.aggregate(cards)));
            ShadePerceptualPolicy.Choice c = ShadeR5iSpatialContrastTest.acquire(
                    whole.with(ShadeSpatialContrast.aggregate(cards, ShadeSpatialContrast.TYPICAL)));
            Material m = c.material();
            boolean light = ShadeR5iSpatialContrastTest.lightInk(m);
            assertEquals("gen " + id + " ink", ShadeR5iSpatialContrastTest.lightInk(r5i.material()), light);
            assertEquals("gen " + id + " style", r5i.material().swap, m.swap);
            assertTrue("gen " + id + " veil " + veil(m), veil(m) <= .08f);
            assertTrue("gen " + id + " veil not above R5i", veil(m) <= veil(r5i.material()) + EPS);
            int plated = 0;
            float maxPlate = 0f, worst = Float.MAX_VALUE;
            for (ShadeSpatialContrast.Reading r : cards) {
                ShadeR5iSpatialContrastTest.Card k = ShadeR5iSpatialContrastTest.card(whole, r, m, c.weight());
                assertTrue("gen " + id + " " + r.describe() + " " + k, k.legibleAfter(light));
                assertTrue(k.plate() <= ShadeSpatialContrast.PLATE_MAX);
                if (k.plate() > .05f) plated++;
                maxPlate = Math.max(maxPlate, k.plate());
                worst = Math.min(worst, k.wcagAfter());
            }
            assertTrue("gen " + id + " wcag " + worst, worst >= (light ? 3.3f : 4.3f));
            report.append(String.format(Locale.ROOT, "gen%d %s veil %.3f (R5i %.3f) plated=%d/%d maxPlate=%.3f worstWcag=%.2f%n",
                    id, m.style(), veil(m), veil(r5i.material()), plated, cards.size(), maxPlate, worst));
        }
        System.out.print(report);
    }

    /** SoundCloud (R5g gens 48/49): still the light ink, now with almost no common veil; text lines legible. */
    @Test public void soundcloudKeepsTheLightInkWithoutTheCommonVeil() throws Exception {
        ToneGrid g = ShadeR5iSpatialContrastTest.soundcloud(false);
        ShadePerceptualPolicy.Sample whole = ShadeR5iSpatialContrastTest.whole(g);
        ShadePerceptualPolicy.Choice c = ShadeR5iSpatialContrastTest.acquire(whole.with(ShadeSpatialContrast.aggregate(
                ShadeSpatialContrast.stack(g, ShadeR5iSpatialContrastTest.STACK), ShadeSpatialContrast.TYPICAL)));
        Material m = c.material();
        assertTrue(c.describe(), ShadeR5iSpatialContrastTest.lightInk(m));
        assertTrue(c.describe(), veil(m) <= .05f);
        for (int[] text : ShadeR5iSpatialContrastTest.TEXT) {
            ShadeR5iSpatialContrastTest.Card k = ShadeR5iSpatialContrastTest.card(whole,
                    ShadeSpatialContrast.Reading.of(null, "text", g.region(text)), m, c.weight());
            assertTrue(k.toString(), k.legibleAfter(true));
        }
    }

    /** A uniform backdrop has one luma everywhere: the share changes nothing. */
    @Test public void uniformBackdropsDoNotDependOnTheShare() {
        for (float v : new float[] {0f, .25f, .5f, .55f, .62f, .75f, 1f}) {
            List<ShadeSpatialContrast.Reading> cards = new ArrayList<>();
            for (int k = 0; k < 6; k++) cards.add(ShadeR5iSpatialContrastTest.grey(40000, v, v, v));
            ShadePerceptualPolicy.Sample whole = new ShadePerceptualPolicy.Sample(1000, v, v, v, v, v);
            Material a = ShadeR5iSpatialContrastTest.acquire(whole.with(ShadeSpatialContrast.aggregate(cards))).material();
            Material b = ShadeR5iSpatialContrastTest.acquire(whole.with(ShadeSpatialContrast.aggregate(cards, ShadeSpatialContrast.TYPICAL))).material();
            assertEquals("luma " + v, a.veil, b.veil);
            assertEquals("luma " + v, a.swap, b.swap);
        }
    }

    /**
     * The control's in-between values are not monotone: R5h gen 28 at 0.75 has both inks short
     * (light -0.24, dark -0.05 on the dark quantile) and the policy's lessShort rule takes the dark ink
     * (light glass); at 0.70 and below the light ink is back with a smaller veil. The values replayed
     * here (0.50, 0.65, 0.80) keep the R5i ink in every generation.
     */
    @Test public void documentedSharesKeepTheR5iInk() {
        for (float[][] gen : ShadeR5iSpatialContrastTest.R5H) {
            List<ShadeSpatialContrast.Reading> cards = cards(gen);
            Material r5i = ShadeR5iSpatialContrastTest.acquire(whole(gen).with(ShadeSpatialContrast.aggregate(cards))).material();
            for (float share : new float[] {.50f, .65f, .80f}) {
                Material m = ShadeR5iSpatialContrastTest.acquire(whole(gen).with(ShadeSpatialContrast.aggregate(cards, share))).material();
                assertEquals("gen " + (int) gen[0][0] + " share " + share, r5i.swap, m.swap);
                assertTrue("gen " + (int) gen[0][0] + " share " + share, veil(m) <= veil(r5i) + EPS);
            }
        }
        float[][] gen28 = ShadeR5iSpatialContrastTest.R5H[4];
        assertEquals(28, (int) gen28[0][0]);
        assertTrue("gen 28 at 0.75 takes the other ink (lessShort)", ShadeR5iSpatialContrastTest.acquire(
                whole(gen28).with(ShadeSpatialContrast.aggregate(cards(gen28), .75f))).material().swap);
    }

    /**
     * Review (Codex, PR 238): a bright patch between a fifth and half of the stack. 60 % grey 0.1 and 40 %
     * white: on the typical area alone the common veil is 0 and the white part stays at 0.60 under its
     * strongest plate (above shadecap 0.55). The basis keeps the R5i area closable by a plate of at most
     * PLATE_MAX, so a common veil remains and the white card closes at the threshold.
     */
    @Test public void brightMinorityStaysClosableByItsPlate() {
        List<ShadeSpatialContrast.Reading> cards = new ArrayList<>();
        for (int i = 0; i < 6; i++) cards.add(ShadeR5iSpatialContrastTest.grey(10000, .1f, .1f, .1f));
        for (int i = 0; i < 4; i++) cards.add(ShadeR5iSpatialContrastTest.grey(10000, 1f, 1f, 1f));
        float mean = .6f * .1f + .4f;
        ShadePerceptualPolicy.Sample whole = new ShadePerceptualPolicy.Sample(1000, mean, 1f, mean, mean, mean);
        ShadePerceptualPolicy.Choice c = ShadeR5iSpatialContrastTest.acquire(
                whole.with(ShadeSpatialContrast.aggregate(cards, ShadeSpatialContrast.TYPICAL)));
        Material m = c.material();
        boolean light = ShadeR5iSpatialContrastTest.lightInk(m);
        for (ShadeSpatialContrast.Reading r : cards) {
            ShadeR5iSpatialContrastTest.Card k = ShadeR5iSpatialContrastTest.card(whole, r, m, c.weight());
            assertTrue(c.describe() + " " + r.describe() + " " + k, k.legibleAfter(light));
        }
    }

    /** shadeveilshare: default 0.50, clamped to 0.50-0.90; NaN/infinite keep the default. */
    @Test public void shareIsClamped() {
        assertEquals(.50f, Tuning.veilShare(.50f), 0f);
        assertEquals(.80f, Tuning.veilShare(.80f), 0f);
        assertEquals(.50f, Tuning.veilShare(.20f), 0f);
        assertEquals(.90f, Tuning.veilShare(1.5f), 0f);
        assertEquals(.50f, Tuning.veilShare(Float.NaN), 0f);
        assertEquals(.50f, Tuning.veilShare(Float.POSITIVE_INFINITY), 0f);
        assertEquals(ShadeSpatialContrast.TYPICAL, Tuning.veilShare(Float.NaN), 0f);
    }
}
