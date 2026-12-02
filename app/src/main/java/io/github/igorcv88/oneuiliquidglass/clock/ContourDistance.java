package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * Inside distance to the antialiased contour, in raster pixels. Both exterior and counters seed it.
 *
 * <p>Exact Euclidean distance transform (Felzenszwalb-Huttenlocher, with the nearest seed tracked)
 * instead of a chamfer: chamfer isolines are octagons, so their gradient snaps to eight directions
 * and the rim lighting showed those facets as striations. Seeds are the pixels under half coverage;
 * the coverage of the nearest seed, and of a partially covered inside pixel itself, place the edge
 * inside its pixel, so the field is not binarized at alpha 128 either.</p>
 *
 * <p>The encoded contour texture carries the distance in R and the refraction normal in G/B; the
 * lighting texture carries the local half stroke in R and a low-pass normal in G/B. Both normals
 * come from the float field (Gaussian smoothed, the lighting one much more), never from 8-bit data.</p>
 */
final class ContourDistance {
    static final int RANGE = 32;
    /** Smoothing of the field before differentiating, in raster pixels. */
    static final float REFRACTION_SIGMA = .8f, LIGHTING_SIGMA = 2.2f, THICKNESS_SIGMA = 2f;
    private static final double FAR = 1e20;

    /** Raw inside distance field; 0 outside. */
    static float[] field(int[] coverage, int width, int height) {
        float[] d = signed(coverage, width, height);
        for (int i = 0; i < d.length; i++) d[i] = Math.max(0f, d[i]);
        return d;
    }

