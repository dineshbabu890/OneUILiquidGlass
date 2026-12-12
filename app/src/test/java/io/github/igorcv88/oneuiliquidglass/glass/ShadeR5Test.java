package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * PR240 R5: the bidirectional exposure (sf.clear tm:5), its conservative admission for light ink,
 * and the owner handoff of a glass. Scores are the R5 evidence's (EVIDENCIAS_PR240_R5_EXPOSURE,
 * generations 21-27), rebuilt as in {@link ShadeR3ReplayTest#card}. These are unit tests of the Java
 * policy and model; the shader's arithmetic is checked on software EGL (tone_render_check.py), and
 * neither is a measurement on the device.
 */
public class ShadeR5Test {
    static final ShadeInkPolicy.Ink WHITE = ShadeR3ReplayTest.WHITE;
    static final ShadeInkPolicy.Ink BLACK = ShadeR3ReplayTest.BLACK;

    // ---- transport (tm:5) ----

    @Test public void bothDirectionsRoundTripExactlyInFp16AndIdentityIsNoSlot() {
        for (float tl : new float[]{44.1f, 64.06f, 84.07f, 108.1f, 127.05f}) {
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                for (boolean dim : new boolean[]{false, true}) {
                    float v = RegionalTone.expoValue(k, dim);
                    float tr = RegionalTone.encodeRadius5(tl, v);
                    float g = RegionalTone.expoGain(k);
                    assertEquals(dim ? 1f / g : g, RegionalTone.decodeRadius5(tl, tr), 1e-5f);
                    // The direction is floor(TR) - floor(TL): 0 lift, -1 reduction.
                    assertEquals(dim ? -1f : 0f, (float) (Math.floor(tr) - Math.floor(tl)), 0f);
                    // Exact in FP16 below 128 px (1/16 px steps from 64, finer below).
                    assertEquals(0f, tr * 16f - Math.round(tr * 16f), 0f);
                    assertTrue("within one pixel of the radius", Math.abs(tr - tl) < 1f);
                }
            }
            assertEquals(tl, RegionalTone.encodeRadius5(tl, 1f), 0f);
            assertEquals(tl, RegionalTone.encodeRadius5(tl, -1f), 0f);
            assertEquals(tl, RegionalTone.encodeRadius5(tl, Float.NaN), 0f);
            assertEquals("an unslotted TR decodes to identity", 1f, RegionalTone.decodeRadius5(tl, tl), 0f);
            assertEquals("TR above TL is no value", 1f, RegionalTone.decodeRadius5(tl, (float) Math.floor(tl) + 1.5f), 0f);
        }
        assertEquals("small radii never carry a slot", 30f, RegionalTone.encodeRadius5(30f, -3f), 0f);
    }

    @Test public void aTm4CompositorIsNeverSentAReductionAndSlotsKeepTheirDirection() {
        // tm:4 has lifts only: its encoder leaves a reduction as identity (the bridge also refuses it).
        for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++)
            assertEquals(64.06f, RegionalTone.encodeRadius4(64.06f, RegionalTone.expoValue(k, true)), 0f);
        for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
            float d = RegionalTone.expoValue(k, true), l = RegionalTone.expoValue(k, false);
            assertTrue(RegionalTone.isDim(d));
            assertFalse(RegionalTone.isDim(l));
            assertEquals(k, RegionalTone.expoSlot(d));
            assertEquals(d, RegionalTone.expoQuantize(d * 1.01f), 0f);
            assertEquals("D" + k, RegionalTone.expoName(d));
            assertEquals("L" + k, RegionalTone.expoName(l));
        }
        assertEquals(1f, RegionalTone.expoQuantize(-1f), 0f);
        assertEquals("-", RegionalTone.expoName(1f));
    }

    @Test public void theReductionIsAPlainMultiplyChromaticityExact() {
        float[][] colours = {{.9f, .85f, .8f}, {1f, 1f, 1f}, {.6f, .2f, .05f}, {0f, 0f, 0f}};
        for (float[] c : colours) {
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                float g = 1f / RegionalTone.expoGain(k);
                float[] o = RegionalTone.expoRgb(c, g);
                for (int i = 0; i < 3; i++) assertEquals(c[i] * g, o[i], 0f);
            }
        }
        // Monotonic: a stronger reduction is never lighter.
        for (int i = 0; i <= 255; i += 5) {
            float prev = i / 255f;
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                float o = RegionalTone.expoCode(i / 255f, 1f / RegionalTone.expoGain(k));
                assertTrue(o <= prev + 1e-6f);
                prev = o;
            }
        }
    }

    // ---- policy: the reduction's admission ----

    /** gen24/gen26 light children under white ink: L 1.00 (invisible), 1.36 (practically invisible). */
    @Test public void whiteOverNearWhiteCardsTakeTheSmallestReductionThatReachesTheFloor() {
        for (float white : new float[]{1.00f, 1.10f, 1.25f}) {
            ShadeInkPolicy.Card c = ShadeR3ReplayTest.card(1, white, 20f);
            float g = ShadeInkPolicy.correction(c, WHITE, .78f, false, true, true);
            assertTrue("L" + white + " takes a reduction", RegionalTone.isDim(g));
            assertEquals("dim", ShadeInkPolicy.correctionReason(c, WHITE, .78f, false, true, true));
            assertTrue(ShadeInkPolicy.at(c, WHITE, .78f, g).main() >= ShadeInkPolicy.CORRECTION_ACCEPT);
            int k = RegionalTone.expoSlot(g);
            if (k > 0) assertTrue("the next weaker slot does not reach it",
                    ShadeInkPolicy.at(c, WHITE, .78f, RegionalTone.expoValue(k - 1, true)).main() < ShadeInkPolicy.CORRECTION_ACCEPT);
            // White text at 3:1 needs a backdrop Y <= 0.30 (the addendum's illustration).
            float yb = RegionalTone.srgbToLinear(ShadeInkPolicy.gained(c.primary().code[1], g));
            assertTrue("backdrop after the reduction " + yb, yb <= .30f + 1e-3f);
        }
    }

    @Test public void aMildDeficitOrAnApprovedIdentityIsNeverReduced() {
        // HOME gen27 (4.65 / 3.83 / 3.04 / 2.61, children 2.18-2.72) and gen26 688ac23 (2.48): identity.
        for (float white : new float[]{4.65f, 3.83f, 3.04f, 2.61f, 2.72f, 2.48f, 2.18f, 1.6f}) {
            ShadeInkPolicy.Card c = ShadeR3ReplayTest.card(1, white, 20f / white);
            assertEquals("L" + white, 1f, ShadeInkPolicy.correction(c, WHITE, .78f, false, true, true), 0f);
            String why = ShadeInkPolicy.correctionReason(c, WHITE, .78f, false, true, true);
            assertTrue(why, white >= ShadeInkPolicy.CORRECTION_ELIGIBLE ? "legible".equals(why) : "mild:dim".equals(why));
        }
    }

    @Test public void theReductionNeedsRobustEvidenceAndTm5() {
        // White over a backdrop that is light only in part (its darker samples already read 7:1): a
        // reduction would darken text that reads, so it is not admitted.
        ShadeInkPolicy.Card edge = ShadeR3ReplayTest.card(1, 1.0f, 3f);
        assertTrue(ShadeInkPolicy.at(edge, WHITE, .78f, 1f).main() <= ShadeInkPolicy.CATASTROPHIC);
        assertEquals(1f, ShadeInkPolicy.correction(edge, WHITE, .78f, false, true, true), 0f);
        assertEquals("notRobust:dim", ShadeInkPolicy.correctionReason(edge, WHITE, .78f, false, true, true));
        ShadeInkPolicy.Card white = ShadeR3ReplayTest.card(2, 1.00f, 20f);
        assertEquals("tm:4: no reduction", 1f, ShadeInkPolicy.correction(white, WHITE, .78f, false, true, false), 0f);
        assertEquals("noDarken", ShadeInkPolicy.correctionReason(white, WHITE, .78f, false, true, false));
        ShadeInkPolicy.Card unmeasured = new ShadeInkPolicy.Card(3, white.primary(), white.secondary(), 1f, false);
        assertEquals(1f, ShadeInkPolicy.correction(unmeasured, WHITE, .78f, false, true, true), 0f);
    }

    @Test public void aReductionNoSlotReachesIsDeclaredUnreachable() {
        // Faint white text (opacity .3) over white: even the strongest reduction leaves it below 3:1.
        ShadeInkPolicy.Ink faint = new ShadeInkPolicy.Ink(true, 1f, .3f, 1f, .3f, .3f);
        ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(1f);
        ShadeInkPolicy.Card c = new ShadeInkPolicy.Card(1, r, r, 1f, true);
        assertEquals(1f, ShadeInkPolicy.correction(c, faint, .3f, false, true, true), 0f);
        assertEquals("unreachable:dim", ShadeInkPolicy.correctionReason(c, faint, .3f, false, true, true));
    }

    @Test public void inAMixedWhiteStackOnlyTheIncompatibleLightCardsAreReduced() {
        // gen26-like: dark cards that read well in white, light children at L 1.00 / 1.00 / 1.36.
        float[][] ld = {{9.5f, 2.1f}, {7.2f, 2.8f}, {2.48f, 8f}, {1.00f, 20f}, {1.00f, 20f}, {1.36f, 15f}};
        List<ShadeInkPolicy.Card> cards = ShadeR3ReplayTest.cards(ld);
        ShadeInkPolicy.Decision d = ShadeInkPolicy.applied(cards, WHITE, .78f);
        d = ShadeInkPolicy.withCorrections(d, cards, WHITE, false, true, true);
        for (int i = 0; i < cards.size(); i++) {
            float g = d.cards().get(i).gain();
            if (ld[i][0] <= ShadeInkPolicy.CATASTROPHIC) assertTrue("L" + ld[i][0] + " reduced", RegionalTone.isDim(g));
            else assertEquals("L" + ld[i][0] + " untouched", 1f, g, 0f);
        }
        // The polarity is the stack's, never per card: the decision stays white.
        assertTrue(d.lightInk());
    }

    @Test public void darkInkOverDarkCardsStillTakesALift() {
        ShadeInkPolicy.Card c = ShadeR3ReplayTest.card(1, 6.83f, 1.25f);
        float g = ShadeInkPolicy.correction(c, BLACK, .78f, false, true, true);
        assertTrue(RegionalTone.isExpo(g) && !RegionalTone.isDim(g));
        assertEquals("expo", ShadeInkPolicy.correctionReason(c, BLACK, .78f, false, true, true));
    }

    @Test public void theStatePlansAReductionEarlyOnlyWithTm5() {
        ShadeInkPolicy.Card c = ShadeR3ReplayTest.card(7, 1.00f, 20f);
        ShadeInkState s = new ShadeInkState();
        s.setExpoAvailable(true);
        s.planEarly(c, WHITE, false, 100);
        assertFalse("tm:4: nothing to plan", s.decided(7));
        s.setDimAvailable(true);
        s.planEarly(c, WHITE, false, 100);
        assertTrue(s.decided(7));
        assertTrue(RegionalTone.isDim(s.target(7)));
        assertEquals("drawn from its first frame", s.target(7), s.gain(7, 100), 0f);
    }

    // ---- handoff of a glass between owners ----

    static final float X985 = RegionalTone.expoValue(10, false), X368 = RegionalTone.expoValue(6, false);

    /** gen21 22e7e7a: inherited x9.85 as a group, expanded at 1264, its own plan the same x9.85. */
    @Test public void sameTargetAfterExpansionNeverResetsNorRamps() {
        ShadeInkHandoff h = new ShadeInkHandoff();
        long group = 0x1, child = 0x2;
        for (long t = 254; t < 1264; t += 16) assertEquals(X985, h.draw(group, true, X985, X985, t), 0f);
        // Expanded: the child's own plan is not ready yet (R4 drew 1 here).
        for (long t = 1264; t < 1375; t += 16) assertEquals("held", X985, h.draw(child, false, 1f, 1f, t), 0f);
        // The plan lands with the same slot: taken at once, no ramp.
        assertEquals(X985, h.draw(child, true, X985, X985, 1375), 0f);
        assertEquals("sameTarget", h.note());
        assertFalse(h.busy());
    }

    /** gen23: inherited x3.68, the child's own plan differs: one move from the inherited value, never via 1. */
    @Test public void aDifferentTargetMovesFromTheInheritedValueNotFromIdentity() {
        ShadeInkHandoff h = new ShadeInkHandoff();
        float own = RegionalTone.expoValue(2, false);
        h.draw(1, true, X368, X368, 100);
        assertEquals(X368, h.draw(2, false, 1f, 1f, 764), 0f);
        float prev = X368;
        for (long t = 800; t <= 800 + ShadeInkState.LATE_MS + 16; t += 8) {
            float v = h.draw(2, true, own, own, t);
            assertTrue("an exposure throughout", RegionalTone.isExpo(v));
            assertTrue("monotone towards the plan", -v <= -prev + 1e-6f && -v >= -own - 1e-6f);
            prev = v;
        }
        assertEquals(own, prev, 0f);
        assertEquals("transferred", h.note());
    }

    @Test public void aHeldValueNeverOutlivesItsBoundOrAnIdentityPlan() {
        ShadeInkHandoff h = new ShadeInkHandoff();
        h.draw(1, true, X368, X368, 0);
        assertEquals(X368, h.draw(2, false, 1f, 1f, 10), 0f);
        assertEquals(X368, h.draw(2, false, 1f, 1f, 10 + ShadeInkHandoff.HOLD_MS - 1), 0f);
        h.draw(2, false, 1f, 1f, 10 + ShadeInkHandoff.HOLD_MS);
        assertEquals("holdExpired", h.note());
        assertEquals(1f, h.draw(2, false, 1f, 1f, 10 + ShadeInkHandoff.HOLD_MS + ShadeInkState.LATE_MS + 1), 0f);
        // A plan of identity releases at once into the ease (gen22's collapse into an identity group).
        ShadeInkHandoff c = new ShadeInkHandoff();
        c.draw(5, true, X368, X368, 0);
        c.draw(6, true, 1f, 1f, 2526);
        assertEquals("released", c.note());
        assertEquals(1f, c.draw(6, true, 1f, 1f, 2526 + ShadeInkState.LATE_MS + 1), 0f);
    }

    @Test public void aGlassThatDrewIdentityHoldsNothingAndResetClearsEverything() {
        ShadeInkHandoff h = new ShadeInkHandoff();
        h.draw(1, true, 1f, 1f, 0);
        assertEquals("no speculative value", 1f, h.draw(2, false, 1f, 1f, 5), 0f);
        assertEquals("switched", h.note());
        h.draw(2, true, X368, X368, 10);
        h.reset();
        assertEquals(1f, h.draw(3, false, 1f, 1f, 20), 0f);
        assertNotEquals("held", h.note());
    }

    @Test public void aLiftAndAReductionOfTheSameSlotAreNotTheSameTarget() {
        assertTrue(ShadeInkHandoff.same(X368, RegionalTone.expoValue(6, false)));
        assertFalse(ShadeInkHandoff.same(X368, RegionalTone.expoValue(6, true)));
        assertTrue(ShadeInkHandoff.same(1f, 1f));
    }
}
