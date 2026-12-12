package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.junit.Test;

/**
 * PR240 R4 A/B (R5: tm:5, luminance/chroma decoupled lift): the whole-card exposure that replaces R3's body-masked toe. The
 * operator and its exact compositor mirror, the versioned transport, and the policy's choice of the
 * smallest slot that brings a dark-ink card's main text to the 3:1 operating floor. Pixel-level
 * behaviour of the shader itself (whole card, edge, alpha, outside, rim order) is checked by
 * sfhook/tools/tone_render_check.py on headless EGL; these tests pin the Java model it is compared to.
 */
public class ShadeExpoTest {
    static final ShadeInkPolicy.Ink WHITE = ShadeR3ReplayTest.WHITE;
    static final ShadeInkPolicy.Ink BLACK = ShadeR3ReplayTest.BLACK;

    // ---- the slots ----

    @Test public void fieldIsExplicitAndBackwardNeutral() {
        assertTrue(Tuning.compiledField("o:30,tm:6"));
        assertTrue(Tuning.compiledShadeTonemapBidi("tm:6"));
        assertTrue(Tuning.compiledShadeTonemapExpo("tm:6"));
        for (String old : new String[]{null, "tm:5", "tm:60", "tm:4"}) assertFalse(Tuning.compiledField(old));
        for (float command : new float[]{RegionalTone.FIELD_LIFT, RegionalTone.FIELD_DIM}) {
            assertEquals(64.06f, RegionalTone.encodeField(64.06f, command, false), 0f);
            assertEquals(40f, RegionalTone.encodeField(40f, command, true), 0f);
            assertEquals(command == RegionalTone.FIELD_DIM ? 65.3125f : 65.25f,
                    RegionalTone.encodeField(64.06f, command, true), 0f);
        }
    }

    @Test public void elevenIncreasingSlotsFromX107ToX985() {
        assertEquals(11, RegionalTone.EXPO_SLOTS);
        assertEquals(1.072f, RegionalTone.expoGain(0), 1e-3f);
        assertEquals(9.85f, RegionalTone.expoGain(10), 1e-2f);
        for (int k = 1; k < RegionalTone.EXPO_SLOTS; k++) {
            assertTrue(RegionalTone.expoGain(k) > RegionalTone.expoGain(k - 1));
            assertEquals(k, RegionalTone.expoSlot(RegionalTone.expoGain(k)));
            assertEquals("-gain is the transport form", k, RegionalTone.expoSlot(-RegionalTone.expoGain(k)));
        }
    }

    // ---- the operator (oulg_regional_expo mirror) ----

    @Test public void identityWhenNotSelectedIsExact() {
        float[][] colours = {{0f, 0f, 0f}, {.01f, .02f, .03f}, {.5f, .2f, .9f}, {1f, 1f, 1f}};
        for (float[] c : colours) {
            assertTrue(java.util.Arrays.equals(c, RegionalTone.expoRgb(c, 1f)));
            // R5 (tm:5): a gain below 1 is the exposure reduction, a plain multiply.
            float[] d = RegionalTone.expoRgb(c, .5f);
            for (int i = 0; i < 3; i++) assertEquals(c[i] * .5f, d[i], 0f);
        }
        for (float code = 0f; code <= 1f; code += 1f / 255f)
            assertEquals(code, RegionalTone.expoCode(code, 1f), 1e-6f);
    }

