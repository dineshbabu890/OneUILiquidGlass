package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import org.junit.Test;

/** Field properties of the glyph lens (host model of the shader's displacement). */
public class GlyphOpticsTest {
    @Test public void bevelShiftIsPerceptibleContinuousAndFoldFree() {
        for (float bevel : new float[] {2f, 6f, 14f, 30f}) {
            float peak = 0f;
            float previous = GlyphGlass.shift(0f, bevel);
            for (float depth = .01f; depth <= bevel + 1f; depth += .01f) {
                float s = GlyphGlass.shift(depth, bevel);
                peak = Math.max(peak, s);
                // Moving one pixel inward never moves the sample point outward: no fold, no tearing.
                assertTrue("bevel " + bevel + " depth " + depth, (s - previous) / .01f > -.95f);
                previous = s;
            }
            assertEquals("flat body beyond the bevel", 0f, GlyphGlass.shift(bevel, bevel), 0f);
            assertTrue("continuous at the bevel boundary", GlyphGlass.shift(bevel - .01f, bevel) < .05f * bevel);
            // Amplitude is the profile's, independent of the bevel width, except where the fold
            // guard caps it on a narrow bevel.
            assertEquals("peak for bevel " + bevel, GlyphGlass.amplitude(GlyphGlass.REFRACTION_GAIN, bevel), peak, .02f);
        }
        assertEquals("wide bevels share one amplitude", GlyphGlass.REFRACTION_GAIN,
                GlyphGlass.amplitude(GlyphGlass.REFRACTION_GAIN, 30f), 0f);
        for (float bevel = 1f; bevel < 30f; bevel += .5f) {
            float before = GlyphGlass.shift(0f, bevel);
            for (float depth = .01f; depth < bevel; depth += .01f) {
                float now = GlyphGlass.shift(depth, bevel);
                assertTrue("fold-free at bevel " + bevel, (now - before) / .01f > -.95f);
                before = now;
            }
        }
    }

    @Test public void bevelFollowsTheStrokeWidthWithinBounds() {
        GlyphGlass.Geometry thin = new GlyphGlass.Geometry(null, null, 0, 0, 1, 1f);
        GlyphGlass.Geometry regular = new GlyphGlass.Geometry(null, null, 0, 0, 1, 18f);
        GlyphGlass.Geometry huge = new GlyphGlass.Geometry(null, null, 0, 0, 1, 200f);
        assertEquals(GlyphGlass.BEVEL_MIN, thin.bevel(), 0f);
        assertEquals(18f * GlyphGlass.BEVEL_RATIO, regular.bevel(), 1e-4f);
        assertEquals(GlyphGlass.BEVEL_MAX, huge.bevel(), 0f);
    }

    @Test public void ridgeMedianMeasuresTheStrokeNotTheJunction() {
        int w = 80, h = 80;
        int[] mask = new int[w * h];
        // A plus sign: two 13-px bars. The junction centre is deeper than either bar.
        for (int y = 5; y < 75; y++) for (int x = 34; x < 47; x++) mask[y * w + x] = 0xff000000;
        for (int y = 34; y < 47; y++) for (int x = 5; x < 75; x++) mask[y * w + x] = 0xff000000;
        float[] field = ContourDistance.field(mask, w, h);
        float half = ContourDistance.halfStroke(field, w, h);
        assertEquals(6.5f, half, 1.0f);
        float max = 0;
        for (float v : field) max = Math.max(max, v);
        assertTrue(max > half + 1f);
    }

    @Test public void encodedNormalsPointInwardOnBothSidesOfAStroke() {
        int w = 40, h = 20;
        int[] mask = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 10; x < 30; x++) mask[y * w + x] = 0xff000000;
        ContourDistance.encode(mask, w, h);
        int left = mask[10 * w + 12], right = mask[10 * w + 27];
        assertTrue("left edge normal points +x", ((left >> 8) & 255) > 200);
        assertTrue("right edge normal points -x", ((right >> 8) & 255) < 55);
    }

    @Test public void defaultOwnerProfileIsTheSelectedVariantB() {
        GlyphGlass.Profile owner = GlyphGlass.Profile.of(java.util.Map.of());
        GlyphGlass.Profile b = GlyphGlass.VARIANT_B;
        assertEquals(b.bevelRatio(), owner.bevelRatio(), 1e-6f);
        assertEquals(b.amplitude(), owner.amplitude(), 1e-6f);
        assertEquals(b.rimWidth(), owner.rimWidth(), 1e-6f);
        assertEquals(b.rim(), owner.rim(), 1e-6f);
        assertEquals(b.cool(), owner.cool(), 1e-6f);
        assertEquals(b.fresnel(), owner.fresnel(), 1e-6f);
        assertEquals(b.shade(), owner.shade(), 1e-6f);
        assertEquals(b.lift(), owner.lift(), 1e-6f);
        assertEquals(b.blurSigma(), owner.blurSigma(), 1e-6f);
        assertEquals(b.saturation(), owner.saturation(), 1e-6f);
        // Light from the upper left (screen space): the angle reproduces the previous fixed vector.
        double a = Math.toRadians(owner.lightAngle());
        assertEquals(-.55 / Math.hypot(.55, .83), Math.cos(a), .01);
        assertEquals(-.83 / Math.hypot(.55, .83), Math.sin(a), .01);
        // Owner values reach the profile.
        GlyphGlass.Profile tuned = GlyphGlass.Profile.of(java.util.Map.of("clock.refract.amplitude", 9.0,
                "clock.bevel.ratio", .5));
        assertEquals(9f, tuned.amplitude(), 0f);
        assertEquals(.5f, tuned.bevelRatio(), 0f);
    }

    @Test public void shapeFollowsTheIndexOfRefraction() {
        float[] glass = GlyphGlass.shape(1.5f), dense = GlyphGlass.shape(2.2f);
        assertTrue(dense[0] > glass[0]);
        assertTrue(glass[1] > 0f && dense[1] > 0f);
    }
}
