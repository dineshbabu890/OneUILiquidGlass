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
record Contour(long hash, int left, int top, int right, int bottom) {
    static final float QUANTUM = 4f;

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
        return new Contour(h, Math.round(b.left * QUANTUM), Math.round(b.top * QUANTUM), Math.round(b.right * QUANTUM),
                Math.round(b.bottom * QUANTUM));
    }

    boolean empty() {
        return left == right || top == bottom;
    }
}
