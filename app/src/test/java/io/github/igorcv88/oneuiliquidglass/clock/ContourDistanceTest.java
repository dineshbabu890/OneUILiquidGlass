package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import org.junit.Test;

public class ContourDistanceTest {
    @Test public void bothCountersAndOutsideSeedAnInwardBevel() {
        int side = 25;
        int[] mask = new int[side * side];
        for (int y = 2; y <= 22; y++) {
            for (int x = 2; x <= 22; x++) {
                if (x < 10 || x > 14 || y < 10 || y > 14) mask[y * side + x] = 0xff000000;
            }
        }
        ContourDistance.encode(mask, side, side);
        assertEquals(0, at(mask, side, 0, 12));
        assertEquals(0, at(mask, side, 12, 12));
        assertEquals(at(mask, side, 2, 12), at(mask, side, 9, 12));
        assertTrue(at(mask, side, 6, 12) > at(mask, side, 9, 12));
        // Mirror the normal across the counter.
        assertTrue(at(mask, side, 8, 12) > at(mask, side, 10, 12));
        assertTrue(at(mask, side, 16, 12) > at(mask, side, 14, 12));
    }

    @Test public void thinColonStrokesKeepSeparateContours() {
        int[] mask = new int[80];
        mask[2 * 8 + 4] = -1;
        mask[7 * 8 + 4] = -1;
        ContourDistance.encode(mask, 8, 10);
        assertTrue(at(mask, 8, 4, 2) > 0);
        assertEquals(at(mask, 8, 4, 2), at(mask, 8, 4, 7));
        assertEquals(0, at(mask, 8, 4, 4));
    }

    private static int at(int[] mask, int width, int x, int y) {
        return mask[y * width + x] >> 16 & 0xff;
    }

    /** Antialiased disc of radius R by 16x16 supersampling: an analytic contour to measure against. */
    static int[] disc(int side, float cx, float cy, float r) {
        int[] mask = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int hits = 0;
                for (int j = 0; j < 16; j++) {
                    for (int i = 0; i < 16; i++) {
                        float px = x + (i + .5f) / 16f, py = y + (j + .5f) / 16f;
                        if (Math.hypot(px - cx, py - cy) <= r) hits++;
                    }
                }
                mask[y * side + x] = Math.round(hits * 255f / 256f) << 24;
            }
        }
        return mask;
    }

    /** Max angle (degrees) between a normal field and the analytic inward normal, within the band. */
    static double worstAngle(float[] d, float[] n, int side, float cx, float cy, float band) {
        double worst = 0;
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int i = y * side + x;
                if (d[i] <= 0f || d[i] > band) continue;
                double ax = cx - (x + .5), ay = cy - (y + .5), l = Math.hypot(ax, ay);
                double cos = (n[2 * i] * ax + n[2 * i + 1] * ay) / l;
                worst = Math.max(worst, Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos)))));
            }
        }
        return worst;
    }

    @Test public void distanceIsEuclideanAndSubpixelOnACircle() {
        int side = 96;
        float cx = 48.3f, cy = 47.6f, r = 40.2f;
        float[] d = ContourDistance.field(disc(side, cx, cy, r), side, side);
        double worst = 0;
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                float v = d[y * side + x];
                if (v <= 0f || v > 12f) continue;
                double e = Math.abs(v - (r - Math.hypot(x + .5 - cx, y + .5 - cy)));
                if (e > worst) System.out.println("DBG " + x + "," + y + " v=" + v + " true=" + (r - Math.hypot(x + .5 - cx, y + .5 - cy)));
                worst = Math.max(worst, e);
            }
        }
        assertTrue("distance error " + worst, worst < .35);
    }

    @Test public void normalsFollowTheContourWithoutChamferFacets() {
        int side = 96;
        float cx = 48.3f, cy = 47.6f, r = 40.2f;
        float[] d = ContourDistance.field(disc(side, cx, cy, r), side, side);
        double refraction = worstAngle(d, ContourDistance.normals(d, side, side, ContourDistance.REFRACTION_SIGMA),
                side, cx, cy, 8f);
        double lighting = worstAngle(d, ContourDistance.normals(d, side, side, ContourDistance.LIGHTING_SIGMA),
                side, cx, cy, 8f);
        double chamfer = worstAngle(chamfer(disc(side, cx, cy, r), side), ContourDistance.normals(
                chamfer(disc(side, cx, cy, r), side), side, side, 0f), side, cx, cy, 8f);
        System.out.printf("normal error: chamfer(before) %.2f deg, refraction %.2f deg, lighting %.2f deg%n",
                chamfer, refraction, lighting);
        assertTrue("refraction normal error " + refraction, refraction < 4.0);
        assertTrue("lighting normal error " + lighting, lighting < 2.5);
        assertTrue("better than the chamfer field it replaces", lighting < chamfer / 3);
    }

    /** The field before the seventh round: binarized at alpha 128, 3-4 chamfer. Reference only. */
    static float[] chamfer(int[] coverage, int side) {
        float[] d = new float[coverage.length];
        for (int i = 0; i < d.length; i++) d[i] = coverage[i] >>> 24 >= 128 ? 32 : 0f;
        for (int y = 1; y + 1 < side; y++) {
            for (int x = 1; x + 1 < side; x++) {
                int i = y * side + x;
                d[i] = Math.min(d[i], Math.min(1f + Math.min(d[i - 1], d[i - side]),
                        1.41421356f + Math.min(d[i - side - 1], d[i - side + 1])));
            }
        }
        for (int y = side - 2; y > 0; y--) {
            for (int x = side - 2; x > 0; x--) {
                int i = y * side + x;
                d[i] = Math.min(d[i], Math.min(1f + Math.min(d[i + 1], d[i + side]),
                        1.41421356f + Math.min(d[i + side - 1], d[i + side + 1])));
            }
        }
        for (int i = 0; i < d.length; i++) d[i] = Math.max(0f, d[i] - .5f);
        return d;
    }

    @Test public void lightingThicknessIsSmoothedInsideOnly() {
        int side = 64;
        float[] d = ContourDistance.field(disc(side, 32f, 32f, 26f), side, side);
        float[] t = ContourDistance.thickness(d, side, side);
        int[] lit = ContourDistance.encodeLighting(d, t, side, side);
        // Masked smoothing: an edge pixel keeps the stroke's half width, not a value diluted by the outside.
        int edge = 32 * side + 6;
        assertTrue(d[edge] > 0f && d[edge] < 1.5f);
        float encoded = (lit[edge] >> 16 & 0xff) * ContourDistance.RANGE / 255f;
        assertEquals(t[edge], encoded, 1.5f);
    }
}
