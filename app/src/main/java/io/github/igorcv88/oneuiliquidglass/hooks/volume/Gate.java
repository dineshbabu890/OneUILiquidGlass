package io.github.igorcv88.oneuiliquidglass.hooks.volume;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import de.robv.android.xposed.XSharedPreferences;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.hooks.VolumeHooks;

/**
 * Configuration gate bridging One UI Volume Glass with OneUILiquidGlass's fail-closed master
 * switch, Volume panel toggle, and active borderless/dark-clear profile.
 */
public final class Gate {
    private static final String P = "persist.sys.glass.";
    private static final long REFRESH_MS = 500;
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private static Method get;
    private static Handler main;
    private static boolean primed, watching;
    private static long next;
    private static boolean volume = false, debug, rtFollow = true, rimEnabled = false;
    private static String punch = "";
    private static String debugMode = "0";
    private static float fill = 0.28f;
    private static int radius = 12;

    private Gate() {}

    static void onChange(Runnable r) {
        listeners.add(r);
    }

    public static synchronized void watch() {
        if (watching) return;
        watching = true;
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

    static boolean rimEnabled() {
        refresh();
        return rimEnabled;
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
        return "1".equals(ConfigClient.override("enabled"));
    }

    private static float readProfileFloat(String key, float def) {
        try {
            String raw = ConfigClient.override(key);
            if (raw != null && !raw.trim().isEmpty()) return Float.parseFloat(raw.trim());
        } catch (Throwable ignored) {}
        return def;
    }

    private static synchronized void refresh() {
        long now = SystemClock.uptimeMillis();
        if (now < next) return;
        next = now + REFRESH_MS;
        String was = volume + " " + fill + " " + radius + " " + punch + " " + rtFollow + " " + debugMode + " " + rimEnabled;

        boolean propAllowed = !prop("app.volume", "1").equals("0");
        volume = propAllowed && readPrefsEnabled();

        fill = clamp(num(prop("app.fill", ""), 0.28f));

        int propRadius = Math.max(0, Math.round(num(prop("app.radius", ""), 0f)));
        if (propRadius > 0) {
            radius = propRadius;
        } else {
            int profileRadius = Math.round(readProfileFloat("semradius", 12f));
            radius = Math.max(4, Math.min(80, profileRadius));
        }

        rimEnabled = readProfileFloat("qs.darkrim", 0f) > 0.01f;
        punch = prop("app.punch", "");
        rtFollow = !prop("app.rtfollow", "1").equals("0");
        debugMode = prop("app.debug", "0");
        debug = !debugMode.isEmpty() && !debugMode.equals("0");

        String is = volume + " " + fill + " " + radius + " " + punch + " " + rtFollow + " " + debugMode + " " + rimEnabled;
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
