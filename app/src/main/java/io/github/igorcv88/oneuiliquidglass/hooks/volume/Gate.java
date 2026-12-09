package io.github.igorcv88.oneuiliquidglass.hooks.volume;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import de.robv.android.xposed.XSharedPreferences;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.glass.QsStyle;
import io.github.igorcv88.oneuiliquidglass.glass.QsSurfaceInk;
import io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import io.github.igorcv88.oneuiliquidglass.hooks.VolumeHooks;

/**
 * Configuration gate bridging One UI Volume Glass directly to OneUILiquidGlass's live
 * QsStyle, Tuning, and QsSurfaceInk snapshots—with zero hardcoded colors or blur values.
 */
public final class Gate {
    private static final String P = "persist.sys.glass.";
    private static final long REFRESH_MS = 500;
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private static Method get;
    private static Handler main;
    private static boolean primed, watching;
    private static long next;
    private static boolean volume = false, debug, rtFollow = true;
    private static String punch = "";
    private static String debugMode = "0";
    private static float fill = 1.0f;
    private static int radius = 12;
    private static QsStyle qsStyle;
    private static Tuning tuning;

    private Gate() {}

    static void onChange(Runnable r) {
        listeners.add(r);
    }

    public static synchronized void watch() {
        if (watching) return;
        watching = true;
        try {
            Tuning.onChanged(() -> handler().post(Gate::reread));
        } catch (Throwable ignored) {}
        try {
            Class.forName("android.os.SystemProperties").getMethod("addChangeCallback", Runnable.class)
                    .invoke(null, (Runnable) () -> handler().post(Gate::reread));
        } catch (Throwable t) {
            L.once("prop-callback", "no property change callback; changes apply on next draw", t);
        }
    }

    private static void reread() {
        synchronized (Gate.class) {
            next = 0;
        }
        refresh();
        if (debug) Region.dump(debugMode);
    }

    private static synchronized Handler handler() {
        if (main == null) main = new Handler(Looper.getMainLooper());
        return main;
    }

    public static boolean volume() {
        refresh();
        return volume;
    }

