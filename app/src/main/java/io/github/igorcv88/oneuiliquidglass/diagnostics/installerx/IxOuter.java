package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import java.util.ArrayList;
import java.util.List;

/**
 * Geometry of the outer blur (ix.outblur): the whole window except the card, as rectangles that do
 * not overlap the card's rounded rectangle.
 *
 * <p>On this compositor each blur region of a layer samples what was composed before it, the
 * layer's earlier regions included: a full-window region over the card either covers the card's
 * lens or, drawn first, is what the card's lens then blurs again. The outer blur is therefore cut
 * around the card: four strips around its box and, in each corner, the area outside the arc as a
 * square plus row and column slices that end where the arc begins (never inside the card). The
 * slices leave a thin unblurred sliver along the arc, at most about r / (n + 4) wide.
 */
final class IxOuter {
    private IxOuter() {}

    /** Slices per half corner. */
    static final int SLICES = 6;
    private static final float S = (float) Math.sqrt(0.5);

    /**
     * Rectangles {left, top, right, bottom} in window coordinates covering [0, width] x [0, height]
     * outside the card (left, top, card width and height, corner radius r).
     */
    static List<float[]> cover(float width, float height, float left, float top, float w, float h, float r, int n) {
        List<float[]> out = new ArrayList<>();
        float right = left + w, bottom = top + h;
        add(out, 0, 0, width, top);
        add(out, 0, bottom, width, height);
        add(out, 0, top, left, bottom);
        add(out, right, top, width, bottom);
        r = Math.max(0f, Math.min(r, Math.min(w, h) / 2f));
        if (r < 1f) return out;
        for (float[] q : corner(r, n)) {
            // q is in the top-left corner's frame [0, r]^2; mirrored into the four corners.
            add(out, left + q[0], top + q[1], left + q[2], top + q[3]);
            add(out, right - q[2], top + q[1], right - q[0], top + q[3]);
            add(out, left + q[0], bottom - q[3], left + q[2], bottom - q[1]);
            add(out, right - q[2], bottom - q[3], right - q[0], bottom - q[1]);
        }
        return out;
    }

    /** The top-left corner's area outside the arc of radius r (centre r, r), without overlap. */
    static List<float[]> corner(float r, int n) {
        List<float[]> out = new ArrayList<>();
        float edge = r * (1f - S); // where the 45 degree point of the arc lies
        add(out, 0, 0, edge, edge);
        float step = (r - edge) / n;
        for (int i = 0; i < n; i++) {
            float a = edge + i * step, b = a + step;
            float reach = arcOffset(r, b); // the arc's distance from the edge at the slice's inner end
            add(out, 0, a, reach, b);      // row along the left edge
            add(out, a, 0, b, reach);      // column along the top edge
        }
        return out;
    }

    /** Distance from the box edge to the arc at depth d along the other axis (0 at d = r). */
    static float arcOffset(float r, float d) {
        float u = r - d;
        return r - (float) Math.sqrt(Math.max(0f, r * r - u * u));
    }

    private static void add(List<float[]> out, float l, float t, float r, float b) {
        if (r - l >= 0.5f && b - t >= 0.5f) out.add(new float[]{l, t, r, b});
    }
}
