package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * WP3a (HANDOFF 9.3): the regional tonal operator that replaces TextPlate. Linear light, WCAG 2.x
 * relative luminance, the same arithmetic as the compositor's (refract.h, oulg_regional_tone):
 *
 * <ol>
 *   <li>bounds on the backdrop luminance Yb for the text's real luminance Yt and opacity a
 *       (effective text Ye = a*Yt + (1-a)*Yb), ratio k (4.5 for normal text);</li>
 *   <li>a C1 monotone quadratic knee towards the bound (identity far from it);</li>
 *   <li>a chroma-preserving gain g = Y'/Y on linear RGB (chromaticity unchanged);</li>
 *   <li>the one polarity for the whole panel is the ink whose |ln g| is least (never per card).</li>
 * </ol>
 *
 * HDR: values are relative to SDR white (Y = 1); the knee bounds any Y above 1 and g &lt; 1 there.
 * A lift that a channel cannot carry (g * max(rgb) &gt; 1) is reported, not clipped here: the
 * compositor completes it by a mix to white and the deviation is measured (sim: dxy 0.02-0.08).
 */
public final class RegionalTone {
    private RegionalTone() { }

    /** BT.709 / sRGB and Display P3 luminance weights. */
    public static final float[] W709 = {0.2126f, 0.7152f, 0.0722f};
    public static final float[] WP3 = {0.2290f, 0.6917f, 0.0793f};
    public static final float K_NORMAL = 4.5f;
    /** Knee half-width and the safety margin on the bound (relative), as simulated. */
    public static final float KNEE = 0.03f, MARGIN = 0.02f;

    public static float luminance(float[] w, float r, float g, float b) { return w[0] * r + w[1] * g + w[2] * b; }

    /** Highest backdrop luminance under light ink (Yt, opacity a) that keeps ratio k. */
    public static float lightBound(float yText, float alpha, float k) {
        return (alpha * yText + 0.05f - k * 0.05f) / (k - (1f - alpha));
    }

    /** Lowest backdrop luminance under dark ink that keeps ratio k; NaN when unreachable at this opacity. */
    public static float darkBound(float yText, float alpha, float k) {
        float d = 1f - k * (1f - alpha);
        return d <= 0f ? Float.NaN : (k * alpha * yText + k * 0.05f - 0.05f) / d;
    }

    /** C1 monotone knee: y below b-w unchanged, above b+w equal to b, quadratic between (never above b). */
    public static float kneeDown(float y, float b, float w) {
        float y0 = b - w;
        if (y <= y0) return y;
        if (y >= b + w) return b;
        float d = y - y0;
        return y - d * d / (4f * w);
    }

    /** The mirror knee: never below b, unchanged above b+w. */
    public static float kneeUp(float y, float b, float w) {
        float y1 = b + w;
        if (y >= y1) return y;
        if (y <= b - w) return b;
        float d = y1 - y;
        return y + d * d / (4f * w);
    }

    /**
     * The gain on linear RGB that brings a region's statistic to the ink's bound (1 when it already
     * holds). {@code y} is the region's p95 under light ink, its p5 under dark ink. NaN: unreachable.
     */
    public static float gain(boolean lightInk, float y, float yText, float alpha, float k) {
        if (!(y > 0f)) return lightInk ? 1f : Float.NaN;
        if (lightInk) {
            float b = lightBound(yText, alpha, k) * (1f - MARGIN);
            if (!(b > 0f)) return Float.NaN;
            return kneeDown(y, b, Math.min(KNEE, b * .5f)) / y;
        }
        float b = darkBound(yText, alpha, k);
        if (Float.isNaN(b) || b >= 1f) return Float.NaN;
        b *= 1f + MARGIN;
        return kneeUp(y, b, Math.min(KNEE, b * .5f)) / y;
    }

