package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.res.Configuration;
import android.graphics.Rect;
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
    private static final String PANEL = "com.android.systemui.shade.NotificationPanelViewController";
    private static final String WRAPPER = "com.android.systemui.facewidget.plugin.FaceWidgetPositionAlgorithmWrapper";
    /** computeMaxKeyguardNotifications(notifSpace, showShelf), as the binder's lambda (S938BXXUCDZIF). */
    private static final String CAPACITY = "com.android.systemui.statusbar.notification.stack.ui.viewbinder."
            + "SharedNotificationContainerBinder$$ExternalSyntheticLambda0";

    /** The face-widget plugin's own bottom margin (px), -1 unknown. Read where Samsung reads it. */
    private static volatile int pluginBottom = -1;
    /** Adaptativo: room offered to the cards at the next capacity computation; -1 = Samsung's. */
    private static volatile float capRoom = -1;
    private static volatile String headKey;
    private static volatile float headTop = Float.NaN, headBottom = Float.NaN;
    private static String lastPlanLog;
    /** Scene whose region is held for the rest of this wake (main thread). */
    private static String frozenScene;
    private static DepthSource.Mask frozenMask, headMask;
    private static float headHeight = -1;
    private static boolean refreshPosted;

    private static Handler mainHandler() {
        return new Handler(Looper.getMainLooper());
    }

    static boolean needsHead(String frozen, String scene, DepthSource.Mask previous, DepthSource.Mask current) {
        return frozen == null || !frozen.equals(scene) || previous != current;
    }

    /** A late current-scene subject is a real layout change, not a new optical preference. */
    static void subjectChanged() {
        if (!installed || mode() != ADAPTIVE) return;
        mainHandler().post(() -> {
            if (refreshPosted) return;
            refreshPosted = true;
            mainHandler().post(() -> {
                refreshPosted = false;
                View stack = lastStack.get();
                if (stack == null || !stack.isAttachedToWindow()) return;
                try {
                    Object ambient = ambientOf.get(stack);
                    if (ambient != null && Boolean.TRUE.equals(onKeyguard.invoke(ambient))
                            && doze.getFloat(ambient) == 0 && toShade.getFloat(ambient) == 0
                            && qs.getFloat(ambient) == 0) {
                        updatePosition.invoke(stack, false);
                        requestChildren.invoke(stack);
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // Native next layout still observes the new mask.
                }
            });
        });
    }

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
        if (mode != INFERIOR) return 0f;
        if (bottomPadding < 0 || contentHeight <= 0 || height <= 0) return 0f;
        float free = (height - bottomPadding) - (stackY + contentHeight);
        if (!(free > 0)) return 0f;
        return free * rest(dozeAmount, fractionToShade, qsFraction);
    }

    /**
     * How much of the offset applies: R21 eases the wake (Samsung's doze amount) with smoothstep,
     * so the descent starts and settles gently on Samsung's own animation (no animator added). The
     * shade and QS drags follow the finger linearly.
     */
    static float rest(float doze, float toShade, float qs) {
        float w = clamp(1 - doze);
        return w * w * (3 - 2 * w) * clamp(1 - toShade) * clamp(1 - qs);
    }

    private static float clamp(float v) {
        return Float.isNaN(v) ? 0f : Math.max(0f, Math.min(1f, v));
    }

    /** Mode from the saved value; unknown values are Samsung's. */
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
            installAdaptive(loader);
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
        if (mode != ADAPTIVE) capRoom = -1;
        if (mode == SAMSUNG) return 0f;
        WeakReference<View> ref = STACKS.get(ambient);
        View stack = ref == null ? null : ref.get();
        if (stack == null) return 0f;
        try {
            if (!(Boolean) onKeyguard.invoke(ambient)
                    || stack.getResources().getConfiguration().orientation != Configuration.ORIENTATION_PORTRAIT) {
                capRoom = -1;
                return 0f;
            }
            float height = stack.getHeight(), bottom = bottomPad.getFloat(stack), used = content.getFloat(stack);
            float d = doze.getFloat(ambient), s = toShade.getFloat(ambient), q = qs.getFloat(ambient);
            if (mode == ADAPTIVE) return adaptive(stack, stackY, used, height, bottom, d, s, q);
            float out = offset(mode, stackY, used, height, bottom, d, s, q);
            log(mode, stackY, used, height, bottom, d, s, q, out);
            return out;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0f;
        }
    }

    /**
     * Adaptativo: below the subject's head, down to the plugin's floor. The cards beyond the room go
     * to Samsung's overflow shelf at the next capacity computation. Never reached off keyguard.
     */
    private static float adaptive(View stack, float stackY, float used, float height, float bottomPadding, float d,
            float s, float q) {
        if (bottomPadding < 0) {
            capRoom = -1;
            return 0f;
        }
        // R19: one region per scene per wake. The scene is resolved here (its cached mask swapped in
        // synchronously), so a known photo is placed right on its first layout. A photo first seen
        // keeps the position of its first resting layout until the next wake: no correction jump.
        // Asleep (doze > 0) the next wake decides again. Never the previous scene's region.
        if (d > 0) frozenScene = null;
        String scene = WallpaperScene.token(stack.getContext());
        boolean resting = d == 0 && s == 0 && q == 0;
        DepthSource.Mask subject = DepthSource.currentSubject();
        if (subject != null && !scene.equals(subject.scene())) subject = null;
        if (needsHead(frozenScene, scene, frozenMask, subject)) {
            head(height, scene);
            if (resting) {
                frozenScene = scene;
                frozenMask = subject;
                ClockHooks.trace("CLOCK_NOTIF_ANCHOR", "frozen", "scene=" + scene + " clear=" + Math.round(headBottom)
                        + " mask=" + (Float.isNaN(headBottom) ? "none" : "scene"));
            }
        }
        int plugin = pluginBottom;
        float floor = height - (plugin >= 0 ? plugin : bottomPadding);
        float need = need(stack);
        NotificationPlacement.Plan plan = NotificationPlacement.plan(stackY, used, height, floor, headTop, headBottom, need);
        float rest = rest(d, s, q);
        capRoom = plan.room();
        float out = plan.shift() * rest;
        if (d == 0 && s == 0 && q == 0) {
            String line = "mode=2 plan=" + plan.why() + " stackY=" + Math.round(stackY) + " content=" + Math.round(used)
                    + " height=" + Math.round(height) + " floor=" + Math.round(floor) + " plugin=" + plugin
                    + " bottomPadding=" + Math.round(bottomPadding) + " head=" + Math.round(headTop) + ".."
                    + Math.round(headBottom) + " shift=" + Math.round(out) + " room=" + Math.round(plan.room());
            if (!line.equals(lastPlanLog)) {
                lastPlanLog = line;
                ClockHooks.trace("CLOCK_NOTIF_ANCHOR", "rest", line);
                auditRest(stack, scene, subject);
            }
        }
        return out;
    }

    /**
     * R20: the least room the cards need: the first notification at its full laid-out height, the
     * overflow shelf, and the divider gap before each (SystemUI's notification_divider_height, the
     * value NotificationStackSizeCalculator uses). NaN when no row is laid out yet.
     */
    static float need(View stack) {
        if (!(stack instanceof android.view.ViewGroup group)) return Float.NaN;
        float card = Float.NaN, shelf = 0;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            String name = c.getClass().getName();
            if (Float.isNaN(card) && c.getVisibility() != View.GONE && name.endsWith("ExpandableNotificationRow")) {
                card = intrinsic(c);
            } else if (name.endsWith("NotificationShelf")) {
                shelf = intrinsic(c);
            }
        }
        if (!(card > 0)) return Float.NaN;
        android.content.res.Resources res = stack.getResources();
        int id = res.getIdentifier("notification_divider_height", "dimen", "com.android.systemui");
        float gap = id == 0 ? 0 : res.getDimensionPixelSize(id);
        return needOf(card, shelf, gap);
    }

    static float needOf(float card, float shelf, float gap) {
        return card + Math.max(0, shelf) + 2 * Math.max(0, gap);
    }

    private static float intrinsic(View v) {
        try {
            Object h = v.getClass().getMethod("getIntrinsicHeight").invoke(v);
            if (h instanceof Number n && n.floatValue() > 0) return n.floatValue();
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Not an ExpandableView: its laid-out height.
        }
        return v.getHeight();
    }

    /** Region of the current scene's subject mask (display px), cached per mask; none for another scene's mask. */
    private static void head(float height, String scene) {
        DepthSource.Mask mask = DepthSource.currentSubject();
        if (mask != null && !java.util.Objects.equals(scene, mask.scene())) mask = null;
        String key = mask == null ? null : mask.identity() + "|" + mask.bounds().toShortString();
        if (java.util.Objects.equals(key, headKey) && mask == headMask && height == headHeight) return;
        headKey = key;
        headMask = mask;
        headHeight = height;
        if (mask == null || mask.subject() == null || mask.bounds().isEmpty()) {
            headTop = Float.NaN;
            headBottom = Float.NaN;
            return;
        }
        Rect b = mask.bounds();
        SubjectRegion.Result result = SubjectRegion.of(DepthSource.semantics(mask.identity()),
                new int[] {b.left, b.top, b.right, b.bottom}, height);
        boolean used = result.confidence() >= SubjectRegion.MIN_CONFIDENCE && result.region().valid();
        NotificationPlacement.Region region = used ? result.region() : NotificationPlacement.NONE;
        headTop = region.top();
        headBottom = region.bottom();
        ClockHooks.trace("CLOCK_NOTIF_ANCHOR", "head", "kind=" + result.kind() + " confidence=" + result.confidence()
                + " used=" + used + " why=" + result.why() + " subject=" + b.toShortString() + " top="
                + Math.round(region.top()) + " chin=" + Math.round(region.chin()) + " collar="
                + Math.round(region.collar()) + " clear=" + Math.round(region.bottom()) + " scene=" + mask.scene());
    }

    private static void auditRest(View stack, String scene, DepthSource.Mask subject) {
        mainHandler().postDelayed(() -> {
            if (subject == null || subject != DepthSource.currentSubject()
                    || !scene.equals(WallpaperScene.last()) || !(stack instanceof android.view.ViewGroup group)) return;
            try {
                Object ambient = ambientOf.get(stack);
                if (ambient == null || !Boolean.TRUE.equals(onKeyguard.invoke(ambient))
                        || doze.getFloat(ambient) != 0 || toShade.getFloat(ambient) != 0 || qs.getFloat(ambient) != 0) return;
                float first = Float.POSITIVE_INFINITY;
                int[] at = new int[2];
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (!child.isShown() || child.getAlpha() <= 0 || child.getHeight() <= 0
                            || !child.getClass().getName().endsWith("ExpandableNotificationRow")) continue;
                    child.getLocationOnScreen(at);
                    first = Math.min(first, at[1]);
                }
                if (Float.isFinite(first))
                    ClockHooks.trace("CLOCK_NOTIF_ANCHOR", "actual", "scene=" + scene + " firstTop=" + Math.round(first)
                            + " clear=" + Math.round(headBottom) + " overlap=" + Math.max(0, Math.round(headBottom - first)));
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // Read-only diagnostic.
            }
        }, 400L);
    }

    /**
     * Adaptativo hooks:
     * - the plugin's bottom margin, read after Samsung's own padding update;
     * - the keyguard capacity: notifSpace is capped to the room below the head, so Samsung's
     *   overflow shelf takes the rest.
     * Each is optional. Missing, the stack only moves.
     */
    private static void installAdaptive(ClassLoader loader) {
        try {
            Class<?> panel = Class.forName(PANEL, false, loader);
            Field algorithm = declared(panel, "mClockPositionAlgorithm");
            Class<?> wrapper = Class.forName(WRAPPER, false, loader);
            Field plugin = declared(wrapper, "mPositionAlgorithm");
            Method update = panel.getDeclaredMethod("requestScrollerTopPaddingUpdate");
            XposedBridge.hookMethod(update, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object a = algorithm.get(p.thisObject);
                        Object pa = wrapper.isInstance(a) ? plugin.get(a) : null;
                        pluginBottom = pa == null ? -1
                                : ((Number) pa.getClass().getMethod("getBottomMarginY").invoke(pa)).intValue();
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        pluginBottom = -1;
                    }
                }
            });
            ClockHooks.event("CLOCK_NOTIF_ANCHOR", "floor installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_NOTIF_ANCHOR", "floor unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
        try {
            Class<?> capacity = Class.forName(CAPACITY, false, loader);
            Method invoke = capacity.getDeclaredMethod("invoke", Object.class, Object.class);
            XposedBridge.hookMethod(invoke, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    float room = capRoom;
                    if (room < 0 || mode() != ADAPTIVE || !(p.args[0] instanceof Float space)) return;
                    if (space > room) {
                        p.args[0] = room;
                        ClockHooks.trace("CLOCK_NOTIF_ANCHOR", "capacity", "notifSpace=" + Math.round(space) + " room="
                                + Math.round(room));
                    }
                }
            });
            ClockHooks.event("CLOCK_NOTIF_ANCHOR", "capacity installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_NOTIF_ANCHOR", "capacity unavailable " + e.getClass().getSimpleName() + ":"
                    + e.getMessage());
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
