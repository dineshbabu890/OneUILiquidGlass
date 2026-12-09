package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.hooks.Reflect;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

/** Lease only the progress precomposition of a verified ChargerNowBarView. */
final class ChargingProgressGlass {
    private static final String CHARGER = "com.android.systemui.power.view.ChargerNowBarView";
    private static final String LOTTIE = "com.airbnb.lottie.";
    private static final String[] PROGRESS = {
            "APP_01_line", "APP_02_line", "APP_03_line", "APP_04_line",
            "APP_01_line_1", "APP_01_line_2", "APP_01_line_3", "APP_01_line_4"
    };
    private static final int PROGRESS_ALPHA = 164;
    private static final java.util.Map<Class<?>, Abi> ABIS = new java.util.HashMap<>();

    private static final class Abi {
        final Method progress, resolve;
        final Class<?> layerClass;
        final Constructor<?> keyPath;
        final java.util.Map<Object, Boolean> leased = new java.util.WeakHashMap<>();

        Abi(Class<?> charger) throws ReflectiveOperationException {
            progress = charger.getDeclaredMethod("getBatteryProgressbar");
            Class<?> animation = progress.getReturnType();
            if (!View.class.isAssignableFrom(animation) || !(LOTTIE + "LottieAnimationView").equals(animation.getName()))
                throw new NoSuchMethodException("getBatteryProgressbar");
            ClassLoader loader = animation.getClassLoader();
            Class<?> key = Class.forName(LOTTIE + "model.KeyPath", false, loader);
            keyPath = key.getConstructor(String[].class);
            resolve = animation.getMethod("resolveKeyPath", key);
            layerClass = Class.forName(LOTTIE + "model.layer.CompositionLayer", false, loader);
            Method draw = layerClass.getDeclaredMethod("drawLayer", Canvas.class, Matrix.class, int.class);
            if (draw.getReturnType() != void.class) throw new NoSuchMethodException("drawLayer");
            XposedBridge.hookMethod(draw, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (leased.get(p.thisObject) == null) return;
                    Canvas canvas = (Canvas) p.args[0];
                    if (!canvas.isHardwareAccelerated()) return;
                    p.setObjectExtra("oulgChargingSave", canvas.saveLayerAlpha((RectF) null, PROGRESS_ALPHA));
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object save = p.getObjectExtra("oulgChargingSave");
                    if (save instanceof Integer) ((Canvas) p.args[0]).restoreToCount((Integer) save);
                }
            });
        }
    }

    private WeakReference<View> charger = new WeakReference<>(null);
    private WeakReference<Object> composition = new WeakReference<>(null);
    private WeakReference<Object> layer = new WeakReference<>(null);
    private WeakReference<View> mountedArtwork = new WeakReference<>(null);
    private Abi abi;

    void sync(View container, View glass, boolean shown) {
        if (!shown || !(container instanceof ViewGroup) || glass == null) { restore(); return; }
        ViewGroup parent = (ViewGroup) container;
        View candidate = charger.get();
        if (candidate == null || candidate.getParent() != parent) {
            candidate = chargingChild(parent);
            if (candidate == null) { restore(); return; }
            charger = new WeakReference<>(candidate);
        }
        if (!candidate.getClipToOutline() || candidate.getBackground() != null
                || glass.getParent() != parent || candidate.getWidth() <= 0 || candidate.getHeight() <= 0
                || candidate.getLeft() != glass.getLeft() || candidate.getTop() != glass.getTop()
                || candidate.getRight() != glass.getRight() || candidate.getBottom() != glass.getBottom()) {
            restore();
            return;
        }
        try {
            Abi next = abi(candidate.getClass());
            if (next == null) return;
            Object animation = next.progress.invoke(candidate);
            if (!(animation instanceof android.widget.ImageView)) { restore(); return; }
            View artwork = (View) animation;
            if (!LiveChipHooks.within(artwork, candidate)) { restore(); return; }
            Object drawable = ((android.widget.ImageView) artwork).getDrawable();
            Object root = Reflect.read(drawable, "compositionLayer");
            if (root != null && root == composition.get()) return;
            restore();
            if (root == null) return;
            composition = new WeakReference<>(root);
            for (String name : PROGRESS) {
                Object key = next.keyPath.newInstance((Object) new String[]{name});
                Object result = next.resolve.invoke(animation, key);
                if (!(result instanceof List<?>) || ((List<?>) result).size() != 1) continue;
                Object found = Reflect.read(((List<?>) result).get(0), "resolvedElement");
                if (!next.layerClass.isInstance(found) || found == root) continue;
                abi = next;
                layer = new WeakReference<>(found);
                mountedArtwork = new WeakReference<>(artwork);
                next.leased.put(found, Boolean.TRUE);
                artwork.invalidate();
                Probe.log("NOWBAR_CHARGING_GLASS", "layer=" + name + " alpha=" + PROGRESS_ALPHA);
                break;
            }
            if (layer.get() == null) Probe.log("NOWBAR_CHARGING_GLASS", "reason=unsupported-progress-keypath");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            restore();
            Probe.error("NOWBAR_CHARGING_GLASS_FAILED", e);
        }
    }

    private static View chargingChild(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View v = parent.getChildAt(i);
            if (CHARGER.equals(v.getClass().getName())) return v;
        }
        return null;
    }

    private static synchronized Abi abi(Class<?> type) {
        if (ABIS.containsKey(type)) return ABIS.get(type);
        Abi abi = null;
        try { abi = new Abi(type); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("NOWBAR_CHARGING_ABI_FAILED", e);
        }
        ABIS.put(type, abi);
        return abi;
    }

    private void restore() {
        Object previous = layer.get();
        if (previous != null) abi.leased.remove(previous);
        layer.clear();
        View artwork = mountedArtwork.get();
        if (artwork != null) artwork.invalidate();
        mountedArtwork.clear();
        composition.clear();
    }
}
