package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;

/**
 * P0A (14/12/2026): the foreground polarity of the unlocked live-update chip, from the material
 * actually composed behind it rather than from the notification's declared colour. Pure, for tests.
 *
 * <p>Device evidence (OULG_INSTALLERX_20261214, sample_05): with the chip on its own region the
 * pixels under the pill over a black app were #000000, not the declared tint #AFD18C at the
 * region's alpha, while Samsung's foreground stayed #252525 (1.37:1). How much of the region tint
 * the compositor shows is therefore not known from the client side. The backdrop is measured
 * (outside the status bar window) and the composed luminance is bracketed between "tint not shown"
 * and "tint shown at its full region alpha"; an ink is judged by its worst contrast in that bracket,
 * over both the backdrop's mean and its bright end (p90).</p>
 *
 * <p>The native ink is kept whenever it reaches {@link #TARGET}. The opposite pole is used only when
 * it is clearly better ({@link #GAIN}); going back to the native ink needs {@link #RELEASE} more
 * contrast than the target, so a backdrop near the boundary does not make the chip flicker.</p>
 */
final class LiveChipContrast {
    private LiveChipContrast() {}

    /** WCAG AA for normal text; the chip's text is small. */
    static final float TARGET = 4.5f;
    /** The opposite ink must beat the native one by this factor to take over. */
    static final float GAIN = 1.25f;
    /** Margin above {@link #TARGET} the native ink needs to come back after a swap. */
    static final float RELEASE = 1.2f;
    /** Neutral foreground only: a coloured text or tint carries meaning and is never recoloured. */
    static final int MAX_CHROMA = 48;

    /** Relative luminance (linear) of an ARGB colour; alpha is ignored. */
    static float luminance(int argb) {
        return ToneGrid.luminance(((argb >> 16) & 255) / 255f, ((argb >> 8) & 255) / 255f, (argb & 255) / 255f);
    }

    static float contrast(float y1, float y2) {
        float hi = Math.max(y1, y2), lo = Math.min(y1, y2);
        return (hi + 0.05f) / (lo + 0.05f);
    }

    /** Whether a foreground colour is achromatic enough to be a polarity ink (#252525 is). */
    static boolean neutral(int argb) {
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) <= MAX_CHROMA;
    }

    /** True for a light ink (closer to white than to black in contrast terms). */
    static boolean light(int argb) {
        float y = luminance(argb);
        return contrast(y, 1f) < contrast(y, 0f);
    }

    /** The pole opposite {@code nativeInk}. */
    static int opposite(int nativeInk) {
        return light(nativeInk) ? 0xff000000 : 0xffffffff;
    }

    /**
     * Candidate composed luminances: backdrop mean and p90 (sRGB codes 0-1, mean colour for the
     * mean), each with the region tint absent and at its full alpha. Null if the reading is unusable.
     */
    static float[] composed(float[] reading, int regionTint) {
        if (reading == null || reading.length < 5) return null;
        for (float v : reading) if (!Float.isFinite(v)) return null;
        float mean = ToneGrid.luminance(reading[2], reading[3], reading[4]);
        float bright = ToneGrid.luminance(reading[1], reading[1], reading[1]);
        float a = ((regionTint >>> 24) & 255) / 255f;
        float tint = luminance(regionTint);
        return new float[] {mean, bright, mean + (tint - mean) * a, bright + (tint - bright) * a};
    }

    /** Lowest contrast of {@code ink} over the composed candidates. */
    static float worst(int ink, float[] composed) {
        float y = luminance(ink), w = Float.MAX_VALUE;
        for (float c : composed) w = Math.min(w, contrast(y, c));
        return w;
    }

    /**
     * Whether the opposite ink should be shown. {@code swapped}: the current decision (hysteresis).
     * Unreadable input keeps the current decision.
     */
    static boolean swap(int nativeInk, float[] composed, boolean swapped) {
        if (composed == null || composed.length == 0) return swapped;
        float own = worst(nativeInk, composed), other = worst(opposite(nativeInk), composed);
        if (!swapped) return own < TARGET && other > own * GAIN;
        return !(own >= TARGET * RELEASE || own >= other);
    }
}
