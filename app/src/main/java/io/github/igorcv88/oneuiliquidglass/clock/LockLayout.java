package io.github.igorcv88.oneuiliquidglass.clock;

import android.view.View;
import android.widget.ImageView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * R19 lock-screen layout controls (SystemUI process):
 * <ul>
 *   <li><b>Lock icon.</b> Samsung's padlock ({@code com.android.keyguard.SecLockIconView}, image
 *       {@code mSecLockIcon}) is made transparent with {@code setImageAlpha(0)}. The view itself
 *       stays visible, sized and focusable, so the accessibility tap (NotificationPanelViewController
 *       finds {@code sec_lock_icon_view} when accessibility or trust is on), its content
 *       description, the face-scanning Lottie and the biometric error animation keep working.</li>
 *   <li><b>Clock top.</b> {@code SecKeyguardClockPositionAlgorithm.getTopMargin()} (AOD plugin,
 *       read in AOD 8.9.67.3) gives the clock's top. {@code getLockClockPositionY} then clamps it to
 *       the status bar height (which covers the cutout). The result is moved toward a limit by the
 *       owner's fraction. The limit is the status bar with the icon hidden (its reserved band is
 *       freed), or just below the visible icon.</li>
 * </ul>
 * Main thread for views; the position hook runs where Samsung calls it.
 */
public final class LockLayout {
    private static WeakReference<View> icon = new WeakReference<>(null);
    private static Field image;
    private static Field statusBar;
    private static boolean iconInstalled, positionInstalled;
    private static volatile String lastLog;
    /** Samsung's movable-area top (aod.fa6 argument), status bar and padlock bottom, last seen. */
    private static volatile int movableTop = -1, lastStatusBar = -1, lastIconBottom = -1;

