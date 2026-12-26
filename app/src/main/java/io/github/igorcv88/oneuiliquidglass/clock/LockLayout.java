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
    private static WeakReference<android.graphics.drawable.RippleDrawable> iconRipple = new WeakReference<>(null);
    private static boolean rippleHidden;
    private static Field statusBar;
    private static boolean iconInstalled;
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
                    View v = (View) p.thisObject;
                    icon = new WeakReference<>(v);
                    if (!AUDIT_LISTENERS.containsKey(v)) {
                        AUDIT_LISTENERS.put(v, Boolean.TRUE);
                        v.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> auditIcon(view));
                    }
                    applyIcon();
                }
            };
            XposedBridge.hookMethod(view.getDeclaredMethod("onFinishInflate"), hook);
            XposedBridge.hookMethod(view.getDeclaredMethod("setVisibility", int.class), hook);
            XposedBridge.hookMethod(android.graphics.drawable.RippleDrawable.class.getMethod(
                    "draw", android.graphics.Canvas.class), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (rippleHidden && p.thisObject == iconRipple.get()) p.setResult(null);
                }
            });
            XposedBridge.hookMethod(View.class.getMethod("setBackgroundDrawable", android.graphics.drawable.Drawable.class),
                    new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                    View parent = icon.get();
                    if (parent != null && ((View) p.thisObject).getParent() == parent
                            && image.get(parent) == p.thisObject) {
                        applyIcon();
                    }
                }
            });
            ClockHooks.event("CLOCK_LOCK_ICON", "installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_LOCK_ICON", "unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
        }
    }

    private static ClassLoader positionLoader;
    private static final java.util.List<ClockHooks.HookHandle> POSITION_HOOKS = new java.util.ArrayList<>();

    /** AOD plugin's position algorithm (the clock's top). */
    static synchronized String installPosition(ClassLoader aod, ClockContract.AodVersionProfile profile) {
        if (aod == null || profile == null) return "fallback:nullLoader";
        if (positionLoader == aod && !POSITION_HOOKS.isEmpty()) return "ok";
        disposePosition(positionLoader);
        String step = profile.positionAlgorithmClass();
        java.util.List<ClockHooks.HookHandle> acquired = new java.util.ArrayList<>();
        try {
            Class<?> algorithm = ClockContract.owned(aod, profile.positionAlgorithmClass());
            step = profile.positionAlgorithmClass() + "#mStatusBarHeight:int";
            Field barField = ClockContract.field(algorithm, "mStatusBarHeight", int.class);
            step = profile.positionAlgorithmClass() + "#getTopMargin";
            Method top = ClockContract.method(algorithm, "getTopMargin", int.class);
            step = "hook:getTopMargin";
            acquired.add(ClockHooks.hookMethod(top, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.loaderActive(aod) || p.hasThrowable() || !(p.getResult() instanceof Integer samsung)) return;
                    try {
                        int bar = barField.getInt(p.thisObject);
                        int icon = iconBottom();
                        boolean first = lastStatusBar < 0;
                        lastStatusBar = bar;
                        lastIconBottom = icon;
                        int area = movableTop, moved, composition = -1;
                        int lifted = areaTop;
                        if (lifted > 0) {
                            // R21: Samsung's area already starts at the composition's top (gs0 hook):
                            // the clock is placed there, never lifted again.
                            composition = lifted;
                            moved = place(samsung, composition);
                        } else if (area > 0) {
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
                        // R22: the persisted stretch counts as applied once the clock is drawn at its top.
                        StretchSave.Stage before = StretchSave.LEDGER.stage();
                        StretchSave.Stage stage = StretchSave.LEDGER.drawn(moved);
                        if (stage == StretchSave.Stage.APPLIED && before != stage)
                            ClockHooks.event("CLOCK_STRETCH_SAVE", "applied top=" + moved + " " + StretchSave.LEDGER.describe());
                        log("samsung=" + samsung + " statusBar=" + bar + " icon=" + (iconHidden() ? "hidden" : icon)
                                + " fraction=" + fraction() + " movableTop=" + area + " composition=" + composition
                                + " top=" + moved + " stretch{" + StretchSave.LEDGER.describe() + "}");
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Samsung's top.
                    }
                }
            }));
            statusBar = barField;
            positionLoader = aod;
            POSITION_HOOKS.addAll(acquired);
            ClockHooks.event("CLOCK_POSITION", "installed");
            boolean areaOk = installArea(aod, profile);
            return areaOk ? "ok" : "partial:noArea";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            for (ClockHooks.HookHandle h : acquired) {
                try {
                    h.unhook();
                } catch (RuntimeException ignored) {
                }
            }
            ClockHooks.event("CLOCK_POSITION", "unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
            return "fallback:" + step;
        }
    }

    static synchronized void disposePosition(ClassLoader aod) {
        if (aod == null || positionLoader != aod) return;
        for (ClockHooks.HookHandle h : POSITION_HOOKS) {
            try {
                h.unhook();
            } catch (RuntimeException ignored) {
            }
        }
        POSITION_HOOKS.clear();
        positionLoader = null;
        statusBar = null;
        resetArea();
    }

    /**
     * R21: aod.gs0.b(Integer clockType, Rect expected, SizeF size, String caller), Samsung's one
     * resolver of the clock's movable area (position item J.e, the stretch manager's check, the
     * bottom-ratio placement). Its result starts at the composition's top. Lock screen only: the
     * editor never installs the position hooks.
     */
    private static boolean installArea(ClassLoader aod, ClockContract.AodVersionProfile profile) {
        try {
            Class<?> resolver = ClockContract.owned(aod, profile.movableResolverClass());
            Method b = ClockContract.method(resolver, "b", android.graphics.Rect.class, Integer.class,
                    android.graphics.Rect.class, android.util.SizeF.class, String.class);
            POSITION_HOOKS.add(ClockHooks.hookMethod(b, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.loaderActive(aod) || p.hasThrowable() || !(p.getResult() instanceof android.graphics.Rect samsung)) return;
                    try {
                        android.graphics.Rect out = area(samsung);
                        if (out != samsung) {
                            p.setResult(out);
                            log("area samsung=" + samsung.toShortString() + " area=" + out.toShortString()
                                    + " caller=" + p.args[3]);
                        }
                    } catch (RuntimeException ignored) {
                        // Samsung's area.
                    }
                }
            }));
            ClockHooks.event("CLOCK_POSITION", "area installed");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_POSITION", "area unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
            return false;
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

    /** R21: Samsung's movable top and the top this module gave the area (-1: not lifted). */
    private static volatile int samsungTop = -1, areaTop = -1;

    /**
     * R21: Samsung's movable area (aod.gs0, ClockMovableAreaResolver) with its top at the
     * composition's top: a new Rect, Samsung's own never changed. An area this module already
     * lifted (Samsung keeps and passes it back) is returned as it is, never lifted twice.
     */
    static android.graphics.Rect area(android.graphics.Rect samsung) {
        if (samsung == null) return null;
        int bar = lastStatusBar >= 0 ? lastStatusBar : systemStatusBar();
        if (bar < 0) return samsung;
        // A position item may retain the lifted rectangle across configuration changes. Rebase
        // from its native top, not the previous fraction's top; the bottom never changes.
        android.graphics.Rect base = samsung.top == areaTop && samsungTop > areaTop
                ? new android.graphics.Rect(samsung.left, samsungTop, samsung.right, samsung.bottom) : samsung;
        int wanted = lift(base.top, bar, lastIconBottom, iconHidden(), fraction());
        if (base != samsung && wanted == samsungTop - areaTop) return samsung;
        if (base != samsung) resetArea();
        return area(base, wanted);
    }

    static android.graphics.Rect area(android.graphics.Rect samsung, int lift) {
        if (samsung.top == areaTop && samsungTop > areaTop) return samsung;
        if (lift <= 0) {
            samsungTop = -1;
            areaTop = -1;
            return samsung;
        }
        samsungTop = samsung.top;
        areaTop = samsung.top - lift;
        return new android.graphics.Rect(samsung.left, areaTop, samsung.right, samsung.bottom);
    }

    /** Height freed above Samsung's top when {@code movableTop} is the lifted area's top, else 0. */
    static int freed(int movableTop) {
        int s = samsungTop, a = areaTop;
        return a > 0 && movableTop == a && s > a ? s - a : 0;
    }

    static int areaTop() {
        return areaTop;
    }

    static void resetArea() {
        samsungTop = -1;
        areaTop = -1;
    }

    private static int systemStatusBar() {
        try {
            android.content.res.Resources r = android.content.res.Resources.getSystem();
            int id = r.getIdentifier("status_bar_height", "dimen", "android");
            return id == 0 ? -1 : r.getDimensionPixelSize(id);
        } catch (RuntimeException e) {
            return -1;
        }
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
            boolean hidden = iconHidden();
            var background = img.getBackground();
            var ripple = background instanceof android.graphics.drawable.RippleDrawable r ? r : null;
            if (ripple != iconRipple.get() || hidden != rippleHidden) {
                iconRipple = new WeakReference<>(ripple);
                rippleHidden = hidden;
                if (background != null) img.invalidateDrawable(background);
                img.invalidate();
                ClockHooks.event("CLOCK_LOCK_ICON_BACKGROUND", "background=" + drawableInfo(background)
                        + " suppressDraw=" + (hidden && ripple != null));
            }
            int alpha = hidden ? 0 : 255;
            if (img.getImageAlpha() != alpha) {
                img.setImageAlpha(alpha);
                ClockHooks.event("CLOCK_LOCK_ICON", "alpha=" + alpha + " accessible=" + v.isImportantForAccessibility());
            }
            auditIcon(v);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Samsung's icon as it is.
        }
    }

    // R24: a solver rectangle is not a painted date or a lock icon. Record the actual
    // attached views on layout/config changes only. No text, descriptions, pixels, or mutations.
    private static final java.util.Map<View, Boolean> AUDIT_LISTENERS = new java.util.WeakHashMap<>();
    private static final java.util.Map<View, String> AUDIT_LAST = new java.util.WeakHashMap<>();
    private static final java.util.Map<View, Long> AUDIT_TIMES = new java.util.WeakHashMap<>();

    private static boolean auditDue(View v) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return false;
        long now = android.os.SystemClock.uptimeMillis();
        Long last = AUDIT_TIMES.get(v);
        if (last != null && now - last < 250L) return false;
        AUDIT_TIMES.put(v, now);
        return true;
    }

    private static void auditIcon(View v) {
        if (v == null || v != icon.get() || !v.isAttachedToWindow() || v.getHeight() <= 0 || !auditDue(v)) return;
        try {
            StringBuilder s = new StringBuilder("hidden=").append(iconHidden())
                    .append(" fraction=").append(fraction()).append(" bar=").append(lastStatusBar)
                    .append(" areaTop=").append(areaTop);
            int[] remaining = {12};
            auditTree(v, s, 0, remaining);
            View current = v;
            for (int i = 0; i < 2 && current.getParent() instanceof View parent; i++) {
                s.append(" parent").append(i).append('=').append(viewInfo(parent));
                current = parent;
            }
            auditLog(v, "icon", s.toString());
        } catch (RuntimeException ignored) {
            // A diagnostic must not affect the keyguard.
        }
    }

    private static void auditTree(View v, StringBuilder s, int depth, int[] remaining) {
        if (remaining[0]-- <= 0) return;
        s.append(" child").append(depth).append('=').append(viewInfo(v));
        if (v instanceof android.view.ViewGroup group && depth < 3) {
            for (int i = 0; i < group.getChildCount() && remaining[0] > 0; i++)
                auditTree(group.getChildAt(i), s, depth + 1, remaining);
        }
    }

    private static String viewInfo(View v) {
        String id = "none";
        if (v.getId() != View.NO_ID) {
            try { id = v.getResources().getResourceEntryName(v.getId()); }
            catch (android.content.res.Resources.NotFoundException ignored) { id = Integer.toHexString(v.getId()); }
        }
        android.graphics.RectF r = new android.graphics.RectF(0, 0, v.getWidth(), v.getHeight());
        String out = v.getClass().getName() + "/" + id + "@" + screenRect(v, r)
                + ":vis=" + v.getVisibility() + ":alpha=" + v.getAlpha()
                + ":padding=" + v.getPaddingLeft() + "," + v.getPaddingTop() + "," + v.getPaddingRight() + "," + v.getPaddingBottom()
                + ":bg=" + drawableInfo(v.getBackground()) + ":fg=" + drawableInfo(v.getForeground());
        if (v instanceof ImageView img)
            out += ":imageAlpha=" + img.getImageAlpha() + ":image=" + drawableInfo(img.getDrawable());
        if (v instanceof android.view.ViewGroup group)
            out += ":clip=" + group.getClipChildren() + "/" + group.getClipToPadding();
        return out;
    }

    private static String drawableInfo(android.graphics.drawable.Drawable d) {
        if (d == null) return "none";
        return d.getClass().getName() + "/" + d.getAlpha() + "/" + d.isStateful() + "/" + d.getBounds().toShortString();
    }

    private static String screenRect(View v, android.graphics.RectF rect) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        v.transformMatrixToGlobal(m);
        float[] origin = {0f, 0f};
        m.mapPoints(origin);
        m.mapRect(rect);
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        rect.offset(at[0] - origin[0], at[1] - origin[1]);
        return rect.toShortString();
    }

    static void auditDate(android.widget.TextView v, View owner) {
        if (v == null || owner == null || !v.isAttachedToWindow() || v.getHeight() <= 0 || !auditDue(v)) return;
        try {
            StringBuilder s = new StringBuilder("hidden=").append(iconHidden())
                    .append(" fraction=").append(fraction()).append(" bar=").append(lastStatusBar)
                    .append(" areaTop=").append(areaTop).append(" date=").append(viewInfo(v))
                    .append(" owner=").append(viewInfo(owner))
                    .append(" textPx=").append(v.getTextSize()).append(" fontPad=").append(v.getIncludeFontPadding())
                    .append(" scale=").append(v.getScaleX()).append(',').append(v.getScaleY());
            android.text.Layout l = v.getLayout();
            if (l != null && l.getLineCount() > 0) {
                float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
                for (int i = 0; i < l.getLineCount(); i++) {
                    left = Math.min(left, l.getLineLeft(i));
                    right = Math.max(right, l.getLineRight(i));
                }
                int x = v.getCompoundPaddingLeft() - v.getScrollX();
                int y = v.getTotalPaddingTop() - v.getScrollY();
                android.graphics.RectF box = new android.graphics.RectF(x + left, y + l.getLineTop(0),
                        x + right, y + l.getLineBottom(l.getLineCount() - 1));
                s.append(" lineBox=").append(screenRect(v, box));
            }
            auditLog(v, "date", s.toString());
        } catch (RuntimeException ignored) {
            // Never block the native layout for a diagnostic.
        }
    }

    private static void auditLog(View v, String kind, String line) {
        if (line.equals(AUDIT_LAST.get(v))) return;
        AUDIT_LAST.put(v, line);
        // Keep each Android log entry within the platform's payload limit.
        final int chunk = 2600;
        for (int i = 0; i < line.length(); i += chunk)
            ClockHooks.trace("CLOCK_LOCK_LAYOUT_AUDIT", kind + " part=" + (i / chunk + 1),
                    line.substring(i, Math.min(i + chunk, line.length())));
    }

    /**
     * Visual anchoring (lock screen only). The native movable area is already lifted; the
     * rendered date/time still have internal margins. Translate the owner as a unit instead of
     * writing a text size, stretching individual views or moving the native movable area again.
     * This keeps all of its child transforms, the date gap, and the clock's bottom at or above
     * the original bottom. The normal pre-draw shader/depth transform tracking follows it.
     */
    private record Visual(float nativeY, float appliedY, float shift) {}
    private static final java.util.Map<View, Visual> VISUAL = new java.util.WeakHashMap<>();

    static float visualShift(float nativeTop, float topLimit, float freed, float parentScale) {
        if (!Float.isFinite(nativeTop) || !Float.isFinite(topLimit) || !Float.isFinite(freed)
                || !Float.isFinite(parentScale) || parentScale <= 0f || freed <= 0f) return 0f;
        return -Math.max(0f, Math.min(freed, nativeTop - topLimit)) / parentScale;
    }

    static void alignVisual(View owner, android.graphics.RectF box) {
        if (owner == null || box == null || box.isEmpty()) return;
        int a = areaTop, nativeTop = samsungTop, bar = lastStatusBar;
        if (!iconHidden() || fraction() <= 0f || a <= 0 || bar <= 0 || nativeTop <= a) {
            restoreVisual(owner);
            return;
        }
        if (!(owner.getParent() instanceof View parent)) { restoreVisual(owner); return; }
        android.graphics.Matrix m = new android.graphics.Matrix();
        parent.transformMatrixToGlobal(m);
        float[] vector = {0f, 1f};
        m.mapVectors(vector);
        if (!Float.isFinite(vector[1]) || vector[1] <= 0f || Math.abs(vector[0]) > .01f) {
            restoreVisual(owner);
            return;
        }
        Visual old = VISUAL.get(owner);
        float now = owner.getTranslationY();
        boolean ours = old != null && Math.abs(now - old.appliedY()) < .01f;
        float base = ours ? old.nativeY() : now;
        float previous = ours ? old.shift() : 0f;
        float top = box.top - previous * vector[1];
        float margin = 2f * owner.getResources().getDisplayMetrics().density;
        float limit = Math.max(bar, a) + margin;
        float shift = visualShift(top, limit, nativeTop - a, vector[1]);
        // Avoid oscillating around fractional pixels and leave native writes alone when unchanged.
        if (ours && Math.abs(shift - previous) < .5f && previous >= shift) return;
        if (Math.abs(shift) < .5f) { restoreVisual(owner); return; }
        float applied = base + shift;
        owner.setTranslationY(applied);
        VISUAL.put(owner, new Visual(base, applied, shift));
        if (!ours || Math.abs(previous - shift) >= 2f)
            ClockHooks.trace("CLOCK_VISUAL_COMPOSITION", "top=" + Math.round(top),
                    "target=" + Math.round(limit) + " shift=" + shift
                            + " bounds=" + box.toShortString() + " bottomAfter="
                            + Math.round(box.bottom + (shift - previous) * vector[1]));
    }

    static void restoreVisual(View owner) {
        Visual old = VISUAL.remove(owner);
        if (old != null && Math.abs(owner.getTranslationY() - old.appliedY()) < .01f)
            owner.setTranslationY(old.nativeY());
    }

    static void restoreVisualExcept(java.util.Set<View> kept) {
        for (View owner : new java.util.ArrayList<>(VISUAL.keySet()))
            if (owner != null && !kept.contains(owner)) restoreVisual(owner);
    }

    /** Line box in the date's own coordinates, including its actual layout/padding. */
    static android.graphics.RectF dateLineBox(android.widget.TextView v) {
        android.text.Layout l = v.getLayout();
        if (l == null || l.getLineCount() == 0) return null;
        float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
        for (int i = 0; i < l.getLineCount(); i++) {
            left = Math.min(left, l.getLineLeft(i));
            right = Math.max(right, l.getLineRight(i));
        }
        int x = v.getCompoundPaddingLeft() - v.getScrollX();
        int y = v.getTotalPaddingTop() - v.getScrollY();
        return new android.graphics.RectF(x + left, y + l.getLineTop(0),
                x + right, y + l.getLineBottom(l.getLineCount() - 1));
    }

    private static void log(String line) {
        if (line.equals(lastLog)) return;
        lastLog = line;
        ClockHooks.trace("CLOCK_POSITION", "top", line);
    }

    private LockLayout() {}
}
