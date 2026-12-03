package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * R21 landscape Depth: the sky/ground border per column, so the clock goes behind mountains,
 * buildings and trees and stays in front of the sky.
 *
 * <p>Why local: Samsung's ObjectCapture finds no subject in a landscape (R20:
 * noSubject:notCaptured). SystemUI may not bind VexFwk's broker (R20: permission=0x12 held=false
 * bind=securityException). No Samsung component installed here segments sky.
 *
 * <p>Method: the border energy optimisation of Shen &amp; Wang, "Sky region detection in a single
 * image for autonomous ground robot navigation" (2013), reduced to its core:
 * <ul>
 *   <li>Sobel gradient on a small copy (160 px wide);</li>
 *   <li>for each candidate threshold, each column's border is the first row whose gradient
 *       exceeds it (top to bottom), median-smoothed across columns;</li>
 *   <li>the threshold whose border best separates sky and ground colours (squared distance of
 *       the means over the sum of variances) wins.</li>
 * </ul>
 * Own code, no model or library (nothing to license), a few ms, about 100 KB.
 *
 * <p>Explicit confidence: no result (Samsung's behaviour) unless the sky touches the top, covers
 * 8–85 % of the image, is smooth, and the separation is clear.
 */
final class SkySegmentation {
    static final float MIN_CONFIDENCE = .5f;
    private static final int WORK_WIDTH = 160;

    record Result(byte[] mask, int width, int height, float skyFraction, float confidence, String why) {}

    static Result segment(int[] argb, int w, int h) {
        if (argb == null || w < 8 || h < 8 || argb.length < w * h) return null;
        int sw = Math.min(w, WORK_WIDTH), sh = Math.max(8, Math.round(h * sw / (float) w));
        float[] r = new float[sw * sh], g = new float[sw * sh], b = new float[sw * sh], l = new float[sw * sh];
        for (int y = 0; y < sh; y++) {
            int y0 = y * h / sh, y1 = Math.max(y0 + 1, (y + 1) * h / sh);
            for (int x = 0; x < sw; x++) {
                int x0 = x * w / sw, x1 = Math.max(x0 + 1, (x + 1) * w / sw);
                float sr = 0, sg = 0, sb = 0;
                int n = 0;
                for (int yy = y0; yy < y1; yy++) {
                    for (int xx = x0; xx < x1; xx++) {
                        int c = argb[yy * w + xx];
                        sr += (c >> 16) & 0xff;
                        sg += (c >> 8) & 0xff;
                        sb += c & 0xff;
                        n++;
                    }
                }
                int i = y * sw + x;
                r[i] = sr / n / 255f;
                g[i] = sg / n / 255f;
                b[i] = sb / n / 255f;
                l[i] = .299f * r[i] + .587f * g[i] + .114f * b[i];
            }
        }
        float[] grad = sobel(l, sw, sh);
        int[] best = null;
        float bestJ = 0;
        for (float t = .02f; t <= .30f; t += .02f) {
            int[] border = smooth(border(grad, sw, sh, t));
            float j = energy(border, r, g, b, sw, sh);
            if (j > bestJ) {
                bestJ = j;
                best = border;
            }
        }
        if (best == null) return null;
        // Confidence: a clear separation, a sky that touches the top, a plausible share, smooth.
        long sky = 0;
        int touching = 0;
        float skyGrad = 0;
        for (int x = 0; x < sw; x++) {
            sky += best[x];
            if (best[x] >= 2) touching++;
            for (int y = 1; y < best[x] - 1; y++) skyGrad += grad[y * sw + x];
        }
        float fraction = sky / (float) (sw * sh);
        float smoothness = sky > 0 ? skyGrad / sky : 1f;
        if (fraction < .08f || fraction > .85f || touching < sw * .6f || smoothness > .05f) return null;
        float confidence = Math.min(1f, bestJ / 4f);
        if (confidence < MIN_CONFIDENCE) return null;
        byte[] mask = new byte[w * h];
        for (int x = 0; x < w; x++) {
            int border = Math.round(best[Math.min(sw - 1, x * sw / w)] * h / (float) sh);
            for (int y = Math.max(0, border); y < h; y++) mask[y * w + x] = (byte) 0xff;
        }
        return new Result(mask, w, h, fraction, confidence, String.format(java.util.Locale.ROOT,
                "sky=%.2f energy=%.2f smooth=%.3f", fraction, bestJ, smoothness));
    }

    private static float[] sobel(float[] l, int w, int h) {
        float[] out = new float[w * h];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float gx = (l[i - w + 1] + 2 * l[i + 1] + l[i + w + 1]) - (l[i - w - 1] + 2 * l[i - 1] + l[i + w - 1]);
                float gy = (l[i + w - 1] + 2 * l[i + w] + l[i + w + 1]) - (l[i - w - 1] + 2 * l[i - w] + l[i - w + 1]);
                out[i] = (float) Math.sqrt(gx * gx + gy * gy) / 4f;
            }
        }
        return out;
    }

    private static int[] border(float[] grad, int w, int h, float t) {
        int[] out = new int[w];
        for (int x = 0; x < w; x++) {
            int y = 1;
            while (y < h - 1 && grad[y * w + x] <= t) y++;
            out[x] = y >= h - 1 ? h : y;
        }
        return out;
    }

    /** Median over 7 columns: a single noisy column does not cut a notch into the ridge. */
    private static int[] smooth(int[] border) {
        int[] out = new int[border.length], win = new int[7];
        for (int x = 0; x < border.length; x++) {
            int n = 0;
            for (int k = -3; k <= 3; k++) win[n++] = border[Math.max(0, Math.min(border.length - 1, x + k))];
            java.util.Arrays.sort(win, 0, n);
            out[x] = win[n / 2];
        }
        return out;
    }

    /** Separation of sky and ground colours: squared distance of the means over the summed variances. */
    private static float energy(int[] border, float[] r, float[] g, float[] b, int w, int h) {
        double[] s = new double[7], q = new double[7];
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int i = y * w + x;
                double[] a = y < border[x] ? s : q;
                a[0]++;
                a[1] += r[i];
                a[2] += g[i];
                a[3] += b[i];
                a[4] += r[i] * r[i];
                a[5] += g[i] * g[i];
                a[6] += b[i] * b[i];
            }
        }
        double total = w * (double) h;
        if (s[0] < .05 * total || q[0] < .05 * total) return 0f;
        double dist = 0, var = 0;
        for (int c = 1; c <= 3; c++) {
            double ms = s[c] / s[0], mq = q[c] / q[0];
            dist += (ms - mq) * (ms - mq);
            var += s[c + 3] / s[0] - ms * ms + q[c + 3] / q[0] - mq * mq;
        }
        return (float) (dist / (var + 1e-3));
    }

    private SkySegmentation() {}
}