    @Test public void monotonicInTheInputAndInTheSlotAndNeverAboveWhite() {
        for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
            float g = RegionalTone.expoGain(k);
            float prev = -1f;
            for (int i = 0; i <= 255; i++) {
                float o = RegionalTone.expoCode(i / 255f, g);
                assertTrue("monotonic in the input, slot " + k, o >= prev - 1e-6f);
                assertTrue("never darker than the input", o >= i / 255f - 1e-6f);
                assertTrue("never above white", o <= 1f);
                if (i == 255) assertEquals("white stays white", 1f, o, 1e-5f);
                prev = o;
            }
        }
        for (int i = 0; i <= 255; i += 5) {
            float prev = i / 255f;
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                float o = RegionalTone.expoCode(i / 255f, RegionalTone.expoGain(k));
                assertTrue("monotonic in the slot", o >= prev - 1e-6f);
                prev = o;
            }
        }
    }

    @Test public void liftKeepsHueAndLuminanceAndOnlyReducesChroma() {
        // PR240 R5: luminance and chroma decoupled. The luminance is R4's exposure of Y (capped where the
        // gamut could not keep half the chroma), exactly; the chroma relative to it only shrinks, the
        // channel order (hue) never turns, nothing leaves [0, 1].
        float[][] colours = {{.010f, .020f, .080f}, {.060f, .008f, .006f}, {.02f, .05f, .2f}, {.3f, .01f, .3f},
                {.305f, .262f, .007f}, {.021f, .262f, .031f}};
        for (float[] c : colours) {
            float y0 = RegionalTone.luminance(RegionalTone.W709, c[0], c[1], c[2]);
            float p0 = purity(c);
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                float g = RegionalTone.expoGain(k);
                float[] o = RegionalTone.expoRgb(c, g);
                float y = RegionalTone.luminance(RegionalTone.W709, o[0], o[1], o[2]);
                float[] n = RegionalTone.expoRgb(new float[]{y0, y0, y0}, g);
                assertTrue("never darker", y >= y0 - 1e-6f);
                assertTrue("never lighter than the neutral of the same Y", y <= n[1] + 1e-5f);
                assertTrue("chroma only shrinks", purity(o) <= p0 + 1e-4f);
                assertTrue("at least half the chroma is kept", purity(o) >= .5f * p0 - 1e-3f);
                assertTrue(o[2] >= o[1] == c[2] >= c[1]);
                assertTrue(o[0] >= o[1] == c[0] >= c[1]);
                for (float v : o) assertTrue(v >= -1e-6f && v <= 1f + 1e-6f);
            }
        }
    }

    @Test public void aNeutralLiftIsExactlyR4sExposure() {
        for (int i = 0; i <= 255; i += 3) {
            float y = RegionalTone.srgbToLinear(i / 255f);
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                float g = RegionalTone.expoGain(k);
                float e = y * g;
                float q = Math.max(1f - e / .1f, 0f);
                e += RegionalTone.expoLift(g) * q * q;
                float want = e <= RegionalTone.EXPO_SHOULDER ? e : Math.max(RegionalTone.shoulder(e), y);
                float[] o = RegionalTone.expoRgb(new float[]{y, y, y}, g);
                for (float v : o) assertEquals(want, v, 1e-6f);
            }
        }
    }

    /** Chroma relative to luminance: |rgb - Y| / Y. */
    static float purity(float[] c) {
        float y = RegionalTone.luminance(RegionalTone.W709, c[0], c[1], c[2]);
        double d = 0;
        for (float v : c) d += (v - y) * (v - y);
        return (float) (Math.sqrt(d) / Math.max(y, 1e-6f));
    }

    @Test public void theShoulderIsC1AtItsStartAndApproachesOne() {
        float h = 1e-4f, s0 = RegionalTone.EXPO_SHOULDER;
        assertEquals(s0, RegionalTone.shoulder(s0), 0f);
        assertEquals(1f, (RegionalTone.shoulder(s0 + h) - RegionalTone.shoulder(s0)) / h, 1e-2f);
        assertTrue(RegionalTone.shoulder(50f) <= 1f);
        assertTrue(RegionalTone.shoulder(2f) > RegionalTone.shoulder(1.5f));
    }

    @Test public void p3NegativeChannelsAndExtendedRangeAreBounded() {
        // A P3 colour in linear BT.709 has a negative channel: clamped to 0 before the exposure (the
        // compositor's sRGB decode of an 8-bit/fp16 SDR body cannot produce one; this is the Java bound).
        float[] o = RegionalTone.expoRgb(new float[]{-.02f, .02f, 0f}, RegionalTone.expoGain(6));
        for (float v : o) assertTrue(Float.isFinite(v) && v >= 0f && v <= 1f);
        // Extended range (HDR, > 1): the luminance is never darkened (bounded below by the input's Y),
        // no channel is expanded beyond the input's own peak; the compositor clamps the body to [0, 1]
        // before the operator (a stated limit: no HDR headroom is added on a corrected card).
        // Uncorrected cards are bit-identical.
        float[] hdr = {1.6f, 1.2f, 1.1f};
        float[] e = RegionalTone.expoRgb(hdr, RegionalTone.expoGain(0));
        float yIn = RegionalTone.luminance(RegionalTone.W709, hdr[0], hdr[1], hdr[2]);
        assertTrue(RegionalTone.luminance(RegionalTone.W709, e[0], e[1], e[2]) >= yIn - 1e-5f);
        for (int i = 0; i < 3; i++) assertTrue(Float.isFinite(e[i]) && e[i] >= 0f && e[i] <= 1.6f * 1.0001f);
        assertTrue(java.util.Arrays.equals(hdr, RegionalTone.expoRgb(hdr, 1f)));
    }

    @Test public void theJavaModelUsesTheCompositorsConstants() throws Exception {
        Path p = Paths.get("../sfhook/refract.h");
        if (!Files.exists(p)) p = Paths.get("sfhook/refract.h");
        String h = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        assertTrue(h.contains("#define OULG_EXPO_A \"0.1\""));
        assertTrue(h.contains("#define OULG_EXPO_B \"0.022\""));
        assertTrue(h.contains("#define OULG_TONEMAP_PROTOCOL 6"));
        assertTrue(h.contains("if (g == 1.0 || c.a < 1e-3) return c;"));
        assertTrue(h.contains("if (g < 1.0) return vec4(oulg_lin_to_srgb(src * g) * c.a, c.a);"));
        assertTrue(h.contains("ye += min(0.03, 0.0035 * (g - 1.0)) * q * q;"));
        assertTrue(h.contains("mediump float q = max(1.0 - ye / 0.1, 0.0);"));
        assertTrue(h.contains("mediump float yp = ye <= 0.8 ? ye : max(0.8 + 0.2 * (1.0 - exp((0.8 - ye) / 0.2)), y);"));
        assertTrue(h.contains("yp = min(yp, max(cap / (1.0 + 0.5 * max(mx / max(y, 1e-5) - 1.0, 0.0)), y));"));
        assertTrue(h.contains("mediump float k = clamp(1.0 - log2(g) * (0.05 + 0.07 * sat), 0.5, 1.0);"));
        assertTrue(h.contains("voulg_rgain = oulg_gok && oulg_rdir < 0.5 ? exp2(oulg_rdir < -0.5 ? -oulg_rl2 : oulg_rl2) : 1.0;"));
        assertEquals(.05f, RegionalTone.CHROMA_BASE, 0f);
        assertEquals(.07f, RegionalTone.CHROMA_SAT, 0f);
        assertEquals(.5f, RegionalTone.CHROMA_MIN, 0f);
        assertTrue("whole card: no body mask on the tone", h.contains("c = oulg_regional_expo(c, oulg_rgain);"));
        assertFalse(h.contains("oulg_regional_toe"));
        assertFalse("the R4 max-channel shoulder is gone", h.contains("if (m > 0.8) lin *="));
        assertEquals(.03f, RegionalTone.EXPO_LIFT_MAX, 0f);
        assertEquals(.0035f, RegionalTone.EXPO_LIFT_PER_GAIN, 0f);
        assertEquals(.1f, RegionalTone.EXPO_LIFT_KNEE, 0f);
        assertEquals(.8f, RegionalTone.EXPO_SHOULDER, 0f);
    }

    // ---- transport ----

    @Test public void everySlotRoundTripsThroughTheRadiusAndIdentityLeavesItUntouched() {
        for (float base : new float[]{44.25f, 64.06f, 84.07f, 108f}) {
            for (int k = 0; k < RegionalTone.EXPO_SLOTS; k++) {
                float g = RegionalTone.expoGain(k);
                float r = RegionalTone.encodeRadius4(base, -g);
                assertTrue("within 0.75 px of the radius", Math.abs(r - base) <= .75f);
                assertEquals(g, RegionalTone.decodeRadius4(r), 1e-5f);
                assertEquals("the sign is transport only", r, RegionalTone.encodeRadius4(base, g), 0f);
            }
            assertEquals(base, RegionalTone.encodeRadius4(base, 1f), 0f);
            assertEquals(base, RegionalTone.encodeRadius4(base, Float.NaN), 0f);
        }
        assertEquals("small radii never carry a slot", 30f, RegionalTone.encodeRadius4(30f, -3f), 0f);
        assertEquals(1f, RegionalTone.decodeRadius4(30.5f), 0f);
    }

    @Test public void theCapabilityIsVersionedAndNeverReadAsTm2OrTm3() {
        assertTrue(Tuning.compiledShadeTonemapExpo("o:30,st:1,qsst:1,tm:4"));
        assertFalse("tm:4 has no reduction", Tuning.compiledShadeTonemapBidi("o:30,st:1,qsst:1,tm:4"));
        assertTrue(Tuning.compiledShadeTonemapExpo("o:30,st:1,qsst:1,tm:5"));
        assertTrue(Tuning.compiledShadeTonemapBidi("o:30,st:1,qsst:1,tm:5"));
        assertFalse(Tuning.compiledShadeTonemapFine("o:30,tm:5"));
        assertTrue(Tuning.compiledShadeTonemap("o:30,tm:5"));
        for (String old : new String[]{"o:30,tm:4", "tm:50", "tm:2", null})
            assertFalse(String.valueOf(old), Tuning.compiledShadeTonemapBidi(old));
        assertFalse(Tuning.compiledShadeTonemapFine("o:30,st:1,qsst:1,tm:4"));
        assertTrue(Tuning.compiledShadeTonemap("o:30,tm:4"));
        for (String old : new String[]{"o:30,tm:1", "o:30,tm:2", "o:30,tm:3", "tm:40", null})
            assertFalse(String.valueOf(old), Tuning.compiledShadeTonemapExpo(old));
        assertTrue("an R3 compositor keeps the tm:2 gain path", Tuning.compiledShadeTonemapFine("o:30,tm:3"));
    }

    // ---- policy: the smallest sufficient slot ----

    /** GOV g15/g16's dark cards (white score, black score at decision and at rest), the R3 fixtures. */
    static final float[][] GOV_DARK = {{6.83f, 1.34f}, {5.01f, 1.64f}, {4.97f, 1.28f}, {10.52f, 1.31f},
            {2.49f, 1.99f}, {6.73f, 1.23f}, {12.83f, 1.22f}, {3.31f, 2.40f}};

    @Test public void govDarkCardsTakeTheSmallestSlotThatReachesTheFloor() {
        for (float[] ld : GOV_DARK) {
            ShadeInkPolicy.Card c = ShadeR3ReplayTest.card(1, ld[0], ld[1]);
            String name = "L" + ld[0] + "/D" + ld[1];
            float g = ShadeInkPolicy.correction(c, BLACK, .78f, false, true);
            assertTrue(name + " takes an exposure", RegionalTone.isExpo(g));
            assertEquals("expo", ShadeInkPolicy.correctionReason(c, BLACK, .78f, false, true));
            assertTrue(name + " reaches 3:1", ShadeInkPolicy.at(c, BLACK, .78f, g).main() >= ShadeInkPolicy.CORRECTION_ACCEPT);
            int k = RegionalTone.expoSlot(g);
            if (k > 0) assertTrue(name + " the next weaker slot does not",
                    ShadeInkPolicy.at(c, BLACK, .78f, -RegionalTone.expoGain(k - 1)).main() < ShadeInkPolicy.CORRECTION_ACCEPT);
        }
    }

    @Test public void neverOfferedToLightInkLegibleCardsOrUnmeasuredPlaces() {
        ShadeInkPolicy.Card dark = ShadeR3ReplayTest.card(1, 4.97f, 1.28f);
        assertEquals(1f, ShadeInkPolicy.correction(dark, WHITE, .78f, false, true), 0f);
        ShadeInkPolicy.Card legible = ShadeR3ReplayTest.card(2, 1.0f, 17f);
        assertEquals(1f, ShadeInkPolicy.correction(legible, BLACK, .78f, false, true), 0f);
        ShadeInkPolicy.Card rest = new ShadeInkPolicy.Card(dark.key(), dark.primary(), dark.secondary(), 1f, false);
        assertEquals("notMeasured", ShadeInkPolicy.correctionReason(rest, BLACK, .78f, false, true));
        assertEquals(1f, ShadeInkPolicy.correction(rest, BLACK, .78f, false, true), 0f);
    }

    @Test public void aCardNoSlotMakesReadableKeepsIdentityAndSaysSo() {
        ShadeInkPolicy.Ink faint = new ShadeInkPolicy.Ink(false, 0f, .35f, 0f, .3f, .3f);
        ShadeInkPolicy.Region r = ShadeInkPolicy.Region.uniform(0f);
        ShadeInkPolicy.Card c = new ShadeInkPolicy.Card(1, r, r, 1f, true);
        assertEquals(1f, ShadeInkPolicy.correction(c, faint, .3f, false, true), 0f);
        assertEquals("unreachable:expo", ShadeInkPolicy.correctionReason(c, faint, .3f, false, true));
    }

    @Test public void onlyTheDarkCardsOfAMixedGovStackAreTreated() {
        for (int ci : new int[]{7, 8}) { // g15, g16
            ShadeR3ReplayTest.Case gov = ShadeR3ReplayTest.CASES[ci];
            List<ShadeInkPolicy.Card> cards = ShadeR3ReplayTest.cards(gov.decision());
            ShadeInkPolicy.Decision d = ShadeInkPolicy.applied(cards, BLACK, .78f);
            d = ShadeInkPolicy.withCorrections(d, cards, BLACK, false, true);
            for (int i = 0; i < cards.size(); i++) {
                float black = gov.decision()[i][1];
                float g = d.cards().get(i).gain();
                if (black >= ShadeInkPolicy.CORRECTION_ELIGIBLE) assertEquals(gov.name() + " light card untouched", 1f, g, 0f);
                else assertTrue(gov.name() + " dark card exposed", RegionalTone.isExpo(g));
            }
        }
    }

    @Test public void theCorrectedDarkCardIsHarmonisedTowardsTheLightCardsNotWhitened() {
        // The exposure targets the operating floor, not the light cards' level: a GOV dark card's backdrop
        // after its slot stays darker than a light card's (no milky plate), yet black reaches 3:1.
        ShadeInkPolicy.Card dark = ShadeR3ReplayTest.card(1, 6.83f, 1.34f);
        float g = ShadeInkPolicy.correction(dark, BLACK, .78f, false, true);
        float exposed = ShadeInkPolicy.at(dark, BLACK, .78f, g).main();
        assertTrue(exposed >= ShadeInkPolicy.CORRECTION_ACCEPT);
        assertTrue("well below a light card's ~17:1", exposed < 8f);
    }

    // ---- state: agreement ----

    @Test public void twoExposuresAgreeAtMostOneSlotApartAndKeepTheWeaker() {
        float a = -RegionalTone.expoGain(4), b = -RegionalTone.expoGain(5), far = -RegionalTone.expoGain(7);
        assertTrue(ShadeInkState.agree(a, b));
        assertFalse(ShadeInkState.agree(a, far));
        assertFalse("a lift and a reduction never agree", ShadeInkState.agree(a, RegionalTone.expoValue(4, true)));
        assertTrue(ShadeInkState.agree(RegionalTone.expoValue(4, true), RegionalTone.expoValue(5, true)));
        assertEquals(RegionalTone.expoValue(4, true),
                ShadeInkState.conservative(RegionalTone.expoValue(4, true), RegionalTone.expoValue(5, true)), 0f);
        assertFalse("a lift and an exposure never agree", ShadeInkState.agree(1.3f, a));
        assertEquals(a, ShadeInkState.conservative(a, b), 0f);
    }
}
