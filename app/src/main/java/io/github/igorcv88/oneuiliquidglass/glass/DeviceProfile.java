package io.github.igorcv88.oneuiliquidglass.glass;

import android.content.Context;
import android.util.DisplayMetrics;

/**
 * Pure display-geometry helper for multi-device and foldable optics scaling
 * (e.g. Galaxy S25 Ultra {@code pa3q} and Galaxy Z Fold 8 {@code h8q} cover / inner displays).
 *
 * <p>Baseline pixel parameters in the module were tuned on a {@value #BASELINE_DPI} dpi
 * ({@value #BASELINE_DENSITY}x) portrait display. Use {@link #scalePx(int)} to keep optical
 * radii and bevels physically consistent across different densities and unfolded screens.</p>
 */
public final class DeviceProfile {
    public enum DisplayClass {
        /** Phone portrait or foldable cover display ({@code widthDp < 600}). */
        COMPACT,
        /** Foldable unfolded inner display, tablet, or wide landscape ({@code widthDp >= 600}). */
        WIDE
    }

    public static final int BASELINE_DPI = 560;
    public static final float BASELINE_DENSITY = BASELINE_DPI / 160f;
    public static final float WIDE_BREAKPOINT_DP = 600f;
    public static final float CENTER_GRID_WIDTH_RATIO = 0.80f;

    public final int widthPx;
    public final int heightPx;
    public final float density;
    public final float widthDp;
    public final float heightDp;
    public final DisplayClass displayClass;
    public final boolean foldableUnfolded;

    private DeviceProfile(int widthPx, int heightPx, float density) {
        this.widthPx = Math.max(0, widthPx);
        this.heightPx = Math.max(0, heightPx);
        this.density = density > 0f && Float.isFinite(density) ? density : BASELINE_DENSITY;
        this.widthDp = this.widthPx / this.density;
        this.heightDp = this.heightPx / this.density;
        this.displayClass = this.widthDp >= WIDE_BREAKPOINT_DP ? DisplayClass.WIDE : DisplayClass.COMPACT;
        this.foldableUnfolded = Math.min(this.widthDp, this.heightDp) >= WIDE_BREAKPOINT_DP;
    }

    /** Creates a profile from raw display dimensions and logical density. */
    public static DeviceProfile fromMetrics(int widthPx, int heightPx, float density) {
        return new DeviceProfile(widthPx, heightPx, density);
    }

    /** Creates a profile from the given context's current {@link DisplayMetrics}. */
    public static DeviceProfile fromContext(Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return fromMetrics(dm.widthPixels, dm.heightPixels, dm.density);
    }

    /** Creates a profile from system {@link DisplayMetrics}, or {@code null} if unavailable. */
    public static DeviceProfile fromSystem() {
        try {
            DisplayMetrics dm = android.content.res.Resources.getSystem().getDisplayMetrics();
            if (dm == null || !(dm.density > 0f)) return null;
            return fromMetrics(dm.widthPixels, dm.heightPixels, dm.density);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** Scales a pixel value tuned at {@value #BASELINE_DPI} dpi to match this display's density. */
    public int scalePx(int baselinePx) {
        if (baselinePx <= 0) return 0;
        return Math.max(1, Math.round(baselinePx * (density / BASELINE_DENSITY)));
    }

    /** Scales a floating-point optical distance (e.g. bevel width or corner radius) by density. */
    public float scalePx(float baselinePx) {
        if (!(baselinePx > 0f) || !Float.isFinite(baselinePx)) return 0f;
        return baselinePx * (density / BASELINE_DENSITY);
    }

    /** Returns true when a QS container spans the full-width central grid on this display. */
    public boolean isCenterGridWidth(int containerWidthPx) {
        return widthPx > 0 && containerWidthPx >= widthPx * CENTER_GRID_WIDTH_RATIO;
    }
}
