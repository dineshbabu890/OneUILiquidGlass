package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * R21 landscape Depth: the sky/ground border per column, so the clock goes behind mountains,
 * buildings and trees and stays in front of the sky.
 *
 * <p>Why local: Samsung's ObjectCapture finds no subject in a landscape (R20:
 * noSubject:notCaptured). SystemUI may not bind VexFwk's broker (R20: permission=0x12 held=false
 * bind=securityException). No Samsung component installed here segments sky.
 *
 * <p>Search first-edge horizons at several thresholds. Score each plausible candidate using
 * the colour change immediately across the ridge. Comparing the sky to the entire lower image
 * confuses blue water with sky and makes a person below the ridge affect its confidence.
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

    record Detection(Result result, String detail) {}

    static Result segment(int[] argb, int w, int h) {
        return detect(argb, w, h).result();
    }

    static Detection detect(int[] argb, int w, int h) {
        return detect(argb, w, h, true);
    }

    /** Landscape IPC and direct capture only need the subpixel border, not a full-size byte mask. */
    static Detection detect(int[] argb, int w, int h, boolean buildMask) {
        if (argb == null || w < 8 || h < 8 || argb.length < (long) w * h) return new Detection(null, "badInput");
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
        Candidate best = null;
        Candidate rejected = null;
        for (int step = 1; step <= 15; step++) {
            int[] edge = smooth(border(grad, sw, sh, step * .02f));
            Candidate c = evaluate(edge, grad, r, g, b, sw, sh);
            if (c.rejection() == null) {
                if (best == null || c.score() > best.score()) best = c;
            } else if (rejected == null || c.score() > rejected.score()) {
                rejected = c;
            }
        }
        if (best == null) return new Detection(null, rejected.rejection() + " " + rejected.metrics());
        float[] border = refine(argb, w, h, best.edge(), sw, sh);
        String detail = best.metrics() + " refined=" + w + "x" + h;
        Result result = new Result(buildMask ? mask(border, w, h) : null, border, w, h, best.fraction(),
                Math.min(1f, best.score() / 2f), detail);
        return new Detection(result, detail);
    }

    private record Candidate(int[] edge, float fraction, float smoothness, float support, float blue,
            float ridgeRange, float score, String rejection) {
        String metrics() {
            return String.format(java.util.Locale.ROOT, "sky=%.2f smooth=%.3f support=%.2f blue=%.2f range=%.2f score=%.2f",
                    fraction, smoothness, support, blue, ridgeRange, score);
        }
    }

    private static Candidate evaluate(int[] edge, float[] grad, float[] r, float[] g, float[] b, int w, int h) {
        int strip = Math.max(4, h / 28), touching = 0, supported = 0, blue = 0, sky = 0;
        float skyGradient = 0f, score = 0f;
        int[] supportedRows = new int[w];
        for (int x = 0; x < w; x++) {
            int row = edge[x];
            sky += row;
            if (row >= 2) touching++;
            for (int y = 1; y < row - 1; y++) skyGradient += grad[y * w + x];
            if (row < strip + 2 || row >= h - strip - 2) continue;
            float dr = 0f, dg = 0f, db = 0f, blueAbove = 0f, grayAbove = 0f, texture = 0f;
            for (int k = 2; k < strip + 2; k++) {
                int above = (row - k) * w + x, below = (row + k) * w + x;
                dr += r[above] - r[below];
                dg += g[above] - g[below];
                db += b[above] - b[below];
                blueAbove += b[above] - r[above];
                grayAbove += Math.max(r[above], Math.max(g[above], b[above]))
                        - Math.min(r[above], Math.min(g[above], b[above]));
                texture += grad[below];
            }
            float contrast = (float) Math.sqrt(dr * dr + dg * dg + db * db) / strip;
            boolean blueSky = blueAbove / strip >= .10f && db > dr;
            boolean graySky = grayAbove / strip <= .19f && dr + dg + db > .17f * strip
                    && texture >= .014f * strip;
            if (contrast < .07f || !(blueSky || graySky)) continue;
            supportedRows[supported++] = row;
            if (blueSky) blue++;
            score += Math.min(.32f, contrast) / .16f;
        }
        java.util.Arrays.sort(supportedRows, 0, supported);
        float range = supported == 0 ? 0 : (supportedRows[supported * 9 / 10] - supportedRows[supported / 10]) / (float) h;
        float fraction = sky / (float) (w * h);
        float smooth = sky > 0 ? skyGradient / sky : 1f;
        float support = supported / (float) w;
        score /= w;
        String rejection = null;
        if (fraction < .08f || fraction > .85f || touching < w * .6f) rejection = "skyExtent";
        else if (smooth > .05f) rejection = "skyTexture";
        else if (support < .55f || score < MIN_CONFIDENCE * 2f) rejection = "ridgeContrast";
        else if (blue < w * .4f && range < .025f) rejection = "flatNeutralBoundary";
        return new Candidate(edge, fraction, smooth, support, blue / (float) w, range, score, rejection);
    }

    /**
     * R22: the border at the image's own resolution (R21 drew the 160-column estimate, so the
     * ridge was a staircase of ~9 display px and bits of sky were hidden). The coarse border is
     * the starting estimate. Per column, only a band around it is searched in the original
     * photo's colour:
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
        int band = (int) Math.ceil(3 * rowScale) + 2;
        float[] estimate = new float[w], out = new float[w];
        for (int x = 0; x < w; x++) {
            // Coarse column centres, linearly interpolated: no 9 px steps in the estimate either.
            float cx = (x + .5f) / colScale - .5f;
            int c0 = Math.max(0, Math.min(sw - 1, (int) Math.floor(cx))), c1 = Math.min(sw - 1, c0 + 1);
            float t = Math.max(0f, Math.min(1f, cx - c0));
            estimate[x] = ((1 - t) * coarse[c0] + t * coarse[c1]) * rowScale;
        }
        float[] g = new float[4 * band + 3];
        for (int x = 0; x < w; x++) {
            int slope = Math.round(Math.abs(estimate[Math.min(w - 1, x + 2)]
                    - estimate[Math.max(0, x - 2)]) / 2f);
            int search = band + Math.min(band, slope);
            int y0 = Math.max(1, Math.round(estimate[x]) - search);
            int y1 = Math.min(h - 2, Math.round(estimate[x]) + search);
            if (y1 <= y0 || estimate[x] >= h) {
                out[x] = Math.min(h, estimate[x]);
                continue;
            }
            float max = 0;
            for (int y = y0; y <= y1; y++) {
                // The column's own vertical gradient: neighbours on a slope would smear the peak.
                float v = colourDifference(argb[(y + 1) * w + x], argb[(y - 1) * w + x]);
                g[y - y0] = v;
                max = Math.max(max, v);
            }
            if (!(max > .03f)) {
                out[x] = estimate[x];
                continue;
            }
            int peak = -1;
            for (int y = y0; y <= y1; y++) {
                if (g[y - y0] < .7f * max) continue;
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
            smoothed[x] = win[2];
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

    private static float colourDifference(int a, int b) {
        int dr = ((a >> 16) & 255) - ((b >> 16) & 255);
        int dg = ((a >> 8) & 255) - ((b >> 8) & 255);
        int db = (a & 255) - (b & 255);
        return (float) Math.sqrt(dr * dr + dg * dg + db * db) / 255f;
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
            int column = Math.max(1, Math.min(w - 2, x));
            int y = 1;
            while (y < h - 1 && grad[y * w + column] <= t) y++;
            out[x] = y >= h - 1 ? h : y;
        }
        return out;
    }

    /** Median over 3 columns: a single noisy column does not cut a notch into the ridge. */
    private static int[] smooth(int[] border) {
        int[] out = new int[border.length], win = new int[3];
        for (int x = 0; x < border.length; x++) {
            int n = 0;
            for (int k = -1; k <= 1; k++) win[n++] = border[Math.max(0, Math.min(border.length - 1, x + k))];
            java.util.Arrays.sort(win, 0, n);
            out[x] = win[n / 2];
        }
        return out;
    }

    private SkySegmentation() {}
}
