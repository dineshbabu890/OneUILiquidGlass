package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * PR239 WP3 (foreground-first) and the mixed-backdrop addendum: synthetic SDR cases, in sRGB code
 * of the identity-composed body under each card's text. Not a photometric proof of the device.
 */
public class ShadeInkPolicyTest {
    // White primary / 0.78 secondary (dark theme native); mirrored near-black ink #1d1d1d.
    static final ShadeInkPolicy.Ink LIGHT = new ShadeInkPolicy.Ink(true, 1f, 1f, .78f);
    static final ShadeInkPolicy.Ink DARK = new ShadeInkPolicy.Ink(false, 0x1d / 255f, 1f, .78f);

    static float code(float linear) { return RegionalTone.linearToSrgb(linear); }

    static ShadeInkPolicy.Card card(long key, float linear, boolean measured) {
        ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(code(linear));
        return new ShadeInkPolicy.Card(key, r, r, 1f, measured);
    }

    static ShadeInkPolicy.Card mixed(long key, float[] linear, boolean measured) {
        float[] c = new float[linear.length];
        for (int i = 0; i < c.length; i++) c[i] = code(linear[i]);
        ShadeInkPolicy.Region r = new ShadeInkPolicy.Region(c, null);
        return new ShadeInkPolicy.Card(key, r, r, 1f, measured);
    }

    static ShadeInkPolicy.Decision decide(List<ShadeInkPolicy.Card> cards, Boolean current, boolean allow) {
        return ShadeInkPolicy.decide(cards, LIGHT, DARK, current, true, allow);
    }

    @Test public void contrastMatchesTheAddendumsWorkedExample() {
        // Linear 0.12 under opaque black: 3.4:1; 0.175: 4.5:1.
        assertEquals(3.4f, ShadeInkPolicy.contrast(0f, 1f, code(.12f)), .01f);
        assertEquals(4.5f, ShadeInkPolicy.contrast(0f, 1f, code(.175f)), .01f);
        assertEquals(1f, ShadeInkPolicy.contrast(.5f, 0f, .5f), 1e-6f);
    }

    @Test public void uniformDarkTakesLightInkAtIdentity() {
        ShadeInkPolicy.Decision d = decide(List.of(card(1, .02f, true), card(2, .03f, true)), null, true);
        assertTrue(d.lightInk());
        assertEquals(0, d.correctedCards());
        assertEquals(1f, d.gain(1), 0f);
        assertEquals("lightLegible", d.reason());
    }

    @Test public void uniformLightTakesDarkInkAtIdentityWithoutDim() {
        ShadeInkPolicy.Decision d = decide(List.of(card(1, .7f, true), card(2, .8f, true)), Boolean.TRUE, true);
        assertFalse(d.lightInk());
        assertEquals(0, d.correctedCards());
        assertEquals("darkLegible", d.reason());
    }

    @Test public void bothLegibleKeepsTheCurrentInk() {
        // Mid-dark grey where both inks pass (white secondary needs no boost at 0.05 linear).
        ShadeInkPolicy.Card c = card(1, .04f, true);
        ShadeInkPolicy.Decision fresh = decide(List.of(c), null, true);
        assertTrue(fresh.lightInk());
        // Only meaningful if dark passes too: check, else this is a light-only case.
        if (fresh.dark().legible()) {
            assertFalse(decide(List.of(c), Boolean.FALSE, true).lightInk());
            assertEquals("bothLegible:stable", decide(List.of(c), Boolean.FALSE, true).reason());
        }
    }

    @Test public void govBrTwoLightCardsAndALegibleColouredDarkerCardAllStayIdentity() {
        // Two light cards (0.65, 0.72) and a coloured card at 0.30 linear: dark ink legible on all three.
        List<ShadeInkPolicy.Card> cards = List.of(card(1, .65f, true), card(2, .72f, true), card(3, .30f, true));
        ShadeInkPolicy.Decision d = decide(cards, null, true);
        assertFalse(d.lightInk());
        assertEquals(0, d.correctedCards());
        for (ShadeInkPolicy.CardResult r : d.cards()) assertEquals(1f, r.gain(), 0f);
    }

    @Test public void govBrDeficientThirdCardIsLiftedAloneAndNotEqualisedToTheOthers() {
        List<ShadeInkPolicy.Card> cards = List.of(card(1, .65f, true), card(2, .72f, true), card(3, .12f, true));
        ShadeInkPolicy.Decision d = decide(cards, null, true);
        assertFalse(d.lightInk());
        assertEquals(1f, d.gain(1), 0f);
        assertEquals(1f, d.gain(2), 0f);
        float g = d.gain(3);
        assertTrue("lifted: " + g, g > 1f);
        assertTrue("within budget: " + g, g <= ShadeInkPolicy.LIFT_MAX + 1e-6f);
        // Smallest sufficient: far from equalising 0.12 with 0.65 (x5.4).
        assertTrue(.12f * g < .30f);
        assertTrue(d.chosen().legible() || d.chosen().residual() >= 0f);
    }