    /**
     * Signed distance to the antialiased edge: positive inside, negative outside, so the gradient
     * is continuous across the contour. Seeds are the edge pixels; each places its edge inside the
     * pixel from its coverage and coverage gradient (Gustavson's area-to-distance model for an edge
     * at any angle), and every pixel measures to the edge point of its nearest seed.
     */
    static float[] signed(int[] coverage, int width, int height) {
        int n = width * height;
        float[] a = new float[n];
        for (int i = 0; i < n; i++) a[i] = alpha(coverage[i]);
        float[] ex = new float[n], ey = new float[n], bias = new float[n];
        boolean[] seed = new boolean[n];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                if (!edge(a, width, height, x, y)) continue;
                float gx = (at(a, width, height, x + 1, y - 1) + 2 * at(a, width, height, x + 1, y)
                        + at(a, width, height, x + 1, y + 1)) - (at(a, width, height, x - 1, y - 1)
                        + 2 * at(a, width, height, x - 1, y) + at(a, width, height, x - 1, y + 1));
                float gy = (at(a, width, height, x - 1, y + 1) + 2 * at(a, width, height, x, y + 1)
                        + at(a, width, height, x + 1, y + 1)) - (at(a, width, height, x - 1, y - 1)
                        + 2 * at(a, width, height, x, y - 1) + at(a, width, height, x + 1, y - 1));
                float length = (float) Math.hypot(gx, gy);
                if (length < 1e-6f) {
                    // No direction (an isolated pixel): the edge is |a - .5| from its centre, any way.
                    ex[i] = x + .5f;
                    ey[i] = y + .5f;
                    bias[i] = Math.abs(a[i] - .5f);
                    seed[i] = true;
                    continue;
                } else {
                    gx /= length;
                    gy /= length;
                }
                // (gx, gy) points to increasing coverage; df > 0: the centre is outside the edge.
                float df = edgeOffset(gx, gy, a[i]);
                ex[i] = x + .5f + gx * df;
                ey[i] = y + .5f + gy * df;
                seed[i] = true;
            }
        }
        double[] g = new double[n];
        int[] seedY = new int[n];
        int size = Math.max(width, height);
        double[] f = new double[size], dt = new double[size], z = new double[size + 1];
        int[] v = new int[size], arg = new int[size];
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) f[y] = seed[y * width + x] ? 0 : FAR;
            transform(f, height, dt, arg, v, z);
            for (int y = 0; y < height; y++) {
                g[y * width + x] = dt[y];
                seedY[y * width + x] = arg[y];
            }
        }
        int[] nearest = new int[n];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) f[x] = g[y * width + x];
            transform(f, width, dt, arg, v, z);
            for (int x = 0; x < width; x++) {
                nearest[y * width + x] = dt[x] >= FAR / 2 ? -1 : seedY[y * width + arg[x]] * width + arg[x];
            }
        }
        // The nearest seed by centre is not always the one whose edge point is nearest (ties along a
        // shallow edge): also try the nearest seeds of the 3x3 neighbourhood.
        float[] d = new float[n];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                float distance = RANGE;
                for (int j = -1; j <= 1; j++) {
                    for (int k = -1; k <= 1; k++) {
                        int xx = x + k, yy = y + j;
                        if (xx < 0 || yy < 0 || xx >= width || yy >= height) continue;
                        int s = nearest[yy * width + xx];
                        if (s < 0) continue;
                        distance = Math.min(distance, (float) Math.hypot(x + .5f - ex[s], y + .5f - ey[s]) + bias[s]);
                    }
                }
                d[i] = a[i] >= .5f ? distance : -distance;
            }
        }
        return d;
    }

    /**
     * An edge pixel: partially covered, or a hard edge (a full pixel next to an empty one). A full
     * pixel next to a partial one is not: its edge lies in that partial pixel.
     */
    private static boolean edge(float[] a, int width, int height, int x, int y) {
        float c = a[y * width + x];
        if (c > 0f && c < 1f) return true;
        float other = 1f - c;
        return at(a, width, height, x + 1, y) == other || at(a, width, height, x - 1, y) == other
                || at(a, width, height, x, y + 1) == other || at(a, width, height, x, y - 1) == other;
    }

    /**
     * Distance from a pixel centre to an edge with unit normal (gx, gy) that leaves area {@code a}
     * on the covered side (Gustavson and Strand 2011, "Anti-aliased Euclidean distance transform").
     */
    static float edgeOffset(float gx, float gy, float a) {
        if (gx == 0f || gy == 0f) return .5f - a;
        gx = Math.abs(gx);
        gy = Math.abs(gy);
        if (gx < gy) {
            float t = gx;
            gx = gy;
            gy = t;
        }
        float a1 = .5f * gy / gx;
        if (a < a1) return .5f * (gx + gy) - (float) Math.sqrt(2f * gx * gy * a);
        if (a < 1f - a1) return (.5f - a) * gx;
        return -.5f * (gx + gy) + (float) Math.sqrt(2f * gx * gy * (1f - a));
    }

    /** 1D squared distance transform of {@code f} with the argmin (lower envelope of parabolas). */
    private static void transform(double[] f, int n, double[] d, int[] arg, int[] v, double[] z) {
        int k = 0;
        v[0] = 0;
        z[0] = Double.NEGATIVE_INFINITY;
        z[1] = Double.POSITIVE_INFINITY;
        for (int q = 1; q < n; q++) {
            double s = ((f[q] + (double) q * q) - (f[v[k]] + (double) v[k] * v[k])) / (2.0 * q - 2.0 * v[k]);
            while (s <= z[k]) {
                k--;
                s = ((f[q] + (double) q * q) - (f[v[k]] + (double) v[k] * v[k])) / (2.0 * q - 2.0 * v[k]);
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Double.POSITIVE_INFINITY;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            double dq = q - v[k];
            d[q] = dq * dq + f[v[k]];
            arg[q] = v[k];
        }
    }

    private static float alpha(int pixel) {
        return (pixel >>> 24) / 255f;
    }

    /** Distance (R) and refraction normal (G/B), written over {@code coverage}. */
    static int[] encode(int[] coverage, int width, int height) {
        float[] signed = signed(coverage, width, height);
        System.arraycopy(encode(signed, width, height), 0, coverage, 0, coverage.length);
        return coverage;
    }

    static int[] encode(float[] signed, int width, int height) {
        float[] normal = normals(signed, width, height, REFRACTION_SIGMA);
        int[] out = new int[signed.length];
        for (int i = 0; i < signed.length; i++) {
            out[i] = 0xff000000 | encodeDepth(signed[i]) << 16 | pack(normal, i);
        }
        return out;
    }

    /**
     * Depth is stored as sqrt(d / RANGE): 8 bits then resolve ~0.04 raster px at the contour, where
     * the thin specular rim and the bevel live, instead of a uniform 0.125 px step that showed as
     * angular banding on a 2 px rim. The shader decodes with a square.
     */
    static int encodeDepth(float d) {
        return Math.round((float) Math.sqrt(Math.max(0f, Math.min(d, RANGE)) / RANGE) * 255f);
    }

    static float decodeDepth(int value) {
        float v = value / 255f;
        return v * v * RANGE;
    }

    /** Local half stroke (R, masked-smoothed) and low-pass lighting normal (G/B); {@code d} is signed. */
    static int[] encodeLighting(float[] d, float[] thickness, int width, int height) {
        float[] normal = normals(d, width, height, LIGHTING_SIGMA);
        float[] mask = new float[d.length], weighted = new float[d.length];
        for (int i = 0; i < d.length; i++) {
            mask[i] = d[i] > 0f ? 1f : 0f;
            weighted[i] = thickness[i] * mask[i];
        }
        blur(weighted, width, height, THICKNESS_SIGMA);
        blur(mask, width, height, THICKNESS_SIGMA);
        int[] out = new int[d.length];
        for (int i = 0; i < d.length; i++) {
            float t = mask[i] > 1e-3f && d[i] > 0f ? weighted[i] / mask[i] : thickness[i];
            int value = Math.round(Math.min(t, RANGE) * 255f / RANGE);
            out[i] = 0xff000000 | value << 16 | pack(normal, i);
        }
        return out;
    }

    /** Unit inward normals (x, y interleaved) of the (signed) field smoothed by {@code sigma}. */
    static float[] normals(float[] field, int width, int height, float sigma) {
        float[] d = field.clone();
        blur(d, width, height, sigma);
        float[] out = new float[field.length * 2];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float gx = .5f * (at(d, width, height, x + 1, y) - at(d, width, height, x - 1, y))
                        + .25f * (at(d, width, height, x + 1, y - 1) - at(d, width, height, x - 1, y - 1)
                        + at(d, width, height, x + 1, y + 1) - at(d, width, height, x - 1, y + 1));
                float gy = .5f * (at(d, width, height, x, y + 1) - at(d, width, height, x, y - 1))
                        + .25f * (at(d, width, height, x - 1, y + 1) - at(d, width, height, x - 1, y - 1)
                        + at(d, width, height, x + 1, y + 1) - at(d, width, height, x + 1, y - 1));
                float length = (float) Math.hypot(gx, gy);
                int i = y * width + x;
                if (length > 1e-4f) {
                    out[2 * i] = gx / length;
                    out[2 * i + 1] = gy / length;
                }
            }
        }
        return out;
    }

    private static int pack(float[] normal, int i) {
        int g = Math.round((normal[2 * i] * .5f + .5f) * 255f), b = Math.round((normal[2 * i + 1] * .5f + .5f) * 255f);
        return g << 8 | b;
    }

    /** Separable Gaussian, clamped edges, in place. */
    static void blur(float[] data, int width, int height, float sigma) {
        if (sigma <= 0f) return;
        int radius = (int) Math.ceil(sigma * 3f);
        float[] kernel = new float[2 * radius + 1];
        float sum = 0f;
        for (int i = -radius; i <= radius; i++) sum += kernel[i + radius] = (float) Math.exp(-i * i / (2f * sigma * sigma));
        for (int i = 0; i < kernel.length; i++) kernel[i] /= sum;
        float[] line = new float[Math.max(width, height)];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float acc = 0f;
                for (int k = -radius; k <= radius; k++) {
                    acc += kernel[k + radius] * data[y * width + Math.min(width - 1, Math.max(0, x + k))];
                }
                line[x] = acc;
            }
            System.arraycopy(line, 0, data, y * width, width);
        }
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                float acc = 0f;
                for (int k = -radius; k <= radius; k++) {
                    acc += kernel[k + radius] * data[Math.min(height - 1, Math.max(0, y + k)) * width + x];
                }
                line[y] = acc;
            }
            for (int y = 0; y < height; y++) data[y * width + x] = line[y];
        }
    }

    /**
     * Typical half stroke width: the median distance on the ridge (pixels not exceeded by any
     * neighbour). Junctions and terminals do not dominate it the way the maximum would.
     */
    static float halfStroke(float[] d, int width, int height) {
        java.util.ArrayList<Float> ridge = new java.util.ArrayList<>();
        for (int y = 1; y + 1 < height; y++) {
            for (int x = 1; x + 1 < width; x++) {
                float v = d[y * width + x];
                if (v < 1f) continue;
                boolean top = true;
                for (int j = -1; j <= 1 && top; j++) {
                    for (int i = -1; i <= 1; i++) {
                        if (d[(y + j) * width + x + i] > v + 1e-4f) { top = false; break; }
                    }
                }
                if (top) ridge.add(v);
            }
        }
        if (ridge.isEmpty()) return 1f;
        java.util.Collections.sort(ridge);
        return ridge.get(ridge.size() / 2) + .5f;
    }

    /**
     * Local half stroke width per inside pixel: the ridge value reached by climbing the distance
     * field. A narrow stroke keeps its own (small) width next to a wide one, unlike a global median.
     */
    static float[] thickness(float[] d, int width, int height) {
        int n = d.length;
        Integer[] order = new Integer[n];
        int count = 0;
        for (int i = 0; i < n; i++) if (d[i] > 0f) order[count++] = i;
        Integer[] inside = java.util.Arrays.copyOf(order, count);
        // Descending depth, so every ascent target is resolved before the pixels below it.
        java.util.Arrays.sort(inside, (a, b) -> Float.compare(d[b], d[a]));
        float[] h = new float[n];
        for (int i : inside) {
            int x = i % width, y = i / width;
            // Steepest ascent: follow the neighbour with the greatest depth to the nearest ridge.
            int up = -1;
            for (int j = -1; j <= 1; j++) {
                for (int k = -1; k <= 1; k++) {
                    int xx = x + k, yy = y + j;
                    if ((j == 0 && k == 0) || xx < 0 || yy < 0 || xx >= width || yy >= height) continue;
                    int q = yy * width + xx;
                    if (d[q] > d[i] && (up < 0 || d[q] > d[up])) up = q;
                }
            }
            h[i] = up >= 0 ? h[up] : d[i] + .5f;  // a ridge pixel: its own depth is the half width
        }
        return h;
    }

    private static float at(float[] d, int w, int h, int x, int y) {
        return d[Math.min(h - 1, Math.max(0, y)) * w + Math.min(w - 1, Math.max(0, x))];
    }

    private ContourDistance() {}
}
