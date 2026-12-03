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
}
