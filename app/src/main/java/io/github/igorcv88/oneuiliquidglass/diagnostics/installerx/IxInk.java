package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/**
 * The foreground decision of one InstallerX operation dialog, from the effective luminance of its
 * plate as it is on screen (backdrop, dim, blur, tint and the compositor's lens together, measured by
 * SystemUI through {@link IxBackdropContract}). Owned by the dialog's window; shared with no other
 * surface. UNKNOWN keeps the app's own colours.
 */
final class IxInk {
    private IxInk() {}

    static final int UNKNOWN = 0, LIGHT_INK = 1, DARK_INK = 2;
    /** The early reading is on its way: text is held (drawn transparent) instead of flashing native. */
    static final int PENDING = 3;
    /** A later reading changes a decision only past this distance from {@link #DARK_FROM}. */
    static final float HYSTERESIS = 0.08f;
    /** Median plate luma at or above which text turns dark (the shade's style midpoint, 0.48..0.62). */
    static final float DARK_FROM = 0.55f;

    static int decide(float[] stats) {
        if (stats == null || stats.length < 1 || !(stats[0] >= 0f) || stats[0] > 1f) return UNKNOWN;
        return decide(stats[0]);
    }

    static int decide(float luma) {
        if (!(luma >= 0f) || luma > 1f) return UNKNOWN;
        return luma >= DARK_FROM ? DARK_INK : LIGHT_INK;
    }

    /** A later reading against the decision in force: near the threshold the current one stays. */
    static int revise(int current, float luma) {
        int next = decide(luma);
        if (next == UNKNOWN) return current == PENDING ? UNKNOWN : current;
        if ((current == DARK_INK || current == LIGHT_INK) && Math.abs(luma - DARK_FROM) < HYSTERESIS) return current;
        return next;
    }

    /**
     * The plate's luminance predicted from the bare backdrop (read before the dialog is on screen):
     * the dim layer darkens it, then the tint fill covers it by its alpha. fillLuma &lt; 0: fill unknown
     * (taken as the backdrop itself).
     */
    static float plate(float backdrop, float dim, int tintAlpha, float fillLuma) {
        return plate(backdrop, dim, 0f, tintAlpha, fillLuma);
    }

    /** As above, with the compositor undoing {@code undim} of the dim inside the lens. */
    static float plate(float backdrop, float dim, float undim, int tintAlpha, float fillLuma) {
        float d = Math.max(0f, Math.min(1f, dim)), u = Math.max(0f, Math.min(0.95f, undim));
        float l = Math.min(1f, backdrop * (1f - d) / (1f - u));
        float a = Math.max(0, Math.min(255, tintAlpha)) / 255f;
        return fillLuma < 0f ? l : l * (1f - a) + fillLuma * a;
    }

    /** Separator hairline colour: from the decision, else the old fill-based guess. */
    static int separator(int ink, int fill) {
        if (ink == DARK_INK) return 0x38000000;
        if (ink == LIGHT_INK) return 0x48ffffff;
        return ((fill >> 16) & 0xff) > 150 ? 0x35000000 : 0x40ffffff;
    }

    /** Ink colours: near-black for light plates, white for dark ones. */
    static final int DARK_RGB = 0x141414, LIGHT_RGB = 0xffffff;
    /** Channel spread above which a colour is semantic (accent, error, badge) and keeps its own value. */
    static final int CHROMA = 48;
    /** Emphasis (distance of the native colour from its own theme's surface) below which text is secondary. */
    static final float PRIMARY_FROM = 0.82f;
    /** Alpha factor of secondary text, so the hierarchy survives the single ink colour. */
    static final float SECONDARY_ALPHA = 0.70f;

    /**
     * Render-time colour of one neutral text run of the dialog: the decided ink, with the native
     * alpha (disabled 38 % stays) and the native hierarchy (onSurfaceVariant-like greys drawn at
     * {@link #SECONDARY_ALPHA}). Semantic colours, and everything while UNKNOWN, stay native.
     */
    static int text(int ink, int argb) {
        if (ink == PENDING) return argb & 0x00ffffff;
        if (ink != DARK_INK && ink != LIGHT_INK) return argb;
        int a = argb >>> 24, r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        if (a == 0 || Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > CHROMA) return argb;
        float l = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f;
        float emphasis = l >= 0.5f ? l : 1f - l;
        if (emphasis < PRIMARY_FROM) a = Math.round(a * SECONDARY_ALPHA);
        return (a << 24) | (ink == DARK_INK ? DARK_RGB : LIGHT_RGB);
    }

    static String name(int ink) {
        return ink == DARK_INK ? "dark" : ink == LIGHT_INK ? "light" : ink == PENDING ? "pending" : "unknown";
    }

    /** Pixels of the mask (alpha > half) that the glyph also covers, over the mask's pixels. */
    static float coverage(int[] glyph, int[] mask) {
        int in = 0, covered = 0;
        for (int i = 0; i < mask.length; i++) {
            if ((mask[i] >>> 24) <= 127) continue;
            in++;
            if ((glyph[i] >>> 24) > 127) covered++;
        }
        return in == 0 ? 1f : covered / (float) in;
    }
}
