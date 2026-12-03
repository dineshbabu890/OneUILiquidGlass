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

    /**
     * {@code border[x]}: where the ground starts in column x, in image rows (continuous: row y
     * covers [y, y+1)), refined to subpixel. {@code mask}: ground 255, sky 0, the border row
     * partially covered.
     */
    record Result(byte[] mask, float[] border, int width, int height, float skyFraction, float confidence, String why) {}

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
        float[] border = refine(argb, w, h, best, sw, sh);
        return new Result(mask(border, w, h), border, w, h, fraction, confidence, String.format(java.util.Locale.ROOT,
                "sky=%.2f energy=%.2f smooth=%.3f refined=%dx%d", fraction, bestJ, smoothness, w, h));
    }

    /**
     * R22: the border at the image's own resolution (R21 drew the 160-column estimate, so the
     * ridge was a staircase of ~9 display px and bits of sky were hidden). The coarse border is
     * the starting estimate. Per column, only a band around it is searched in the original
     * photo's luminance:
     * <ul>
     *   <li>the first strong vertical edge from the sky side, so texture inside the rock does not
     *       pull the border down;</li>
     *   <li>a parabola through the gradient peak gives the subpixel position;</li>
     *   <li>a 5-column median removes single-column outliers.</li>
     * </ul>
     * No blur: the result is a line, not a softened mask.
     */
    static float[] refine(int[] argb, int w, int h, int[] coarse, int sw, int sh) {
        float rowScale = h / (float) sh, colScale = w / (float) sw;
        int band = (int) Math.ceil(2 * rowScale) + 2;
        float[] estimate = new float[w], out = new float[w];
        for (int x = 0; x < w; x++) {
            // Coarse column centres, linearly interpolated: no 9 px steps in the estimate either.
            float cx = (x + .5f) / colScale - .5f;
            int c0 = Math.max(0, Math.min(sw - 1, (int) Math.floor(cx))), c1 = Math.min(sw - 1, c0 + 1);
            float t = Math.max(0f, Math.min(1f, cx - c0));
            estimate[x] = ((1 - t) * coarse[c0] + t * coarse[c1]) * rowScale;
        }
        float[] g = new float[2 * band + 3];
        for (int x = 0; x < w; x++) {
            int y0 = Math.max(1, Math.round(estimate[x]) - band), y1 = Math.min(h - 2, Math.round(estimate[x]) + band);
            if (y1 <= y0 || estimate[x] >= h) {
                out[x] = Math.min(h, estimate[x]);
                continue;
            }
            float max = 0;
            for (int y = y0; y <= y1; y++) {
                // The column's own vertical gradient: neighbours on a slope would smear the peak.
                float v = Math.abs(luma(argb[(y + 1) * w + x]) - luma(argb[(y - 1) * w + x]));
                g[y - y0] = v;
                max = Math.max(max, v);
            }
            if (!(max > .03f)) {
                out[x] = estimate[x];
                continue;
            }
            int peak = -1;
            for (int y = y0; y <= y1; y++) {
                if (g[y - y0] < .5f * max) continue;
                // The local peak of the first strong run, from the sky side.
                peak = y;
                while (peak + 1 <= y1 && g[peak + 1 - y0] >= g[peak - y0]) peak++;
                break;
            }
            float sub = 0;
            if (peak > y0 && peak < y1) {
                float a = g[peak - 1 - y0], b = g[peak - y0], c = g[peak + 1 - y0], d = a - 2 * b + c;
                if (d < 0) sub = Math.max(-.5f, Math.min(.5f, .5f * (a - c) / d));
            }
            // Central differences at row centres: the edge between rows y-1 and y peaks at y - .5.
            out[x] = peak + sub + .5f;
        }
        float[] smoothed = new float[w], win = new float[5];
        for (int x = 0; x < w; x++) {
            for (int k = -2; k <= 2; k++) win[k + 2] = out[Math.max(0, Math.min(w - 1, x + k))];
            java.util.Arrays.sort(win);
            smoothed[x] = Math.max(estimate[x] - band, Math.min(estimate[x] + band, win[2]));
        }
        return smoothed;
    }

    /** Ground 255 below the border, sky 0 above, the border row covered by its fraction. */
    static byte[] mask(float[] border, int w, int h) {
        byte[] mask = new byte[w * h];
        for (int x = 0; x < w; x++) {
            float b = Math.max(0f, Math.min(h, border[x]));
            int row = (int) Math.floor(b);
            if (row < h) mask[row * w + x] = (byte) Math.round(255 * (1 - (b - row)));
            for (int y = row + 1; y < h; y++) mask[y * w + x] = (byte) 0xff;
        }
        return mask;
    }

    private static float luma(int c) {
        return (.299f * ((c >> 16) & 0xff) + .587f * ((c >> 8) & 0xff) + .114f * (c & 0xff)) / 255f;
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
