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
                + " originalSpace=" + space(originalBitmap) + " " + effective();
        last = line;
        ClockHooks.event("CLOCK_LUMA_AUDIT", line);
    }

    /**
     * R22: the route actually used (FallbackBackdrop) has no Adapter, so replay() never gave an
     * original (R21: originalRoute=!noEngine ratio=NaN). The Depth producer, on the Dressroom side,
     * draws the original photo natively for the mask anyway; its aggregates come back with the
     * mask. Each side is kept with its identity, scene and route. Both are compared once they
     * describe the same wallpaper (lock and system ids) and the same scene.
     */
    record Side(String key, String identity, String route, Stats stats) {}

    private static Side shownSide, originalSide;
    private static String paired;

    /** Lock and system wallpaper ids of any engine's identity ("prefix:lock:system..."), plus the scene. */
    static String key(String identity, String scene) {
        if (identity == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^[^:]*:(-?\\d+):(-?\\d+)").matcher(identity);
        return m.find() ? m.group(1) + ":" + m.group(2) + "|" + scene : null;
    }

    static void shown(String scene, String identity, String route, float[] cells) {
        Side s = new Side(key(identity, scene), identity, route, stats(cells));
        synchronized (LumaAudit.class) {
            shownSide = s;
        }
        pair();
    }

    static void original(String scene, String identity, String route, float[] cells) {
        Side s = new Side(key(identity, scene), identity, route, stats(cells));
        synchronized (LumaAudit.class) {
            originalSide = s;
        }
        pair();
    }

    private static void pair() {
        Side a, b;
        synchronized (LumaAudit.class) {
            a = shownSide;
            b = originalSide;
            if (a == null || b == null || a.key() == null || !a.key().equals(b.key()) || a.stats() == null
                    || b.stats() == null) return;
            String id = a.key() + "|" + a.route() + "|" + b.route();
            if (id.equals(paired)) return;
            paired = id;
        }
        String line = "pair key=" + a.key() + " shown{route=" + a.route() + " id=" + a.identity() + " " + a.stats().text()
                + "} original{route=" + b.route() + " id=" + b.identity() + " " + b.stats().text() + "} ratio="
                + String.format(java.util.Locale.ROOT, "%.3f", ratio(a.stats(), b.stats())) + " " + effective();
        last = line;
        ClockHooks.event("CLOCK_LUMA_AUDIT", line);
    }

    /**
     * The light the shader uses now, with where each contour value comes from: stored (owner or an
     * old "Restore") or the code default. Read live, so a configuration change shows at once.
     */
    static String effective() {
        java.util.List<String> stored = new java.util.ArrayList<>();
        for (String k : java.util.List.of(io.github.igorcv88.oneuiliquidglass.config.ClockSettings.RIM_WIDTH,
                io.github.igorcv88.oneuiliquidglass.config.ClockSettings.RIM_KEY,
                io.github.igorcv88.oneuiliquidglass.config.ClockSettings.INNER,
                io.github.igorcv88.oneuiliquidglass.config.ClockSettings.INTENSITY))
            if (io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(k) != null)
                stored.add(k.substring(k.lastIndexOf('.') + 1));
        return gains(ClockHooks.profile()) + " stored=" + stored + " formerDefaults="
                + io.github.igorcv88.oneuiliquidglass.config.ClockSettings.formerDefaults(
                        io.github.igorcv88.oneuiliquidglass.config.ConfigClient::override).size()
                + " revision=" + io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision();
    }

    private static String space(Bitmap b) {
        if (b == null || b.getColorSpace() == null) return "none";
        return b.getColorSpace().getName().replace(' ', '_');
    }

    private LumaAudit() {}
}
