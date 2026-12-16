package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import java.util.ArrayList;
import java.util.List;

/**
 * Geometry of the outer blur (ix.outblur): the whole window except the card.
 *
 * <p>On this compositor each blur region of a layer samples what was composed before it and blurs
 * only within its own rectangle: a full-window region over the card either covers the card's lens
 * or, drawn first, is what the card's lens blurs again; and thin regions come out flat. The outer
 * blur is therefore four strips around the card's box plus one square of the corner radius at each
 * corner. The squares reach under the card's rounded corners (drawn before the card, which covers
 * them), so the blur follows the arc exactly with no unblurred sliver; only the card's corner
 * patches sample the outer blur there. Device test 2 of the cut version (row and column slices that
 * stopped at the arc) left the corners visibly bare: slices of a few pixels blur to a flat tone.
 */
final class IxOuter {
    private IxOuter() {}

    /**
     * Rectangles {left, top, right, bottom} in window coordinates covering [0, width] x [0, height]
     * outside the card (left, top, card width and height, corner radius r).
     */
    static List<float[]> cover(float width, float height, float left, float top, float w, float h, float r) {
        List<float[]> out = new ArrayList<>();
        float right = left + w, bottom = top + h;
        add(out, 0, 0, width, top);
        add(out, 0, bottom, width, height);
        add(out, 0, top, left, bottom);
        add(out, right, top, width, bottom);
        r = (float) Math.ceil(Math.max(0f, Math.min(r, Math.min(w, h) / 2f)));
        add(out, left, top, left + r, top + r);
        add(out, right - r, top, right, top + r);
        add(out, left, bottom - r, left + r, bottom);
        add(out, right - r, bottom - r, right, bottom);
        return out;
    }

    private static void add(List<float[]> out, float l, float t, float r, float b) {
        if (r - l >= 0.5f && b - t >= 0.5f) out.add(new float[]{l, t, r, b});
    }
}
