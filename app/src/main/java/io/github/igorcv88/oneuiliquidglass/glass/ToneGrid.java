package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Luminance of the backdrop behind the shade, in horizontal bands, from one capture taken as the
 * shade starts to open (ShadeTone.prefetch). A card reads the bands it covers, wherever it is on
 * screen at that moment: the same capture serves every card, and a card that slides or scrolls
 * over a brighter part of the backdrop reads that part. Values are 0-1 sRGB luma.
 */
public final class ToneGrid {
    /** Screen y of the first band's top, and the height of each band, in px. */
    public final int top, band;
    /** Mean and 90th percentile luma of each band. */
    final float[] mean, p90;
    /**
     * Mean sRGB colour of each band, three values per band (r, g, b), or null when the capture
     * kept luma only: the body brightness (BodyLift) lifts each channel on its own.
     */
    final float[] rgb;
    /** The shade opening this capture belongs to (HeadsUpHooks.shadeOpens; -1: taken before an opening). */
    public final int generation;
    /** Uptime (ms) the capture was requested: the backdrop is at least this old. */
    public final long takenAt;
    /**
     * PR 235 R5i: the same reduction in two dimensions (null: bands only, e.g. the lock wallpaper).
     * The bands average whole rows; text on a card sits over one part of them (device gen 48:
     * dark teal under the text at the left, bright strokes at the right of the same rows).
     */
    final Cells cells;

    ToneGrid(int top, int band, float[] mean, float[] p90, int generation, long takenAt) {
        this(top, band, mean, p90, null, generation, takenAt);
    }
    ToneGrid(int top, int band, float[] mean, float[] p90, float[] rgb, int generation, long takenAt) {
        this(top, band, mean, p90, rgb, null, generation, takenAt);
    }
    ToneGrid(int top, int band, float[] mean, float[] p90, float[] rgb, Cells cells, int generation, long takenAt) {
        this.top = top; this.band = Math.max(1, band); this.mean = mean; this.p90 = p90; this.generation = generation; this.takenAt = takenAt;
        this.rgb = rgb != null && rgb.length == 3 * mean.length ? rgb : null;
        this.cells = cells;
    }
    /** One row of ARGB pixels of a capture (worker thread). */
    public interface Rows { void row(int y, int[] out); }

    /**
     * The capture reduced to {@code bands} horizontal bands (mean, p90, mean colour) and, in the same
     * pass, to {@link Cells#COLS} column cells per band (count, mean, colour, luma histogram). {@code
     * step}: every step-th pixel of every step-th row. Screen coordinates: the frame's crop origin
     * ({@code left}, {@code top}) and its {@code scale}. Worker thread; pure (tests replay it).
     */
    public static ToneGrid reduce(Rows rows, int w, int h, int step, int bands, int left, int top, float scale,
                                  int generation, long takenAt) {
        return reduce(rows, w, h, step, bands, left, top, scale, 0f, generation, takenAt);
    }

