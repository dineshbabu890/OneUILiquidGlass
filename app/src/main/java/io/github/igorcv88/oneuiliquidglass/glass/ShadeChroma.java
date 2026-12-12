package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Round R3: how colourful the backdrop behind an unlocked-shade card is, as one continuous share
 * (0 neutral, 1 colourful), and the gain a neutral / colourful pair of controls gives it.
 *
 * <p>Separate from luminance: a white backdrop is a high-luma neutral, a dark grey a low-luma neutral,
 * and both read 0 here; the luminance weight (BodyLift.adaptiveWeight) stays what it was. The colour is
 * never inferred from the ink's polarity.</p>
 *
 * <p>Colourfulness: the sRGB chroma {@code c = max - min} relative to {@code max + PEDESTAL}. The pedestal
 * keeps the ratio bounded near black (no division by a luma close to zero, and a dark noisy pixel's
 * chroma does not read as saturated); a second smoothstep on {@code max} fades the share out below
 * DARK_HI, where hue is not perceived. Both steps are C1, so the gain moves without a jump as the eased
 * backdrop moves.</p>
 *
 * <p>Gain: {@code neutral + (chroma - neutral) * share}. With both controls at 1 it is exactly 1 (no
 * arithmetic on the R2 path), so the defaults reproduce R2 bit for bit.</p>
 */
public final class ShadeChroma {
    private ShadeChroma() {}

    /** Relative-chroma band of the transition, the pedestal, and the dark fade (max channel). */
    public static final float SAT_LO = 0.12f, SAT_HI = 0.40f, PEDESTAL = 0.10f, DARK_LO = 0.03f, DARK_HI = 0.12f;

    /** Colourfulness of an sRGB colour (0-1 per channel): 0 neutral or unknown, 1 colourful. */
    public static float share(float r, float g, float b) {
        if (!Float.isFinite(r) || !Float.isFinite(g) || !Float.isFinite(b)) return 0f;
        r = clamp(r); g = clamp(g); b = clamp(b);
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        float relative = (max - min) / (max + PEDESTAL);
        return smoothstep(SAT_LO, SAT_HI, relative) * smoothstep(DARK_LO, DARK_HI, max);
    }

    public static float share(float[] rgb) {
        return rgb == null || rgb.length < 3 ? 0f : share(rgb[0], rgb[1], rgb[2]);
    }

    /**
     * The gain over {@code rgb}: neutral and colourful mixed by {@link #share}. Exactly 1 when both are
     * 1; an unknown colour takes the neutral gain.
     */
    public static float gain(float[] rgb, float neutral, float chroma) {
        if (neutral == 1f && chroma == 1f) return 1f;
        float n = finite(neutral), c = finite(chroma);
        if (n == c) return n;
        return n + (c - n) * share(rgb);
    }

    private static float finite(float v) { return Float.isFinite(v) ? Math.max(0f, Math.min(2f, v)) : 1f; }
    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
    static float smoothstep(float lo, float hi, float x) {
        float t = clamp((x - lo) / (hi - lo));
        return t * t * (3f - 2f * t);
    }
}
