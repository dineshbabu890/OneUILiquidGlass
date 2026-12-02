package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * Three successive box passes per axis (a close Gaussian approximation) over premultiplied ARGB,
 * with edge pixels extended. The whole wallpaper texture is blurred once per revision, so the
 * glyph body, its bevel and the periphery read one continuous field.
 */
final class BackdropBlur {
    /** Box radii whose triple convolution approximates a Gaussian of the given sigma. */
    static int[] boxes(float sigma) {
        if (sigma <= 0f) return new int[] {0, 0, 0};
        double ideal = Math.sqrt(12.0 * sigma * sigma / 3 + 1);
        int lower = (int) Math.floor(ideal);
        if (lower % 2 == 0) lower--;
        int upper = lower + 2;
        double m = Math.round((12.0 * sigma * sigma - 3 * lower * lower - 12.0 * lower - 9) / (-4.0 * lower - 4));
        int[] radii = new int[3];
        for (int i = 0; i < 3; i++) radii[i] = ((i < m ? lower : upper) - 1) / 2;
        return radii;
    }

    static void gaussian(int[] pixels, int width, int height, float sigma) {
        int[] scratch = new int[pixels.length];
        for (int radius : boxes(sigma)) {
            if (radius <= 0) continue;
            horizontal(pixels, scratch, width, height, radius);
            vertical(scratch, pixels, width, height, radius);
        }
    }

    private static void horizontal(int[] in, int[] out, int w, int h, int r) {
        float scale = 1f / (2 * r + 1);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int a = 0, rr = 0, g = 0, b = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[row + clamp(i, w)];
                a += c >>> 24; rr += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
            }
            for (int x = 0; x < w; x++) {
                out[row + x] = pack(a * scale, rr * scale, g * scale, b * scale);
                int add = in[row + clamp(x + r + 1, w)], sub = in[row + clamp(x - r, w)];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                g += ((add >> 8) & 255) - ((sub >> 8) & 255);
                b += (add & 255) - (sub & 255);
            }
        }
    }

    private static void vertical(int[] in, int[] out, int w, int h, int r) {
        float scale = 1f / (2 * r + 1);
        for (int x = 0; x < w; x++) {
            int a = 0, rr = 0, g = 0, b = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[clamp(i, h) * w + x];
                a += c >>> 24; rr += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = pack(a * scale, rr * scale, g * scale, b * scale);
                int add = in[clamp(y + r + 1, h) * w + x], sub = in[clamp(y - r, h) * w + x];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 255) - ((sub >> 16) & 255);
                g += ((add >> 8) & 255) - ((sub >> 8) & 255);
                b += (add & 255) - (sub & 255);
            }
        }
    }

    private static int clamp(int i, int n) {
        return i < 0 ? 0 : i >= n ? n - 1 : i;
    }

    private static int pack(float a, float r, float g, float b) {
        return Math.round(a) << 24 | Math.round(r) << 16 | Math.round(g) << 8 | Math.round(b);
    }

    private BackdropBlur() {}
}
