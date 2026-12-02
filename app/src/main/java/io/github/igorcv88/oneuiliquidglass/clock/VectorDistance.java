package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Path;

/**
 * Exact distance to the glyph's vector outline near the contour (round 15).
 *
 * <p>Owner's photos after 6ba96c9: with the bevel off, the 2 px rim rose and fell in thickness
 * along the stroke; with it on, the bevel looked pixelated. Host measurement on an analytic ring:
 * the rim's brightness had an octagonal (45-degree) modulation of ~7%. The field came from an
 * anti-aliased Euclidean distance transform of the rasterized coverage (Gustavson's area-to-edge
 * model): its edge estimate errs by a fraction of a pixel depending on the edge angle and sub-pixel
 * position, which a 2 px rim shows as thickness steps and the bevel (normals from that field) as
 * noisy refraction and relief.</p>
 *
 * <p>Here the outline itself is flattened ({@link Path#approximate}) into segments in raster
 * coordinates, and every pixel within {@link #BAND} raster pixels of the contour takes its exact
 * Euclidean distance to the nearest segment; the coverage only decides inside/outside. Farther
 * pixels keep the transform's value (the band covers the encoded range, the rim and the bevel).
 * Cost: each segment visits its bounding box grown by the band, a few million distance tests
 * for a tall figure, on the field worker.</p>
 */
final class VectorDistance {
    static final float BAND = 48f;
    /** Host A/B only (round-15 boards); always on in production. */
    static volatile boolean enabled = true;
    /** Flattening tolerance, in raster pixels. */
    static final float TOLERANCE = .05f;

