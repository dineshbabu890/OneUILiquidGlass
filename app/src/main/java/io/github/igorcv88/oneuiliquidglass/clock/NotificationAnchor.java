package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * R17b: where the lock screen's notification stack sits (Samsung / Inferior; Adaptativo reserved).
 *
 * <p>Confirmed in the decompiled SystemUI of S938BXXUCDZIF: the stack's layout starts at
 * {@code AmbientState.getStackY()}. {@code NotificationStackScrollLayout.updateStackPosition} writes
 * {@code mStackY} from the top padding, which comes from
 * {@code NotificationPanelViewController.getKeyguardNotificationStaticPadding()} (the face-widget
 * plugin's {@code getMinStackScrollerPadding()}). Every consumer that places or clips the stack reads
 * the getter: the algorithm's child positions, the shelf ({@code getStackY() + mStackHeight}), and the
 * QS expansion. {@code updateContentHeight} measures {@code mIntrinsicContentHeight} with
 * {@code NotificationStackSizeCalculator.computeHeight(stack, maxDisplayed, shelf)}.
 * {@code requestScrollerTopPaddingUpdate} sets {@code mKeyguardBottomPadding} (the plugin's bottom
 * margin plus Samsung's extras) on keyguard, and -1 elsewhere.
 *
 * <p>Inferior adds to that getter the free room below the stack Samsung already sized:
 * {@code (height − bottomPadding) − (stackY + contentHeight)}, never negative. So the number of
 * notifications shown is Samsung's (the top padding, hence the available height, is untouched). The
 * stack ends where Samsung's keyguard bottom margin begins. Cards keep their own positions, touch
 * targets, groups and animations: they are laid out from the shifted start, with no translation per
 * card. The offset fades to zero with the doze amount, the drag to the shade and the QS expansion, so
 * AOD, pulsing, the expanded shade and the bouncer go back continuously to Samsung's own position.
 * Not touched: heads-up placement ({@code mHeadsUpInset}), the wallpaper, the clock.
 */
public final class NotificationAnchor {
    static final int SAMSUNG = 0, INFERIOR = 1, ADAPTIVE = 2;

    private static final String AMBIENT = "com.android.systemui.statusbar.notification.stack.AmbientState";
    private static final String STACK = "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout";

    /** Ambient state → its stack (one per SystemUI, weak both ways). */
    private static final Map<Object, WeakReference<View>> STACKS = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile WeakReference<View> lastStack = new WeakReference<>(null);
    private static Field doze, toShade, qs, bottomPad, content, ambientOf;
    private static Method onKeyguard, updatePosition, requestChildren;
    private static volatile boolean installed;
    private static String lastLog;

    /**
     * Offset added to the stack's start: the room between the stack's end and Samsung's bottom
     * margin, scaled by how "resting on the lock screen" the panel is. Zero when Samsung's numbers
     * are missing ({@code bottomPadding < 0} off keyguard) or the stack is empty.
     */
    static float offset(int mode, float stackY, float contentHeight, float height, float bottomPadding,
            float dozeAmount, float fractionToShade, float qsFraction) {
        if (mode != INFERIOR && mode != ADAPTIVE) return 0f;
        if (bottomPadding < 0 || contentHeight <= 0 || height <= 0) return 0f;
        float free = (height - bottomPadding) - (stackY + contentHeight);
        if (!(free > 0)) return 0f;
        float rest = clamp(1 - dozeAmount) * clamp(1 - fractionToShade) * clamp(1 - qsFraction);
        return free * rest;
    }

    private static float clamp(float v) {
        return Float.isNaN(v) ? 0f : Math.max(0f, Math.min(1f, v));
    }

    /** Mode from the saved value; unknown values are Samsung's. Adaptativo = Inferior until it ships. */
    static int mode(String raw) {
        if (raw == null) return SAMSUNG;
        try {
            int v = (int) Math.round(Double.parseDouble(raw.trim()));
            return v == INFERIOR || v == ADAPTIVE ? v : SAMSUNG;
        } catch (NumberFormatException e) {
            return SAMSUNG;
        }
    }

    static int mode() {
        if (!"1".equals(ConfigClient.override("enabled"))) return SAMSUNG;
        return mode(ConfigClient.override(ClockSettings.NOTIF_ANCHOR));
    }

    public static void install(ClassLoader loader) {
        if (installed) return;
        try {
            Class<?> ambient = Class.forName(AMBIENT, false, loader);
            Class<?> stack = Class.forName(STACK, false, loader);
            doze = declared(ambient, "mDozeAmount");
            toShade = declared(ambient, "mFractionToShade");
            qs = declared(ambient, "mQsExpansionFraction");
            onKeyguard = ambient.getDeclaredMethod("isOnKeyguard$1");
            onKeyguard.setAccessible(true);
            bottomPad = declared(stack, "mKeyguardBottomPadding");
            content = declared(stack, "mIntrinsicContentHeight");
            ambientOf = declared(stack, "mAmbientState");
            updatePosition = stack.getDeclaredMethod("updateStackPosition", boolean.class);
            requestChildren = stack.getDeclaredMethod("requestChildrenUpdate");
            requestChildren.setAccessible(true);
            Method getStackY = ambient.getDeclaredMethod("getStackY");
            // The stack is paired with its ambient state where it sets the position.
            XposedBridge.hookMethod(updatePosition, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    pair((View) p.thisObject);
                }
            });
            XposedBridge.hookMethod(getStackY, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !(p.getResult() instanceof Float y)) return;
                    float shift = shift(p.thisObject, y);
                    if (shift > 0) p.setResult(y + shift);
                }
            });
            installed = true;
            ClockHooks.event("CLOCK_NOTIF_ANCHOR", "installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_NOTIF_ANCHOR", "unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    private static Field declared(Class<?> type, String name) throws NoSuchFieldException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void pair(View stack) {
        try {
            Object ambient = ambientOf.get(stack);
            if (ambient != null && !STACKS.containsKey(ambient)) STACKS.put(ambient, new WeakReference<>(stack));
            lastStack = new WeakReference<>(stack);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // No pairing: no shift (Samsung's position).
        }
    }

    private static float shift(Object ambient, float stackY) {
        int mode = mode();
        if (mode == SAMSUNG) return 0f;
        WeakReference<View> ref = STACKS.get(ambient);
        View stack = ref == null ? null : ref.get();
        if (stack == null) return 0f;
        try {
            if (!(Boolean) onKeyguard.invoke(ambient)) return 0f;
            if (stack.getResources().getConfiguration().orientation != Configuration.ORIENTATION_PORTRAIT) return 0f;
            float height = stack.getHeight(), bottom = bottomPad.getFloat(stack), used = content.getFloat(stack);
            float d = doze.getFloat(ambient), s = toShade.getFloat(ambient), q = qs.getFloat(ambient);
            float out = offset(mode, stackY, used, height, bottom, d, s, q);
            log(mode, stackY, used, height, bottom, d, s, q, out);
            return out;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0f;
        }
    }

    /** Geometry only, once per distinct resting layout (not per animation frame). */
    private static void log(int mode, float y, float used, float height, float bottom, float d, float s, float q,
            float out) {
        if (d != 0 || s != 0 || q != 0) return;
        String line = "mode=" + mode + " stackY=" + Math.round(y) + " content=" + Math.round(used) + " height="
                + Math.round(height) + " bottomPadding=" + Math.round(bottom) + " shift=" + Math.round(out);
        if (line.equals(lastLog)) return;
        lastLog = line;
        ClockHooks.trace("CLOCK_NOTIF_ANCHOR", "rest", line);
    }

    /** Configuration changed (main thread): the stack is placed again with the new mode. */
    static void configChanged() {
        if (!installed) return;
        View stack = lastStack.get();
        if (stack == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                updatePosition.invoke(stack, false);
                requestChildren.invoke(stack);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // The next layout pass places it.
            }
        });
    }

    private NotificationAnchor() {}
}
