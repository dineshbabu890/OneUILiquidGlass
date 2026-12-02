package io.github.igorcv88.oneuiliquidglass.glass;

/** Toast-only surface separation, independent of the foreground's already adequate contrast.
 * Over a very bright backdrop, a white additive rim and white tint cannot delineate the pane.
 * Ramp in a restrained neutral veil and absorbing hairline, leaving ordinary/dark scenes alone.
 * These are starting calibration values, not display-specific measurements.
 */
public final class ToastSurfaceContrast {
    private ToastSurfaceContrast() {}
    static float strength(float luma, boolean darkInk) {
        if (!darkInk || !Float.isFinite(luma)) return 0f;
        float x = Math.max(0f, Math.min(1f, (luma - .72f) / .28f));
        return x * x * (3f - 2f * x);
    }
    public static int bodyVeil(float luma, boolean darkInk) {
        return Math.round(26f * strength(luma, darkInk)) << 24;
    }
    public static int rimAlpha(float luma, boolean darkInk) {
        return Math.round(42f * strength(luma, darkInk));
    }
}