    static boolean isDark(Context ctx) {
        if (ctx == null) return true;
        int mode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private static QsStyle style() {
        refresh();
        return qsStyle != null ? qsStyle : QsStyle.read();
    }

    private static Tuning currentTuning() {
        refresh();
        return tuning != null ? tuning : Tuning.get();
    }

    static boolean rimEnabled(Context ctx) {
        QsStyle s = style();
        return isDark(ctx) ? s.darkRim > 0.01f : s.lightRim > 0.01f;
    }

    static int rimColor(Context ctx) {
        QsStyle s = style();
        boolean dark = isDark(ctx);
        float strength = dark ? s.darkRim : s.lightRim;
        return QuickSettingsGlass.withAlpha(dark ? 0xFFFFFFFF : 0xFF000000, strength);
    }

    static int trackColor(Context ctx) {
        QsStyle s = style();
        Tuning t = currentTuning();
        if (isDark(ctx)) {
            if ((s.darkContainerFill >>> 24) > 0) return s.darkContainerFill;
            return t.panelColor;
        }
        float alpha = s.lightGlassOpacity > 0.01f ? s.lightGlassOpacity : s.lightFill;
        return QuickSettingsGlass.withAlpha(s.lightGlassColor, alpha);
    }

    static int cardColor(Context ctx) {
        Tuning t = currentTuning();
        if ((t.panelColor >>> 24) > 0) return t.panelColor;
        return trackColor(ctx);
    }

    static int sliderFillColor(Context ctx) {
        QsStyle s = style();
        return isDark(ctx) ? s.sliderDarkColor : s.sliderLightColor;
    }

    static int sliderInk(Context ctx, boolean overFill) {
        int track = trackColor(ctx);
        int surface = overFill ? QuickSettingsGlass.over(sliderFillColor(ctx), track) : track;
        return QsSurfaceInk.onSurface(0xFFFFFFFF, surface, !isDark(ctx));
    }

    static int primaryInk(Context ctx) {
        return QsSurfaceInk.onSurface(0xFFFFFFFF, cardColor(ctx), !isDark(ctx));
    }

    static int pillOffColor(Context ctx) {
        QsStyle s = style();
        if (isDark(ctx)) {
            if (s.tileDark && !s.hideOffDiscs) {
                return QuickSettingsGlass.withAlpha(s.tileDarkOff,
                        QuickSettingsGlass.alpha(s.tileDarkOff) * s.tileDarkOffAlpha);
            }
            return trackColor(ctx);
        }
        if (s.tileLight && !s.hideOffDiscs) {
            return QuickSettingsGlass.withAlpha(s.tileLightOff,
                    QuickSettingsGlass.alpha(s.tileLightOff) * s.tileLightOffAlpha);
        }
        return trackColor(ctx);
    }

    static int pillOnColor(Context ctx) {
        QsStyle s = style();
        if (isDark(ctx)) {
            return s.tileDark ? s.tileDarkOn : sliderFillColor(ctx);
        }
        return s.tileLight ? s.tileLightOn : sliderFillColor(ctx);
    }

    static int pillOffInk(Context ctx) {
        QsStyle s = style();
        boolean dark = isDark(ctx);
        int surface = pillOffColor(ctx);
        if (dark && s.tileDark && !s.hideOffDiscs) return s.tileDarkOffInk;
        if (!dark && s.tileLight && !s.hideOffDiscs) return s.tileLightOffInk;
        return QsSurfaceInk.onSurface(0xFFFFFFFF, surface, !dark);
    }

    static int pillOnInk(Context ctx) {
        QsStyle s = style();
        boolean dark = isDark(ctx);
        int surface = pillOnColor(ctx);
        if (dark && s.tileDark) {
            return QuickSettingsGlass.alpha(surface) >= 0.65f
                    ? s.tileDarkOnInk
                    : QsSurfaceInk.onSurface(0xFFFFFFFF, surface, false);
        }
        if (!dark && s.tileLight) {
            return QuickSettingsGlass.alpha(surface) >= 0.65f
                    ? s.tileLightOnInk
                    : QsSurfaceInk.onSurface(0xFFFFFFFF, surface, true);
        }
        return QsSurfaceInk.onSurface(0xFFFFFFFF, surface, !dark);
    }

    static boolean rtFollow() {
        refresh();
        return rtFollow;
    }

    static boolean debug() {
        refresh();
        return debug;
    }

    static float fill() {
        refresh();
        return fill;
    }

    static int radius() {
        refresh();
        return radius;
    }

    static boolean punch(boolean byDefault) {
        refresh();
        return punch.equals("1") || (byDefault && !punch.equals("0"));
    }

    private static boolean readPrefsEnabled() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                return prefs.getBoolean(Config.KEY_ENABLED, false)
                        && prefs.getBoolean(VolumeHooks.KEY_ENABLED, true);
            }
        } catch (Throwable ignored) {}
        try {
            return "1".equals(ConfigClient.override("enabled"));
        } catch (Throwable ignored) {}
        return false;
    }

    private static synchronized void refresh() {
        long now = SystemClock.uptimeMillis();
        if (now < next) return;
        next = now + REFRESH_MS;
        String was = volume + " " + fill + " " + radius + " " + punch + " " + rtFollow
                + " " + debugMode + " " + (qsStyle != null ? qsStyle.hashCode() : 0)
                + " " + (tuning != null ? tuning.panelColor : 0);

        boolean propAllowed = !prop("app.volume", "1").equals("0");
        volume = propAllowed && readPrefsEnabled();

        qsStyle = QsStyle.read();
        tuning = Tuning.get();

        // Keep 1.0 of OneUILiquidGlass's own translucent colors unless overridden by sysprop
        fill = clamp(num(prop("app.fill", ""), 1.0f));

        int propRadius = Math.max(0, Math.round(num(prop("app.radius", ""), 0f)));
        if (propRadius > 0) {
            radius = propRadius;
        } else {
            int semR = tuning != null ? tuning.semRadius : 12;
            radius = Math.max(0, Math.min(80, semR));
        }

        punch = prop("app.punch", "");
        rtFollow = !prop("app.rtfollow", "1").equals("0");
        debugMode = prop("app.debug", "0");
        debug = !debugMode.isEmpty() && !debugMode.equals("0");

        String is = volume + " " + fill + " " + radius + " " + punch + " " + rtFollow
                + " " + debugMode + " " + (qsStyle != null ? qsStyle.hashCode() : 0)
                + " " + (tuning != null ? tuning.panelColor : 0);
        if (primed && !is.equals(was)) {
            for (Runnable r : listeners) handler().post(r);
        }
        primed = true;
    }

    private static String prop(String name, String def) {
        return sys(P + name, def);
    }

    private static String sys(String key, String def) {
        try {
            if (get == null) {
                get = Class.forName("android.os.SystemProperties")
                        .getMethod("get", String.class, String.class);
            }
            return (String) get.invoke(null, key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    private static float num(String s, float def) {
        if (s == null || s.isEmpty()) return def;
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