    /**
     * The panel's one polarity: light ink unless only dark ink is reachable or dark needs a smaller
     * change of the material (|ln g|). Inputs are the panel's region statistics, not a card's.
     */
    public static boolean lightInk(float yHigh, float yLow, float lightText, float lightAlpha,
                                   float darkText, float darkAlpha, float k) {
        float gl = gain(true, yHigh, lightText, lightAlpha, k);
        float gd = gain(false, yLow, darkText, darkAlpha, k);
        if (Float.isNaN(gd)) return true;
        if (Float.isNaN(gl)) return false;
        return Math.abs(Math.log(gl)) <= Math.abs(Math.log(gd));
    }

    /** Whether g can be carried by scaling alone (no channel above SDR white after the gain). */
    public static boolean scalesAlone(float g, float maxChannel) { return g <= 1f || g * maxChannel <= 1f; }

    // ---- Exact IEC 61966-2-1 sRGB <-> linear photometry (zero-allocation LUT) ----
    private static final float[] SRGB_TO_LINEAR = new float[256];
    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            SRGB_TO_LINEAR[i] = (float) (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
    }

    /** Exact IEC 61966-2-1 sRGB [0..1] to linear light (HDR values > 1 extrapolate smoothly). */
    public static float srgbToLinear(float c) {
        if (c <= 0f) return 0f;
        if (c <= 0.04045f) return c / 12.92f;
        return (float) Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** Exact IEC 61966-2-1 linear light to sRGB [0..1] (HDR values > 1 extrapolate smoothly). */
    public static float linearToSrgb(float y) {
        if (y <= 0f) return 0f;
        if (y <= 0.0031308f) return y * 12.92f;
        return (float) (1.055 * Math.pow(y, 1.0 / 2.4) - 0.055);
    }

    /** Linear WCAG relative luminance of an 8-bit sRGB ARGB colour under weights {@code w}. */
    public static float argbLuminance(int argb, float[] w) {
        float r = SRGB_TO_LINEAR[(argb >>> 16) & 0xff];
        float g = SRGB_TO_LINEAR[(argb >>> 8) & 0xff];
        float b = SRGB_TO_LINEAR[argb & 0xff];
        return luminance(w, r, g, b);
    }

    /** Normalized [0..1] alpha of an ARGB colour. */
    public static float argbAlpha(int argb) { return ((argb >>> 24) & 0xff) / 255f; }

    /**
     * Exact linear RGB operator matching {@code oulg_regional_tone} in {@code sfhook/refract.h}:
     * scales linear RGB by {@code g} (Δxy = 0). When lifting ({@code g > 1}) would push a channel
     * past 1.0 (SDR white), scales up to the channel ceiling and completes the remaining luminance
     * target by mixing toward neutral white {@code (1, 1, 1)}.
     */
    public static void applyLinearGain(float[] rgb, float g, float[] w) {
        if (!Float.isFinite(g) || Math.abs(g - 1f) < 1e-4f) return;
        float r = Math.max(0f, rgb[0]), gr = Math.max(0f, rgb[1]), b = Math.max(0f, rgb[2]);
        float maxC = Math.max(r, Math.max(gr, b));
        if (g <= 1f || maxC <= 1e-6f || g * maxC <= 1f) {
            rgb[0] = r * g; rgb[1] = gr * g; rgb[2] = b * g;
            return;
        }
        float yOrig = luminance(w, r, gr, b);
        float yTarget = Math.min(1f, yOrig * g);
        if (maxC >= 1f) {
            // Already at or above SDR white (HDR highlight): no lift needed.
            rgb[0] = r; rgb[1] = gr; rgb[2] = b;
            return;
        }
        float s = 1f / maxC;
        float r1 = r * s, g1 = gr * s, b1 = b * s;
        float y1 = luminance(w, r1, g1, b1);
        if (yTarget <= y1 || y1 >= 0.9999f) {
            rgb[0] = r1; rgb[1] = g1; rgb[2] = b1;
            return;
        }
        float t = Math.max(0f, Math.min(1f, (yTarget - y1) / (1f - y1)));
        rgb[0] = r1 + (1f - r1) * t;
        rgb[1] = g1 + (1f - g1) * t;
        rgb[2] = b1 + (1f - b1) * t;
    }

    // ---- FP16-safe gain channel encoded in TR corner radius (optics 30, sf.clear tm:1) ----
    // 11 exact multiples of 1/16 (0.0625) in [0.2500 .. 0.8750], exact in fp16 up to r = 128 px,
    // cleanly separated from untagged (0.00) and profile 2 rx band [0.05 .. 0.20].
    public static final float GAIN_BAND_LO = 0.25f;
    public static final float GAIN_BAND_SPAN = 0.625f;
    public static final int GAIN_SLOTS = 10; // 11 discrete values: slot 0..10
    public static final float LOG2_MIN = -2.0f;
    public static final float LOG2_SPAN = 3.5f; // g in [0.25, 2.828]

    /** Encodes {@code gain} into the fractional part of {@code baseRadius} for the TR corner. */
    public static float encodeGainRadius(float baseRadius, float gain) {
        if (baseRadius <= 42f || !Float.isFinite(gain) || Math.abs(gain - 1f) < 0.04f) return baseRadius;
        double log2 = Math.log(Math.max(0.25, Math.min(2.828427, gain))) / Math.log(2.0);
        double u = Math.max(0.0, Math.min(1.0, (log2 - LOG2_MIN) / LOG2_SPAN));
        int slot = (int) Math.round(u * GAIN_SLOTS);
        float frac = GAIN_BAND_LO + slot * (GAIN_BAND_SPAN / GAIN_SLOTS);
        float encoded = (float) Math.floor(baseRadius) + frac;
        return encoded <= baseRadius + 0.75f ? encoded : encoded - 1f;
    }

    /** Decodes the quantized gain from a corner radius {@code ry}; 1.0 when outside the gain band. */
    public static float decodeGainRadius(float ry) {
        if (ry <= 40f) return 1f;
        float frac = ry - (float) Math.floor(ry);
        if (frac < 0.22f || frac > 0.90f) return 1f;
        float u = Math.max(0f, Math.min(1f, (frac - GAIN_BAND_LO) / GAIN_BAND_SPAN));
        return (float) Math.pow(2.0, LOG2_MIN + LOG2_SPAN * u);
    }

    // ---- PR239 WP3 fine transport (sf.clear tm:2): same TR band, log2 gain in [-0.5, +0.5] ----
    // 0.1 octave (7.2 %) per slot instead of 0.35 (27 %); slot 5 is identity and is never encoded
    // (the radius keeps no gain fraction at all). Native decode: refract.h OULG_RGAIN_LOG2_LO/SPAN.
    public static final float FINE_LOG2_MIN = -0.5f;
    public static final float FINE_LOG2_SPAN = 1.0f;
    public static final float FINE_MIN = 0.7071068f, FINE_MAX = 1.4142135f;

    /** The fine slot (0..10) of {@code gain}; 5 is identity. */
    public static int fineSlot(float gain) {
        if (!Float.isFinite(gain) || gain <= 0f) return GAIN_SLOTS / 2;
        double log2 = Math.log(Math.max(FINE_MIN, Math.min(FINE_MAX, gain))) / Math.log(2.0);
        double u = Math.max(0.0, Math.min(1.0, (log2 - FINE_LOG2_MIN) / FINE_LOG2_SPAN));
        return (int) Math.round(u * GAIN_SLOTS);
    }

    /** The gain a fine slot decodes to (the compositor's exp2(lo + span * u)). */
    public static float fineGain(int slot) {
        int k = Math.max(0, Math.min(GAIN_SLOTS, slot));
        return (float) Math.pow(2.0, FINE_LOG2_MIN + FINE_LOG2_SPAN * k / (double) GAIN_SLOTS);
    }

    /** Encodes {@code gain} on the fine scale into the TR radius (identity slot: {@code baseRadius} unchanged). */
    public static float encodeGainRadiusFine(float baseRadius, float gain) {
        int slot = fineSlot(gain);
        if (baseRadius <= 42f || slot == GAIN_SLOTS / 2) return baseRadius;
        float frac = GAIN_BAND_LO + slot * (GAIN_BAND_SPAN / GAIN_SLOTS);
        float encoded = (float) Math.floor(baseRadius) + frac;
        return encoded <= baseRadius + 0.75f ? encoded : encoded - 1f;
    }

    /** Decodes the fine gain from a TR radius; 1 outside the gain band (as the compositor). */
    public static float decodeGainRadiusFine(float ry) {
        if (ry <= 40f) return 1f;
        float frac = ry - (float) Math.floor(ry);
        if (frac < 0.22f || frac > 0.90f) return 1f;
        float u = Math.max(0f, Math.min(1f, (frac - GAIN_BAND_LO) / GAIN_BAND_SPAN));
        return (float) Math.pow(2.0, FINE_LOG2_MIN + FINE_LOG2_SPAN * u);
    }

    // ---- PR240 R4 whole-card exposure (sf.clear tm:4): a new semantics of the TR band ----
    // Slot k (0..10) is an exposure of 2^(0.1 (k + 1) + 0.022 k^2) (x1.07 .. x9.85) applied to the card's
    // refracted body in linear light over the whole card, then a black lift limited to near-black pixels
    // and a soft shoulder on the largest channel (hue and chroma ratios kept; never darker than the input, white stays white); identity is
    // no slot at all. tm:4 decodes neither tm:2's gain nor tm:3's toe: the module sends tm:4 slots only
    // after reading tm:4 and tm:2 gains only after reading tm:2/tm:3. In the transport and in
    // ShadeInkPolicy a tm:4 exposure is the negative number -gain (a tm:2 gain stays positive).
    // PR240 R5 (tm:5, a new ABI): the same slots in two directions, -g (lift) and -1/g (reduction), the
    // direction carried by floor(TR) - floor(TL); the lift decouples luminance and chroma. tm:4 keeps
    // lifts only (encodeRadius4); reductions are sent only to a tm:5 compositor (encodeRadius5).
    // Native: refract.h oulg_regional_expo.
    // Distinct internal commands outside both gain domains. tm:6 only.
    public static final float FIELD_LIFT = 101f, FIELD_DIM = 102f;
    public static boolean field(float g) { return g == FIELD_LIFT || g == FIELD_DIM; }

    public static float encodeField(float tl, float g, boolean supported) {
        if (!supported || !field(g) || tl <= 42f) return tl;
        return (float) Math.floor(tl) + (g == FIELD_DIM ? 1.3125f : 1.25f);
    }

    public static final int EXPO_SLOTS = 11;
    /** Black lift: at most this linear Y at black, 0.0035 per unit of gain above 1. */
    public static final float EXPO_LIFT_MAX = 0.03f, EXPO_LIFT_PER_GAIN = 0.0035f, EXPO_LIFT_KNEE = 0.1f;
    /** Shoulder on the largest linear channel: identity below it, a soft approach to 1 above. */
    public static final float EXPO_SHOULDER = 0.8f;

    /** The exposure (linear gain) of tm:4 slot {@code slot} (0..10). */
    public static float expoGain(int slot) {
        int k = Math.max(0, Math.min(EXPO_SLOTS - 1, slot));
        return (float) Math.pow(2.0, 0.1 * (k + 1) + 0.022 * k * k);
    }

    /** Whether {@code g} (transport value) is a tm:4 exposure (-gain). */
    public static boolean isExpo(float g) { return Float.isFinite(g) && g < 0f; }

    /** Whether a transport value is a tm:5 exposure reduction (-gain with gain &lt; 1). */
    public static boolean isDim(float g) { return isExpo(g) && -g < 1f; }

    /**
     * The slot of an exposure (transport value or gain, either direction): the nearest k in |log2|, so
     * a lift g and a reduction 1/g share slot k.
     */
    public static int expoSlot(float gain) {
        double l = Math.abs(Math.log(Math.max(1e-6f, Math.abs(gain))));
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int k = 0; k < EXPO_SLOTS; k++) {
            double d = Math.abs(Math.log(expoGain(k)) - l);
            if (d < bestD) { bestD = d; best = k; }
        }
        return best;
    }

