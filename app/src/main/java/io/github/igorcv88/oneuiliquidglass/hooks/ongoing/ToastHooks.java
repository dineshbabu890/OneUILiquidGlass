package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.view.WindowManager;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.SemBlurBridge;

/**
 * T1: SystemUI text toasts (ClipboardListener's "Copied", any app's Toast.makeText). The view
 * comes from ToastFactory.createToast and is handed to ToastPresenter.show later; classifying and
 * wrapping it right after the factory means the TYPE_TOAST window is born with the glass and is
 * never shown opaque first. The toast's own animation (SystemUIToast), duration, callbacks,
 * offsets, accessibility and text are untouched; the region follows the view's alpha, and the
 * window's detach puts the native background back and forgets the view. No loop, no rebuild
 * workaround: a second reconstruction of the same toast was not proven.
 */
final class ToastHooks {
    static final String FACTORY = "com.android.systemui.toast.ToastFactory";
    static final String TOAST = "com.android.systemui.toast.SystemUIToast";
    static final String PRESENTER = "android.widget.ToastPresenter";

    private final LiveGlass glass;
    private Method getView;
    private final WeakHashMap<View, Boolean> stockToastViews = new WeakHashMap<>();
    private boolean blurGuardInstalled;
    private static Field[] semCornerFields;
    private static Field semPathField;

    ToastHooks(LiveGlass glass) { this.glass = glass; }
    void setGetView(Method m) { getView = m; }

    /** Only the framework presenter for an already classified SystemUI text toast is changed. */
    boolean installPresenter(HookSite site, Class<?> presenter) {
        installStockToastBlurGuard(site);
        Method params = HookSite.exact(presenter, "getLayoutParams", WindowManager.LayoutParams.class);
        if (params == null) return false;
        boolean installed = false;
        for (Method m : presenter.getDeclaredMethods()) {
            Class<?>[] args = m.getParameterTypes();
            if (m.getName().equals("show") && m.getReturnType() == void.class
                    && (args.length == 10 || args.length == 11) && args[0] == View.class
                    && args[1] == android.os.IBinder.class && args[2] == android.os.IBinder.class) {
                installed |= site.hook(m, new HookSite.Callback() {
                    @Override public void before(HookSite.Param p) {
                        WindowManager.LayoutParams lp = layoutParams(params, p.thisObject);
                        if (lp != null) prepareWindow((View) p.args[0], lp);
                    }
                    @Override public void after(HookSite.Param p) {
                        if (p.threw) restoreWindow(layoutParams(params, p.thisObject));
                    }
                });
            } else if (m.getName().equals("hide") && m.getReturnType() == void.class && args.length == 1) {
                site.hook(m, new HookSite.Callback() {
                    @Override public void after(HookSite.Param p) { restoreWindow(layoutParams(params, p.thisObject)); }
                });
            }
        }
        return installed;
    }

    /** Snaps fractional corner radii on stock One UI 9 toast SemBlurInfo so liboulg_sf ignores them. */
    private void installStockToastBlurGuard(HookSite site) {
        if (blurGuardInstalled || site == null) return;
        blurGuardInstalled = true;
        try {
            Class<?> infoClass = Class.forName("android.view.SemBlurInfo");
            Method setter = View.class.getMethod("semSetBlurInfo", infoClass);
            site.hook(setter, new HookSite.Callback() {
                @Override public void before(HookSite.Param p) {
                    if (p.thisObject instanceof View && p.args.length == 1 && p.args[0] != null
                            && stockToastViews.containsKey((View) p.thisObject)) {
                        untagSemBlur(p.args[0]);
                    }
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { }
    }

    private static WindowManager.LayoutParams layoutParams(Method getter, Object presenter) {
        try { return (WindowManager.LayoutParams) getter.invoke(presenter); }
        catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }
    private final WeakHashMap<WindowManager.LayoutParams, Boolean> accelerated = new WeakHashMap<>();
    /** Before ToastPresenter.show/addView: drawRenderNode cannot work on a software toast window. */
    void prepareWindow(View root, WindowManager.LayoutParams params) {
        if (params.type != WindowManager.LayoutParams.TYPE_TOAST) return;
        boolean eligible = glass.allows(LiveSurface.TOAST) && hasGlass(root);
        if (!eligible) {
            if (!glass.allows(LiveSurface.TOAST)) protectStockToast(root);
            Probe.log("LIVE_RENDER_TOAST_WINDOW", "eligible=false windowType=" + params.type
                    + " hwFlag=" + ((params.flags & WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED) != 0));
            restoreWindow(params); return;
        }
        clearCompetingNativeBlur(root);
        int bit = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if ((params.flags & bit) == 0) {
            accelerated.put(params, Boolean.TRUE);
            params.flags |= bit;
        }
        Probe.log("LIVE_RENDER_TOAST_WINDOW", "eligible=true windowType=" + params.type
                + " hwFlag=" + ((params.flags & bit) != 0)
                + " addedByModule=" + accelerated.containsKey(params));
    }
    void restoreWindow(WindowManager.LayoutParams params) {
        if (params != null && accelerated.remove(params) != null)
            params.flags &= ~WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
    }
    private boolean hasGlass(View view) {
        if (view == null) return false;
        if (glass.surfaceOf(view) == LiveSurface.TOAST && glass.tracked(view)) return true;
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) if (hasGlass(g.getChildAt(i))) return true;
        }
        return false;
    }

    private void protectStockToast(View view) {
        if (view == null) return;
        stockToastViews.put(view, Boolean.TRUE);
        Object info = SemBlurBridge.heldInfo(view);
        if (info != null && untagSemBlur(info)) SemBlurBridge.setInfo(view, info);
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) protectStockToast(g.getChildAt(i));
        }
    }

