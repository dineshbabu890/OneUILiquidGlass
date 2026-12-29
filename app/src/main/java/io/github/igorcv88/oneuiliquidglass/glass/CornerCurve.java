package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Continuous corners for the contour of notification cards. A circular corner jumps from no curvature
 * to 1 / r where the straight side ends, which a thin line makes visible. This one starts earlier and
 * tightens gradually: a superellipse |x|^n + |y|^n = extent^n that cuts the corner where the circle of
 * radius r does. Traced on the iOS reference: extent 1.2-1.5 r, n 2.4-3.4.
 *
 * <p>The compositor's blur region stays circular (it knows no other corner). At 86 px the two outlines
 * differ by about 1 px each way, under the contour line.</p>
 */
final class CornerCurve {
    private CornerCurve() {}
    /** Length of the curve along each side, in radii. */
    static final float REACH = 1.33f;
    /** Diagonal inset relative to the circle's: shares the difference between both sides of the region. */
    static final float DIAGONAL = 0.97f;
    /** Radius of a circular clip that never cuts the curve, relative to r. */
    static final float CLIP = 0.96f;

    /** Where the curve starts, from the corner: up to {@link #REACH} radii, at most half the short side. */
    static float extent(float r, float half) {
        return r <= 0f ? 0f : Math.max(Math.min(r, half), Math.min(r * REACH, half));
    }

    /** The exponent that keeps the diagonal; 2, a circle, when there is no room to start earlier. */
    static float exponent(float r, float extent) {
        if (!(r > 0f) || extent <= r) return 2f;
        double k = extent / r, diagonal = 1 - (1 - DIAGONAL) * Math.min(1, (k - 1) / (REACH - 1));
        return (float) (-Math.log(2) / Math.log(1 - (1 - Math.sqrt(.5)) * diagonal / k));
    }
}