    /** The transport value of slot {@code k}: -g (lift) or -1/g (tm:5 reduction). */
    public static float expoValue(int slot, boolean dim) {
        float g = expoGain(slot);
        return -(dim ? 1f / g : g);
    }

    /** The transport value quantized to its slot, direction kept; 1 (identity) for |log g| ~ 0. */
    public static float expoQuantize(float v) {
        float g = Math.abs(v);
        if (!Float.isFinite(g) || g == 0f || Math.abs(Math.log(g)) < 1e-4) return 1f;
        return expoValue(expoSlot(g), g < 1f);
    }

    /** A short name of an exposure for the logs: L3 (lift slot 3), D4 (reduction slot 4), "-" identity. */
    public static String expoName(float v) {
        if (!isExpo(v) || Math.abs(Math.log(-v)) < 1e-4) return "-";
        return (isDim(v) ? "D" : "L") + expoSlot(v);
    }

    /** The black lift tm:4 slot gain {@code g} adds at black. */
    public static float expoLift(float g) { return Math.min(EXPO_LIFT_MAX, EXPO_LIFT_PER_GAIN * (g - 1f)); }

    /** The shoulder of the largest channel {@code m} (identity at or below {@link #EXPO_SHOULDER}). */
    static float shoulder(float m) {
        if (m <= EXPO_SHOULDER) return m;
        float k = 1f - EXPO_SHOULDER;
        return EXPO_SHOULDER + k * (1f - (float) Math.exp((EXPO_SHOULDER - m) / k));
    }

