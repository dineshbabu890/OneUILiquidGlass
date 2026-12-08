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

    ToneGrid(int top, int band, float[] mean, float[] p90, int generation, long takenAt) {
        this(top, band, mean, p90, null, generation, takenAt);
    }
    ToneGrid(int top, int band, float[] mean, float[] p90, float[] rgb, int generation, long takenAt) {
        this.top = top; this.band = Math.max(1, band); this.mean = mean; this.p90 = p90; this.generation = generation; this.takenAt = takenAt;
        this.rgb = rgb != null && rgb.length == 3 * mean.length ? rgb : null;
    }
    /** The same capture adopted by shade opening {@code g} (a pre-open capture). */
    public ToneGrid forGeneration(int g) { return new ToneGrid(top, band, mean, p90, rgb, g, takenAt); }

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
