package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Top-edge dark feather gradient curve inspired by Duoasa/Liquid-Glass-Design-Spec
 * (liquid-glass.md §2.4, MIT).
 *
 * <p>Keeps bare floating chrome (status bar, header clock, top QS icons, and popup titles)
 * legible when {@code panelblurcap} is low/zero, while leaving the glass cards and backdrop
 * below the feather zone completely untouched and sharp.
 */
public final class TopFeatherGradient {
    public static final float DEFAULT_START_OPACITY = 0.68f;
    public static final float DEFAULT_FLOOR_OPACITY = 0.0f;
    public static final float DEFAULT_ANCHOR_FRAC = 0.08f;
    public static final float DEFAULT_FEATHER_FRAC = 0.24f;
    public static final float DEFAULT_EXPONENT = 1.65f;
    public static final int DEFAULT_STOPS = 16;
    /** Only apply when panel blur is absent or very light (sharp glass mode). */
    public static final int MAX_PANEL_BLUR_PX = 12;

    private TopFeatherGradient() {}

    /**
     * Evaluates the feather opacity at normalized screen Y {@code yFrac} in {@code [0, 1]} using
     * a Hermite smoothstep decay raised to {@code exponent}.
     */
    public static float alpha(float yFrac, float startOpacity, float floorOpacity,
            float anchorFrac, float featherFrac, float exponent) {
        float start = clamp01(startOpacity);
        float floor = Math.min(start, clamp01(floorOpacity));
        float anchor = clamp01(anchorFrac);
        float feather = Math.max(0f, Math.min(1f - anchor, featherFrac));
        float exp = Math.max(0.1f, exponent);
        if (yFrac <= anchor) return start;
        if (feather <= 0f || yFrac >= anchor + feather) return floor;
        float t = (yFrac - anchor) / feather;
        float smooth = t * t * (3f - 2f * t);
        float remain = 1f - smooth;
        float decay = (float) Math.pow(Math.max(0f, remain), exp);
        return floor + (start - floor) * decay;
    }

    /** Convenience overload using the default Fold 8 sharp-glass feather curve. */
    public static float defaultAlpha(float yFrac) {
        return alpha(yFrac, DEFAULT_START_OPACITY, DEFAULT_FLOOR_OPACITY,
                DEFAULT_ANCHOR_FRAC, DEFAULT_FEATHER_FRAC, DEFAULT_EXPONENT);
    }

    /**
     * Returns whether the top feather should be visible for the current shade state.
     * Never activates on the lockscreen or when strong panel blur already separates chrome.
     */
    public static boolean shouldShow(boolean unlockedShade, int panelBlurCap, float reveal) {
        return unlockedShade && panelBlurCap >= 0 && panelBlurCap <= MAX_PANEL_BLUR_PX
                && Float.isFinite(reveal) && reveal > 0.01f;
    }

    /**
     * Builds evenly spaced stop positions from {@code 0} through {@code anchor + feather}
     * (plus {@code 1f} when {@code floor > 0}) for smooth banding-free linear gradients.
     */
    public static float[] positions(int stops, float anchorFrac, float featherFrac) {
        int n = Math.max(3, stops);
        float anchor = clamp01(anchorFrac);
        float end = Math.min(1f, anchor + Math.max(0f, featherFrac));
        float[] pos = new float[n];
        pos[0] = 0f;
        pos[1] = anchor;
        int tail = n - 2;
        for (int i = 0; i < tail; i++) {
            float f = tail == 1 ? 1f : (float) (i + 1) / (float) tail;
            pos[2 + i] = anchor + (end - anchor) * f;
        }
        pos[n - 1] = end;
        return pos;
    }

    /** Returns ARGB black stops corresponding to {@link #positions}. */
    public static int[] argbStops(float[] positions, float startOpacity, float floorOpacity,
            float anchorFrac, float featherFrac, float exponent) {
        int[] colors = new int[positions.length];
        for (int i = 0; i < positions.length; i++) {
            float a = alpha(positions[i], startOpacity, floorOpacity, anchorFrac, featherFrac, exponent);
            colors[i] = (Math.round(clamp01(a) * 255f) & 0xff) << 24;
        }
        return colors;
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v)) return 0f;
        return v < 0f ? 0f : Math.min(1f, v);
    }
}