    /** PR240 R5 chroma term: k_pref = 1 - log2 g (CHROMA_BASE + CHROMA_SAT sat), within [CHROMA_MIN, 1]. */
    public static final float CHROMA_BASE = 0.05f, CHROMA_SAT = 0.07f, CHROMA_MIN = 0.5f;

    /**
     * oulg_regional_expo (tm:5), exact mirror on one linear colour (alpha 1), {@code g} the gain:
     * <ul>
     *   <li>g == 1: identity (the input array's values, no transform);</li>
     *   <li>g &lt; 1 (reduction): linear RGB x g, chromaticity exact;</li>
     *   <li>g &gt; 1 (lift): Y' = R4's monotone exposure of the luminance (x g, black lift below Y 0.1,
     *       shoulder from 0.8, never below Y), capped where the gamut could not keep {@link #CHROMA_MIN}
     *       of the chroma at it (never below Y; no cap on a neutral); RGBscaled = src Y'/Y; out = Y' + k (RGBscaled - Y') with
     *       k = min(k_pref(g, saturation), the largest k keeping every channel in [0, max(1, src max)]).
     *       Luminance is exactly Y'; on a neutral this is R4's tm:4 operator.</li>
     * </ul>
     */
    public static float[] expoRgb(float[] lin, float g) {
        float[] out = {lin[0], lin[1], lin[2]};
        if (!(g > 0f) || g == 1f) return out;
        float r = Math.max(0f, lin[0]), gr = Math.max(0f, lin[1]), b = Math.max(0f, lin[2]);
        if (g < 1f) return new float[]{r * g, gr * g, b * g};
        float y = luminance(W709, r, gr, b);
        float ye = y * g;
        float q = Math.max(1f - ye / EXPO_LIFT_KNEE, 0f);
        ye += expoLift(g) * q * q;
        float yp = ye <= EXPO_SHOULDER ? ye : Math.max(shoulder(ye), y);
        float mx = Math.max(r, Math.max(gr, b)), mn = Math.min(r, Math.min(gr, b));
        float cap = Math.max(1f, mx);
        // Never so light that the gamut cannot keep CHROMA_MIN of the chroma (1 on a neutral: no cap).
        yp = Math.min(yp, Math.max(cap / (1f + CHROMA_MIN * Math.max(mx / Math.max(y, 1e-5f) - 1f, 0f)), y));
        float[] src = {r, gr, b};
        float[] d = new float[3];
        for (int i = 0; i < 3; i++) d[i] = (y > 1e-5f ? src[i] * (yp / y) : yp) - yp;
        float sat = mx > 1e-5f ? (mx - mn) / mx : 0f;
        float l2 = (float) (Math.log(g) / Math.log(2.0));
        float k = Math.max(CHROMA_MIN, Math.min(1f, 1f - l2 * (CHROMA_BASE + CHROMA_SAT * sat)));
        for (int i = 0; i < 3; i++) {
            if (d[i] > 1e-6f) k = Math.min(k, (cap - yp) / d[i]);
            else if (d[i] < -1e-6f) k = Math.min(k, yp / -d[i]);
        }
        k = Math.max(k, 0f);
        for (int i = 0; i < 3; i++) out[i] = yp + k * d[i];
        return out;
    }

