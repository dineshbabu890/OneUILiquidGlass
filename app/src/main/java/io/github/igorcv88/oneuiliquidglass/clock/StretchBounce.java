package io.github.igorcv88.oneuiliquidglass.clock;

import android.animation.AnimatorSet;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * R18: Samsung's wake spring on the clock digits ends at once while the clock's Liquid Glass is on.
 *
 * <p>R17c log (R1): 23 {@code ClockAnimationStateManager: setSpringAnimationRunning} lines in
 * SystemUI, about 300 ms each, one pair per wake. The R17c hook on
 * {@code enableStretchAnimator} (the separate {@code StretchAnimator}, aod.c97) only fired in
 * Dressroom and is removed.
 *
 * <p>Confirmed in code (AOD 896703000):
 * <ul>
 *   <li>Only {@code aod.nr0.e(ClockFontData, List axes)} ("startSpringAnimation") sets that state:
 *       {@code AbsClockView.g1.e(true)}.</li>
 *   <li>Two callers: {@code AbsClockView.startSpringAnimation(ClockFontData)} (FontExtension, HEGT)
 *       and the doze-amount path {@code AbsClockView.K0}.</li>
 *   <li>The method builds the axis animators (380 ms, then 270 ms), starts the {@code AnimatorSet}
 *       and stores it in {@code nr0.i}. The end listeners report the spring finished (aod.q8,
 *       {@code g1.e(false)}).</li>
 * </ul>
 *
 * <p>Here, after that method and only while the clock glass is on, the set is ended: every animator
 * jumps to its final value (the final HEGT and weight), and Samsung's own update and end listeners
 * run. So no intermediate heights are drawn, and the geometry cache never sees transient contours.
 * Nothing else is touched (opacity, gestures, layout moves, the editor's stretch animator). With
 * the glass off the method runs untouched.
 */
final class StretchBounce {
    static final String SPRING = "aod.nr0";
    static final String FONT_DATA = "com.samsung.android.clockpack.plugins.clock.ClockFontData";

    private static ClassLoader boundLoader;
    private static ClockHooks.HookHandle hook;
    private static Field animator;

    /** Whether a just-started spring is ended at once. */
    static boolean skip(boolean glass, boolean running) {
        return glass && running;
    }

    static synchronized String install(ClassLoader loader, ClockContract.AodVersionProfile profile) {
        if (loader == null || profile == null) return "fallback:nullLoader";
        if (boundLoader == loader && hook != null) return "ok";
        dispose(boundLoader);
        String springName = profile.springClass();
        String step = springName;
        try {
            Class<?> spring = ClockContract.owned(loader, springName);
            step = FONT_DATA;
            Class<?> data = ClockContract.api(loader, FONT_DATA);
            step = springName + "#i:AnimatorSet";
            Field animField = ClockContract.field(spring, "i", AnimatorSet.class);
            step = springName + "#e(ClockFontData,List):void";
            Method start = ClockContract.method(spring, "e", void.class, data, List.class);
            ClockHooks.HookHandle installedHook = ClockHooks.hookMethod(start, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !ClockHooks.loaderActive(loader)) return;
                    fontHeights(p.args[0]);
                    try {
                        AnimatorSet set = (AnimatorSet) animField.get(p.thisObject);
                        boolean running = set != null && set.isRunning();
                        if (!skip(ClockHooks.enabled(ProductFlags.CLOCK_GLASS), running)) return;
                        set.end();
                        ClockHooks.trace("CLOCK_STRETCH_BOUNCE", "spring", "ended axes=" + p.args[1]);
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        ClockHooks.trace("CLOCK_STRETCH_BOUNCE", "spring", "failed " + e.getClass().getSimpleName());
                    }
                }
            });
            boundLoader = loader;
            animator = animField;
            hook = installedHook;
            heights = null;
            ClockHooks.event("CLOCK_STRETCH_BOUNCE", "installed at=" + springName + "#e");
            return "ok";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_STRETCH_BOUNCE", "unavailable " + e.getClass().getSimpleName() + " at=" + step
                    + " detail=" + e.getMessage());
            return "fallback:" + step;
        }
    }

    static synchronized void dispose(ClassLoader loader) {
        if (loader == null || boundLoader != loader) return;
        if (hook != null) {
            try {
                hook.unhook();
            } catch (RuntimeException ignored) {
            }
            hook = null;
        }
        boundLoader = null;
        animator = null;
        heights = null;
    }

    private static Method heights;

    /** R19: the final HEGT heights of this spring, checked against the scene's Depth result. */
    private static void fontHeights(Object data) {
        try {
            if (data == null) return;
            if (heights == null || heights.getDeclaringClass() != data.getClass()) {
                heights = data.getClass().getMethod("getFontHeights");
            }
            Object h = heights.invoke(data);
            if (h instanceof List<?> list) ClockHooks.depthApplied(list);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // No heights: nothing to compare.
        }
    }

    /** Kept for the config dispatch: nothing persistent to restore (the next spring runs as Samsung's). */
    static void configChanged() {
    }

    private StretchBounce() {}
}