    /**
     * As {@link #reduce(Rows, int, int, int, int, int, int, float, int, long)}; the cells' histograms
     * (not the bands, not the cells' means) are taken on the luma blurred as the shade's glass blurs
     * the backdrop: {@code blurPx} the blur radius in screen px (0: none). Text sits on the blurred
     * backdrop; device gen 48's cards covered the backdrop's large gold lettering, whose strokes the
     * glass's blur (40 px) spreads into the teal around them.
     */
    public static ToneGrid reduce(Rows rows, int w, int h, int step, int bands, int left, int top, float scale,
                                  float blurPx, int generation, long takenAt) {
        // The blurred luma plane (only for a fully sampled, low-resolution capture: the prefetch).
        float[] blurred = null;
        int radius = step == 1 ? boxRadius(blurPx, scale) : 0;
        int[] row0 = new int[w];
        if (radius > 0) {
            float[][] scratch = SCRATCH.get();
            if (scratch[0] == null || scratch[0].length < w * h) { scratch[0] = new float[w * h]; scratch[1] = new float[w * h]; }
            blurred = scratch[0];
            for (int y = 0; y < h; y++) {
                rows.row(y, row0);
                for (int x = 0; x < w; x++) blurred[y * w + x] = luma(row0[x]);
            }
            boxBlur(blurred, scratch[1], w, h, radius);
            boxBlur(blurred, scratch[1], w, h, radius);
        }
        int bandPx = Math.max(1, (h + bands - 1) / bands);
        int n = (h + bandPx - 1) / bandPx;
        float[] mean = new float[n], p90 = new float[n], rgb = new float[3 * n];
        int[] row = new int[w];
        float[] samples = new float[(bandPx / step + 1) * (w / step + 1)];
        // R5i: the same samples, also per column cell, in the same pass.
        int cols = Cells.COLS, cellPx = Math.max(1, (w + cols - 1) / cols);
        int[] cellCount = new int[cols * n];
        double[] cellLuma = new double[cols * n], cellRgb = new double[3 * cols * n];
        short[] hist = new short[cols * n * Cells.BINS];
        float[] lo = new float[cols * n], hi = new float[cols * n];
        java.util.Arrays.fill(lo, 1f);
        for (int b = 0; b < n; b++) {
            int count = 0;
            long sr = 0, sg = 0, sb = 0;
            for (int y = b * bandPx; y < Math.min(h, (b + 1) * bandPx); y += step) {
                rows.row(y, row);
                for (int x = 0; x < w; x += step) {
                    int c = row[x];
                    int red = (c >> 16) & 255, green = (c >> 8) & 255, blue = c & 255;
                    float l = (float) ((0.2126 * red + 0.7152 * green + 0.0722 * blue) / 255.0);
                    samples[count++] = l;
                    sr += red; sg += green; sb += blue;
                    int cell = b * cols + Math.min(cols - 1, x / cellPx);
                    cellCount[cell]++;
                    cellLuma[cell] += l;
                    cellRgb[3 * cell] += red / 255.0; cellRgb[3 * cell + 1] += green / 255.0; cellRgb[3 * cell + 2] += blue / 255.0;
                    float hl = blurred == null ? l : blurred[y * w + x];
                    int at = cell * Cells.BINS + Cells.bin(hl);
                    if (hist[at] < Short.MAX_VALUE) hist[at]++;
                    if (hl < lo[cell]) lo[cell] = hl;
                    if (hl > hi[cell]) hi[cell] = hl;
                }
            }
            double sum = 0;
            for (int i = 0; i < count; i++) sum += samples[i];
            mean[b] = count == 0 ? 0f : (float) (sum / count);
            rgb[3 * b] = count == 0 ? 0f : (float) (sr / (255.0 * count));
            rgb[3 * b + 1] = count == 0 ? 0f : (float) (sg / (255.0 * count));
            rgb[3 * b + 2] = count == 0 ? 0f : (float) (sb / (255.0 * count));
            p90[b] = count == 0 ? 0f : nth(samples, count, Math.min(count - 1, (int) (count * 0.9f)));
        }
        Cells cells = Cells.of(left, Math.max(1, Math.round(cellPx / scale)), cols, n, cellCount, cellLuma, cellRgb, hist, lo, hi);
        // Bands in screen px: the frame is the capture crop scaled by scale.
        return new ToneGrid(top, Math.max(1, Math.round(bandPx / scale)), mean, p90, rgb, cells, generation, takenAt);
    }

    private static final ThreadLocal<float[][]> SCRATCH = ThreadLocal.withInitial(() -> new float[2][]);
    static float luma(int c) {
        return (float) ((0.2126 * ((c >> 16) & 255) + 0.7152 * ((c >> 8) & 255) + 0.0722 * (c & 255)) / 255.0);
    }
    /**
     * Two box passes with this radius (frame px) have the variance of the blur of {@code blurPx}
     * screen px (Skia's sigma = 0.57735 r + 0.5): 2 r (r + 1) / 3 = sigma^2.
     */
    static int boxRadius(float blurPx, float scale) {
        if (!(blurPx > 0f) || !(scale > 0f)) return 0;
        double sigma = (0.57735 * blurPx + 0.5) * scale;
        return (int) Math.round((-1 + Math.sqrt(1 + 6 * sigma * sigma)) / 2);
    }
    /** One separable box pass of radius r over v (w x h), edges clamped; tmp is scratch. */
    static void boxBlur(float[] v, float[] tmp, int w, int h, int r) {
        float k = 1f / (2 * r + 1);
        for (int y = 0; y < h; y++) {
            int o = y * w;
            float acc = 0;
            for (int i = -r; i <= r; i++) acc += v[o + Math.max(0, Math.min(w - 1, i))];
            for (int x = 0; x < w; x++) {
                tmp[o + x] = acc * k;
                acc += v[o + Math.min(w - 1, x + r + 1)] - v[o + Math.max(0, x - r)];
            }
        }
        for (int x = 0; x < w; x++) {
            float acc = 0;
            for (int i = -r; i <= r; i++) acc += tmp[Math.max(0, Math.min(h - 1, i)) * w + x];
            for (int y = 0; y < h; y++) {
                v[y * w + x] = acc * k;
                acc += tmp[Math.min(h - 1, y + r + 1) * w + x] - tmp[Math.max(0, y - r) * w + x];
            }
        }
    }