    /** {@link #expoRgb} on a neutral sRGB code (the policy's backdrop samples): the code after gain {@code g}. */
    public static float expoCode(float code, float g) {
        float y = srgbToLinear(Math.max(0f, Math.min(1f, code)));
        float[] o = expoRgb(new float[]{y, y, y}, g);
        return linearToSrgb(Math.min(1f, o[1]));
    }

    /**
     * Encodes a tm:4 exposure (-gain or gain &gt; 1) into the TR radius; identity leaves it unchanged.
     * tm:4 has lifts only: a reduction is never encoded here (identity).
     */
    public static float encodeRadius4(float baseRadius, float g) {
        float gain = Math.abs(g);
        if (baseRadius <= 42f || !(gain > 1.0001f)) return baseRadius;
        int slot = expoSlot(gain);
        float frac = GAIN_BAND_LO + slot * (GAIN_BAND_SPAN / GAIN_SLOTS);
        float encoded = (float) Math.floor(baseRadius) + frac;
        return encoded <= baseRadius + 0.75f ? encoded : encoded - 1f;
    }

    /** Decodes a TR radius as the tm:4 compositor: the exposure gain, 1 outside the band. */
    public static float decodeRadius4(float ry) {
        if (ry <= 40f) return 1f;
        float frac = ry - (float) Math.floor(ry);
        if (frac < 0.22f || frac > 0.90f) return 1f;
        float u = Math.max(0f, Math.min(1f, (frac - GAIN_BAND_LO) / GAIN_BAND_SPAN));
        return expoGain((int) Math.floor(u * GAIN_SLOTS + 0.5f));
    }

