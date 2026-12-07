package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Round 10: the lock screen card's optical result, kept as the reference of the locked shade.
 *
 * <p>Round 9 kept the lock screen's optical <em>function</em> (compositor profile 1) in the locked
 * shade. The same function over another backdrop gives another appearance: the body of a card that
 * moves from a bright sky to a dark sea darkens with it. The reference is therefore the result the
 * card had at its origin, on the lock screen, before the panel moved it: the body colour profile 1
 * produced over the backdrop behind the card there.</p>
 *
 * <p>{@link Model} is the body tone map of profile 1 with Clear Glass on the lock screen
 * (sfhook/refract.h, OULG_FS_CLEAR_MATERIAL_FMT, optics 25 defaults), per channel on the blurred
 * backdrop colour c:
 * <ol>
 *   <li>saturation s (1.0): rgb = mix(y, rgb, s);</li>
 *   <li>highlight knee k (0): rgb *= 1 - k smoothstep(0.65, 1, y);</li>
 *   <li>veil toward a level: yt = y + v (L - y) (v 0.04, L 0.85); a rise is added as the cool
 *       scatter vector (luma 1), a fall scales rgb;</li>
 *   <li>dim d (0) and the cool tint (kccool 0: neutral);</li>
 *   <li>lift: c -&gt; 1 - (1 - c)^(1 + kl), kl the compiled kclift (0.350);</li>
 * </ol>
 * then the module's own body fill over it (kgdarkfill: black at {@code fill} opacity).</p>
 *
 * <p>{@link #veil} returns the single colour and opacity that, drawn over the body the card shows
 * now, give the reference colour exactly: for each channel (1 - a) now + a v = target. The opacity is
 * the smallest that keeps every channel of v inside [0, 1], so the backdrop's own structure stays
 * visible through the body at (1 - a) of its amplitude; it is capped at {@code maxAlpha}, beyond
 * which the correction is partial and the remaining error is reported.</p>
 */
public final class KeyguardReference {
    private KeyguardReference() {}

    private static final float[] W709 = {0.2126f, 0.7152f, 0.0722f};
    /** OULG_FS_CLEAR_MATERIAL_FMT: vec3(0.86, 0.94, 1.06) / 0.92744. */
    private static final float[] SCATTER = {0.86f / 0.92744f, 0.94f / 0.92744f, 1.06f / 0.92744f};

    /** Profile 1's body tone map (Clear Glass on the lock screen) and the module's fill over it. */
    public record Model(float sat, float knee, float veil, float level, float dim, float lift, float fill) {
        /** Optics 25 defaults (refract.h OULG_CLEAR_DEFAULT) with the compiled kclift. */
        public static Model optics25(float kclift, float fill) {
            return new Model(1.0f, 0.0f, 0.04f, 0.85f, 0.0f, kclift, fill);
        }

        /**
         * From the compositor's announcement (debug.oulg.sf.clear, e.g.
         * {@code hu:1,kg:1,hl:0.300,kl:0.350,o:25,t:2}): Clear Glass must be compiled for the lock
         * screen (kg &gt;= 1) and the lift announced (kl), else null: without them the body map is
         * not the one modelled here, and the reference is not compensated.
         */
        public static Model fromAnnouncement(String clear, float fill) {
            if (clear == null) return null;
            Float kg = null, kl = null;
            for (String part : clear.split(",")) {
                int c = part.indexOf(':');
                if (c <= 0) continue;
                String k = part.substring(0, c).trim(), v = part.substring(c + 1).trim();
                try {
                    if (k.equals("kg")) kg = Float.parseFloat(v);
                    else if (k.equals("kl")) kl = Float.parseFloat(v);
                } catch (NumberFormatException ignored) { }
            }
            if (kg == null || kg < 1f || kl == null || !(kl >= 0f && kl <= 2f)) return null;
            return optics25(kl, fill);
        }
    }

    public static float luma(float[] rgb) { return W709[0] * rgb[0] + W709[1] * rgb[1] + W709[2] * rgb[2]; }

    private static float clamp01(float v) { return v < 0f ? 0f : v > 1f ? 1f : v; }

    private static float smoothstep(float e0, float e1, float x) {
        float t = clamp01((x - e0) / (e1 - e0));
        return t * t * (3f - 2f * t);
    }

    /** The body colour profile 1 presents over the blurred backdrop {@code c}; {@code out} may be c. */
    public static void body(Model m, float[] c, float[] out) {
        float r = clamp01(c[0]), g = clamp01(c[1]), b = clamp01(c[2]);
        float y = W709[0] * r + W709[1] * g + W709[2] * b;
        r = y + m.sat() * (r - y); g = y + m.sat() * (g - y); b = y + m.sat() * (b - y);
        float k = 1f - m.knee() * smoothstep(0.65f, 1f, y);
        r *= k; g *= k; b *= k;
        y = Math.max(W709[0] * r + W709[1] * g + W709[2] * b, 0f);
        float yt = y + m.veil() * (m.level() - y);
        if (yt > y) {
            float d = yt - y;
            r += d * SCATTER[0]; g += d * SCATTER[1]; b += d * SCATTER[2];
        } else {
            float s = yt / Math.max(y, 1e-3f);
            r *= s; g *= s; b *= s;
        }
        float dim = 1f - m.dim();
        r *= dim; g *= dim; b *= dim;
        float e = 1f + m.lift();
        r = 1f - (float) Math.pow(1f - clamp01(r), e);
        g = 1f - (float) Math.pow(1f - clamp01(g), e);
        b = 1f - (float) Math.pow(1f - clamp01(b), e);
        float f = 1f - clamp01(m.fill());
        out[0] = r * f; out[1] = g * f; out[2] = b * f;
    }

    /**
     * The colour {@code color} and the returned opacity a such that (1 - a) now + a color = target
     * per channel, a minimal (at most {@code maxAlpha}). 0: nothing to draw.
     */
    public static float veil(float[] target, float[] now, float maxAlpha, float[] color) {
        float a = 0f;
        for (int i = 0; i < 3; i++) {
            float t = clamp01(target[i]), n = clamp01(now[i]), d = t - n;
            float need = d > 0f ? d / Math.max(1f - n, 1e-4f) : d < 0f ? -d / Math.max(n, 1e-4f) : 0f;
            if (need > a) a = need;
        }
        a = Math.min(a, clamp01(maxAlpha));
        if (a < 1e-3f) { color[0] = color[1] = color[2] = 0f; return 0f; }
        for (int i = 0; i < 3; i++) color[i] = clamp01(clamp01(now[i]) + (clamp01(target[i]) - clamp01(now[i])) / a);
        return a;
    }

    /** The colour the veil leaves: (1 - a) now + a color (for tests and the log). */
    public static void over(float[] now, float a, float[] color, float[] out) {
        for (int i = 0; i < 3; i++) out[i] = (1f - a) * now[i] + a * color[i];
    }

    /** ARGB of a veil, 0 when transparent. */
    public static int argb(float a, float[] color) {
        int alpha = Math.round(clamp01(a) * 255f);
        if (alpha == 0) return 0;
        return alpha << 24 | Math.round(clamp01(color[0]) * 255f) << 16 | Math.round(clamp01(color[1]) * 255f) << 8
                | Math.round(clamp01(color[2]) * 255f);
    }

    /** Opacity cap of the reference veil: past it the backdrop would read as covered, not seen through. */
    public static final float MAX_ALPHA = 0.5f;
}
