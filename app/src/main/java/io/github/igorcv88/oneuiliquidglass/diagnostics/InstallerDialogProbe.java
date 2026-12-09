package io.github.igorcv88.oneuiliquidglass.diagnostics;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.hooks.Reflect;
import io.github.igorcv88.oneuiliquidglass.hooks.InstallerDialogGlass;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.WeakHashMap;

/** Factory ownership, diagnostics and window-local installer material. */
public final class InstallerDialogProbe {
    private static final String PACKAGE = "com.google.android.packageinstaller";
    private static final String FACTORY = "com.android.packageinstaller.v2.ui.UiUtil";
    private static final WeakHashMap<Dialog, String> dialogs = new WeakHashMap<>();
    private static boolean installed;
    private InstallerDialogProbe() {}

    public static boolean admits(String pkg, String process) {
        return PACKAGE.equals(pkg) && PACKAGE.equals(process);
    }
    public static synchronized void install(ClassLoader loader) {
        if (installed) return;
        installed = true;
        try {
            Class<?> c = Class.forName(FACTORY, false, loader);
            Method factory = null;
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!m.getName().equals("getAlertDialog") || !Modifier.isStatic(m.getModifiers())
                        || !Dialog.class.isAssignableFrom(m.getReturnType()) || p.length != 6
                        || p[0] != Context.class || p[1] != String.class || p[2] != View.class
                        || p[3] != int.class || p[5] != DialogInterface.OnClickListener.class
                        || !p[4].getName().startsWith("com.android.packageinstaller.v2.ui.fragments.UnarchiveFragment$$ExternalSyntheticLambda")) continue;
                if (factory != null) { Probe.log("INSTALLER_DETAIL_ABI", "ready=false ambiguous=true"); return; }
                factory = m;
            }
            if (factory == null) { Probe.log("INSTALLER_DETAIL_ABI", "ready=false factory=missing"); return; }
            XposedBridge.hookMethod(factory, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !(p.getResult() instanceof Dialog)) return;
                    try {
                        Dialog d = (Dialog)p.getResult();
                        String owner = "unknown";
                        for (StackTraceElement f : Thread.currentThread().getStackTrace()) {
                            if (f.getClassName().startsWith("com.android.packageinstaller.v2.ui.fragments.")
                                    && "onCreateDialog".equals(f.getMethodName())) {
                                owner = f.getClassName(); break;
                            }
                        }
                        synchronized (dialogs) { dialogs.put(d, owner); }
                        if (DetailProbeGate.enabled()) Probe.log("INSTALLER_DETAIL_FACTORY", "dialog=" + id(d) + " class=" + d.getClass().getName() + " owner=" + owner);
                    } catch (RuntimeException | LinkageError ignored) { }
                }
            });
            XposedBridge.hookMethod(Dialog.class.getDeclaredMethod("show"), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    try {
                        Dialog d = (Dialog)p.thisObject;
                        String owner;
                        synchronized (dialogs) { owner = dialogs.get(d); }
                        if (owner == null) return;
                        Window w = d.getWindow();
                        View root = w == null ? null : w.peekDecorView();
                        if (root == null) return;
                        InstallerDialogGlass.install(d, owner, root);
                        if (!DetailProbeGate.enabled()) return;
                        WeakReference<Dialog> ref = new WeakReference<>(d);
                        for (long delay : new long[]{0L, 150L, 600L, 1500L})
                            root.postDelayed(() -> snapshot(ref, owner, delay), delay);
                    } catch (RuntimeException | LinkageError ignored) { }
                }
            });
            Probe.log("INSTALLER_DETAIL_ABI", "ready=true factory=" + factory.toGenericString());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("INSTALLER_DETAIL_ABI", e);
        }
    }
    private static void snapshot(WeakReference<Dialog> ref, String owner, long delay) {
        if (!DetailProbeGate.enabled()) return;
        try {
            Dialog d = ref.get();
            if (d == null || !d.isShowing()) return;
            Window w = d.getWindow();
            View root = w == null ? null : w.peekDecorView();
            if (root == null || !root.isAttachedToWindow()) return;
            WindowManager.LayoutParams a = w.getAttributes();
            String key = "dialog=" + id(d) + " delayMs=" + delay;
            Probe.log("INSTALLER_DETAIL_WINDOW", key + " owner=" + owner
                    + " class=" + d.getClass().getName() + " type=" + a.type
                    + " flags=" + Integer.toHexString(a.flags) + " dim=" + a.dimAmount
                    + " format=" + a.format + " gravity=" + a.gravity
                    + " width=" + a.width + " height=" + a.height
                    + " decor=" + root.getClass().getName()
                    + " windowBackground=" + drawableField(root, "mWindowBackground"));
            if (delay == 600L) opticalRoute(root, key);
            int[] budget = {96};
            tree(root, 0, budget, key);
            Probe.log("INSTALLER_DETAIL_END", key + " remaining=" + budget[0]);
        } catch (RuntimeException | LinkageError e) { Probe.log("INSTALLER_DETAIL_FAILED", "error=" + e.getClass().getSimpleName()); }
    }
    /** Reports the dialog's own region ABI and drawable bounds without creating a region. */
    private static void opticalRoute(View decor, String key) {
        try {
            Object root = Reflect.call(decor, "getViewRootImpl");
            Method factory = root == null ? null : Reflect.method(root.getClass(), "createBackgroundBlurDrawable");
            Object surface = root == null ? null : Reflect.call(root, "getSurfaceControl");
            Drawable nativeBackground = decor.getBackground();
            Drawable content = nativeBackground instanceof InsetDrawable
                    ? ((InsetDrawable) nativeBackground).getDrawable() : null;
            Rect bounds = content == null ? new Rect() : content.copyBounds();
            Probe.log("INSTALLER_DETAIL_OPTICAL_ROUTE", key + " hardware=" + decor.isHardwareAccelerated()
                    + " windowToken=" + (decor.getWindowToken() != null)
                    + " surfaceValid=" + (surface != null && Boolean.TRUE.equals(Reflect.call(surface, "isValid")))
                    + " factory=" + (factory == null ? "missing" : factory.getReturnType().getName())
                    + " insetGradient=" + (content instanceof GradientDrawable)
                    + " contentBounds=" + bounds.toShortString());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.log("INSTALLER_DETAIL_OPTICAL_ROUTE", key + " error=" + e.getClass().getSimpleName());
        }
    }

    private static String id(Object o) { return Integer.toHexString(System.identityHashCode(o)); }
    private static String color(ColorStateList c) { return c == null ? "null" : Integer.toHexString(c.getDefaultColor()); }
    private static String drawableField(View v, String name) {
        Object value = Reflect.read(v, name);
        return value instanceof Drawable ? describe((Drawable)value, 0) : "unknown";
    }
    private static String describe(Drawable d, int depth) {
        if (d == null) return "null";
        StringBuilder b = new StringBuilder(d.getClass().getName()).append("{alpha=").append(d.getAlpha())
                .append(" bounds=").append(d.getBounds().toShortString());
        if (d instanceof ColorDrawable) b.append(" color=").append(Integer.toHexString(((ColorDrawable)d).getColor()));
        if (d instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable)d;
            b.append(" color=").append(color(g.getColor())).append(" radius=").append(g.getCornerRadius())
                    .append(" radii=").append(Arrays.toString(g.getCornerRadii()));
        }
        if (d.getClass().getName().contains("MaterialShapeDrawable")) {
            try {
                Object fill = Reflect.call(d, "getFillColor");
                if (fill instanceof ColorStateList) b.append(" color=").append(color((ColorStateList)fill));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
        }
        if (depth < 3 && d instanceof LayerDrawable) {
            LayerDrawable l = (LayerDrawable)d;
            for (int i = 0; i < Math.min(6, l.getNumberOfLayers()); i++)
                b.append(" layer").append(i).append('=').append(describe(l.getDrawable(i), depth + 1));
        } else if (depth < 3 && d instanceof DrawableWrapper) {
            b.append(" inner=").append(describe(((DrawableWrapper)d).getDrawable(), depth + 1));
        }
        return b.append('}').toString();
    }
    private static void tree(View v, int depth, int[] budget, String key) {
        if (depth > 12 || budget[0] <= 0 || !v.isShown()) return;
        budget[0]--;
        try {
            int[] xy = new int[2]; v.getLocationOnScreen(xy);
            String resource = "-";
            try { if (v.getId() != View.NO_ID) resource = v.getResources().getResourceEntryName(v.getId()); }
            catch (RuntimeException ignored) { }
            Probe.log("INSTALLER_DETAIL_NODE", key + " depth=" + depth + " view=" + id(v)
                    + " class=" + v.getClass().getName() + " res=" + resource
                    + " xy=" + xy[0] + "," + xy[1] + " size=" + v.getWidth() + "x" + v.getHeight()
                    + " alpha=" + v.getAlpha() + " elevation=" + v.getElevation()
                    + " clipOutline=" + v.getClipToOutline() + " bg=" + describe(v.getBackground(), 0)
                    + " bgTint=" + color(v.getBackgroundTintList()) + " foreground=" + describe(v.getForeground(), 0));
        } catch (RuntimeException | LinkageError ignored) { }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup)v;
            for (int i = 0; i < g.getChildCount() && budget[0] > 0; i++) tree(g.getChildAt(i), depth + 1, budget, key);
        }
    }
}