    /** SystemUI's own classes (the padlock). */
    public static synchronized void install(ClassLoader systemUi) {
        if (iconInstalled) return;
        iconInstalled = true;
        try {
            Class<?> view = Class.forName("com.android.keyguard.SecLockIconView", false, systemUi);
            image = view.getDeclaredField("mSecLockIcon");
            image.setAccessible(true);
            XC_MethodHook hook = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    icon = new WeakReference<>((View) p.thisObject);
                    applyIcon();
                }
            };
            XposedBridge.hookMethod(view.getDeclaredMethod("onFinishInflate"), hook);
            XposedBridge.hookMethod(view.getDeclaredMethod("setVisibility", int.class), hook);
            ClockHooks.event("CLOCK_LOCK_ICON", "installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_LOCK_ICON", "unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    /** AOD plugin's position algorithm (the clock's top). */
    static synchronized void installPosition(ClassLoader aod) {
        if (positionInstalled) return;
        positionInstalled = true;
        try {
            Class<?> algorithm = Class.forName("com.samsung.android.app.facewidget.SecKeyguardClockPositionAlgorithm",
                    false, aod);
            statusBar = algorithm.getDeclaredField("mStatusBarHeight");
            statusBar.setAccessible(true);
            Method top = ClockContract.method(algorithm, "getTopMargin", int.class);
            XposedBridge.hookMethod(top, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !(p.getResult() instanceof Integer samsung)) return;
                    try {
                        int bar = statusBar.getInt(p.thisObject);
                        int icon = iconBottom();
                        boolean first = lastStatusBar < 0;
                        lastStatusBar = bar;
                        lastIconBottom = icon;
                        int area = movableTop, moved, composition = -1;
                        if (area > 0) {
                            // R20: the composition's top is fixed by the movable area; the clock grown by
                            // the lift already reaches it (Samsung anchors the bottom), so it is placed
                            // there, never lifted a second time.
                            int lift = lift(area, bar, icon, iconHidden(), fraction());
                            composition = lift > 0 ? area - lift : -1;
                            // Heights solved before this first call had no lift: measured again once.
                            if (first && lift > 0 && ClockHooks.enabled(
                                    io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH)) {
                                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> StretchExclusion.remeasure("composition=first"));
                            }
                            moved = lift > 0 ? place(samsung, composition) : samsung;
                        } else {
                            moved = top(samsung, bar, icon, iconHidden(), fraction());
                        }
                        if (moved != samsung) p.setResult(moved);
                        log("samsung=" + samsung + " statusBar=" + bar + " icon=" + (iconHidden() ? "hidden" : icon)
                                + " fraction=" + fraction() + " movableTop=" + area + " composition=" + composition
                                + " top=" + moved);
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Samsung's top.
                    }
                }
            });
            ClockHooks.event("CLOCK_POSITION", "installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_POSITION", "unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    /**
     * The clock's top moved toward its upper limit by {@code fraction} (0 = Samsung's).
     * @param iconBottom screen bottom of the visible padlock, or -1 when unknown
     */
    static int top(int samsung, int statusBar, int iconBottom, boolean iconHidden, float fraction) {
        float f = Math.max(0f, Math.min(1f, Float.isNaN(fraction) ? 0f : fraction));
        if (f == 0f || samsung <= 0) return samsung;
        int limit;
        if (iconHidden) limit = Math.max(0, statusBar);
        else if (iconBottom > 0) limit = Math.max(statusBar, iconBottom);
        else return samsung; // a visible icon of unknown extent: never moved onto it
        if (limit >= samsung) return samsung;
        return samsung - Math.round(f * (samsung - limit));
    }

    /**
     * R20: the top of the chosen composition: the movable area's top (Samsung's highest clock top)
     * moved toward the limit by {@code fraction}. The movable area does not move with the clock, so
     * this does not feed back into itself.
     */
    static int composition(int movableTop, int statusBar, int iconBottom, boolean iconHidden, float fraction) {
        return top(movableTop, statusBar, iconBottom, iconHidden, fraction);
    }

    /** Height freed above the movable area for the clock, in px (0 when none or unknown). */
    static int lift(int movableTop, int statusBar, int iconBottom, boolean iconHidden, float fraction) {
        if (movableTop <= 0) return 0;
        return Math.max(0, movableTop - composition(movableTop, statusBar, iconBottom, iconHidden, fraction));
    }

    /** The lift with the last values Samsung gave (solver thread): 0 before the position hook ran. */
    static int lift(int movableTop) {
        movableTop(movableTop);
        int bar = lastStatusBar;
        if (bar < 0) return 0;
        return lift(movableTop, bar, lastIconBottom, iconHidden(), fraction());
    }

    static void movableTop(int top) {
        if (top > 0) movableTop = top;
    }

    /** Samsung's top for this height, moved up to the composition's top; never down. */
    static int place(int samsung, int composition) {
        if (composition <= 0 || samsung <= composition) return samsung;
        return composition;
    }

    /** What the lift depends on among the owner's settings. */
    static String compositionKey() {
        return (iconHidden() ? "hidden" : "icon") + "@" + Math.round(fraction() * 100);
    }

    static boolean iconHidden() {
        return ClockSettings.value(ClockSettings.LOCK_ICON_HIDDEN, ConfigClient::override) >= .5;
    }

    static float fraction() {
        return (float) (ClockSettings.value(ClockSettings.CLOCK_TOP, ConfigClient::override) / 100.0);
    }

    private static int iconBottom() {
        View v = icon.get();
        if (v == null || !v.isAttachedToWindow() || v.getHeight() == 0) return -1;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return at[1] + v.getHeight();
    }

    /** Configuration changed (main thread posted): the padlock follows at once. */
    public static void configChanged() {
        View v = icon.get();
        if (v != null) v.post(LockLayout::applyIcon);
    }

    private static void applyIcon() {
        View v = icon.get();
        if (v == null || image == null) return;
        try {
            if (!(image.get(v) instanceof ImageView img)) return;
            int alpha = iconHidden() ? 0 : 255;
            if (img.getImageAlpha() != alpha) {
                img.setImageAlpha(alpha);
                ClockHooks.event("CLOCK_LOCK_ICON", "alpha=" + alpha + " accessible=" + v.isImportantForAccessibility());
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Samsung's icon as it is.
        }
    }

    private static void log(String line) {
        if (line.equals(lastLog)) return;
        lastLog = line;
        ClockHooks.trace("CLOCK_POSITION", "top", line);
    }

    private LockLayout() {}
}
