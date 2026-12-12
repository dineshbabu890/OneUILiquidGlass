package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** WP3a 9.3: the values the host simulation (tools/sim/regional.py) produced. */
public class RegionalToneTest {
    private static float ratio(float a, float b) { return (Math.max(a, b) + .05f) / (Math.min(a, b) + .05f); }

    @Test public void wcagBoundsForTheTextsRealPolarityAndOpacity() {
        assertEquals(0.1833f, RegionalTone.lightBound(1f, 1f, 4.5f), 1e-4f);
        assertEquals(0.1250f, RegionalTone.lightBound(1f, .70f, 4.5f), 1e-4f);
        assertEquals(0.1750f, RegionalTone.darkBound(0f, 1f, 4.5f), 1e-4f);
        assertTrue(Float.isNaN(RegionalTone.darkBound(0f, .70f, 4.5f)));   // dark ink at 0.70: unreachable
    }

    @Test public void kneesAreMonotoneC1AndBounded() {
        float b = .18f, w = .03f, prev = -1f, prevSlope = 1f;
        for (int i = 0; i <= 16000; i++) {
            float y = i * 1e-4f, v = RegionalTone.kneeDown(y, b, w);
            assertTrue(v >= prev - 1e-6f);
            assertTrue(v <= b + 1e-6f);
            if (i > 0) {
                float slope = (v - prev) / 1e-4f;
                assertTrue("slope jump at " + y, Math.abs(slope - prevSlope) < 0.02f);
                prevSlope = slope;
            }
            prev = v;
            assertTrue(RegionalTone.kneeUp(y, b, w) >= b - 1e-6f);
        }
        assertEquals(.10f, RegionalTone.kneeDown(.10f, b, w), 0f);           // identity far below
    }

    @Test public void gainReachesTheRatioAndIsIdentityWhenItHolds() {
        // Physical case C, generation 30: mean luma .406 (Y .137): white ink holds without change.
        assertEquals(1f, RegionalTone.gain(true, .137f, 1f, 1f, 4.5f), 1e-6f);
        // Its p90 (Y .369): darkened to the bound, ratio >= 4.5.
        float g = RegionalTone.gain(true, .369f, 1f, 1f, 4.5f);
        assertTrue(ratio(1f, .369f * g) >= 4.5f);
        // HDR highlight 1.6x (Y 1.63): bounded, g < 1, no clipping.
        float h = RegionalTone.gain(true, 1.63f, 1f, 1f, 4.5f);
        assertTrue(h < .12f && ratio(1f, 1.63f * h) >= 4.5f);
        // Dark ink lifts a dark backdrop to its bound.
        float d = RegionalTone.gain(false, .076f, 0f, 1f, 4.5f);
        assertTrue(ratio(0f, .076f * d) >= 4.5f);
    }

    @Test public void onePanelPolarityByTheLeastChange() {
        // Case C (p95 .369 light, p5 .137 dark): white needs g .49, black g 1.30 -> black is the smaller change.
        assertFalse(RegionalTone.lightInk(.369f, .137f, 1f, 1f, 0f, 1f, 4.5f));
        // A dark scene: white holds as is.
        assertTrue(RegionalTone.lightInk(.10f, .05f, 1f, 1f, 0f, 1f, 4.5f));
        // Dark ink unreachable at 0.70 opacity: light ink.
        assertTrue(RegionalTone.lightInk(.5f, .3f, 1f, 1f, 0f, .70f, 4.5f));
    }

    @Test public void chromaIsPreservedByAPureGain() {
        float[] rgb = {.85f, .12f, .10f};
        float g = .78f;
        float y0 = RegionalTone.luminance(RegionalTone.W709, rgb[0], rgb[1], rgb[2]);
        float y1 = RegionalTone.luminance(RegionalTone.W709, rgb[0] * g, rgb[1] * g, rgb[2] * g);
        assertEquals(g, y1 / y0, 1e-5f);                      // luminance scales by g
        assertEquals(rgb[0] / rgb[1], (rgb[0] * g) / (rgb[1] * g), 1e-6f); // channel ratios unchanged
        assertTrue(RegionalTone.scalesAlone(2.36f, .85f) == false);
    }

    @Test public void linearGainPreservesGamutAndMatchesTargetLuminance() {
        // Saturated dark blue lifted by 2.5x: channels stay <= 1.0 and luminance reaches target.
        float[] blue = {0.02f, 0.05f, 0.55f};
        float y0 = RegionalTone.luminance(RegionalTone.W709, blue[0], blue[1], blue[2]);
        float g = 2.5f;
        RegionalTone.applyLinearGain(blue, g, RegionalTone.W709);
        assertTrue(blue[0] <= 1f && blue[1] <= 1f && blue[2] <= 1f);
        float y1 = RegionalTone.luminance(RegionalTone.W709, blue[0], blue[1], blue[2]);
        assertEquals(y0 * g, y1, 1e-4f);

        // HDR highlight > 1.0 darkened for white text: pure scaling without clipping.
        float[] hdr = {1.8f, 1.5f, 1.2f};
        RegionalTone.applyLinearGain(hdr, 0.11f, RegionalTone.W709);
        assertEquals(1.8f * 0.11f, hdr[0], 1e-5f);
        assertEquals(1.5f * 0.11f, hdr[1], 1e-5f);
    }

