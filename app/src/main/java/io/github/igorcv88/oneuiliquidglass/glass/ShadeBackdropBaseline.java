package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Shade contrast after #239: the raw backdrop of one Shade opening on a FIXED screen lattice, the
 * reference a later capture is compared with before any in-session revision of the ink is even
 * considered. Pure.
 *
 * <p>Why a lattice and not the cards: the cards move (opening slide, scroll, expand, new rows,
 * recycled rows) while the backdrop does not. Fixing the rectangle and the sampling points at the
 * opening makes the comparison independent of the stack's population, geometry, alpha and of any
 * row identity: only a change of what is BEHIND the shade can produce a delta. The values are the
 * capture's own cells (the app/wallpaper under the shade), never our material or our text.</p>
 *
 * <p>Units: CIE L* (0-100) of each lattice cell's relative luminance. A cell "changed" when
 * |&Delta;L*| &ge; {@link #CHANGE_LSTAR}; the change is {@link Delta#extreme} when at least
 * {@link #CHANGE_SHARE} of the comparable cells changed, in the same direction on average
 * (|mean signed &Delta;L*| &ge; {@link #CHANGE_LSTAR} / 2), and at least {@link #MIN_CELLS} cells are
 * comparable.</p>
 *
 * <p>Thresholds: 25 L* is a quarter of the lightness scale, e.g. L*50 (mid grey, code 0.47) to
 * L*75 (code 0.73): for white text that is 4.5:1 to 2.0:1, for #1d1d1d text 3.8:1 to 8.6:1, i.e. a
 * change that by itself inverts which ink is better on a mid backdrop. Scrolling a typical page
 * (text lines, thumbnails) moves individual cells but rarely half the lattice by 25 L* in the same
 * direction; a video's ordinary motion and the slow drift of a wallpaper do not either (see the
 * replay matrix in ShadeBackdropBaselineTest).</p>
 */
public final class ShadeBackdropBaseline {
    public static final int COLS = 4, ROWS = 6;
    public static final float CHANGE_LSTAR = 25f, CHANGE_SHARE = 0.5f;
    public static final int MIN_CELLS = 8;
    /**
     * PR240, between openings: two lattices show an EQUIVALENT backdrop when the mean |&Delta;L*| is at
     * most {@code EQUIV_MEAN} and at most {@code EQUIV_SHARE} of the cells moved by
     * {@code EQUIV_CELL_LSTAR} or more (another frame of the same video scene, the same wallpaper or
     * page; not a cut, a scroll to another section or another app).
     */
    public static final float EQUIV_MEAN = 6f, EQUIV_CELL_LSTAR = 12f, EQUIV_SHARE = 0.25f;

    private final int[] rect;
    private final float[] lstar;
    public final long captured;

    private ShadeBackdropBaseline(int[] rect, float[] lstar, long captured) {
        this.rect = rect; this.lstar = lstar; this.captured = captured;
    }

    /** The lattice rectangle (left, top, right, bottom), screen px. */
    public int[] rect() { return rect.clone(); }

    /** Linear-light luminance per lattice cell (row-major, NaN: unknown) to a baseline. */
    public static ShadeBackdropBaseline of(int[] rect, float[] linear, long captured) {
        float[] l = new float[COLS * ROWS];
        for (int i = 0; i < l.length; i++) {
            float y = linear != null && i < linear.length ? linear[i] : Float.NaN;
            l[i] = Float.isFinite(y) ? lstar(y) : Float.NaN;
        }
        return new ShadeBackdropBaseline(rect == null ? new int[4] : rect.clone(), l, captured);
    }

    /** The lattice over {@code rect} sampled on {@code grid} (screen px). */
    public static ShadeBackdropBaseline sample(ToneGrid grid, int[] rect) {
        float[] y = new float[COLS * ROWS];
        java.util.Arrays.fill(y, Float.NaN);
        if (grid != null && rect != null && rect.length >= 4 && rect[2] > rect[0] && rect[3] > rect[1]) {
            int w = rect[2] - rect[0], h = rect[3] - rect[1];
            int[] cell = new int[4];
            for (int r = 0; r < ROWS; r++) for (int c = 0; c < COLS; c++) {
                cell[0] = rect[0] + w * c / COLS; cell[2] = rect[0] + w * (c + 1) / COLS;
                cell[1] = rect[1] + h * r / ROWS; cell[3] = rect[1] + h * (r + 1) / ROWS;
                y[r * COLS + c] = grid.meanLuminance(cell);
            }
        }
        return of(rect, y, grid == null ? -1 : grid.takenAt);
    }

    /** PR240 R3: the lattice as the policy's scene (whole-viewport cells, CIE L*). */
    public ShadeInkPolicy.Scene scene() { return new ShadeInkPolicy.Scene(lstar); }

    /** CIE L* of a relative luminance (0-1). */
    static float lstar(float y) {
        double t = Math.max(0, Math.min(1, y));
        double f = t > 216.0 / 24389 ? Math.cbrt(t) : (24389.0 / 27 * t + 16) / 116;
        return (float) (116 * f - 16);
    }

    /** The comparison of a later capture with this baseline. */
    public record Delta(boolean comparable, int cells, float changedShare, float meanAbs, float meanSigned,
                        float movedShare) {
        public Delta(boolean comparable, int cells, float changedShare, float meanAbs, float meanSigned) {
            this(comparable, cells, changedShare, meanAbs, meanSigned, Float.NaN);
        }
        /** The same scene behind the shade (see {@link #EQUIV_MEAN}). */
        public boolean equivalent() {
            return comparable && cells >= MIN_CELLS && meanAbs <= EQUIV_MEAN
                    && Float.isFinite(movedShare) && movedShare <= EQUIV_SHARE;
        }
        public boolean extreme() {
            return comparable && cells >= MIN_CELLS && changedShare >= CHANGE_SHARE
                    && Math.abs(meanSigned) >= CHANGE_LSTAR / 2f;
        }
        public String describe() {
            return String.format(java.util.Locale.ROOT, "comparable=%s cells=%d changed=%.2f moved=%.2f meanAbs=%.1f meanSigned=%.1f extreme=%s",
                    comparable, cells, changedShare, movedShare, meanAbs, meanSigned, extreme());
        }
    }

    public Delta delta(ShadeBackdropBaseline next) {
        if (next == null || !java.util.Arrays.equals(rect, next.rect)) return new Delta(false, 0, 0f, 0f, 0f);
        int n = 0, changed = 0, moved = 0;
        double abs = 0, signed = 0;
        for (int i = 0; i < lstar.length; i++) {
            float a = lstar[i], b = next.lstar[i];
            if (!Float.isFinite(a) || !Float.isFinite(b)) continue;
            n++;
            float d = b - a;
            abs += Math.abs(d); signed += d;
            if (Math.abs(d) >= CHANGE_LSTAR) changed++;
            if (Math.abs(d) >= EQUIV_CELL_LSTAR) moved++;
        }
        if (n == 0) return new Delta(false, 0, 0f, 0f, 0f);
        return new Delta(true, n, changed / (float) n, (float) (abs / n), (float) (signed / n), moved / (float) n);
    }

    /** Short id for logs (capture time and the lattice's mean L*). */
    public String id() {
        double s = 0; int n = 0;
        for (float v : lstar) if (Float.isFinite(v)) { s += v; n++; }
        return captured + "/L" + (n == 0 ? "na" : String.format(java.util.Locale.ROOT, "%.0f", s / n));
    }
}