    /**
     * The value that sorting the first {@code count} values of {@code v} would leave at {@code k},
     * without ordering the rest (v is reordered). Equal values, most of a flat backdrop, are set
     * aside together, so they cost one pass.
     */
    static float nth(float[] v, int count, int k) {
        int lo = 0, hi = count - 1;
        while (lo < hi) {
            float a = v[lo], m = v[(lo + hi) >>> 1], c = v[hi];
            float pivot = Math.max(Math.min(a, m), Math.min(Math.max(a, m), c));
            int less = lo, i = lo, more = hi;
            while (i <= more) {
                float x = v[i];
                if (x < pivot) { v[i++] = v[less]; v[less++] = x; }
                else if (x > pivot) { v[i] = v[more]; v[more--] = x; }
                else i++;
            }
            if (k < less) hi = less - 1;
            else if (k > more) lo = more + 1;
            else return pivot;
        }
        return v[k];
    }

    /** The same evidence from a later capture with the same pixels. */
    ToneGrid retaken(int g, long at) { return new ToneGrid(top, band, mean, p90, rgb, cells, g, at); }
    /** The same luminance with no colour ({@link #wholeColor} false), as evidence dated {@code at}. */
    public ToneGrid withoutColor(long at) { return new ToneGrid(top, band, mean, p90, null, cells, generation, at); }
    /** The same capture adopted by shade opening {@code g} (a pre-open capture). */
    public ToneGrid forGeneration(int g) { return new ToneGrid(top, band, mean, p90, rgb, cells, g, takenAt); }
    /** Screen y below the last band. */
    public int bottom() { return top + band * mean.length; }
    /** Screen x right of the last column (0 without cells). */
    public int right() { return cells == null ? 0 : cells.left + cells.cellW * cells.cols; }
    /** Whether {@link #region} can read areas (a capture reduced in two dimensions). */
    public boolean spatial() { return cells != null; }

    /**
     * PR 235 R5i: luma statistics of the backdrop under a set of screen rectangles ({@code rects}:
     * left, top, right, bottom, repeated), each cell weighted by its overlap; null when the grid has
     * no cells or no rectangle overlaps the capture. Overlapping rectangles count twice.
     */
    public Region region(int[] rects) {
        if (cells == null || rects == null || rects.length < 4) return null;
        float[] hist = new float[Cells.BINS];
        double sum = 0, r = 0, g = 0, b = 0, weight = 0, area = 0;
        float lo = 1f, hi = 0f;
        for (int k = 0; k + 3 < rects.length; k += 4) {
            int x0 = Math.max(rects[k], cells.left), x1 = Math.min(rects[k + 2], cells.left + cells.cellW * cells.cols);
            int y0 = Math.max(rects[k + 1], top), y1 = Math.min(rects[k + 3], top + band * cells.rows);
            if (x1 <= x0 || y1 <= y0) continue;
            area += (double) (x1 - x0) * (y1 - y0);
            for (int row = (y0 - top) / band; row < cells.rows && top + row * band < y1; row++) {
                int oy = Math.min(y1, top + (row + 1) * band) - Math.max(y0, top + row * band);
                if (oy <= 0) continue;
                for (int col = (x0 - cells.left) / cells.cellW; col < cells.cols && cells.left + col * cells.cellW < x1; col++) {
                    int ox = Math.min(x1, cells.left + (col + 1) * cells.cellW) - Math.max(x0, cells.left + col * cells.cellW);
                    if (ox <= 0) continue;
                    int c = row * cells.cols + col;
                    int n = cells.count[c];
                    if (n == 0) continue;
                    // Overlap share of the cell: its samples count in that proportion.
                    double share = (double) ox * oy / ((double) cells.cellW * band);
                    double w = share * n;
                    sum += cells.luma[c] * w; r += cells.rgb[3 * c] * w; g += cells.rgb[3 * c + 1] * w; b += cells.rgb[3 * c + 2] * w;
                    weight += w;
                    lo = Math.min(lo, cells.lo[c]); hi = Math.max(hi, cells.hi[c]);
                    float scale = (float) (share);
                    for (int i = 0; i < Cells.BINS; i++) hist[i] += cells.hist[c * Cells.BINS + i] * scale;
                }
            }
        }
        if (weight <= 0) return null;
        return new Region((float) area, (float) (sum / weight), (float) (r / weight), (float) (g / weight), (float) (b / weight), hist,
                lo, Math.max(lo, hi));
    }