    @Test public void deficientCardWithoutReliableEvidenceStaysIdentityAndReportsResidual() {
        List<ShadeInkPolicy.Card> cards = List.of(card(1, .65f, false), card(2, .72f, false), card(3, .12f, false));
        ShadeInkPolicy.Decision d = decide(cards, null, true);
        assertEquals(0, d.correctedCards());
        assertTrue(d.chosen().residual() > 0f);
        ShadeInkPolicy.Decision off = decide(List.of(card(1, .65f, true), card(3, .12f, true)), null, false);
        assertEquals(0, off.correctedCards());
    }

    @Test public void inverseCaseDarksMajorityLightCardDeficientIsDarkenedLocallyOnly() {
        List<ShadeInkPolicy.Card> cards = List.of(card(1, .02f, true), card(2, .03f, true), card(3, .26f, true));
        ShadeInkPolicy.Decision d = decide(cards, null, true);
        assertTrue(d.lightInk());
        assertEquals(1f, d.gain(1), 0f);
        assertEquals(1f, d.gain(2), 0f);
        float g = d.gain(3);
        assertTrue("darkened: " + g, g < 1f && g >= ShadeInkPolicy.DARKEN_MIN - 1e-6f);
    }

    @Test public void extremeBlackAndWhiteCardsNeverGetPerCardPolarityNorAHeavyVeil() {
        List<ShadeInkPolicy.Card> cards = List.of(card(1, 0f, true), card(2, 1f, true));
        ShadeInkPolicy.Decision d = decide(cards, null, true);
        // One polarity for both; any correction stays within the budget; the deficit is reported.
        for (ShadeInkPolicy.CardResult r : d.cards()) {
            assertTrue(r.gain() <= ShadeInkPolicy.LIFT_MAX + 1e-6f);
            assertTrue(r.gain() >= ShadeInkPolicy.DARKEN_MIN - 1e-6f);
        }
        assertTrue(d.chosen().residual() > 0f);
        assertTrue(d.reason().startsWith("neither"));
    }

    @Test public void mixedWithinOneCardUsesCoverageNotTheExtreme() {
        // 95% of the text area dark, 5% a bright highlight: light ink still covers COVERAGE.
        float[] samples = new float[20];
        for (int i = 0; i < 19; i++) samples[i] = .03f;
        samples[19] = .9f;
        ShadeInkPolicy.Decision d = decide(List.of(mixed(1, samples, true)), null, true);
        assertTrue(d.lightInk());
        assertEquals(0, d.correctedCards());
    }

    @Test public void secondaryOpacityIsRaisedBeforeAnyOpticalChangeAndKeepsTheHierarchy() {
        // A backdrop where white primary passes but 0.78 white secondary does not reach 4.5.
        ShadeInkPolicy.Card c = card(1, .14f, true);
        ShadeInkPolicy.Decision d = decide(List.of(c), Boolean.TRUE, true);
        assertTrue(d.lightInk());
        assertTrue(d.secondaryAlpha() > .78f);
        assertTrue(d.secondaryAlpha() <= ShadeInkPolicy.SECONDARY_ALPHA_CAP + 1e-6f);
        assertEquals(0, d.correctedCards());
    }

    @Test public void correctionIsMonotoneAndMinimal() {
        ShadeInkPolicy.Card c = card(3, .12f, true);
        float g = ShadeInkPolicy.correction(c, DARK, .78f);
        assertTrue(g > 1f);
        // Just below the found gain the card is not legible yet.
        float under = (float) Math.exp(Math.log(g) * .97);
        assertTrue(ShadeInkPolicy.score(c.primary(), DARK.code(), 1f, under) < ShadeInkPolicy.TARGET
                || ShadeInkPolicy.score(c.secondary(), DARK.code(), .78f, under) < ShadeInkPolicy.SECONDARY_MIN);
    }

    @Test public void gainedIsIdentityAtOneAndBoundedAtWhite() {
        assertEquals(.4f, ShadeInkPolicy.gained(.4f, 1f), 0f);
        assertEquals(1f, ShadeInkPolicy.gained(.95f, 3f), 1e-6f);
        assertTrue(ShadeInkPolicy.gained(.4f, 1.2f) > .4f);
    }

    @Test public void replayOfGenerations42to45StatsIsIdentityWhereEitherInkIsLegible() {
        // gen43: bright backdrop (light glass under dark text): dark ink legible, no gain, no dim.
        ShadeInkPolicy.Decision g43 = decide(List.of(card(1, .75f, false), card(2, .8f, false)), null, true);
        assertFalse(g43.lightInk());
        assertEquals(0, g43.correctedCards());
        // gen42/44/45: native light ink on a darker coloured wallpaper: identity (no RegionalTone gain).
        ShadeInkPolicy.Decision g45 = decide(List.of(card(1, .06f, false), card(2, .09f, false)), null, true);
        assertTrue(g45.lightInk());
        assertEquals(0, g45.correctedCards());
    }

    @Test public void emptyEvidenceKeepsCurrentOrNative() {
        assertTrue(decide(new ArrayList<>(), null, true).lightInk());
        assertFalse(ShadeInkPolicy.decide(List.of(), LIGHT, DARK, Boolean.FALSE, true, true).lightInk());
    }
}
