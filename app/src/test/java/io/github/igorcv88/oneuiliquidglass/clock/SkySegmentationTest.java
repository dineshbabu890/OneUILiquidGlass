package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

/**
 * R21 landscape Depth: the clock goes behind mountains and in front of the sky. Samsung's
 * ObjectCapture finds no subject in a landscape (R20: noSubject:notCaptured) and SystemUI may not
 * bind VexFwk (bind=securityException), so the sky is segmented locally.
 */
public class SkySegmentationTest {
    private static final int W = 360, H = 780;

    /** Ridge height (rows from the top) per column: a jagged mountain line. */
    private static int ridge(int x) {
        return (int) (300 + 80 * Math.sin(x / 40.0) + 30 * Math.sin(x / 9.0));
    }

    /** Smooth blue sky above the ridge, textured grey-brown rock and sea below. */
    private static int[] landscape(long seed) {
        Random r = new Random(seed);
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int c;
                if (y < ridge(x)) {
                    int b = 200 + y * 40 / H;
                    c = rgb(70 + y / 12, 120 + y / 10, Math.min(255, b));
                } else {
                    int n = r.nextInt(60) - 30;
                    c = y < 560 ? rgb(110 + n, 100 + n, 90 + n) : rgb(30 + n / 3, 60 + n / 3, 100 + n / 3);
                }
                px[y * W + x] = c;
            }
        }
        return px;
    }

    private static int rgb(int r, int g, int b) {
        return 0xff000000 | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    @Test public void mountainsAreForegroundAndTheSkyIsNot() {
        SkySegmentation.Result r = SkySegmentation.segment(landscape(1), W, H);
        assertNotNull(r);
        assertTrue("confident: " + r.confidence(), r.confidence() >= SkySegmentation.MIN_CONFIDENCE);
        int wrong = 0, total = 0;
        for (int x = 4; x < W - 4; x += 7) {
            int border = ridge(x);
            for (int y = 0; y < H; y += 5) {
                if (Math.abs(y - border) < 14) continue; // the ridge's own band
                boolean ground = (r.mask()[y * W + x] & 0xff) >= 128;
                if (ground != (y >= border)) wrong++;
                total++;
            }
        }
        assertTrue("misclassified " + wrong + "/" + total, wrong <= total / 50);
    }

    @Test public void blueWaterDoesNotCancelTheSkyAboveTheMountain() {
        int[] px = new int[W * H];
        Random r = new Random(22);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int noise = r.nextInt(25) - 12;
            px[y * W + x] = y < ridge(x) ? rgb(83, 135, 195)
                    : y < ridge(x) + 95 ? rgb(115 + noise, 112 + noise, 108 + noise)
                    : rgb(81 + noise, 134 + noise, 193 + noise);
        }
        SkySegmentation.Result sky = SkySegmentation.segment(px, W, H);
        assertNotNull(sky);
        for (int x = 15; x < W - 15; x += 11) assertEquals(ridge(x), sky.border()[x], 6f);
        assertEquals(255, sky.mask()[(H - 1) * W + W / 2] & 255);
    }

    @Test public void grayCloudySkyFollowsTheRidgeEvenWithATallObject() {
        int[] px = new int[W * H];
        Random r = new Random(23);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int edge = x > 160 && x < 182 ? 65 : ridge(x);
            int cloud = (int) (14 * Math.sin(y / 31.0) * Math.cos(x / 77.0));
            int texture = r.nextInt(61) - 30;
            px[y * W + x] = y < edge ? rgb(181 + cloud, 188 + cloud, 193 + cloud)
                    : rgb(115 + texture, 109 + texture, 101 + texture);
        }
        SkySegmentation.Result sky = SkySegmentation.segment(px, W, H);
        assertNotNull(sky);
        for (int x : new int[] {52, 93, 120, 264, 306}) assertEquals(ridge(x), sky.border()[x], 8f);
        assertEquals(65, sky.border()[170], 8f);
    }

    @Test public void aFlatNeutralWallBoundaryDoesNotBecomeSky() {
        int[] px = new int[W * H];
        Random r = new Random(24);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int v = y < H / 2 ? 190 : 105 + r.nextInt(61) - 30;
            px[y * W + x] = rgb(v, v, v);
        }
        SkySegmentation.Detection detection = SkySegmentation.detect(px, W, H);
        assertNull(detection.result());
        assertTrue(detection.detail(), detection.detail().startsWith("flatNeutralBoundary"));
    }

    @Test public void aUniformImageHasNoSky() {
        int[] px = new int[W * H];
        java.util.Arrays.fill(px, rgb(120, 120, 120));
        assertNull(SkySegmentation.segment(px, W, H));
    }

    @Test public void aTexturedImageWithoutSkyHasNoSky() {
        Random r = new Random(7);
        int[] px = new int[W * H];
        for (int i = 0; i < px.length; i++) {
            int n = r.nextInt(120);
            px[i] = rgb(60 + n, 50 + n, 40 + n);
        }
        assertNull(SkySegmentation.segment(px, W, H));
    }

    @Test public void aSkyOnlyPhotoIsNotALandscapeMask() {
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) px[y * W + x] = rgb(80, 130, 200 + y * 40 / H);
        assertNull(SkySegmentation.segment(px, W, H));
    }

    @Test public void theMaskHasTheImageSize() {
        SkySegmentation.Result r = SkySegmentation.segment(landscape(3), W, H);
        assertNotNull(r);
        assertEquals(W * H, r.mask().length);
        assertTrue(r.skyFraction() > .2f && r.skyFraction() < .6f);
    }

    /**
     * R22 (photo 157688: a stepped ridge, bits of sky hidden): the border is refined at the image's
     * resolution. Against the true ridge it is within a pixel everywhere off the steepest flanks,
     * and the binary R21 estimate's 9 px steps are gone.
     */
    @Test public void theBorderFollowsTheRidgeToWithinAPixel() {
        SkySegmentation.Result r = SkySegmentation.segment(landscape(5), W, H);
        assertNotNull(r);
        double sum = 0;
        int n = 0, worse = 0;
        for (int x = 4; x < W - 4; x++) {
            float slope = Math.abs(ridge(x + 1) - ridge(x - 1)) / 2f;
            if (slope > 3) continue; // a near-vertical flank: the column border is ill-posed there
            float e = Math.abs(r.border()[x] - ridge(x));
            sum += e;
            n++;
            if (e > 2f) worse++;
        }
        assertTrue("mean error " + sum / n, sum / n < 1.0);
        assertTrue("columns off by > 2 px: " + worse + "/" + n, worse <= n / 50);
    }

    /** A ridge between pixel rows (anti-aliased in the photo) is found to a fraction of a pixel. */
    @Test public void aSubpixelRidgeIsLocatedBetweenRows() {
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                float edge = 300.4f + x * .05f; // ground starts here (continuous rows)
                float cover = Math.max(0f, Math.min(1f, (y + 1) - edge));
                int sky = rgb(90, 140, 220), ground = rgb(80, 70, 60);
                px[y * W + x] = mix(sky, ground, cover);
            }
        }
        float[] border = SkySegmentation.refine(px, W, H, coarse(px), 160, Math.round(H * 160f / W));
        for (int x = 20; x < W - 20; x += 17) {
            float expected = 300.4f + x * .05f;
            assertEquals("column " + x, expected, border[x], .35f);
        }
    }

    @Test public void theMaskCoversTheBorderRowByItsFraction() {
        byte[] m = SkySegmentation.mask(new float[] {2.25f}, 1, 5);
        assertEquals(0, m[1] & 0xff);
        assertEquals(191, m[2] & 0xff);
        assertEquals(255, m[3] & 0xff);
    }

    /** The coarse estimate the producer starts from, for a plain two-tone image: the first change. */
    private static int[] coarse(int[] px) {
        int sw = 160, sh = Math.round(H * 160f / W);
        int[] out = new int[sw];
        for (int c = 0; c < sw; c++) {
            int x = (int) ((c + .5f) * W / sw);
            int y = 1;
            while (y < H && px[y * W + x] == px[x]) y++;
            out[c] = Math.round(y * sh / (float) H);
        }
        return out;
    }

    private static int mix(int a, int b, float t) {
        return rgb(Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t),
                Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t),
                Math.round((a & 255) * (1 - t) + (b & 255) * t));
    }

    @Test public void borderOnlyMatchesTheFullMaskWithoutItsAllocation() {
        int[] px = landscape(5);
        SkySegmentation.Detection border = SkySegmentation.detect(px, W, H, false);
        SkySegmentation.Result full = SkySegmentation.segment(px, W, H);
        assertNotNull(border.result());
        assertNotNull(full);
        assertNull(border.result().mask());
        org.junit.Assert.assertArrayEquals(full.border(), border.result().border(), 0f);
    }
}
