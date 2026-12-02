package io.github.igorcv88.oneuiliquidglass.clock;

import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * R17b addendum: Samsung's per-digit stretch spring ("StretchAnimator", aod.c97, AOD 896703000) is
 * off while the clock's Liquid Glass is on.
 *
 * <p>Confirmed in code: {@code AbsClockView.enableStretchAnimator(boolean)} (the
 * {@code FontExtension} method) stores the flag and calls {@code setStretchAnimator}. With false, that
 * stops the animator ({@code c97.d(false)}), drops its foreground drawable and leaves the heights to
 * the normal, unanimated path. {@code c97.c(heights)} ({@code setStretchAreaData}) otherwise animates
 * each digit's height ratio with a spring ({@code StretchAnimationConfig(accelerationUp=…)}).
 * Inferred, to check on the device: that this spring is the wake "bounce", and that every transient
 * height is a new glyph contour for the geometry cache (field rebuilt, flat material meanwhile).
 *
 * <p>Only this animator is touched: opacity, gestures, layout moves and every other Samsung
 * animation stay. Samsung's own requested value is kept per view and restored when the glass goes
 * off. Independent of Depth and of the font.
 */
final class StretchBounce {
    static final String CLOCK_VIEW = "com.samsung.android.uniform.widget.clock.AbsClockView";

    /** What Samsung asked for, per clock view (weak). */
    private static final Map<View, Boolean> REQUESTED = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<Boolean> OURS = new ThreadLocal<>();
    private static Method enable;
    private static boolean installed;

    /** The value the view receives: Samsung's, except off while the glass is on. */
    static boolean effective(boolean requested, boolean glass) {
        return requested && !glass;
    }

    static synchronized void install(ClassLoader loader) {
        if (installed) return;
        try {
            Class<?> view = Class.forName(CLOCK_VIEW, false, loader);
            enable = view.getDeclaredMethod("enableStretchAnimator", boolean.class);
            XposedBridge.hookMethod(enable, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!(p.args[0] instanceof Boolean asked) || !(p.thisObject instanceof View v)) return;
                    if (OURS.get() == null) REQUESTED.put(v, asked);
                    boolean out = effective(Boolean.TRUE.equals(REQUESTED.get(v)), glass());
                    if (out != asked) {
                        p.args[0] = out;
                        ClockHooks.trace("CLOCK_STRETCH_BOUNCE", "view=" + Integer.toHexString(System.identityHashCode(v)),
                                "requested=" + asked + " applied=" + out);
                    }
                }
            });
            installed = true;
            ClockHooks.event("CLOCK_STRETCH_BOUNCE", "installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_STRETCH_BOUNCE", "unavailable " + e.getClass().getSimpleName());
        }
    }

    private static boolean glass() {
        return ClockHooks.enabled(ProductFlags.CLOCK_GLASS);
    }

    /** Main thread, configuration changed: every known clock view gets its value again. */
    static void configChanged() {
        if (!installed) return;
        List<Map.Entry<View, Boolean>> views;
        synchronized (REQUESTED) {
            views = new ArrayList<>(REQUESTED.entrySet());
        }
        for (Map.Entry<View, Boolean> e : views) {
            OURS.set(Boolean.TRUE);
            try {
                enable.invoke(e.getKey(), e.getValue());
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // The view's next own call applies it.
            } finally {
                OURS.remove();
            }
        }
    }

    private StretchBounce() {}
}
