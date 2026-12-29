package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.Test;

/**
 * Shade contrast after #239: synthetic SDR fixtures in sRGB code of the identity-composed body
 * under each card's text (representative of the R2 cases, not reconstructed device samples: the R2
 * logs only carry aggregated scores). Not a photometric proof of the device.
 */
public class ShadeInkPolicyTest {
    // White primary / 0.78 secondary (dark theme native); mirrored near-black ink #1d1d1d with cap.
    static final ShadeInkPolicy.Ink LIGHT = new ShadeInkPolicy.Ink(true, 1f, 1f, 1f, .78f, .78f);
    static final ShadeInkPolicy.Ink DARK = new ShadeInkPolicy.Ink(false, 0x1d / 255f, 1f, 0x1d / 255f, .78f,
            ShadeInkPolicy.SECONDARY_ALPHA_CAP);

    static float code(float linear) { return RegionalTone.linearToSrgb(linear); }

    static ShadeInkPolicy.Card codeCard(long key, float code, boolean measured) {
        ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(code);
        return new ShadeInkPolicy.Card(key, r, r, 1f, measured);
    }

    static ShadeInkPolicy.Card card(long key, float linear, boolean measured) {
        return codeCard(key, code(linear), measured);
    }

    static ShadeInkPolicy.Card mixedCodes(long key, float[] codes, boolean measured) {
        ShadeInkPolicy.Region r = new ShadeInkPolicy.Region(codes, null);
        return new ShadeInkPolicy.Card(key, r, r, 1f, measured);
    }

    /** Native light (dark theme), as on the device of R2, over a viewport that looks like the cards. */
    static ShadeInkPolicy.Decision decide(List<ShadeInkPolicy.Card> cards) {
        return ShadeInkPolicy.decide(cards, LIGHT, DARK, true, sceneOf(cards));
    }

    /**
     * A whole-viewport lattice made of the cards' own backdrops (cycled over the 24 cells): the
     * fixtures describe screens that are what is under their cards.
     */
    static ShadeInkPolicy.Scene sceneOf(List<ShadeInkPolicy.Card> cards) {
        float[] l = new float[ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS];
        java.util.Arrays.fill(l, Float.NaN);
        List<Float> y = new ArrayList<>();
        for (ShadeInkPolicy.Card c : cards) {
            if (!c.known()) continue;
            float[] codes = c.primary().empty() ? c.secondary().codes() : c.primary().codes();
            double s = 0;
            for (float v : codes) s += RegionalTone.srgbToLinear(v);
            y.add((float) (s / codes.length));
        }
        for (int i = 0; i < l.length && !y.isEmpty(); i++) l[i] = ShadeBackdropBaseline.lstar(y.get(i % y.size()));
        return new ShadeInkPolicy.Scene(l);
    }

    /** A uniform viewport of sRGB code {@code code}. */
    static ShadeInkPolicy.Scene scene(float code) {
        return ShadeInkPolicy.Scene.uniform(code, ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS);
    }

    /** HOME-like: a colourful mid wallpaper; white severe on 3 of 6 bright cards, dark severe on 2. */
    static List<ShadeInkPolicy.Card> home(boolean measured) {
        return List.of(codeCard(1, .62f, measured), codeCard(2, .65f, measured), codeCard(3, .70f, measured),
                codeCard(4, .38f, measured), codeCard(5, .40f, measured), codeCard(6, .50f, measured));
    }

