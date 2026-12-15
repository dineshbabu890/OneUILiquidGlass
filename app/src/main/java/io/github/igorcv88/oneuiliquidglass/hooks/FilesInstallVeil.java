package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Files by Google keeps its own install progress window (the "loading the app" sheet with its
 * progress bar) on screen behind the installer's dialog, the same size as the dialog: through the
 * glass it reads as a second, stale panel. Once Files hands an APK to an installer, every window of
 * Files other than its activities (dialogs, sheets, popups) becomes invisible: alpha 0 and no dim of
 * its own. Nothing is cancelled or dismissed; Files keeps working as if shown. When a Files activity
 * resumes (the installer is gone), each window gets its own alpha and dim back.
 *
 * <p>debug.oulg.files.veil=0 turns it off. Logs FILES_VEIL with window types and sizes only.
 */
public final class FilesInstallVeil {
    private FilesInstallVeil() {}

    public static final String PACKAGE = "com.google.android.apps.nbu.files";
    /** A veil left on (no resume seen) lifts by itself after this long. */
    static final long MAX_VEIL_MS = 10 * 60_000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Non-activity windows of the process, with the WindowManager that added them. */
    private static final Map<View, WindowManager> WINDOWS = Collections.synchronizedMap(new WeakHashMap<>());
    /** Veiled windows -> {alpha, dim flag} before the veil. */
    private static final Map<View, float[]> VEILED = new WeakHashMap<>();
    private static boolean veil;
    private static long veiledAt;
    private static boolean applying;

    public static boolean admits(String pkg, String process) {
        return PACKAGE.equals(pkg) && PACKAGE.equals(process);
    }