    private void clearCompetingNativeBlur(View view) {
        if (view == null) return;
        if (!(glass.surfaceOf(view) == LiveSurface.TOAST && glass.tracked(view))
                && SemBlurBridge.heldInfo(view) != null) {
            SemBlurBridge.clearNative(view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) clearCompetingNativeBlur(g.getChildAt(i));
        }
    }

    private static boolean untagSemBlur(Object info) {
        if (info == null) return false;
        try {
            if (semCornerFields == null) {
                List<Field> found = new ArrayList<>();
                for (Class<?> c = info.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (Field f : c.getDeclaredFields()) {
                        if (Modifier.isStatic(f.getModifiers())) continue;
                        String n = f.getName().toLowerCase(Locale.ROOT);
                        if (n.contains("corner") && (f.getType() == float.class || f.getType() == float[].class)) {
                            f.setAccessible(true);
                            found.add(f);
                        }
                        if (f.getType() == android.graphics.Path.class && semPathField == null) {
                            f.setAccessible(true);
                            semPathField = f;
                        }
                    }
                }
                semCornerFields = found.toArray(new Field[0]);
            }
            if (semCornerFields.length == 0) return false;
            if (semPathField != null && semPathField.get(info) != null) return false;
            boolean changed = false;
            for (Field f : semCornerFields) {
                if (f.getType() == float.class) {
                    float r = f.getFloat(info), snapped = snapSafeRadius(r);
                    if (snapped != r) { f.setFloat(info, snapped); changed = true; }
                } else {
                    float[] radii = (float[]) f.get(info);
                    if (radii == null) continue;
                    for (int i = 0; i < radii.length; i++) {
                        float snapped = snapSafeRadius(radii[i]);
                        if (snapped != radii[i]) { radii[i] = snapped; changed = true; }
                    }
                }
            }
            return changed;
        } catch (ReflectiveOperationException | RuntimeException e) { return false; }
    }

    private static float snapSafeRadius(float r) {
        if (!(r > 40f)) return r;
        float frac = r - (float) Math.floor(r);
        if (frac <= 0.03f || frac >= 0.97f) return r;
        return (float) Math.round(r);
    }

    /** After ToastFactory.createToast(...) with its SystemUIToast result. */
    View created(Object toast) {
        if (toast == null || getView == null) return null;
        View root;
        try {
            Object v = getView.invoke(toast);
            root = v instanceof View ? (View) v : null;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
        if (root == null) return null;
        LiveEligibility.Verdict verdict = LiveEligibility.toast(root);
        View target = target(root);
        if (target == null) target = root;
        LiveGlass.Options options = new LiveGlass.Options();
        ToastTone tone = new ToastTone(root, glass);
        options.onShown = tone::sync;
        options.onSync = tone::sync;
        glass.offer(target, LiveSurface.TOAST, toast, verdict, o -> true, options);
        if (!glass.allows(LiveSurface.TOAST)) protectStockToast(root);
        return target;
    }

    /** The view drawing the rounded toast shape: the root, or the first container below it with a background holding the text. */
    static View target(View root) {
        if (root.getBackground() != null) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) root;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c.getBackground() != null && c instanceof ViewGroup && holdsText((ViewGroup) c)) return c;
        }
        return null;
    }
    private static boolean holdsText(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof TextView) return true;
            if (c instanceof ViewGroup && holdsText((ViewGroup) c)) return true;
        }
        return false;
    }
}
