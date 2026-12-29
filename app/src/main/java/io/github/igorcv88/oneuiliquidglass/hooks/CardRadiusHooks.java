package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.Resources;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;

/**
 * Lowers the corner radius of notification cards (debug.oulg.cardradius). RoundableState.maxRadius is
 * the one value SystemUI derives the outline, the content clip and the background's mCornerRadii from,
 * and the glass, its blur region and the compositor tag read mCornerRadii, so all of them follow.
 * SystemUI hands the radius over when a card is created, and the module's own state is only known once
 * the first card is attached: every native radius is kept, and {@link #refresh} applies it again.
 */
final class CardRadiusHooks {
    private static final String STATE = "com.android.systemui.statusbar.notification.RoundableState";
    private final BooleanSupplier enabled;
    /** Native radius per state. Rows are also inflated off the main thread, hence the lock on it. */
    private final Map<Object, Float> natives = new WeakHashMap<>();
    private boolean logged;

    CardRadiusHooks(BooleanSupplier enabled) { this.enabled = enabled; }

    void install(ClassLoader loader) {
        try {
            Class<?> state = Class.forName(STATE, false, loader);
            XC_MethodHook lower = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    for (int i = 0; i < p.args.length; i++) {
                        if (!(p.args[i] instanceof Float)) continue;
                        p.args[i] = admit(p.thisObject, (Float) p.args[i]);
                        return;
                    }
                }
            };
            int constructors = XposedBridge.hookAllConstructors(state, lower).size();
            int setters = XposedBridge.hookAllMethods(state, "setMaxRadius", lower).size();
            Probe.log("CARD_RADIUS", "constructors=" + constructors + " setters=" + setters);
        } catch (ClassNotFoundException | RuntimeException | LinkageError e) { Probe.error("CARD_RADIUS_INSTALL_FAILED", e); }
    }

    /** Records a card's native radius and returns the one to use now. */
    float admit(Object state, float nativePx) {
        synchronized (natives) { natives.put(state, nativePx); }
        float next = wanted(nativePx);
        if (!logged && next != nativePx) { logged = true; Probe.log("CARD_RADIUS_APPLIED", "native=" + nativePx + " px=" + next); }
        return next;
    }

    private float wanted(float nativePx) {
        return enabled.getAsBoolean() ? CardHeight.radius(nativePx, Tuning.get().cardRadius, Resources.getSystem().getDisplayMetrics().density) : nativePx;
    }

    /** Main thread. Gives every existing card the radius of the current settings, or its native one. */
    int refresh() {
        List<Map.Entry<Object, Float>> all = new ArrayList<>();
        synchronized (natives) { for (Map.Entry<Object, Float> e : natives.entrySet()) if (e.getKey() != null) all.add(Map.entry(e.getKey(), e.getValue())); }
        int changed = 0, failed = 0;
        for (Map.Entry<Object, Float> e : all) {
            // One state that cannot be updated must not leave the ones after it in their old shape.
            try { if (apply(e.getKey(), e.getValue())) changed++; }
            catch (ReflectiveOperationException | RuntimeException | LinkageError x) {
                if (failed++ == 0) Probe.error("CARD_RADIUS_REFRESH_FAILED", x);
            }
        }
        Probe.log("CARD_RADIUS_REFRESH", "states=" + all.size() + " changed=" + changed + " failed=" + failed);
        return changed;
    }

    /**
     * The state's owner is its {@code roundable}, not its {@code targetView}: for the header inside a
     * card (NotificationHeaderViewWrapper) the target is a plain view that cannot apply a radius.
     */
    private boolean apply(Object state, float nativePx) throws ReflectiveOperationException {
        float next = wanted(nativePx);
        Field max = Reflect.field(state.getClass(), "maxRadius");
        if (max != null && max.getFloat(state) == next) return false;
        Method setter = null;
        try { setter = state.getClass().getMethod("setMaxRadius", float.class); } catch (NoSuchMethodException absent) { }
        if (setter != null) {
            setter.setAccessible(true);
            try { setter.invoke(state, next); }
            // The setter is hooked and took this value for the native one.
            finally { synchronized (natives) { natives.put(state, nativePx); } }
            return true;
        }
        if (max == null) throw new NoSuchFieldException("maxRadius");
        max.setFloat(state, next);
        Object owner = Reflect.read(state, "roundable");
        if (owner == null) owner = Reflect.read(state, "targetView");
        if (owner == null) throw new NoSuchFieldException("roundable");
        // getMethod also finds the interface's default implementation.
        Method apply = owner.getClass().getMethod("applyRoundnessAndInvalidate");
        apply.setAccessible(true);
        apply.invoke(owner);
        return true;
    }
}
