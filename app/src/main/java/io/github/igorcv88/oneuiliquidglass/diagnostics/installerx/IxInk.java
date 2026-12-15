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
    /** Median plate luma at or above which text turns dark (the shade's style midpoint, 0.48..0.62). */
    static final float DARK_FROM = 0.55f;

    static int decide(float[] stats) {
        if (stats == null || stats.length < 1 || !(stats[0] >= 0f) || stats[0] > 1f) return UNKNOWN;
        return stats[0] >= DARK_FROM ? DARK_INK : LIGHT_INK;
    }

    /** Separator hairline colour: from the decision, else the old fill-based guess. */
    static int separator(int ink, int fill) {
        if (ink == DARK_INK) return 0x38000000;
        if (ink == LIGHT_INK) return 0x48ffffff;
        return ((fill >> 16) & 0xff) > 150 ? 0x35000000 : 0x40ffffff;
    }

    static String name(int ink) { return ink == DARK_INK ? "dark" : ink == LIGHT_INK ? "light" : "unknown"; }
}
