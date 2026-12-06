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
}
