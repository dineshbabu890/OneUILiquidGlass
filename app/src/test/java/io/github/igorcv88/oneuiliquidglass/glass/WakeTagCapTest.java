package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Round 8, lock screen wake: the card (1340 x 216, radius 108, profile-1 tag 107.34) is drawn under
 * the wake zoom (ancestor scale 0.95 -> 1). The compositor gets the transformed whole-pixel rectangle
 * and the radius as set; Skia clamps a radius above half the short side, which drops the tag, and
 * the card showed its edge and text over a plain blur for ~110 ms (R7B video). The tag now rides on
 * a radius that fits the scaled rectangle.
 */
public class WakeTagCapTest {
    private static final float STRENGTH = 1f;

    @Test public void withoutTheCapTheTagIsClampedThroughTheZoom() {
        float tag = SemBlurBridge.sfTag(108f, STRENGTH, 1);
        assertTrue(tag > 107f && tag < 107.5f);
        // At 0.97 the rectangle is 209 px high: Skia's radius is 104.5, which carries no tag.
        assertTrue(Math.floor(216 * 0.97f) * 0.5 < tag);
    }

    @Test public void cappedTagFitsEveryScaleOfTheZoomAndKeepsItsBand() {
        for (float s = 0.90f; s < 1.0f; s += 0.0005f) {
            float cap = BackgroundBlurBridge.tagCap(216, s);
            float r = Math.min(108f, cap);
            float tag = SemBlurBridge.sfTag(r, STRENGTH, 1);
            double half = (Math.floor(216 * s) - 1) * 0.5;  // either edge one pixel inward
            assertTrue("s=" + s + " tag=" + tag + " half=" + half, s >= 0.9995f || tag <= half);
            float fraction = tag - (float) Math.floor(tag);
            assertTrue("s=" + s + " fraction=" + fraction, fraction >= 0.30f - 1e-4f && fraction <= 0.45f + 1e-4f);
            assertTrue(SemBlurBridge.reliableTag(tag));
        }
    }

    @Test public void unscaledOrUnknownCardsAreLeftAsTheyWere() {
        assertEquals(Float.POSITIVE_INFINITY, BackgroundBlurBridge.tagCap(216, 1f), 0f);
        assertEquals(Float.POSITIVE_INFINITY, BackgroundBlurBridge.tagCap(216, 0.9996f), 0f);
        assertEquals(Float.POSITIVE_INFINITY, BackgroundBlurBridge.tagCap(0, 0.95f), 0f);
        assertEquals(102f, BackgroundBlurBridge.tagCap(216, 0.95f), 0f);
    }

    @Test public void swappedLightGlassTakesTheWholeLiftOthersKeepTheAdaptiveWeight() {
        // Generation 19 on its drawn rows: mean 0.710, p90 0.796.
        assertEquals(0f, BodyLift.adaptiveWeight(0.710f, 0.796f), 0.001f);
        assertEquals(1f, BodyLift.weightFor(0.710f, 0.796f, true), 0f);
        assertEquals(BodyLift.adaptiveWeight(0.401f, 0.583f), BodyLift.weightFor(0.401f, 0.583f, false), 0f);
        assertEquals(0f, BodyLift.weightFor(Float.NaN, 0.5f, true), 0f);
        // Its one bound is the highlights: over the p90 body the lifted light stays under the ceiling.
        float[] body = {0.76f, 0.78f, 0.77f}, d = new float[3];
        BodyLift.delta(body, 0.25f, false, 0.55f, d);
        BodyLift.limitHighlights(d, 0.84f);
        assertTrue(BodyLift.luma(d[0], d[1], d[2]) <= BodyLift.HIGHLIGHT_CEIL - 0.84f + 1e-4f);
        assertTrue(BodyLift.luma(d[0], d[1], d[2]) > 0.05f);
    }
}