    /**
     * PR240 R5 (tm:5): encodes an exposure of either direction into the TR radius, from the tagged TL
     * radius {@code tl}: floor(TL) + 0.25 + k/16 for a lift (never shifted: at most +0.835 px), the same
     * minus one for a reduction (floor(TR) = floor(TL) - 1 is the direction). Identity: TL unchanged.
     * Exact in FP16 for radii below 128.
     */
    public static float encodeRadius5(float tl, float v) {
        float g = Math.abs(v);
        if (tl <= 42f || !Float.isFinite(g) || g == 0f || Math.abs(Math.log(g)) < 1e-4) return tl;
        int slot = expoSlot(g);
        float frac = GAIN_BAND_LO + slot * (GAIN_BAND_SPAN / GAIN_SLOTS);
        float encoded = (float) Math.floor(tl) + frac;
        return g < 1f ? encoded - 1f : encoded;
    }

    /** Decodes TL/TR as the tm:5 compositor's vertex stage (gate on the band only): the gain, 1 for none. */
    public static float decodeRadius5(float tl, float tr) {
        if (tl <= 40f || tr <= 40f) return 1f;
        float ftl = tl - (float) Math.floor(tl), ftr = tr - (float) Math.floor(tr);
        float dir = (float) (Math.floor(tr) - Math.floor(tl));
        if (ftl < 0.04f || ftl > 0.21f || ftr < 0.22f || ftr > 0.90f || Math.abs(dir) > 1f || dir > 0.5f) return 1f;
        float u = Math.max(0f, Math.min(1f, (ftr - GAIN_BAND_LO) / GAIN_BAND_SPAN));
        float g = expoGain((int) Math.floor(u * GAIN_SLOTS + 0.5f));
        return dir < -0.5f ? 1f / g : g;
    }

