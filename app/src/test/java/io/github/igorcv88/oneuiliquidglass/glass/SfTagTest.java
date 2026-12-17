package io.github.igorcv88.oneuiliquidglass.glass;

import org.junit.Test;
import static org.junit.Assert.*;

/** Mirrors the decode in sfhook/refract.h (OULG_STRENGTH). */
public final class SfTagTest {
    private static float decode(float tag) {
        float f = tag - (float) Math.floor(tag);
        return 0.1f + 1.1f * Math.max(0f, Math.min(1f, (f - 0.55f) / 0.15f));
    }
    @Test public void tagStaysBelowTheRadiusInsideTheBand() {
        for (float r : new float[]{43f, 108f, 108.9f, 109.5f}) {
            for (float k : new float[]{0.1f, 0.45f, 1.2f}) {
                float tag = SemBlurBridge.sfTag(r, k);
                float f = tag - (float) Math.floor(tag);
                assertTrue(tag <= r);
                assertTrue(r - tag < 1.5f);
                assertTrue(f >= 0.549f && f <= 0.701f);
            }
        }
    }
    @Test public void strengthRoundTrips() {
        for (float k : new float[]{0.1f, 0.45f, 0.8f, 1.2f}) assertEquals(k, decode(SemBlurBridge.sfTag(108f, k)), 0.01f);
    }
    /** OULG_DECODE in sfhook/refract.h: k + 2 x profile, 0 off both bands. */
    private static float decodeProfile(float tag) {
        float f = tag - (float) Math.floor(tag);
        if (f > 0.54f && f < 0.71f) return decode(tag);
        if (f > 0.29f && f < 0.46f) return 2f + 0.1f + 1.1f * Math.max(0f, Math.min(1f, (f - 0.30f) / 0.15f));
        if (f > 0.04f && f < 0.21f) return 4f + 0.1f + 1.1f * Math.max(0f, Math.min(1f, (f - 0.05f) / 0.15f));
        return 0f;
    }
    @Test public void lockscreenProfileHasItsOwnBand() {
        for (float r : new float[]{43f, 92f, 108f, 108.3f, 108.4f, 108.9f}) {
            for (float k : new float[]{0.1f, 0.3f, 0.8f, 1.2f}) {
                float hu = SemBlurBridge.sfTag(r, k, 0), kg = SemBlurBridge.sfTag(r, k, 1);
                assertEquals(SemBlurBridge.sfTag(r, k), hu, 0f);
                assertTrue(kg <= r && r - kg <= 1.151f);
                assertEquals(k, decodeProfile(hu), 0.01f);
                assertEquals(2f + k, decodeProfile(kg), 0.01f);
            }
        }
    }
    @Test public void shadeProfileCarriesTheTextColour() {
        for (float r : new float[]{43f, 68f, 91.5f, 108f, 120.04f}) {
            for (float k : new float[]{0.3f, 1.0f}) {
                float tag = SemBlurBridge.sfTag(r, k, 2);
                assertTrue(tag <= r && r - tag <= 1.151f);
                float kp = decodeProfile(tag);
                assertEquals(4f + k, kp, 0.01f);
                // The shader splits light from dark text at 0.65.
                assertEquals(k > 0.65f, kp - 4f > 0.65f);
            }
        }
    }
    @Test public void tagsAreReliableBetween42And127() {
        assertFalse(SemBlurBridge.reliableTag(42f));
        assertTrue(SemBlurBridge.reliableTag(42.5f));
        assertTrue(SemBlurBridge.reliableTag(108f));
        assertFalse(SemBlurBridge.reliableTag(127.5f));
        assertFalse(SemBlurBridge.reliableTag(140f));
    }
    @Test public void smallRadiiStayUntagged() {
        assertEquals(30f, SemBlurBridge.sfTag(30f, 0.45f), 0f);
    }
    @org.junit.Test public void nowBarMotionSignalSurvivesRecordedUniformScales() {
        float aspect = 848f / 224f;
        float key = aspect * 1.7f;
        float base = .978f + .004f * (key - (float) Math.floor(key));
        for (float scale : new float[]{.874f, .95f, .9972782f, 1.0115451f}) {
            float radius = BackgroundBlurBridge.nowBarProfileRadius(848, 224, 112f, .4f);
            float normalized = radius * scale / (112f * scale);
            assertEquals(.4f, .1f + 1.1f * (normalized - base) / .006f, .0001f);
        }
        assertTrue(BackgroundBlurBridge.nowBarProfileRadius(848, 224, 112f, .4f) > 0f);
        assertEquals(0f, BackgroundBlurBridge.nowBarProfileRadius(848, 224, 81f, .4f), 0f);
    }
    @Test public void nowBarMotionKeepsTheStaticFieldAtBothRailsAndCaps() {
        final float k = .40f;
        final float staticRadius = SemBlurBridge.sfTag(112f, k, 1);
        for (float scale : new float[]{.95f, .99916905f, .99934685f, 1.0053182f}) {
            float carrier = BackgroundBlurBridge.nowBarProfileRadius(848, 224, 112f, k) * scale;
            final float halfW = 424f * scale, halfH = 112f * scale;
            for (boolean fp16Clip : new boolean[]{false, true}) {
                float sent = fp16Clip ? Math.round((carrier + .5f) * 16f) / 16f - .5f : carrier;
                float gpuHalfW = halfW + sent - carrier;
                float gpuHalfH = halfH + sent - carrier;
                float aspectKey = gpuHalfW / gpuHalfH * 1.7f;
                float code = sent / gpuHalfH
                        - (.978f + .004f * (aspectKey - (float) Math.floor(aspectKey)));
                assertTrue(code >= -.0008f && code <= .0068f);
                float fraction = Math.max(0f, Math.min(1f, code / .006f));
                assertEquals(k, .1f + 1.1f * fraction, .06f);
                float fieldRadius = gpuHalfH - (.70f - .15f * fraction);
                assertEquals(staticRadius * scale, fieldRadius, .08f);
                assertEquals((112f - staticRadius) * scale, gpuHalfH - fieldRadius, .05f);
                assertEquals((424f - staticRadius) * scale, gpuHalfW - fieldRadius, .05f);
            }
        }
    }
    @Test public void fixedNowBarTagRoundTripsTheConfiguredStrengthAcrossLayoutSizes() {
        for (int height : new int[]{84, 127, 223, 224, 340}) {
            int width = height * 4;
            for (float strength : new float[]{.1f, .4f, .55f, .8f, 1.2f}) {
                float tag = BackgroundBlurBridge.nowBarFixedProfileRadius(
                        width, height, height / 2f, strength);
                float phase = tag - (float) Math.floor(tag);
                assertEquals(strength, .1f + (phase - .22f) * 1.1f / .06f, .0003f);
                assertTrue(tag < height / 2f);
                assertEquals(0f, decodeProfile(tag), 0f);
            }
        }
        assertEquals(0f, BackgroundBlurBridge.nowBarFixedProfileRadius(159, 159, 79.5f, .4f), 0f);
        assertEquals(0f, BackgroundBlurBridge.nowBarFixedProfileRadius(1340, 216, 108f, .4f), 0f);
        assertEquals(0f, BackgroundBlurBridge.nowBarFixedProfileRadius(848, 224, 81f, .4f, false), 0f);
        assertEquals(0f, BackgroundBlurBridge.nowBarFixedProfileRadius(848, 224, 38f, .4f, true), 0f);

        // Optics 31: full locked Now Bar lifecycle (compact -> expand -> expanded card -> collapse):
        // every frame stays on the reserved [.22, .28] carrier and tracks the real corner radius
        // without falling back to the integer-pixel profile-1 (.34091) carrier.
        int[][] frames = {
                {848, 224, 112},   // compact capsule
                {1053, 254, 124},  // expanding
                {1193, 275, 137},  // upper capsule
                {1280, 288, 124},  // mid transition
                {1260, 350, 109},  // mid collapse
                {1340, 450, 109},  // expanded card
                {1340, 600, 108}   // tall expanded card
        };
        for (int[] f : frames) {
            float half = f[1] * .5f;
            float tag = BackgroundBlurBridge.nowBarFixedProfileRadius(f[0], f[1], f[2], .4f, true);
            assertTrue("stay on fixed carrier for " + f[0] + "x" + f[1] + " r=" + f[2],
                    tag > 39.5f && tag < half);
            float phase = tag - (float) Math.floor(tag);
            assertEquals(.4f, .1f + (phase - .22f) * 1.1f / .06f, .0003f);
            assertEquals("never collides with profile-1 fallback", 0f, decodeProfile(tag), 0f);
            if (f[2] < .90f * half) {
                assertEquals("expanded/collapse tracks real corner radius",
                        Math.floor(f[2] - .5f), Math.floor(tag), 0f);
            }
        }
    }

}
