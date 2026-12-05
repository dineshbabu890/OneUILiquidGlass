package io.github.igorcv88.oneuiliquidglass.clock;

/** Fractional foreground coverage in a narrow strip around the detected ridge. */
final class SkyCoverage {
    static final int RADIUS = 12;
    static final int ROWS = 2 * RADIUS + 1;
    private static final float[] LINEAR = new float[256];

    static {
        for (int i = 0; i < LINEAR.length; i++) {
            float v = i / 255f;
            LINEAR[i] = v <= .04045f ? v / 12.92f : (float) Math.pow((v + .055f) / 1.055f, 2.4);
        }
    }

    static int firstRow(float border) {
        return (int) Math.floor(border) - RADIUS;
    }

    /** Column-major strip. No photo colours cross the process boundary. */
    static byte[] estimate(int[] pixels, int width, int height, float[] border) {
        byte[] coverage = new byte[width * ROWS];
        for (int x = 0; x < width; x++) {
            int start = firstRow(border[x]);
            int sky = reference(pixels, width, height, border, x, -RADIUS - 2);
            int ground = reference(pixels, width, height, border, x, RADIUS + 2);
            int offset = x * ROWS;
            for (int i = 0; i < ROWS; i++) {
                int y = start + i;
                float geometric = clamp(y + 1f - border[x]);
                if (y >= 0 && y < height && i > 0 && i < ROWS - 1) {
                    // Constrain recovery to the immediate ridge. The strip can keep disconnected
                    // partial pixels (branches, haze) that a one-y-per-column contour discards.
                    float distance = Math.abs(y + .5f - border[x]);
                    float proximity = clamp((RADIUS - distance) / 3f);
                    geometric = alpha(pixels[y * width + x], sky, ground, geometric, proximity);
                }
                coverage[offset + i] = (byte) Math.round(255 * geometric);
            }
        }
        return filterTransition(coverage, pixels, width, height, border);
    }

    // Work in image rows, even when adjacent columns encode their strips at different
    // offsets. A colour edge gates the filter so a detail in the photograph stays sharp.
    private static byte[] filterTransition(byte[] raw, int[] pixels, int width, int height, float[] border) {
        byte[] out = raw.clone();
        for (int x = 1; x + 1 < width; x++) {
            int start = firstRow(border[x]);
            for (int i = 1; i < ROWS - 1; i++) {
                int y = start + i;
                if (y < 0 || y >= height) continue;
                int index = x * ROWS + i;
                float sum = 2f * (raw[index] & 255), total = 2f;
                for (int dx = -1; dx <= 1; dx += 2) {
                    int neighbor = x + dx;
                    int row = y - firstRow(border[neighbor]);
                    if (row <= 0 || row >= ROWS - 1) continue;
                    float weight = similarity(pixels[y * width + x], pixels[y * width + neighbor]);
                    sum += weight * (raw[neighbor * ROWS + row] & 255);
                    total += weight;
                }
                out[index] = (byte) Math.round(sum / total);
            }
        }
        return out;
    }

    private static float similarity(int a, int b) {
        int r = ((a >> 16) & 255) - ((b >> 16) & 255);
        int g = ((a >> 8) & 255) - ((b >> 8) & 255);
        int blue = (a & 255) - (b & 255);
        return clamp(1f - (r * r + g * g + blue * blue) / 432f);
    }

    static int[] foregroundColors(int[] pixels, int width, int height, float[] border) {
        int[] colors = new int[width];
        for (int x = 0; x < width; x++)
            colors[x] = reference(pixels, width, height, border, x, RADIUS + 2);
        return colors;
    }

    // Follow the ridge across neighbouring columns so foreground texture and isolated
    // bright rock pixels do not define a different colour model for every column.
    private static int reference(int[] pixels, int width, int height, float[] border, int x, int offset) {
        int red = 0, green = 0, blue = 0, count = 0;
        for (int dx = -2; dx <= 2; dx++) {
            int xx = Math.max(0, Math.min(width - 1, x + dx));
            int center = (int) Math.floor(border[xx]) + offset;
            for (int dy = -1; dy <= 1; dy++) {
                int y = Math.max(0, Math.min(height - 1, center + dy));
                int rgb = pixels[y * width + xx];
                red += (rgb >> 16) & 255;
                green += (rgb >> 8) & 255;
                blue += rgb & 255;
                count++;
            }
        }
        return (red / count) << 16 | (green / count) << 8 | blue / count;
    }

    static float alpha(int pixel, int sky, int ground, float geometric, float proximity) {
        float sr = channel(sky, 16), sg = channel(sky, 8), sb = channel(sky, 0);
        float dr = channel(ground, 16) - sr, dg = channel(ground, 8) - sg, db = channel(ground, 0) - sb;
        float lengthSquared = dr * dr + dg * dg + db * db;
        if (lengthSquared < .0025f) return geometric;
        float pr = channel(pixel, 16) - sr, pg = channel(pixel, 8) - sg, pb = channel(pixel, 0) - sb;
        float observed = clamp((pr * dr + pg * dg + pb * db) / lengthSquared);
        float er = pr - observed * dr, eg = pg - observed * dg, eb = pb - observed * db;
        float residual = (er * er + eg * eg + eb * eb) / lengthSquared;
        float confidence = clamp((lengthSquared - .0025f) / .02f) * clamp(1f - 4f * residual);
        return geometric + (observed - geometric) * confidence * proximity;
    }

    private static float channel(int rgb, int shift) {
        return LINEAR[(rgb >> shift) & 255];
    }

    private static float clamp(float a) {
        return Math.max(0f, Math.min(1f, a));
    }

    private SkyCoverage() {}
}
