package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * The lock wallpaper's tone as the clock last measured it (LockBackdropSource: the wallpaper
 * captured below SystemUI, or drawn by its engine), for the shade opened over the lock screen.
 *
 * <p>Device, generation 50 (6/12): the locked shade's own capture never answered in 2 s, while
 * the clock had captured the same (blue) wallpaper 0.7 s before. A locked opening may take this
 * measurement at once, and only when it was made for the wallpaper scene shown now (the clock's
 * scene token: the same identity under which the clock reuses its texture) and is younger than
 * MAX_AGE_MS. It is never used for an unlocked opening (an app is behind the shade there), and
 * the opening's own capture replaces it when it lands.</p>
 *
 * <p>The clock keeps a 12 x 26 luma grid and a mean colour per row. Each row becomes one band:
 * mean = the row's mean; p90 = the 90th percentile of its 12 cell means (cells average ~120 px,
 * so this p90 reads lower than a pixel p90 on a sharp highlight: the shade's own blur does the
 * same).</p>
 */
public final class LockWallpaperTone {
    private LockWallpaperTone() {}

    /** As WallpaperScene.STATIC_REFRESH_MS: how long the clock itself trusts a texture for one identity. */
    public static final long MAX_AGE_MS = 3 * 60_000L;

    record Snapshot(String scene, String route, float[] cells, float[] rows, int cols, int count, int surfaceHeight, long takenAt) {}

    private static volatile Snapshot last;

    static void clearForTest() { last = null; }

    /** Clock side, on each texture it publishes or serves again. Arrays are copied. */
    public static void publish(String scene, String route, float[] cells, float[] rows, int cols, int count,
            int surfaceHeight, long takenAt) {
        if (scene == null || cells == null || rows == null || cols <= 0 || count <= 0 || surfaceHeight <= 0
                || cells.length < cols * count || rows.length < 3 * count) return;
        last = new Snapshot(scene, route, cells.clone(), rows.clone(), cols, count, surfaceHeight, takenAt);
    }

    /** Why {@link #grid} would refuse now, or null when it would answer. */
    public static String refusal(String sceneNow, long now) {
        return refusal(last, sceneNow, now);
    }

    private static String refusal(Snapshot s, String sceneNow, long now) {
        if (s == null) return "none";
        if (sceneNow == null) return "noScene";
        if (!sceneNow.equals(s.scene())) return "otherScene";
        if (now - s.takenAt() > MAX_AGE_MS || now < s.takenAt()) return "stale age=" + (now - s.takenAt());
        return null;
    }

    /** Age and scene of the last measurement, for logs. */
    public static String describe(long now) {
        Snapshot s = last;
        return s == null ? "none" : "scene=" + s.scene() + " route=" + s.route() + " age=" + (now - s.takenAt());
    }

    /** The bands of the last measurement for the scene shown now, or null (see {@link #refusal}). */
    public static ToneGrid grid(String sceneNow, int generation, long now) {
        Snapshot s = last;
        if (refusal(s, sceneNow, now) != null) return null;
        return build(s.cells(), s.rows(), s.cols(), s.count(), s.surfaceHeight(), generation, s.takenAt());
    }

    static ToneGrid build(float[] cells, float[] rows, int cols, int count, int surfaceHeight, int generation, long takenAt) {
        float[] mean = new float[count], p90 = new float[count], rgb = new float[3 * count];
        float[] row = new float[cols];
        for (int r = 0; r < count; r++) {
            double sum = 0;
            for (int c = 0; c < cols; c++) { row[c] = cells[r * cols + c]; sum += row[c]; }
            mean[r] = (float) (sum / cols);
            java.util.Arrays.sort(row);
            p90[r] = row[Math.min(cols - 1, (int) (cols * 0.9f))];
            System.arraycopy(rows, 3 * r, rgb, 3 * r, 3);
        }
        int band = Math.max(1, (surfaceHeight + count - 1) / count);
        return new ToneGrid(0, band, mean, p90, rgb, generation, takenAt);
    }
}
