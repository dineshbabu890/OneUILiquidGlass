package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * PR 235 R5d: the ink of a surface that draws its own material over the card, judged on what is
 * actually drawn under its text instead of on the shade's scene.
 *
 * <p>Device R5c, CONTRAST t=33.5 s (gen 28, dark ink chosen for the scene): ordinary cards were light
 * (about 163/158/153) with legible black text, but the media card, its art at 70% over the glass with
 * Samsung's dark film removed, measured about 46/41/43 under a black title, and the footer's actions
 * (Notification settings, Clear) drew black labels on their own 40/40/40 pills. Both took the scene's
 * swap: the media row because its art was no longer opaque, the footer through the shelf's walk.
 *
 * <p>Rules (pure; the hooks measure the inputs):
 * <ul>
 * <li>a front layer (the art, a button's fill) covering less than {@link #OWNED} of its body leaves
 *   the decision to the scene ({@link Decision#SCENE});</li>
 * <li>otherwise the body is the front composited over what is behind it (sRGB values, source-over) and
 *   the ink is the one with the larger WCAG contrast on it, light or dark;</li>
 * <li>a previous decision holds until the other ink's contrast is {@link #HOLD} times larger, so a
 *   body near the crossing (sRGB about 0.46) does not flip on small changes;</li>
 * <li>an art shown opaque (alpha 1) keeps Samsung's own ink ({@link Decision#NATIVE}), as an art of
 *   unknown luminance does once it owns its body.</li>
 * </ul>
 */
public final class SurfaceInk {
    private SurfaceInk() { }

    public enum Decision { SCENE, NATIVE, LIGHT, DARK }

    /** Share of the body a front layer must cover to own the ink. */
    public static final float OWNED = .5f;
    /** Contrast ratio the other ink must win by to replace a previous decision. */
    public static final float HOLD = 1.25f;

    /** sRGB value (0-1) to linear light. */
    static float linear(float c) {
        c = clamp(c);
        return c <= .04045f ? c / 12.92f : (float) Math.pow((c + .055f) / 1.055f, 2.4);
    }
    /** WCAG contrast of white on a body of this sRGB grey value. */
    public static float whiteContrast(float body) { return 1.05f / (linear(body) + .05f); }
    /** WCAG contrast of black on a body of this sRGB grey value. */
    public static float blackContrast(float body) { return (linear(body) + .05f) / .05f; }

    /** The ink with the larger contrast on {@code body} (sRGB), {@code previous} kept within HOLD. */
    public static Decision onBody(float body, Decision previous) {
        if (!Float.isFinite(body)) return Decision.SCENE;
        float white = whiteContrast(body), black = blackContrast(body);
        if (previous == Decision.LIGHT && black < white * HOLD) return Decision.LIGHT;
        if (previous == Decision.DARK && white < black * HOLD) return Decision.DARK;
        return white >= black ? Decision.LIGHT : Decision.DARK;
    }

    /** Source-over of a front value at {@code alpha} on a back value (sRGB). */
    static float over(float front, float alpha, float back) {
        return clamp(front) * clamp(alpha) + clamp(back) * (1f - clamp(alpha));
    }

    /**
     * The media card's ink. art: the art's mean sRGB luma (NaN unknown); alpha: the art's drawn alpha
     * (1 native, the configured opacity while glass is behind); glass: the card body's sRGB luma under
     * the art (NaN unknown).
     */
    public static Decision media(float art, float alpha, float glass, Decision previous) {
        if (!Float.isFinite(alpha) || alpha >= .999f) return Decision.NATIVE;
        if (alpha < OWNED) return Decision.SCENE;
        if (!Float.isFinite(art)) return Decision.NATIVE;
        float back = Float.isFinite(glass) ? glass : art;
        return onBody(over(art, alpha, back), previous);
    }

    /**
     * A text view's own fill (ARGB as drawn, 0 when none or unknown) over a back value (sRGB; NaN:
     * unknown, then the fill must cover it alone).
     */
    public static Decision onFill(int fill, float back, Decision previous) {
        float alpha = (fill >>> 24) / 255f;
        if (alpha < OWNED) return Decision.SCENE;
        float luma = BodyLift.luma(((fill >> 16) & 255) / 255f, ((fill >> 8) & 255) / 255f, (fill & 255) / 255f);
        if (!Float.isFinite(back)) {
            if (alpha < .95f) return Decision.SCENE;
            back = luma;
        }
        return onBody(over(luma, alpha, back), previous);
    }

    /** The swap to request for a decision, given the theme's own ink (true: light text). */
    public static boolean swap(Decision d, boolean nativeLightText, boolean sceneSwap) {
        switch (d) {
            case LIGHT: return !nativeLightText;
            case DARK: return nativeLightText;
            case NATIVE: return false;
            default: return sceneSwap;
        }
    }

    /** Rec. 709 luma of sRGB values, as the shade's model measures bodies (BodyLift.luma). */
    public static float luma(float r, float g, float b) { return BodyLift.luma(r, g, b); }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
