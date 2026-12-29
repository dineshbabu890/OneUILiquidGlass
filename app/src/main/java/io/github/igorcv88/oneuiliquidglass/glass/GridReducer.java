package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Reduces the low-resolution captures of the shared preview (ShadeTone), 8 a second even with the
 * panel closed, and keeps the last result: a capture with the same pixels, geometry and blur has the
 * same bands and cells, so it takes them with its own time and generation instead of blurring and
 * ordering them again.
 *
 * <p>Reading a capture as sRGB converts every pixel's colour, ~90 % of this thread's time in the device
 * profile of 29/12/2026. The conversion depends on the pixel alone, so the bitmap's own words are
 * compared first and only the rows between the first and the last changed one are converted. One
 * thread only (the tone worker).</p>
 */
final class GridReducer {
    /** One capture. */
    interface Source {
        /** Words from one row to the next in {@link #raw}. */
        int stride();
        /** What the raw words' colours are in; compared with equals. */
        Object space();
        /** The bitmap's own words, not converted. */
        void raw(int[] out);
        /** {@code rows} rows from {@code y} as sRGB, into their place in the whole image {@code out}. */
        void colours(int[] out, int y, int rows);
    }

    /** The last capture: its words and the same pixels as sRGB, in step while {@link #kept}. */
    private int[] raw = new int[0], pixels = new int[0];
    private int[] spare = new int[0];
    private boolean kept;
    private Object space;
    private int stride, w, h, bands, left, top;
    private float scale, blurPx;
    private ToneGrid grid;

    ToneGrid reduce(Source source, int w, int h, int bands, int left, int top, float scale, float blurPx,
                    int generation, long takenAt) {
        boolean changed = read(source, w, h);
        if (!changed && grid != null && bands == this.bands && left == this.left && top == this.top
                && scale == this.scale && blurPx == this.blurPx) {
            return grid.retaken(generation, takenAt);
        }
        // Dropped first: a reduction that throws must not leave an older result paired with these pixels.
        grid = null;
        ToneGrid reduced = ToneGrid.reduce((y, row) -> System.arraycopy(pixels, y * w, row, 0, w), w, h, 1, bands,
                left, top, scale, blurPx, generation, takenAt);
        this.bands = bands; this.left = left; this.top = top; this.scale = scale; this.blurPx = blurPx;
        grid = reduced;
        return reduced;
    }

    /** Brings {@link #pixels} up to this capture; false when it already was. */
    private boolean read(Source source, int w, int h) {
        int step = source.stride();
        Object in = source.space();
        boolean comparable = kept && w == this.w && h == this.h && step == stride && java.util.Objects.equals(in, space);
        // Until both reads are done nothing kept may be trusted: either can throw.
        kept = false;
        if (spare.length != step * h) spare = new int[step * h];
        source.raw(spare);
        int first = 0, last = h - 1;
        if (comparable) {
            while (first < h && sameRow(first, step, w)) first++;
            while (last > first && sameRow(last, step, w)) last--;
        } else if (pixels.length != w * h) pixels = new int[w * h];
        if (first < h) source.colours(pixels, first, last - first + 1);
        int[] older = raw;
        raw = spare; spare = older;
        this.w = w; this.h = h; stride = step; space = in;
        kept = true;
        return first < h;
    }

    /** The padding past {@code w} is not part of the image. */
    private boolean sameRow(int y, int step, int w) {
        int from = y * step;
        return java.util.Arrays.equals(raw, from, from + w, spare, from, from + w);
    }

    /** Frees the kept pixels and result (no capture was asked for in a while). */
    void clear() { raw = new int[0]; spare = new int[0]; pixels = new int[0]; kept = false; space = null; grid = null; }

    /** An ARGB_8888 bitmap as a source. */
    static Source of(android.graphics.Bitmap bitmap) {
        int w = bitmap.getWidth();
        return new Source() {
            @Override public int stride() { return bitmap.getRowBytes() / 4; }
            @Override public Object space() { return bitmap.getColorSpace(); }
            @Override public void raw(int[] out) { bitmap.copyPixelsToBuffer(java.nio.IntBuffer.wrap(out)); }
            @Override public void colours(int[] out, int y, int rows) { bitmap.getPixels(out, y * w, w, 0, y, w, rows); }
        };
    }
}
