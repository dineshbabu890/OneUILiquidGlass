package io.github.igorcv88.oneuiliquidglass.clock;

import java.util.Arrays;

/** Regularizes a photographed skyline atlas without changing its display projection. */
final class LandscapeCoverage {
    private static final int RADIUS = 4;

    record Result(byte[] alpha, float[] edge) {}

    static Result refine(byte[] source, int width, int rows, int stride) {
        byte[] monotone = new byte[source.length];
        int[] neighborhood = new int[5];
        int[] sums = new int[rows], counts = new int[rows];
        float[] contour = new float[width];
        for (int x = 0; x < width; x++) {
            int blocks = 0;
            for (int y = 0; y < rows; y++) {
                for (int i = 0; i < neighborhood.length; i++)
                    neighborhood[i] = source[y * stride + bounded(x + i - 2, width)] & 255;
                Arrays.sort(neighborhood);
                sums[blocks] = neighborhood[2];
                counts[blocks++] = 1;
                while (blocks > 1 && sums[blocks - 2] * counts[blocks - 1] > sums[blocks - 1] * counts[blocks - 2]) {
                    blocks--;
                    sums[blocks - 1] += sums[blocks];
                    counts[blocks - 1] += counts[blocks];
                }
            }
            int y = 0;
            for (int i = 0; i < blocks; i++) {
                byte value = (byte) Math.round(sums[i] / (float) counts[i]);
                for (int j = 0; j < counts[i]; j++) monotone[y++ * stride + x] = value;
            }
            contour[x] = crossing(monotone, x, rows, stride);
        }
        byte[] alpha = new byte[source.length];
        float[] edge = new float[width];
        for (int x = 0; x < width; x++) {
            float sum = 0f;
            for (int i = -RADIUS; i <= RADIUS; i++)
                sum += (RADIUS + 1 - Math.abs(i)) * contour[bounded(x + i, width)];
            // Translate each fitted opacity profile without widening its natural transition.
            float shift = sum / 25f - contour[x];
            for (int y = 0; y < rows; y++) {
                float at = y - shift;
                int low = (int) Math.floor(at);
                float fraction = at - low;
                int lo = monotone[bounded(low, rows) * stride + x] & 255;
                int hi = monotone[bounded(low + 1, rows) * stride + x] & 255;
                alpha[y * stride + x] = (byte) Math.round(lo + fraction * (hi - lo));
            }
            edge[x] = crossing(alpha, x, rows, stride);
        }
        return new Result(alpha, edge);
    }

    static float crossing(byte[] alpha, int x, int rows, int stride) {
        int previous = alpha[x] & 255;
        if (previous >= 128) return .5f;
        for (int y = 1; y < rows; y++) {
            int next = alpha[y * stride + x] & 255;
            if (next >= 128) return y - .5f + (127.5f - previous) / (next - previous);
            previous = next;
        }
        return rows - .5f;
    }

    private static int bounded(int i, int size) { return Math.max(0, Math.min(size - 1, i)); }

    private LandscapeCoverage() {}
}
