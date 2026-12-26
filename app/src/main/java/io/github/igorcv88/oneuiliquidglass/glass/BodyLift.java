package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Body brightness of shade cards (debug.oulg.shadebodylift): the app-side counterpart of the
 * compositor's sf.kclift, for cards whose blur the compositor does not run through an OULG
 * profile (shadetone 3, every blur route of the shade).
 *
 * <p>sf.kclift maps each channel of the lockscreen body, after its dim and tint, through
 * {@code c -> 1 - (1 - c)^(1 + lift)} (sfhook/refract.h, OULG_FS_LIFT_FMT): black and white stay
 * fixed, every value between rises, the map is increasing and clips nothing. The shade card's
 * blur is composited by the compositor below this process's window, so no pixel of it can be
 * read here, and the window's only operation on it is {@code out = rgb + (1 - alpha) * blur}.
 * What can be reproduced exactly is the curve applied to the card's mean body: the measured
 * backdrop (ShadeTone's capture, per channel) under the veil and fill this card draws. Its
 * difference {@code lift(B) - B} is added as light that carries no alpha, as the edge light
 * already is, so</p>
 * <ul>
 *   <li>the card's opacity (veil, fill, shadedarkglass) is untouched;</li>
 *   <li>the backdrop's structure and colour variation keep their amplitude: the added term is
 *       the same over the whole body (lift's own slope around the mean, (1 + lift)(1 - B)^lift,
 *       is not reproduced; over the smooth blur the error is second order in the local
 *       deviation);</li>
 *   <li>over a black or a white body nothing is added; the term grows with lift and is largest
 *       for mid tones, as in the compositor;</li>
 *   <li>each channel takes its own term, so the colour moves as sf.kclift moves it.</li>
 * </ul>
 *
 * <p>Legibility: under light text the lifted body may not become brighter than shadecap (the
 * brightest body a light-text shade card is allowed to show), or than it already was; the term
 * is scaled down to that bound. Dark text on light glass only gains contrast.</p>
 */
public final class BodyLift {
    private BodyLift() {}

    /** Upper bound of the control (as sf.kclift's 0-2). */
    public static final float MAX = 2f;

    /** sf.kclift's transform of one channel. */
    public static float lift(float c, float k) {
        float x = Math.min(1f, Math.max(0f, c));
        if (!(k > 0f)) return x;
        return (float) (1.0 - Math.pow(1.0 - x, 1.0 + k));
    }

    /**
     * The mean body: {@code backdrop} (0-1 sRGB per channel) under each ARGB {@code layers} colour in
     * order, bottom first, each composited source-over with its own alpha. Zero colours are skipped.
     */
    public static void body(float[] backdrop, int[] layers, float[] out) {
        float r = backdrop[0], g = backdrop[1], b = backdrop[2];
        for (int c : layers) {
            float a = (c >>> 24) / 255f;
            if (a <= 0f) continue;
            r = ((c >> 16) & 255) / 255f * a + (1f - a) * r;
            g = ((c >> 8) & 255) / 255f * a + (1f - a) * g;
            b = (c & 255) / 255f * a + (1f - a) * b;
        }
        out[0] = r; out[1] = g; out[2] = b;
    }

    static float luma(float r, float g, float b) { return 0.2126f * r + 0.7152f * g + 0.0722f * b; }

    /*
     * Adaptive body brightness. Body brightness is the most the body is lifted; how much of it a
     * card takes depends on the backdrop under that card, from ShadeTone's capture (ToneGrid):
     * the band's mean luma and its 90th percentile, both of the card's own rows, never the whole
     * screen's mean, and luma, never saturation (a saturated blue is dark: it takes the lift).
     *  - effective luma: the mean pulled halfway to the p90, so a band with bright regions
     *    (a lit window, a white headline in a video) counts as brighter than its mean;
     *  - weight: 1 up to ADAPT_LO, 0 from ADAPT_HI, smoothstep between: a dark or mid coloured
     *    wallpaper (luma 0.1-0.3) takes all of it, a bright video (0.6+) almost none;
     *  - highlights: the term is the same over the whole body, so on the band's p90 body it may
     *    not pass HIGHLIGHT_CEIL: bright regions are not pushed into white;
     *  - continuity: a new weight within HOLD of the one applied is not applied (a playing
     *    video or a scroll re-measures every resample), and GlassDrawable eases every change.
     */
    public static final float ADAPT_LO = 0.30f, ADAPT_HI = 0.75f, BRIGHT_PULL = 0.5f, HOLD = 0.05f, HIGHLIGHT_CEIL = 0.92f;

    /** The luma the adaptation reads: mean pulled toward the p90 (p90 below the mean or unknown: the mean). */
    public static float effectiveLuma(float mean, float p90) {
        if (!Float.isFinite(mean)) return Float.NaN;
        float m = Math.min(1f, Math.max(0f, mean));
        float hi = Float.isFinite(p90) && p90 > m ? Math.min(1f, p90) : m;
        return m + BRIGHT_PULL * (hi - m);
    }

    /** Share of Body brightness for a band of {@code mean} / {@code p90} luma (0-1). Unknown: 0. */
    public static float adaptiveWeight(float mean, float p90) {
        float l = effectiveLuma(mean, p90);
        if (!Float.isFinite(l)) return 0f;
        float t = Math.min(1f, Math.max(0f, (l - ADAPT_LO) / (ADAPT_HI - ADAPT_LO)));
        return 1f - t * t * (3f - 2f * t);
    }

    /**
     * Share of Body brightness for the material the card actually takes (round 8). Light glass
     * chosen over a light backdrop (textswap: dark text on the light glass, VeilMath's swap) is the
     * one case where lifting only adds contrast: the text is dark, and the lifted body's one bound is
     * the highlights (limitHighlights, HIGHLIGHT_CEIL on the band's p90). It takes the whole lift. The
     * fade above ADAPT_LO exists for light text and for the native light glass of the light theme
     * (a bright video almost unlifted), which keep {@link #adaptiveWeight}. Unknown mean: 0.
     */
    public static float weightFor(float mean, float p90, boolean swappedLightGlass) {
        if (!Float.isFinite(mean)) return 0f;
        return swappedLightGlass ? 1f : adaptiveWeight(mean, p90);
    }

    /**
     * Share of Body brightness for an unlocked-shade card before the perceptual policy has accepted a
     * decision for the opening (a held palette, or the first capture's provisional basis). Stage A2:
     * the provisional weight is the one the policy itself starts from (ShadePerceptualPolicy.start:
     * adaptiveWeight of the whole sample's mean and p90), never {@link #weightFor}'s whole lift for swapped
     * light glass, which the policy does not grant (device, generation 13: provisional 1.0, lift 0.10,
     * then 0 about 25 ms later). Without a p90 the effective luma is unknown, and the mean alone
     * overstates the weight (generation 15: 0.803 on the mean 0.428, 0.320 once the p90 arrived): 0, so the
     * card starts unlifted and eases up to the definitive weight instead of being corrected down.
     */
    public static float provisionalWeight(float mean, float p90) {
        if (!Float.isFinite(mean) || !Float.isFinite(p90)) return 0f;
        return adaptiveWeight(mean, p90);
    }

    /**
     * Hysteresis: the weight to apply given the one applied ({@code held}, NaN for none) and a new
     * measurement. Changes below HOLD are ignored, except reaching the ends (0, 1) exactly.
     */
    public static float hold(float held, float next) {
        if (!Float.isFinite(next)) return held;
        if (!Float.isFinite(held)) return next;
        if ((next == 0f || next == 1f) && next != held) return next;
        return Math.abs(next - held) < HOLD ? held : next;
    }

    /** Scales {@code delta} so the body over the band's p90 ({@code brightBody}, luma) stays under HIGHLIGHT_CEIL. */
    public static void limitHighlights(float[] delta, float brightBody) {
        if (!Float.isFinite(brightBody)) return;
        float added = luma(delta[0], delta[1], delta[2]);
        float room = Math.max(0f, HIGHLIGHT_CEIL - brightBody);
        if (added <= room || added <= 0f) return;
        float s = room / added;
        delta[0] *= s; delta[1] *= s; delta[2] *= s;
    }

    /**
     * The light to add per channel for lift {@code k} over a body of mean {@code body}. Zero
     * (exactly) for k 0, a non-finite input or an unknown body. With {@code lightText} the lifted
     * body's luma is held at max(cap, the body's own luma).
     */
    public static void delta(float[] body, float k, boolean lightText, float cap, float[] out) {
        out[0] = out[1] = out[2] = 0f;
        if (!(k > 0f) || !Float.isFinite(k) || body == null) return;
        for (int i = 0; i < 3; i++) if (!Float.isFinite(body[i])) return;
        float kk = Math.min(k, MAX);
        float r = Math.min(1f, Math.max(0f, body[0])), g = Math.min(1f, Math.max(0f, body[1])), b = Math.min(1f, Math.max(0f, body[2]));
        float dr = lift(r, kk) - r, dg = lift(g, kk) - g, db = lift(b, kk) - b;
        if (lightText) {
            float before = luma(r, g, b), added = luma(dr, dg, db);
            float room = Math.max(cap, before) - before;
            if (added > room) {
                float s = added > 0f ? Math.max(0f, room) / added : 0f;
                dr *= s; dg *= s; db *= s;
            }
        }
        out[0] = Math.max(0f, dr); out[1] = Math.max(0f, dg); out[2] = Math.max(0f, db);
    }

    /** Exact GLSL smoothstep(edge0, edge1, x). */
    private static float smoothstep(float edge0, float edge1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    private static float clampRange(float v, float lo, float hi, float fallback) {
        return !Float.isFinite(v) || v < lo || v > hi ? fallback : v;
    }

    /**
     * Exact heads-up Clear Glass scalar gain from {@code sfhook/refract.h}
     * ({@code OULG_FS_HU_MATERIAL_FMT} and {@code oulg_fix_clear}).
     */
    private static float headsUpScrimGain(float y, float scrim, float scrimMax) {
        float s = clampRange(scrim, 0f, 0.6f, 0f);
        float sMax = clampRange(scrimMax, 0f, 0.8f, 0f);
        if (sMax < s) sMax = s;
        float top = s + (1f - s) * 0.5f;
        if (sMax > top) sMax = top;
        float w = y * y * (3f - 2f * y);
        return 1f - (s + (sMax - s) * w);
    }

    /**
     * Heads-up luma after compositor scrim ({@code sf.hcscrim}/{@code sf.hcscrimmax}) and lift
     * ({@code sf.hclift}), matching {@code sfhook/refract.h} ({@code OULG_FS_HU_MATERIAL_FMT} +
     * {@code OULG_FS_LIFT_FMT}). Neutral inputs return the clamped input unchanged.
     */
    public static float headsUpLuma(float rawLuma, float scrim, float scrimMax, float lift) {
        if (!Float.isFinite(rawLuma)) return rawLuma;
        float y = Math.max(0f, Math.min(1f, rawLuma));
        float scrimmed = y * headsUpScrimGain(y, scrim, scrimMax);
        return lift(scrimmed, clampRange(lift, 0f, MAX, 0f));
    }

    /**
     * Per-channel heads-up RGB after compositor scrim and lift (matching {@code sfhook/refract.h}).
     */
    public static void headsUpRgb(float[] rgb, float scrim, float scrimMax, float lift, float[] out) {
        float r = Math.max(0f, Math.min(1f, rgb[0]));
        float g = Math.max(0f, Math.min(1f, rgb[1]));
        float b = Math.max(0f, Math.min(1f, rgb[2]));
        float y = Math.max(0f, Math.min(1f, luma(r, g, b)));
        float gain = headsUpScrimGain(y, scrim, scrimMax);
        float k = clampRange(lift, 0f, MAX, 0f);
        out[0] = lift(r * gain, k);
        out[1] = lift(g * gain, k);
        out[2] = lift(b * gain, k);
    }

    /**
     * Keyguard luma after compositor highlight knee ({@code sf.kcknee}), scatter veil
     * ({@code sf.kcveil}/{@code sf.kclevel}), multiplicative dim ({@code sf.kcdim}) and lift
     * ({@code sf.kclift}), matching {@code sfhook/refract.h} ({@code OULG_FS_CLEAR_MATERIAL_FMT} +
     * {@code OULG_FS_LIFT_FMT}). Neutral inputs return the clamped input unchanged.
     */
    public static float keyguardLuma(float rawLuma, float veil, float level, float dim, float knee, float lift) {
        if (!Float.isFinite(rawLuma)) return rawLuma;
        float y = Math.max(0f, Math.min(1f, rawLuma));
        float kKnee = clampRange(knee, 0f, 0.6f, 0f);
        y *= 1f - kKnee * smoothstep(0.65f, 1f, y);
        float v = clampRange(veil, 0f, 0.2f, 0f);
        float lv = clampRange(level, 0.1f, 0.85f, 0.85f);
        float yt = y + v * (lv - y);
        float d = clampRange(dim, 0f, 0.3f, 0f);
        return lift(yt * (1f - d), clampRange(lift, 0f, MAX, 0f));
    }
}