    /** SOUND-like: every card split horizontally, bright left (cream) and dark right. */
    static List<ShadeInkPolicy.Card> soundSplitX(boolean measured) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (int k = 1; k <= 5; k++) {
            float[] c = new float[12];
            for (int i = 0; i < 12; i++) c[i] = i < 6 ? .80f : .15f;
            out.add(mixedCodes(k, c, measured));
        }
        return out;
    }

    /** GOV-like: light cards on top (white page), one dark (map) card at the bottom. */
    static List<ShadeInkPolicy.Card> govSplitY(boolean measured, float darkCode) {
        return List.of(codeCard(1, .95f, measured), codeCard(2, .93f, measured), codeCard(3, .90f, measured),
                codeCard(4, .92f, measured), codeCard(5, .85f, measured), codeCard(6, darkCode, measured));
    }

    @Test public void contrastMatchesTheWorkedExample() {
        assertEquals(3.4f, ShadeInkPolicy.contrast(0f, 1f, code(.12f)), .01f);
        assertEquals(4.5f, ShadeInkPolicy.contrast(0f, 1f, code(.175f)), .01f);
        assertEquals(1f, ShadeInkPolicy.contrast(.5f, 0f, .5f), 1e-6f);
    }

    @Test public void bothInksGoodKeepsNative() {
        // Linear 0.04: white 7:1+, dark below; and a grey where both pass comfortably.
        ShadeInkPolicy.Decision d = decide(List.of(card(1, .04f, true), card(2, .05f, true)));
        assertTrue(d.lightInk());
        assertTrue(d.reason(), d.reason().startsWith("native:"));
        ShadeInkPolicy.Decision lightNative = ShadeInkPolicy.decide(List.of(codeCard(1, .52f, true)), LIGHT, DARK, false, sceneOf(List.of(codeCard(1, .52f, true))));
        assertFalse("native dark kept where white would also do", lightNative.lightInk());
    }

    @Test public void homogeneousDarkAndLightBackdrops() {
        assertTrue(decide(List.of(card(1, .02f, true), card(2, .03f, true))).lightInk());
        ShadeInkPolicy.Decision white = decide(List.of(card(1, .8f, true), card(2, .9f, true)));
        assertFalse("white page: native white fails everywhere, black reads", white.lightInk());
        assertEquals("admit", white.reason());
        // Light theme native on a black app: departs to white.
        ShadeInkPolicy.Decision black = ShadeInkPolicy.decide(List.of(card(1, .01f, true), card(2, .02f, true)), LIGHT, DARK, false, sceneOf(List.of(card(1, .01f, true), card(2, .02f, true))));
        assertTrue(black.lightInk());
    }

    @Test public void homeColourfulMidWallpaperKeepsNativeWhiteWithoutCorrection() {
        for (boolean measured : new boolean[]{false, true}) {
            ShadeInkPolicy.Decision d = decide(home(measured));
            assertTrue(d.lightInk());
            assertTrue(d.reason(), d.reason().startsWith("native:"));
            // The deficit is reported, not hidden.
            assertTrue(d.chosen().severe() > 0);
        }
        // Corrections for white are not offered at all (no darkening by default).
    }

    @Test public void soundSplitHorizontallyKeepsNativeWhiteAndNoPenumbra() {
        ShadeInkPolicy.Decision d = decide(soundSplitX(true));
        assertTrue(d.lightInk());
    }

    @Test public void govSplitVerticallyTakesDarkAndCorrectsNothingTheBudgetCannotFix() {
        ShadeInkPolicy.Decision d = decide(govSplitY(true, .25f));
        assertFalse(d.lightInk());
        assertEquals("admit", d.reason());
        // The dark map card (code .25, ~1.6:1 for dark ink) is beyond the lift budget: identity, residual.
        assertTrue(d.chosen().residual() > 0f);
    }

    @Test public void extremeMixedBlackAndWhiteKeepsOnePolarityAndReportsResidual() {
        // R3: half the viewport white with white invisible on it, black's failure (1.2:1 on the black
        // half) shallower than white's (1:1): black, as GOV mixed; the black card's residual is logged.
        ShadeInkPolicy.Decision d = decide(List.of(card(1, 0f, true), card(2, 1f, true)));
        assertFalse(d.reason(), d.lightInk());
        assertTrue(d.chosen().residual() > 0f);
    }

    @Test public void saturatedAndMixedFixtures() {
        // A saturated blue body (luminance code ~.30 though its luma code is .07) reads as mid-dark.
        float blue = RegionalTone.linearToSrgb(ToneGrid.luminance(0f, 0f, 1f));
        assertEquals(.30f, blue, .02f);
        assertTrue(decide(List.of(codeCard(1, blue, true))).lightInk());
        // A saturated yellow (luma code .93): bright, white severe, black legible.
        float yellow = RegionalTone.linearToSrgb(ToneGrid.luminance(1f, 1f, 0f));
        ShadeInkPolicy.Decision y = decide(List.of(codeCard(1, yellow, true), codeCard(2, yellow, true)));
        assertFalse(y.lightInk());
        // Equal-luminance chromatic transition (red to green at the same luminance): one decision.
        float red = RegionalTone.linearToSrgb(ToneGrid.luminance(1f, 0f, 0f));
        float[] mixed = {red, red, red, red, red, red};
        assertEquals(decide(List.of(mixedCodes(1, mixed, true))).lightInk(),
                decide(List.of(codeCard(1, red, true))).lightInk());
    }

    @Test public void lumaOfCodesIsNotLuminance() {
        // Pure blue: luma of codes 0.072, relative luminance 0.072 linear = code 0.30.
        float lumaCode = 0.0722f;
        float luminanceCode = RegionalTone.linearToSrgb(ToneGrid.luminance(0f, 0f, 1f));
        assertTrue(luminanceCode > 3f * lumaCode);
        // For a grey they agree.
        assertEquals(.5f, RegionalTone.linearToSrgb(ToneGrid.luminance(.5f, .5f, .5f)), 1e-3f);
    }

    @Test public void missingEvidenceIsNotLegibility() {
        ShadeInkPolicy.Card unknown = new ShadeInkPolicy.Card(7, new ShadeInkPolicy.Region(null, null),
                new ShadeInkPolicy.Region(null, null), 1f, true, true);
        assertFalse(unknown.known());
        ShadeInkPolicy.Decision d = decide(List.of(unknown, unknown));
        assertEquals("insufficient", d.reason());
        assertTrue(d.lightInk());
        assertFalse(d.chosen().legible());
        assertEquals(0f, d.chosen().coverage(), 0f);
        // A card with only secondary text is judged on it (main), not passed as +inf.
        ShadeInkPolicy.Region bright = ShadeInkPolicy.Region.uniform(.95f);
        ShadeInkPolicy.Card secOnly = new ShadeInkPolicy.Card(8, new ShadeInkPolicy.Region(null, null), bright, 1f, true);
        ShadeInkPolicy.CardResult r = ShadeInkPolicy.evaluate(List.of(secOnly), LIGHT).cards().get(0);
        assertTrue(r.severe());
    }

    @Test public void emptyEvidenceKeepsNative() {
        assertTrue(decide(new ArrayList<>()).lightInk());
        assertFalse(ShadeInkPolicy.decide(List.of(), LIGHT, DARK, false, sceneOf(List.of())).lightInk());
    }

    @Test public void secondaryOpacityTargetsItsOwnRoleOnlyForTheMirroredInk() {
        // White page: dark ink chosen; mirrored translucent secondary raised only as far as SECONDARY_MIN.
        ShadeInkPolicy.Card c = card(1, .30f, true);
        float a = ShadeInkPolicy.secondaryAlpha(c.secondary(), DARK);
        assertTrue(a >= .78f && a <= ShadeInkPolicy.SECONDARY_ALPHA_CAP + 1e-6f);
        if (a > .78f) assertEquals(ShadeInkPolicy.SECONDARY_MIN,
                ShadeInkPolicy.score(c.secondary(), DARK.secondaryCode(), a, 1f), .05f);
        // The native ink is never boosted (its cap is its own alpha).
        assertEquals(.78f, ShadeInkPolicy.secondaryAlpha(card(1, .5f, true).secondary(), LIGHT), 0f);
    }

    @Test public void typographicAlphaIsNotAPrimaryTargetBoost() {
        // The native white ink keeps 0.78 secondary whatever the decision is.
        ShadeInkPolicy.Decision d = decide(home(true));
        assertEquals(.78f, d.secondaryAlpha(), 0f);
    }

    @Test public void scoreEqualsBruteForceQuantile() {
        Random rnd = new Random(42);
        for (int t = 0; t < 200; t++) {
            int n = 1 + rnd.nextInt(60);
            float[] c = new float[n], w = new float[n];
            for (int i = 0; i < n; i++) { c[i] = rnd.nextFloat(); w[i] = rnd.nextFloat() * 10f; }
            ShadeInkPolicy.Region r = new ShadeInkPolicy.Region(c, w);
            for (ShadeInkPolicy.Ink ink : new ShadeInkPolicy.Ink[]{LIGHT, DARK}) {
                for (float g : new float[]{1f, 1.2f, .8f}) {
                    float expected = brute(c, w, ink.code(), ink.primaryAlpha(), g);
                    assertEquals(expected, ShadeInkPolicy.score(r, ink.code(), ink.primaryAlpha(), g), 1e-4f);
                }
            }
        }
    }

    /** The previous implementation's definition: sort the contrasts, take the weighted COVERAGE quantile. */
    static float brute(float[] code, float[] weight, float ink, float alpha, float gain) {
        int n = code.length;
        float[] c = new float[n];
        Integer[] order = new Integer[n];
        float total = 0f;
        for (int i = 0; i < n; i++) {
            c[i] = ShadeInkPolicy.contrast(ink, alpha, ShadeInkPolicy.gained(code[i], gain));
            order[i] = i; total += weight[i];
        }
        java.util.Arrays.sort(order, (a, b) -> Float.compare(c[a], c[b]));
        float rank = (1f - ShadeInkPolicy.COVERAGE) * total, seen = 0f;
        for (Integer i : order) { seen += weight[i]; if (seen > rank) return c[i]; }
        return c[order[n - 1]];
    }

    @Test public void mixedWithinOneCardUsesCoverageNotTheExtreme() {
        float[] samples = new float[20];
        for (int i = 0; i < 19; i++) samples[i] = code(.03f);
        samples[19] = code(.9f);
        ShadeInkPolicy.Decision d = decide(List.of(mixedCodes(1, samples, true)));
        assertTrue(d.lightInk());
        assertTrue(d.reason(), d.reason().startsWith("native:"));
    }

    @Test public void admissionNeedsSceneCardsAndDepth() {
        // Six cards: four on a near-white page (white ~1.1:1), two mid (white ~3.4:1).
        List<ShadeInkPolicy.Card> cards = new ArrayList<>();
        for (int k = 1; k <= 4; k++) cards.add(card(k, .85f, true));
        for (int k = 5; k <= 6; k++) cards.add(card(k, .25f, true));
        ShadeInkPolicy.Admission ok = ShadeInkPolicy.admission(cards, LIGHT, DARK, scene(.93f));
        assertTrue(ok.describe(), ok.admitted());
        // Black reads on every notification: the area around them is no veto (owner, 28/12/2026).
        assertEquals("rescue", ShadeInkPolicy.admission(cards, LIGHT, DARK, scene(.45f)).why());
        assertEquals("rescue", ShadeInkPolicy.admission(cards, LIGHT, DARK, null).why());
        // One notification black cannot read on: the scene and the depth decide, as before.
        List<ShadeInkPolicy.Card> one = new ArrayList<>(cards);
        one.add(card(7, .004f, true));
        assertEquals("scene", ShadeInkPolicy.admission(one, LIGHT, DARK, scene(.45f)).why());
        assertEquals("noScene", ShadeInkPolicy.admission(one, LIGHT, DARK, null).why());
        // Mid cards only: nothing practically invisible.
        List<ShadeInkPolicy.Card> mid = new ArrayList<>();
        for (int k = 1; k <= 6; k++) mid.add(card(k, .32f, true));
        assertEquals("cards", ShadeInkPolicy.admission(mid, LIGHT, DARK, scene(.93f)).why());
        // Black would fail deeper than white: never admitted.
        List<ShadeInkPolicy.Card> deep = new ArrayList<>();
        for (int k = 1; k <= 2; k++) deep.add(card(k, .85f, true));
        for (int k = 3; k <= 6; k++) deep.add(card(k, .001f, true));
        assertEquals("deeper", ShadeInkPolicy.admission(deep, LIGHT, DARK, scene(.93f)).why());
    }

    @Test public void gainedIsIdentityAtOneAndBoundedAtWhite() {
        assertEquals(.4f, ShadeInkPolicy.gained(.4f, 1f), 0f);
        assertEquals(1f, ShadeInkPolicy.gained(.95f, 3f), 1e-6f);
        assertTrue(ShadeInkPolicy.gained(.4f, 1.2f) > .4f);
    }

    /**
     * Corrections are judged at the plan's committed secondary opacity, the one actually drawn. A
     * secondary-only card at code .39 reaches 3:1 with a lift at the evidence-derived .90, but not at
     * the committed .78: it must stay identity.
     */

    // ---- PR240: tied votes, the addendum's aggregates, GOV mixed ----

    /** Linear Y .13: #1d1d1d reaches 2.89:1 (just below SEVERE), white 5.8:1. */
    static final float NEAR_MISS_FOR_DARK = .13f;

    /** Two cards white cannot read (~1:1) and two dark barely misses (2.9:1): a 2/2 tie of very unequal depth. */
    static List<ShadeInkPolicy.Card> tieOfUnequalDepth() {
        return List.of(card(1, .96f, true), card(2, .90f, true),
                card(3, NEAR_MISS_FOR_DARK, true), card(4, NEAR_MISS_FOR_DARK, true));
    }

    /** {@code severeWhite} cards where white is ~1:1, the rest mid; {@code severeBlack} of the mid ones near-black. */
    static List<ShadeInkPolicy.Card> counts(int n, int whiteOneToOne, int blackSevere) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            float y = k < whiteOneToOne ? .92f : k < whiteOneToOne + blackSevere ? .03f : .30f;
            out.add(card(k + 1, y, true));
        }
        return out;
    }

    @Test public void sixToThreeAndFiveToFourOverALightSceneAreAdmittedWithoutHalving() {
        // 6 white-severe (~1:1) vs 3 black-severe of 9; 5 vs 4: no halving, but the depth and the scene.
        for (int[] c : new int[][]{{6, 3}, {5, 4}}) {
            List<ShadeInkPolicy.Card> cards = counts(9, c[0], c[1]);
            ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(cards, LIGHT, DARK, true, scene(.9f));
            assertFalse(c[0] + "->" + c[1] + " " + d.admission().describe(), d.lightInk());
            assertEquals("admit", d.reason());
            assertTrue(d.light().severe() >= d.dark().severe() && d.dark().severe() * 2 > d.light().severe() - 1);
            // The same counts over a coloured mid scene: the native ink stays (counts are not a rule).
            ShadeInkPolicy.Decision mid = ShadeInkPolicy.decide(cards, LIGHT, DARK, true, scene(.45f));
            assertTrue(mid.lightInk());
            assertEquals("native:scene", mid.reason());
        }
    }

    @Test public void numericallyBetterBlackOverAMidSceneIsNotAdmitted() {
        // Every card at white ~2.4:1, black ~8:1 (black numerically far better, the majority below 3).
        List<ShadeInkPolicy.Card> cards = new ArrayList<>();
        for (int k = 1; k <= 8; k++) cards.add(card(k, .38f, true));
        ShadeInkPolicy.Decision d = decide(cards);
        assertTrue(d.lightInk());
        assertTrue(d.light().severeShare() == 1f && d.dark().severe() == 0);
        assertEquals("native:cards", d.reason());
    }

    /** GOV mixed at rest: ten bright cards white cannot read, four dark ones #1d1d1d cannot. */
    static List<ShadeInkPolicy.Card> govMixedAtRest(boolean measured) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (int k = 1; k <= 10; k++) out.add(card(k, .80f + .01f * k, measured));
        for (int k = 11; k <= 14; k++) out.add(card(k, .004f, measured));
        return out;
    }

    @Test public void govMixedAtRestIsAdmittedToDark() {
        ShadeInkPolicy.Decision d = decide(govMixedAtRest(false));
        assertFalse(d.lightInk());
        assertEquals("admit", d.reason());
        assertEquals(10 / 14f, d.light().severeShare(), 1e-4f);
        assertEquals(4 / 14f, d.dark().severeShare(), 1e-4f);
    }


    // ---- PR240: stability between openings over an equivalent scene ----

    /**
     * A mid, warm video frame under the shade (TikTok-like): seven cards whose identity body sits
     * around {@code base} (sRGB code), each region twelve cells with a little texture. With
     * {@code noise} (null: none), one opening's perturbations: every card's backdrop moved by up to
     * +-2 L*, the cells under each card re-sampled (geometry: the region shifted by a cell), and a
     * card more or less (stack composition).
     */
    static List<ShadeInkPolicy.Card> midScene(float base, Random noise) {
        int count = 7;
        if (noise != null) count += noise.nextInt(3) - 1;
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            float[] c = new float[12];
            float shift = noise == null ? 0f : (noise.nextFloat() * 4f - 2f);
            int offset = noise == null ? 0 : noise.nextInt(3);
            for (int i = 0; i < 12; i++) {
                float tex = .02f * (float) Math.sin((i + offset + k * 3) * 1.7);
                c[i] = base + .012f * (k - 3) + tex;
            }
            ShadeInkPolicy.Region r = new ShadeInkPolicy.Region(c, null);
            if (shift != 0f) r = ShadeInkPolicy.shifted(r, shift);
            out.add(new ShadeInkPolicy.Card(k + 1, r, r, 1f, true));
        }
        return out;
    }

    @Test public void aMidSceneNeverAdmitsBlackUnderSmallPerturbations() {
        // White around 3:1, luminance, geometry and composition perturbed: never admitted, whatever the
        // count below 3:1. From ~2:1 (ShadeInkPolicy.RESCUE) black, which reads on every card, is.
        for (float base : new float[]{.50f, .55f, .60f}) {
            Random r = new Random(11);
            for (int t = 0; t < 100; t++) {
                List<ShadeInkPolicy.Card> cards = midScene(base, r);
                ShadeInkPolicy.Decision d = decide(cards);
                assertTrue(base + " opening " + t + " " + d.reason(), d.lightInk());
            }
        }
    }

    @Test public void robustnessKeepsRealAdmissionsAndTheApprovedReferences() {
        Random r = new Random(5);
        for (int t = 0; t < 50; t++) {
            float dl = r.nextFloat() * 4f - 2f;
            List<ShadeInkPolicy.Card> gov = new ArrayList<>(ShadeInkPolicy.perturbed(govMixedAtRest(false), dl));
            if (r.nextBoolean()) gov.remove(r.nextInt(gov.size()));
            assertFalse("GOV mixed " + t, ShadeInkPolicy.decide(gov, LIGHT, DARK, true, sceneOf(govMixedAtRest(false)).shifted(dl)).lightInk());
            assertTrue("HOME " + t, decide(ShadeInkPolicy.perturbed(home(false), dl)).lightInk());
            assertTrue("SOUND " + t, decide(ShadeInkPolicy.perturbed(soundSplitX(false), dl)).lightInk());
        }
        // A plainly white backdrop: black, robustly.
        List<ShadeInkPolicy.Card> white = new ArrayList<>();
        for (int k = 1; k <= 6; k++) white.add(card(k, .85f, true));
        assertEquals("admit", decide(white).reason());
    }

    @Test public void aMarginalAdmissionNamesTheVariantItDoesNotSurvive() {
        // Exactly 3 of 9 cards practically invisible in white: without one of them, 2 of 8.
        List<ShadeInkPolicy.Card> cards = new ArrayList<>();
        for (int k = 1; k <= 3; k++) cards.add(card(k, .9f, true));
        for (int k = 4; k <= 9; k++) cards.add(card(k, .3f, true));
        assertEquals("black reads on all nine", "rescue", ShadeInkPolicy.decide(cards, LIGHT, DARK, true, scene(.9f)).reason());
        cards.set(8, card(9, .004f, true));
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(cards, LIGHT, DARK, true, scene(.9f));
        assertTrue(d.lightInk());
        assertTrue(d.reason(), d.reason().startsWith("native:notRobust(without:"));
    }

    @Test public void perturbationMovesLightnessByTheGivenLstar() {
        ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(.5f);
        float l0 = ShadeBackdropBaseline.lstar(RegionalTone.srgbToLinear(.5f));
        float l1 = ShadeBackdropBaseline.lstar(RegionalTone.srgbToLinear(ShadeInkPolicy.shifted(r, 4f).codes()[0]));
        assertEquals(4f, l1 - l0, .05f);
    }

    // ---- PR240 R3: adversarial scenes ----

    static float lumaCode(float r, float g, float b) {
        float y = .2126f * RegionalTone.srgbToLinear(r) + .7152f * RegionalTone.srgbToLinear(g) + .0722f * RegionalTone.srgbToLinear(b);
        return RegionalTone.linearToSrgb(y);
    }

    @Test public void twoUniformSaturatedScenesAreJudgedByLuminanceNotChroma() {
        // A luminous yellow (Y ~0.79) makes white practically invisible: black. A deep blue (Y ~0.1):
        // white. Saturation is no veto either way.
        float yellow = lumaCode(1f, .9f, 0f), blue = lumaCode(0f, .2f, 1f);
        List<ShadeInkPolicy.Card> y = new ArrayList<>(), b = new ArrayList<>();
        for (int k = 1; k <= 6; k++) { y.add(codeCard(k, yellow, true)); b.add(codeCard(k, blue, true)); }
        assertFalse(ShadeInkPolicy.decide(y, LIGHT, DARK, true, scene(yellow)).lightInk());
        assertTrue(ShadeInkPolicy.decide(b, LIGHT, DARK, true, scene(blue)).lightInk());
    }

    @Test public void blackNeedsAPredominantlyLightViewport() {
        // GOV-like cards (four of six on a white page); the viewport's white area grows cell by cell.
        List<ShadeInkPolicy.Card> cards = new ArrayList<>();
        for (int k = 1; k <= 4; k++) cards.add(card(k, .85f, true));
        for (int k = 5; k <= 6; k++) cards.add(card(k, .03f, true));
        int cells = ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS;
        for (int white = 0; white <= cells; white++) {
            float[] l = new float[cells];
            for (int i = 0; i < cells; i++) l[i] = i < white ? 97f : 25f;
            boolean light = ShadeInkPolicy.decide(cards, LIGHT, DARK, true, new ShadeInkPolicy.Scene(l)).lightInk();
            assertEquals(white + "/" + cells, white < cells * ShadeInkPolicy.SCENE_SHARE, light);
        }
    }

    @Test public void longStacksDecideLikeShortOnes() {
        List<ShadeInkPolicy.Card> gov = new ArrayList<>(), video = new ArrayList<>();
        for (int k = 1; k <= 24; k++) {
            gov.add(card(k, k % 3 == 0 ? .03f : .85f, true));
            video.add(codeCard(k, .55f + .1f * (float) Math.sin(k), true));
        }
        ShadeInkPolicy.Decision g = decide(gov);
        assertFalse(g.reason(), g.lightInk());
        assertTrue(decide(video).lightInk());
        // Beyond the leave-one-out cap the first variants are checked; the decision is unchanged.
        List<ShadeInkPolicy.Card> longer = new ArrayList<>(gov);
        for (int k = 25; k <= 40; k++) longer.add(card(k, .85f, true));
        assertFalse(decide(longer).lightInk());
    }
}