    @Test public void fp16GainChannelRoundTripsAcrossAllSlotsAndRadii() {
        // Identity near g=1 leaves radius untouched.
        assertEquals(107.125f, RegionalTone.encodeGainRadius(107.125f, 1.0f), 0f);
        assertEquals(1.0f, RegionalTone.decodeGainRadius(107.125f), 1e-6f);
        // Every encoded gain across [0.25 .. 2.80] lands on an exact 1/16 fraction (fp16-exact up to r=128).
        float[] radii = {48.125f, 72.125f, 107.125f, 125.125f};
        float[] gains = {0.25f, 0.35f, 0.50f, 0.70f, 1.35f, 1.75f, 2.20f, 2.80f};
        for (float r : radii) {
            for (float g : gains) {
                float enc = RegionalTone.encodeGainRadius(r, g);
                float frac = enc - (float) Math.floor(enc);
                assertEquals("frac must be exact multiple of 1/16", Math.round(frac * 16f) / 16f, frac, 1e-6f);
                assertTrue(frac >= 0.25f && frac <= 0.875f);
                float dec = RegionalTone.decodeGainRadius(enc);
                // Half-step of 0.35 stops is ~13% relative accuracy.
                assertTrue("decoded " + dec + " too far from " + g, Math.abs(Math.log(dec / g)) < 0.16);
            }
        }
    }

    @Test public void compiledShadeTonemapParsesTmFlag() {
        assertTrue(Tuning.compiledShadeTonemap("hu:1,kg:1,o:30,sr:1,rf:0,rm:1,st:1,tm:1"));
        assertFalse(Tuning.compiledShadeTonemap("hu:1,kg:1,o:29,sr:1,rf:0,rm:1,st:1"));
        assertFalse(Tuning.compiledShadeTonemap("hu:1,kg:1,o:30,sr:1,rf:0,rm:1,st:1,tm:0"));
        assertFalse(Tuning.compiledShadeTonemap(null));
    }

    @Test public void fineTransportIsNegotiatedOnlyByTm2() {
        assertTrue(Tuning.compiledShadeTonemapFine("hu:1,kg:1,o:30,sr:1,rf:0,rm:1,st:1,tm:2"));
        assertTrue(Tuning.compiledShadeTonemap("hu:1,kg:1,o:30,sr:1,rf:0,rm:1,st:1,tm:2"));
        // An optics-30 compositor (tm:1) decodes the coarse scale: it is never sent a fine gain.
        assertFalse(Tuning.compiledShadeTonemapFine("hu:1,kg:1,o:30,sr:1,rf:0,rm:1,st:1,tm:1"));
        assertFalse(Tuning.compiledShadeTonemapFine(null));
    }

    @Test public void fineTransportReservesIdentityAndRoundTripsWithinHalfASlot() {
        for (float r : new float[]{43.25f, 46.0f, 63.0f, 96.0f, 127.0f}) {
            // Identity: radius untouched, decodes to exactly 1 (no gain fraction at all).
            assertEquals(r, RegionalTone.encodeGainRadiusFine(r, 1f), 0f);
            assertEquals(r, RegionalTone.encodeGainRadiusFine(r, 1.03f), 0f);
            for (float g : new float[]{.74f, .8f, .9f, 1.1f, 1.2f, 1.35f}) {
                float enc = RegionalTone.encodeGainRadiusFine(r, g);
                float frac = enc - (float) Math.floor(enc);
                assertEquals("fp16-exact 1/16", Math.round(frac * 16f) / 16f, frac, 1e-6f);
                assertTrue(frac >= .25f && frac <= .875f);
                // Representable in FP16 at radii <= 128 (ulp 1/16): the GPU sees the same fraction.
                assertTrue(enc < 128f);
                float dec = RegionalTone.decodeGainRadiusFine(enc);
                assertTrue("decoded " + dec + " vs " + g, Math.abs(Math.log(dec / g) / Math.log(2)) <= .05 + 1e-4);
                assertEquals(RegionalTone.fineGain(RegionalTone.fineSlot(g)), dec, 1e-5f);
            }
        }
        // The budget of ShadeInkPolicy fits inside the fine range.
        assertTrue(RegionalTone.FINE_MIN <= ShadeInkPolicy.DARKEN_MIN);
        assertTrue(RegionalTone.FINE_MAX >= ShadeInkPolicy.LIFT_MAX);
        assertEquals(1f, RegionalTone.fineGain(5), 0f);
        // Untagged / profile fractions decode to identity.
        assertEquals(1f, RegionalTone.decodeGainRadiusFine(46.0625f), 0f);
        assertEquals(1f, RegionalTone.decodeGainRadiusFine(46.125f), 0f);
        assertEquals(1f, RegionalTone.decodeGainRadiusFine(30.5f), 0f);
    }
}