    /** Segments (x0, y0, x1, y1)* of the outline in raster coordinates, or null when unavailable. */
    static float[] segments(Path outline, float scale, float left, float top) {
        float[] pts;
        try {
            pts = outline.approximate(TOLERANCE / Math.max(scale, 1e-3f));
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
        if (pts == null || pts.length < 6) return null;
        int n = pts.length / 3;
        float[] out = new float[n * 4 + 8];
        int count = 0;
        float startX = 0, startY = 0, px = 0, py = 0;
        boolean open = false;
        for (int i = 0; i < n; i++) {
            float f = pts[3 * i], x = (pts[3 * i + 1] - left) * scale, y = (pts[3 * i + 2] - top) * scale;
            boolean jump = !open || f == pts[3 * (i - 1)];
            if (jump) {
                if (open) count = close(out, count, px, py, startX, startY);
                startX = x;
                startY = y;
                open = true;
            } else if (x != px || y != py) {
                if (count + 8 > out.length) out = java.util.Arrays.copyOf(out, out.length * 2);
                out[count++] = px;
                out[count++] = py;
                out[count++] = x;
                out[count++] = y;
            }
            px = x;
            py = y;
        }
        if (open) count = close(out, count, px, py, startX, startY);
        return count == 0 ? null : java.util.Arrays.copyOf(out, count);
    }

    /** Closes a contour whose last point is not its first (the close verb may not be emitted). */
    private static int close(float[] out, int count, float px, float py, float sx, float sy) {
        if (Math.abs(px - sx) < 1e-4f && Math.abs(py - sy) < 1e-4f) return count;
        out[count++] = px;
        out[count++] = py;
        out[count++] = sx;
        out[count++] = sy;
        return count;
    }

    /**
     * Only the pieces of the outline that are on the filled shape's boundary (round 16): fonts draw
     * some figures with overlapping contours (the 4's bar crossing its stem), and the parts of those
     * contours buried inside the fill are not edges. Each segment is cut into pieces of at most one
     * raster pixel; a piece whose two sides (one pixel along its normal) are both covered is dropped.
     */
    static float[] boundary(float[] seg, int[] coverage, int width, int height) {
        float[] out = new float[seg.length * 2 + 16];
        int count = 0;
        for (int s = 0; s + 3 < seg.length; s += 4) {
            float x0 = seg[s], y0 = seg[s + 1], x1 = seg[s + 2], y1 = seg[s + 3];
            float dx = x1 - x0, dy = y1 - y0, len = (float) Math.hypot(dx, dy);
            if (len < 1e-5f) continue;
            float nx = -dy / len, ny = dx / len;
            int pieces = Math.max(1, (int) Math.ceil(len));
            // Runs of consecutive boundary pieces are emitted as one segment (cost: the refinement
            // visits a band around every segment, so 1 px pieces multiplied its work).
            int runStart = -1;
            for (int k = 0; k <= pieces; k++) {
                boolean keep = false;
                if (k < pieces) {
                    float tm = (k + .5f) / pieces;
                    float mx = x0 + dx * tm, my = y0 + dy * tm;
                    keep = !(covered(coverage, width, height, mx + nx, my + ny)
                            && covered(coverage, width, height, mx - nx, my - ny));
                }
                if (keep && runStart < 0) runStart = k;
                if (!keep && runStart >= 0) {
                    float t0 = runStart / (float) pieces, t1 = k / (float) pieces;
                    if (count + 4 > out.length) out = java.util.Arrays.copyOf(out, out.length * 2);
                    out[count++] = x0 + dx * t0;
                    out[count++] = y0 + dy * t0;
                    out[count++] = x0 + dx * t1;
                    out[count++] = y0 + dy * t1;
                    runStart = -1;
                }
            }
        }
        return count == 0 ? null : java.util.Arrays.copyOf(out, count);
    }

    private static boolean covered(int[] coverage, int width, int height, float x, float y) {
        int px = (int) Math.floor(x), py = (int) Math.floor(y);
        if (px < 0 || py < 0 || px >= width || py >= height) return false;
        return (coverage[py * width + px] >>> 24) >= 192;
    }

    /**
     * Replaces {@code signed} (positive inside) within the band by the exact distance to the
     * segments; the sign is the existing one (coverage). Returns the number of pixels replaced.
     */
    static int refine(float[] signed, int width, int height, float[] seg) {
        int n = width * height;
        float[] best = new float[n];
        java.util.Arrays.fill(best, Float.MAX_VALUE);
        int r = (int) Math.ceil(BAND);
        for (int s = 0; s + 3 < seg.length; s += 4) {
            float x0 = seg[s], y0 = seg[s + 1], x1 = seg[s + 2], y1 = seg[s + 3];
            float dx = x1 - x0, dy = y1 - y0, len2 = dx * dx + dy * dy;
            int minX = Math.max(0, (int) Math.floor(Math.min(x0, x1)) - r);
            int maxX = Math.min(width - 1, (int) Math.ceil(Math.max(x0, x1)) + r);
            int minY = Math.max(0, (int) Math.floor(Math.min(y0, y1)) - r);
            int maxY = Math.min(height - 1, (int) Math.ceil(Math.max(y0, y1)) + r);
            for (int y = minY; y <= maxY; y++) {
                float cy = y + .5f;
                int row = y * width;
                for (int x = minX; x <= maxX; x++) {
                    float cx = x + .5f;
                    float t = len2 > 0 ? ((cx - x0) * dx + (cy - y0) * dy) / len2 : 0f;
                    t = t < 0 ? 0 : t > 1 ? 1 : t;
                    float ex = x0 + t * dx - cx, ey = y0 + t * dy - cy;
                    float d2 = ex * ex + ey * ey;
                    if (d2 < best[row + x]) best[row + x] = d2;
                }
            }
        }
        float band2 = BAND * BAND;
        int replaced = 0;
        for (int i = 0; i < n; i++) {
            if (best[i] > band2) continue;
            float d = (float) Math.sqrt(best[i]);
            signed[i] = signed[i] >= 0f ? d : -d;
            replaced++;
        }
        return replaced;
    }

    private VectorDistance() {}
}