    /**
     * PR 235 R5i: the capture's cells clipped to {@code rect} (left, top, right, bottom), as screen
     * rectangles (repeated quadruples), for one {@link #region} per cell; empty without cells.
     */
    public int[] cellRects(int[] rect) {
        if (cells == null || rect == null || rect.length < 4) return new int[0];
        int x0 = Math.max(rect[0], cells.left), x1 = Math.min(rect[2], cells.left + cells.cellW * cells.cols);
        int y0 = Math.max(rect[1], top), y1 = Math.min(rect[3], top + band * cells.rows);
        if (x1 <= x0 || y1 <= y0) return new int[0];
        int[] out = new int[4 * cells.cols * cells.rows];
        int k = 0;
        for (int row = (y0 - top) / band; row < cells.rows && top + row * band < y1; row++) {
            int cy0 = Math.max(y0, top + row * band), cy1 = Math.min(y1, top + (row + 1) * band);
            if (cy1 <= cy0) continue;
            for (int col = (x0 - cells.left) / cells.cellW; col < cells.cols && cells.left + col * cells.cellW < x1; col++) {
                int cx0 = Math.max(x0, cells.left + col * cells.cellW), cx1 = Math.min(x1, cells.left + (col + 1) * cells.cellW);
                if (cx1 <= cx0) continue;
                out[k++] = cx0; out[k++] = cy0; out[k++] = cx1; out[k++] = cy1;
            }
        }
        return java.util.Arrays.copyOf(out, k);
    }

    /**
     * PR239 WP3: the cell means under {@code rect} (left, top, right, bottom) as sRGB luma codes,
     * each weighted by its overlap area, appended to {@code codes}/{@code weights} from {@code at};
     * returns the next free index. A cell is about the scale of the glass's blur, so its mean stands
     * for what the blurred body shows there (the raw in-cell histogram would overstate the spread).
     * No allocation; cells without samples are skipped.
     */
    public int cellMeans(int[] rect, float[] codes, float[] weights, int at) {
        return cells(rect, codes, null, weights, at);
    }

    /**
     * Shade contrast after #239: the cells under {@code rect} as their mean sRGB colour (r, g, b per
     * cell in {@code rgb}, 3 values from {@code 3 * at}), weighted by overlap; returns the next free
     * index. The colour is the per-channel mean of the encoded values, i.e. what a blur over encoded
     * values shows; its relative luminance ({@link #luminance}) is then computed in linear light, which
     * the luma-of-codes mean is not for a saturated colour (pure blue: luma code 0.07, luminance code
     * 0.30). No allocation.
     */
    public int cellColors(int[] rect, float[] rgb, float[] weights, int at) {
        return cells(rect, null, rgb, weights, at);
    }

    /** Relative luminance (linear, 0-1) of an sRGB colour given as encoded codes. */
    public static float luminance(float r, float g, float b) {
        return 0.2126f * RegionalTone.srgbToLinear(clamp01(r)) + 0.7152f * RegionalTone.srgbToLinear(clamp01(g))
                + 0.0722f * RegionalTone.srgbToLinear(clamp01(b));
    }
    private static float clamp01(float v) { return Float.isFinite(v) ? Math.max(0f, Math.min(1f, v)) : 0f; }

