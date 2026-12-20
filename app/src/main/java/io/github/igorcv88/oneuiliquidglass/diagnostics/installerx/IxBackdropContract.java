package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/**
 * The one request InstallerX's process may make of SystemUI: the luminance of a screen rectangle (its
 * operation dialog's plate) in the frame on screen now. InstallerX cannot capture the display; SystemUI
 * already can (CaptureHub). The answer is four numbers, never pixels. SystemUI accepts the request only
 * from the two InstallerX packages, identified by the broadcast's shared sender identity.
 */
public final class IxBackdropContract {
    private IxBackdropContract() {}

    public static final String ACTION = "io.github.igorcv88.oneuiliquidglass.action.IX_BACKDROP";
    /** int[4] left, top, right, bottom in screen px. */
    public static final String EXTRA_RECT = "rect";
    /** android.os.ResultReceiver: the reply travels back through its binder, not a broadcast. */
    public static final String EXTRA_REPLY = "reply";
    public static final String EXTRA_NONCE = "nonce";
    public static final String KEY_STATS = "stats";
    public static final int OK = 0, UNAVAILABLE = 1, TIMEOUT = 2, REJECTED = 3;

    /** Whether {@code pkg} may ask: InstallerX Revived and its .test build only. */
    public static boolean allowed(String pkg) {
        return IxProbe.PACKAGE.equals(pkg) || IxProbe.TEST_PACKAGE.equals(pkg);
    }

    /** A plausible dialog rectangle: inside the display, at least 48 px on each side. */
    public static boolean plausible(int[] r, int displayW, int displayH) {
        return r != null && r.length == 4 && r[0] >= 0 && r[1] >= 0 && r[2] <= displayW && r[3] <= displayH
                && r[2] - r[0] >= 48 && r[3] - r[1] >= 48;
    }

    /**
     * {median, mean, p10, p90} of the BT.709 luma (0..1) of packed ARGB pixels, or null when empty.
     * Percentiles over a 256-bin histogram.
     */
    public static float[] reduce(int[] argb, int count) {
        if (argb == null || count <= 0) return null;
        int[] histogram = new int[256];
        double sum = 0;
        for (int i = 0; i < count; i++) {
            int c = argb[i];
            double l = 0.2126 * ((c >> 16) & 255) + 0.7152 * ((c >> 8) & 255) + 0.0722 * (c & 255);
            sum += l;
            histogram[Math.min(255, (int) Math.round(l))]++;
        }
        return new float[] {percentile(histogram, count, .5f), (float) (sum / count / 255.0),
                percentile(histogram, count, .1f), percentile(histogram, count, .9f)};
    }

    private static float percentile(int[] histogram, int n, float q) {
        int rank = Math.min(n - 1, (int) (n * q)), seen = 0, bin = 0;
        for (; bin < 255; bin++) { seen += histogram[bin]; if (seen > rank) break; }
        return bin / 255f;
    }

    /**
     * A band just outside the card, for the relay's diagnostic: a quarter of the card's height above
     * it (8 px gap), else below it, clipped to the captured area; null when neither fits 16 px.
     */
    public static android.graphics.Rect band(android.graphics.Rect card, android.graphics.Rect area) {
        int h = Math.max(16, card.height() / 4);
        android.graphics.Rect above = new android.graphics.Rect(card.left, card.top - 8 - h, card.right, card.top - 8);
        if (above.intersect(area) && above.height() >= 16) return above;
        android.graphics.Rect below = new android.graphics.Rect(card.left, card.bottom + 8, card.right, card.bottom + 8 + h);
        if (below.intersect(area) && below.height() >= 16) return below;
        return null;
    }
}
