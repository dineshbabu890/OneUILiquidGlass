package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * Identity of a glyph's effective outline: the path actually filled (text path, or the OEM's
 * stroked outline after stroking), approximated to line segments and quantized to a quarter pixel,
 * hashed with its bounds. Two draws share a distance field exactly when their contours match,
 * whatever Typeface object or HEGT instance produced them; a contour never reuses another shape's
 * field. Holds no glyph content (only a hash and bounds).
 */
record Contour(long hash, long shape, int left, int top, int right, int bottom) {
    static final float QUANTUM = 4f;
    /** Shape hash resolution: 1/SHAPE_STEPS of the contour's height. */
    static final float SHAPE_STEPS = 256f;

    static Contour of(Path path) {
        float[] pts = path.approximate(.25f);
        long h = 1125899906842597L;
        for (int i = 0; i + 2 < pts.length; i += 3) {
            h = 31 * h + Math.round(pts[i + 1] * QUANTUM);
            h = 31 * h + Math.round(pts[i + 2] * QUANTUM);
            // Contour breaks: approximate repeats the fraction at a move; keep it in the hash.
            h = 31 * h + (i > 0 && pts[i] == pts[i - 3] ? 1 : 0);
        }
        h = 31 * h + path.getFillType().ordinal();
        RectF b = new RectF();
        path.computeBounds(b, true);
        return new Contour(h, shapeOf(path, b), Math.round(b.left * QUANTUM), Math.round(b.top * QUANTUM),
                Math.round(b.right * QUANTUM), Math.round(b.bottom * QUANTUM));
    }

    /**
     * Round 16d: the same outline at another size and position has the same shape hash. The
     * outline is flattened with a tolerance proportional to its height and its points normalised
     * to its bounds, so a figure that only scales (the wake / AOD transition animates the clock's
     * size) can reuse its distance field instead of starting flat and being rastered again.
     */
    static long shapeOf(Path path, RectF b) {
        float height = Math.max(b.height(), 1e-3f);
        float[] pts = path.approximate(height / 1024f);
        long h = 1469598103934665603L;
        for (int i = 0; i + 2 < pts.length; i += 3) {
            h = 31 * h + Math.round((pts[i + 1] - b.left) / height * SHAPE_STEPS);
            h = 31 * h + Math.round((pts[i + 2] - b.top) / height * SHAPE_STEPS);
            h = 31 * h + (i > 0 && pts[i] == pts[i - 3] ? 1 : 0);
        }
        h = 31 * h + Math.round(b.width() / height * SHAPE_STEPS);
        return 31 * h + path.getFillType().ordinal();
    }

    float height() {
        return (bottom - top) / QUANTUM;
    }

    float leftPx() {
        return left / QUANTUM;
    }

    float topPx() {
        return top / QUANTUM;
    }

    boolean empty() {
        return left == right || top == bottom;
    }
}