    /**
     * Shade contrast after #239: the mean relative luminance (linear) of the backdrop over {@code rect}
     * from the cells' mean colours, area-weighted; NaN when no cell with samples overlaps.
     */
    public float meanLuminance(int[] rect) {
        if (cells == null || rect == null || rect.length < 4) return Float.NaN;
        int x0 = Math.max(rect[0], cells.left), x1 = Math.min(rect[2], cells.left + cells.cellW * cells.cols);
        int y0 = Math.max(rect[1], top), y1 = Math.min(rect[3], top + band * cells.rows);
        if (x1 <= x0 || y1 <= y0) return Float.NaN;
        double sum = 0, weight = 0;
        for (int row = (y0 - top) / band; row < cells.rows && top + row * band < y1; row++) {
            int oy = Math.min(y1, top + (row + 1) * band) - Math.max(y0, top + row * band);
            if (oy <= 0) continue;
            for (int col = (x0 - cells.left) / cells.cellW; col < cells.cols && cells.left + col * cells.cellW < x1; col++) {
                int ox = Math.min(x1, cells.left + (col + 1) * cells.cellW) - Math.max(x0, cells.left + col * cells.cellW);
                if (ox <= 0) continue;
                int c = row * cells.cols + col;
                if (cells.count[c] == 0) continue;
                double w = (double) ox * oy;
                sum += luminance(cells.rgb[3 * c], cells.rgb[3 * c + 1], cells.rgb[3 * c + 2]) * w;
                weight += w;
            }
        }
        return weight > 0 ? (float) (sum / weight) : Float.NaN;
    }

    private int cells(int[] rect, float[] codes, float[] rgb, float[] weights, int at) {
        if (cells == null || rect == null || rect.length < 4) return at;
        int x0 = Math.max(rect[0], cells.left), x1 = Math.min(rect[2], cells.left + cells.cellW * cells.cols);
        int y0 = Math.max(rect[1], top), y1 = Math.min(rect[3], top + band * cells.rows);
        if (x1 <= x0 || y1 <= y0) return at;
        for (int row = (y0 - top) / band; row < cells.rows && top + row * band < y1; row++) {
            int oy = Math.min(y1, top + (row + 1) * band) - Math.max(y0, top + row * band);
            if (oy <= 0) continue;
            for (int col = (x0 - cells.left) / cells.cellW; col < cells.cols && cells.left + col * cells.cellW < x1; col++) {
                int ox = Math.min(x1, cells.left + (col + 1) * cells.cellW) - Math.max(x0, cells.left + col * cells.cellW);
                if (ox <= 0) continue;
                int c = row * cells.cols + col;
                if (cells.count[c] == 0) continue;
                if (at >= weights.length || (codes != null && at >= codes.length)
                        || (rgb != null && 3 * at + 2 >= rgb.length)) return at;
                if (codes != null) codes[at] = cells.luma[c];
                if (rgb != null) {
                    rgb[3 * at] = cells.rgb[3 * c]; rgb[3 * at + 1] = cells.rgb[3 * c + 1]; rgb[3 * at + 2] = cells.rgb[3 * c + 2];
                }
                weights[at] = (float) ox * oy;
                at++;
            }
        }
        return at;
    }

    /** Statistics of an area of the capture (see {@link #region}); values are 0-1 sRGB. */
    public static final class Region {
        /** Screen pixels covered (overlapping rectangles counted twice). */
        public final float area;
        public final float mean, r, g, b;
        private final float[] hist;
        /** The lowest and highest luma of the cells read (a quantile stays within them). */
        public final float lo, hi;
        Region(float area, float mean, float r, float g, float b, float[] hist, float lo, float hi) {
            this.area = area; this.mean = mean; this.r = r; this.g = g; this.b = b; this.hist = hist; this.lo = lo; this.hi = hi;
        }
        /**
         * The {@code q} quantile of the area's luma: linear within a histogram bin, the bin's range
         * narrowed to the cells' extremes (a uniform area reads its own value, not its bin's spread).
         */
        public float quantile(float q) {
            double total = 0;
            for (float v : hist) total += v;
            if (total <= 0) return mean;
            double rank = Math.max(0, Math.min(1, q)) * total, seen = 0;
            for (int i = 0; i < hist.length; i++) {
                if (hist[i] <= 0) continue;
                if (seen + hist[i] >= rank) {
                    double t = (rank - seen) / hist[i];
                    double a = Math.max(lo, i / (double) hist.length), b = Math.min(hi, (i + 1) / (double) hist.length);
                    if (b < a) b = a;
                    return (float) Math.max(0, Math.min(1, a + t * (b - a)));
                }
                seen += hist[i];
            }
            return hi;
        }
    }

