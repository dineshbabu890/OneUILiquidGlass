package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;

/**
 * R19 P1 luminance audit: evidence first, no material change. It compares the wallpaper as the lock
 * screen shows it (the engine's output captured below SystemUI, so engine attenuation is included
 * and SystemUI scrims are not) with the original photo projected the same way (WallpaperManager).
 * Only aggregates are logged: the mean and the 10/50/90 % quantiles of SIG_W x SIG_H cell
 * lumas, their ratio, and the bitmaps' colour spaces. The scrim the material receives is already
 * logged per draw ({@code dim=}). Logged once per scene.
 */
final class LumaAudit {
    record Stats(float mean, float p10, float p50, float p90) {
        String text() {
            return String.format(java.util.Locale.ROOT, "mean=%.3f p10=%.3f p50=%.3f p90=%.3f", mean, p10, p50, p90);
        }
    }

    static Stats stats(float[] cells) {
        if (cells == null || cells.length == 0) return null;
        float[] s = cells.clone();
        java.util.Arrays.sort(s);
        double sum = 0;
        for (float v : s) sum += v;
        return new Stats((float) (sum / s.length), at(s, .1f), at(s, .5f), at(s, .9f));
    }

    private static float at(float[] sorted, float q) {
        return sorted[Math.min(sorted.length - 1, Math.round(q * (sorted.length - 1)))];
    }

    /** Displayed / original mean (1 = no attenuation); NaN without both. */
    static float ratio(Stats shown, Stats original) {
        if (shown == null || original == null || !(original.mean() > 1e-4f)) return Float.NaN;
        return shown.mean() / original.mean();
    }

    private static String lastKey;

    /**
     * Once per scene, or once per wallpaper when there is no scene token (R19: a static photo has
     * none, so L3 never logged).
     */
    static synchronized boolean due(String scene, String wallpaper) {
        String key = scene != null ? "scene:" + scene : wallpaper != null ? "wallpaper:" + wallpaper : null;
        if (key == null || key.equals(lastKey)) return false;
        lastKey = key;
        return true;
    }

    /** R21: the latest audit (or why none ran), repeated in CLOCK_PRODUCER_STATUS: a logcat clear loses nothing. */
    private static volatile String last = "notRun";
    private static final java.util.Set<String> SKIPPED = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    static String last() {
        return last;
    }

    /** An audit that cannot run says why, once per reason and wallpaper (never silent). */
    static void skipped(String reason, String wallpaper) {
        String line = "skipped reason=" + reason;
        last = line;
        if (SKIPPED.add(reason + "|" + wallpaper)) ClockHooks.event("CLOCK_LUMA_AUDIT", line);
    }

    /** Light gains the shader applies on top of the sampled pixels (the profile in use). */
    static String gains(GlyphGlass.Profile p) {
        if (p == null) return "gains{none}";
        return String.format(java.util.Locale.ROOT,
                "gains{intensity=%.2f rimKey=%.2f rimBack=%.2f fresnel=%.3f inner=%.2f relief=%.2f rimWidth=%.2f lift=%.2f}",
                p.intensity(), p.rim(), p.cool(), p.fresnel(), p.inner(), p.shade(), p.rimWidth(), p.lift());
    }

    static void log(String scene, String route, float[] shown, Bitmap shownBitmap, float[] original, Bitmap originalBitmap,
            String originalRoute) {
        Stats a = stats(shown), b = stats(original);
        String line = "scene=" + scene + " route=" + route + " originalRoute=" + originalRoute
                + " shown{" + (a == null ? "none" : a.text())
                + "} original{" + (b == null ? "none" : b.text()) + "} ratio="
                + String.format(java.util.Locale.ROOT, "%.3f", ratio(a, b)) + " shownSpace=" + space(shownBitmap)
                + " originalSpace=" + space(originalBitmap) + " " + gains(ClockHooks.profile());
        last = line;
        ClockHooks.event("CLOCK_LUMA_AUDIT", line);
    }

    private static String space(Bitmap b) {
        if (b == null || b.getColorSpace() == null) return "none";
        return b.getColorSpace().getName().replace(' ', '_');
    }

    private LumaAudit() {}
}