    public static void install(ClassLoader loader) {
        int hooked = 0;
        try {
            Class<?> impl = Class.forName("android.view.WindowManagerImpl");
            for (Method m : impl.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 0 || p[0] != View.class) continue;
                if (m.getName().equals("addView") && p.length == 2) { XposedBridge.hookMethod(m, ADD); hooked++; }
                else if (m.getName().equals("updateViewLayout") && p.length == 2) { XposedBridge.hookMethod(m, UPDATE); hooked++; }
                else if ((m.getName().equals("removeView") || m.getName().equals("removeViewImmediate")) && p.length == 1) { XposedBridge.hookMethod(m, REMOVE); hooked++; }
            }
            for (Method m : Class.forName("android.app.Instrumentation").getDeclaredMethods()) {
                if (!m.getName().equals("execStartActivity")) continue;
                for (Class<?> c : m.getParameterTypes()) if (c == Intent.class) { XposedBridge.hookMethod(m, START); hooked++; break; }
            }
            XposedBridge.hookMethod(Activity.class.getDeclaredMethod("onResume"), RESUME);
            hooked++;
            XposedBridge.hookMethod(Activity.class.getDeclaredMethod("onPause"), PAUSE);
            hooked++;
        } catch (Throwable t) { Probe.error("FILES_VEIL_HOOK", t); }
        Probe.log("FILES_VEIL", "hooks=" + hooked + " enabled=" + enabled());
    }

    static boolean enabled() {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class)
                    .invoke(null, "debug.oulg.files.veil", "1");
            return !"0".equals(v);
        } catch (ReflectiveOperationException | RuntimeException e) { return true; }
    }

    private static final XC_MethodHook START = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            Intent intent = null;
            for (Object a : p.args) if (a instanceof Intent) { intent = (Intent) a; break; }
            if (intent == null) return;
            Uri data = intent.getData();
            if (!FilesInstallIntent.matches(intent.getAction(), intent.getType(), data == null ? null : data.getPath())) return;
            if (!enabled()) { Probe.log("FILES_VEIL", "trigger=install skipped=off"); return; }
            MAIN.post(() -> on("install"));
        }
    };

    /**
     * The installer's dialog is a translucent activity over Files: Files pauses and stays visible.
     * Files may hand the APK over without an activity start of its own (a session commit, an
     * IntentSender), so the pause itself is the trigger, when Files has a window of its own up and
     * is not sharing the screen. Whatever paused it, the windows come back on its next resume.
     */
    private static final XC_MethodHook PAUSE = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            Activity a = (Activity) p.thisObject;
            int open = 0;
            synchronized (WINDOWS) { for (View v : WINDOWS.keySet()) if (v != null && v.isAttachedToWindow()) open++; }
            boolean multi = a.isInMultiWindowMode();
            Probe.log("FILES_VEIL", "pause windows=" + open + " multiWindow=" + multi + " veil=" + veil);
            if (open == 0 || multi || veil || !enabled()) return;
            MAIN.post(() -> on("pause"));
        }
    };

    private static final XC_MethodHook RESUME = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (veil) MAIN.post(() -> off("resume"));
        }
    };

    private static final XC_MethodHook ADD = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (!(p.args[0] instanceof View) || !(p.args[1] instanceof WindowManager.LayoutParams)) return;
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) p.args[1];
            if (lp.type == WindowManager.LayoutParams.TYPE_BASE_APPLICATION) return;
            View v = (View) p.args[0];
            WINDOWS.put(v, (WindowManager) p.thisObject);
            if (veil && Looper.myLooper() == Looper.getMainLooper()) {
                hide(v, lp);
                Probe.log("FILES_VEIL", "window=added-veiled type=" + lp.type + " size=" + lp.width + "x" + lp.height);
            }
        }
    };

    private static final XC_MethodHook UPDATE = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (applying || !veil || !(p.args[1] instanceof WindowManager.LayoutParams)) return;
            synchronized (VEILED) {
                if (!VEILED.containsKey(p.args[0])) return;
            }
            // The app re-sent its attributes: the veil stays.
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) p.args[1];
            lp.alpha = 0f;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        }
    };

    private static final XC_MethodHook REMOVE = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            WINDOWS.remove(p.args[0]);
            synchronized (VEILED) { VEILED.remove(p.args[0]); }
        }
    };

    private static void hide(View v, WindowManager.LayoutParams lp) {
        synchronized (VEILED) {
            if (!VEILED.containsKey(v))
                VEILED.put(v, new float[]{lp.alpha, (lp.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0 ? 1f : 0f});
        }
        lp.alpha = 0f;
        lp.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
    }

    private static void on(String reason) {
        veiledAt = SystemClock.uptimeMillis();
        boolean was = veil;
        veil = true;
        int n = 0;
        List<View> views;
        synchronized (WINDOWS) { views = new ArrayList<>(WINDOWS.keySet()); }
        for (View v : views) {
            WindowManager wm = WINDOWS.get(v);
            ViewGroup.LayoutParams g = v.getLayoutParams();
            if (wm == null || !(g instanceof WindowManager.LayoutParams) || !v.isAttachedToWindow()) continue;
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) g;
            hide(v, lp);
            apply(wm, v, lp);
            n++;
            Probe.log("FILES_VEIL", "window=veiled type=" + lp.type + " size=" + v.getWidth() + "x" + v.getHeight());
        }
        Probe.log("FILES_VEIL", "veil=on reason=" + reason + " windows=" + n + " again=" + was);
        MAIN.postDelayed(() -> { if (veil && SystemClock.uptimeMillis() - veiledAt >= MAX_VEIL_MS) off("timeout"); }, MAX_VEIL_MS);
    }

    private static void off(String reason) {
        if (!veil) return;
        veil = false;
        int n = 0;
        List<Map.Entry<View, float[]>> entries;
        synchronized (VEILED) { entries = new ArrayList<>(VEILED.entrySet()); VEILED.clear(); }
        for (Map.Entry<View, float[]> e : entries) {
            View v = e.getKey();
            WindowManager wm = WINDOWS.get(v);
            ViewGroup.LayoutParams g = v == null ? null : v.getLayoutParams();
            if (wm == null || !(g instanceof WindowManager.LayoutParams) || !v.isAttachedToWindow()) continue;
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) g;
            lp.alpha = e.getValue()[0];
            if (e.getValue()[1] > 0f) lp.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            apply(wm, v, lp);
            n++;
        }
        Probe.log("FILES_VEIL", "veil=off reason=" + reason + " restored=" + n);
    }

    private static void apply(WindowManager wm, View v, WindowManager.LayoutParams lp) {
        applying = true;
        try { wm.updateViewLayout(v, lp); }
        catch (RuntimeException e) { Probe.error("FILES_VEIL_APPLY", e); }
        finally { applying = false; }
    }
}