    /** Smooth temporal step between frames so quantized gain changes never jump abruptly. */
    public static float stepGain(float current, float target) {
        if (!Float.isFinite(target)) return current;
        if (!Float.isFinite(current) || current <= 0f) return target;
        if (Math.abs(target - current) < 0.02f) return target;
        return current + (target - current) * 0.25f;
    }

    /**
     * Extracts linear WCAG {@code [yLow (p5), yHigh (p95), yMean]} from a {@link ToneGrid.Region}.
     * Uses the region's colour ratio to account for saturated hues (green/cyan/yellow/blue) without
     * gamma underestimation, and clamps 8-bit saturated samples conservatively.
     */
    public static float[] regionLinearStats(ToneGrid.Region region, boolean p3) {
        if (region == null) return null;
        float[] w = p3 ? WP3 : W709;
        float yMean = luminance(w, srgbToLinear(region.r), srgbToLinear(region.g), srgbToLinear(region.b));
        float yLow = srgbToLinear(region.quantile(0.05f));
        float yHigh = srgbToLinear(region.quantile(0.95f));
        // If chromaticity shifts linear luminance relative to sRGB code luma, scale quantiles coherently.
        float sMean = srgbToLinear(region.mean);
        if (sMean > 1e-4f && yMean > 1e-4f) {
            float ratio = Math.max(0.5f, Math.min(2.0f, yMean / sMean));
            yLow = Math.max(0f, Math.min(1f, yLow * ratio));
            yHigh = Math.max(0f, Math.min(1f, yHigh * ratio));
        }
        if (yLow > yHigh) { float t = yLow; yLow = yHigh; yHigh = t; }
        return new float[]{yLow, yHigh, yMean};
    }

    /**
     * Whole-card translucent fallback tint for optics 29 (before optics 30 is active). Never draws
     * text-line blobs: applies only a minimal uniform card tint when {@code gain} deviates from 1.
     */
    public static int fallbackTintArgb(boolean lightInk, float gain) {
        if (!Float.isFinite(gain) || Math.abs(gain - 1f) < 0.06f) return 0;
        if (lightInk && gain < 1f) {
            // Darken smoothly: alpha = 1 - sqrt(gain) capped at 0.42 so glass stays translucent.
            float a = Math.max(0f, Math.min(0.42f, (1f - (float) Math.sqrt(Math.max(0.05f, gain))) * 0.85f));
            return (Math.round(a * 255f) << 24);
        }
        if (!lightInk && gain > 1f) {
            // Subtle light veil only on dark islands; capped at 0.24 so cards never look milky.
            float a = Math.max(0f, Math.min(0.24f, ((gain - 1f) / Math.max(1f, gain)) * 0.42f));
            return (Math.round(a * 255f) << 24) | 0x00ffffff;
        }
        return 0;
    }
}