    /**
     * Columns x bands of the reduced capture: per cell the sample count, mean luma, mean colour and a
     * luma histogram of {@link #BINS} bins. Built on the capture worker from the same pixels as the bands.
     */
    static final class Cells {
        /** Columns across the screen: a card's text column is about two thirds of its width. */
        static final int COLS = 12;
        /** Histogram bins over 0-1 luma (a quantile is linear within one bin, 1/32 wide). */
        static final int BINS = 32;
        final int left, cellW, cols, rows;
        final int[] count;
        final float[] luma, rgb;
        final short[] hist;
        /** Lowest and highest histogrammed luma per cell: a quantile never leaves them. */
        final float[] lo, hi;
        Cells(int left, int cellW, int cols, int rows, int[] count, float[] luma, float[] rgb, short[] hist, float[] lo, float[] hi) {
            this.left = left; this.cellW = Math.max(1, cellW); this.cols = cols; this.rows = rows;
            this.count = count; this.luma = luma; this.rgb = rgb; this.hist = hist; this.lo = lo; this.hi = hi;
        }
        /** Cells from per-cell sums (worker): count, luma sum, r/g/b sums (0-1), histogram counts and extremes. */
        static Cells of(int left, int cellW, int cols, int rows, int[] count, double[] lumaSum, double[] rgbSum, short[] hist,
                        float[] lo, float[] hi) {
            float[] luma = new float[cols * rows], rgb = new float[3 * cols * rows];
            for (int c = 0; c < cols * rows; c++) {
                if (count[c] == 0) continue;
                luma[c] = (float) (lumaSum[c] / count[c]);
                for (int k = 0; k < 3; k++) rgb[3 * c + k] = (float) (rgbSum[3 * c + k] / count[c]);
            }
            return new Cells(left, cellW, cols, rows, count, luma, rgb, hist, lo, hi);
        }
        static int bin(float luma) { return Math.max(0, Math.min(BINS - 1, (int) (luma * BINS))); }
    }

    /** Reject a previously captured frame after its pixel evidence has aged out. */
    public static boolean recent(ToneGrid grid,long now,long maxAge) {
        return grid!=null && maxAge>=0 && now>=grid.takenAt && now-grid.takenAt<=maxAge;
    }

    /** Mean luma under the screen rows [y0, y1), each band weighted by its overlap; -1 if none. */
    public float luma(int y0, int y1) { return over(mean, y0, y1); }
    /** Mean luma of the whole capture: the scene the shade's cards are in. */
    public float whole() { return over(mean, top, top + band * mean.length); }
    /** The 90th percentile over the whole capture (bands weighted by rows), as {@link #whole}. */
    public float wholeBright() { return over(p90, top, top + band * p90.length); }
    /** The same for the bands' 90th percentile (bright spots under the text), for the log. */
    public float bright(int y0, int y1) { return over(p90, y0, y1); }

    /**
     * Mean colour under the screen rows [y0, y1) into out (r, g, b, 0-1 sRGB), weighted as
     * {@link #luma}; false (out untouched) when the grid has no colour or no band.
     */
    public boolean color(int y0, int y1, float[] out) {
        if (rgb == null || mean.length == 0) return false;
        float[] channel = new float[mean.length];
        for (int c = 0; c < 3; c++) {
            for (int i = 0; i < mean.length; i++) channel[i] = rgb[3 * i + c];
            float v = over(channel, y0, y1);
            if (v < 0f) return false;
            out[c] = v;
        }
        return true;
    }
    /** Mean colour of the whole capture (see {@link #whole}). */
    public boolean wholeColor(float[] out) { return color(top, top + band * mean.length, out); }

    private float over(float[] v, int y0, int y1) {
        int lo = Math.max(y0, top), hi = Math.min(y1, top + band * v.length);
        if (hi <= lo) {
            // Off the captured rows (above the status bar, below the screen): the nearest band.
            if (v.length == 0) return -1f;
            return v[y1 <= top ? 0 : v.length - 1];
        }
        double sum = 0;
        int weight = 0;
        for (int i = (lo - top) / band; i < v.length && top + i * band < hi; i++) {
            int a = Math.max(lo, top + i * band), b = Math.min(hi, top + (i + 1) * band);
            if (b <= a) continue;
            sum += v[i] * (double) (b - a);
            weight += b - a;
        }
        return weight == 0 ? -1f : (float) (sum / weight);
    }
}
