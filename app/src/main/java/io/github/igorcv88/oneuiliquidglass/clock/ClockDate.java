package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Typeface;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;

/**
 * Date line of the lock clock (AOD {@code common_date}, and {@code common_local_date} for an
 * alternate calendar) in the Apple style: Roboto variable at the owner's weight, the owner's size
 * and gap, and its own translucency.
 *
 * <p>R20 contract. The R19 device logs had 669 {@code CLOCK_DATE applied} lines and, in R3, a date
 * shrinking 29, 22, 14, 11, 7, 5, 3 px across wakes. Samsung re-derives the date's size from the
 * view itself ({@code AbsClockView.o0} caches {@code getBaseTextSize()/scale}, {@code p0} fits from
 * {@code getTextSize()}; AOD 2026-12 decompile), so a size the module had set came back as a
 * "Samsung" size and received the factor again. And the style was re-applied while the figures
 * drew, after Samsung's palette wrote the colour ({@code x0 -> ly0.Q -> setTextColor}): frames
 * alternated between the two.
 *
 * <ul>
 *   <li>Native values are what Samsung asks for. Colour and typeface are intercepted at
 *       {@code TextView.setTextColor(int)} / {@code setTypeface(Typeface)} (every Samsung write
 *       reaches them, NonePaddingTextView's overrides included): the argument is recorded as
 *       native and the treated value is what the view receives. The view never shows an
 *       untreated value and the module never reads its own result back as Samsung's.</li>
 *   <li>Size is a scale transform (Samsung never scales the date view; it only writes text size),
 *       so Samsung's text size, measurement and fit stay exactly Samsung's.</li>
 *   <li>The gap is a translation over the translation Samsung had (Samsung does not translate the
 *       date view either).</li>
 *   <li>Views are styled when the clock is inflated ({@link #inflated}), before their first frame.
 *       The per-draw call only checks the style is unchanged: no property write.</li>
 * </ul>
 * Main thread only.
 */
final class ClockDate {
    static final String[] IDS = {"common_date", "common_local_date"};
    static final int WEIGHT = 600;
    static final float GLASS_ALPHA = .85f;

    /** Owner controls: size (fraction of Samsung's), weight (wght), gap (px, away from the figures), translucency. */
    record Style(float size, int weight, float gap, boolean glass) {
        static Style of(boolean glass) {
            return new Style(1f, WEIGHT, 0f, glass);
        }

        private static Style cached;
        private static long cachedRevision = -1;

        /** Read once per config revision, not per draw. */
        static Style current() {
            long revision = ConfigClient.revision();
            Style s = cached;
            if (s != null && revision == cachedRevision) return s;
            java.util.function.Function<String, String> c = ConfigClient::override;
            float density = android.content.res.Resources.getSystem().getDisplayMetrics().density;
            s = new Style((float) (ClockSettings.value(ClockSettings.DATE_SIZE, c) / 100.0),
                    (int) Math.round(ClockSettings.value(ClockSettings.DATE_WEIGHT, c)),
                    (float) ClockSettings.value(ClockSettings.DATE_GAP, c) * density,
                    ClockSettings.value(ClockSettings.DATE_GLASS, c) >= .5);
            cached = s;
            cachedRevision = revision;
            return s;
        }

        /** Text opacity: 85 % at semibold and heavier, up to 95 % for thin weights (they lose contrast first). */
        float alpha() {
            if (!glass) return 1f;
            return Math.max(GLASS_ALPHA, Math.min(.95f, GLASS_ALPHA + (WEIGHT - weight) / 300f * .07f));
        }
    }

    /** Samsung's values for one date view, and the style the module shows over them. */
    private static final class Native {
        int color;
        Typeface face;
        float scaleX, scaleY, translation;
        /** What the module last wrote to the transform (to tell another writer from the module). */
        float shownScaleX, shownScaleY, shownTranslation;
        int shownColor;
        int direction = -1;
        Style style;
        View.OnLayoutChangeListener layout;
    }

    private static final Map<TextView, Native> SAVED = new WeakHashMap<>();
    private static final Map<View, TextView[]> VIEWS = new WeakHashMap<>();
    private static final Map<Integer, Typeface> FACES = new java.util.HashMap<>();
    /** Set while the module itself writes a treated value: the interception passes it through. */
    private static boolean writing;
    /**
     * The setter hooks are installed. Without them (contract changed) the per-draw check reads
     * Samsung's colour and face back from the view, as before R20; size stays a transform either way.
     */
    static volatile boolean intercepting;

    static Typeface face() {
        return face(WEIGHT);
    }

    static Typeface face(int weight) {
        int w = Math.max(100, Math.min(900, weight));
        Typeface cached = FACES.get(w);
        if (cached != null) return cached;
        Typeface built = null;
        File roboto = new File("/system/fonts/Roboto-Regular.ttf");
        try {
            if (roboto.canRead()) {
                built = new Typeface.Builder(roboto).setFontVariationSettings("'wght' " + w).build();
            }
        } catch (RuntimeException ignored) {
            // Static or unreadable file: the family below.
        }
        if (built == null) built = Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), w, false);
        FACES.put(w, built);
        return built;
    }

    // ---- Interception: Samsung's writes, as TextView.setTextColor(int) / setTypeface(Typeface) receive them.

    /** True when this view's setters must go through {@link #textColor}/{@link #typeface}. */
    private static int loggedNativeAlpha = -1;

    static boolean tracked(Object view) {
        return !writing && view instanceof TextView t && SAVED.containsKey(t);
    }

    /** Samsung asked for {@code requested}: it becomes the native colour; the view gets the treated one. */
    static int textColor(TextView v, int requested) {
        Native n = writing ? null : SAVED.get(v);
        if (n == null) return requested;
        n.color = requested;
        int nativeAlpha = requested >>> 24;
        if (nativeAlpha != loggedNativeAlpha) {
            // Round 12: whether Samsung's clock blur mode writes a translucent date (physical log).
            loggedNativeAlpha = nativeAlpha;
            ClockHooks.event("CLOCK_DATE_NATIVE_COLOR", "alpha=" + nativeAlpha
                    + " samsungBlurReplaced=" + SamsungClockBlur.suppressing());
        }
        return alphaColor(requested, n.style.alpha());
    }

    /** Samsung asked for {@code requested}: it becomes the native face; the view gets the module's. */
    static Typeface typeface(TextView v, Typeface requested) {
        Native n = writing ? null : SAVED.get(v);
        if (n == null) return requested;
        // A module face coming back (NonePaddingTextView.setText re-sets its stored face) is not Samsung's.
        if (requested == null || !FACES.containsValue(requested)) n.face = requested;
        return face(n.style.weight());
    }

    /** ColorStateList form: the date has no state colours; its default colour is the native one. */
    static android.content.res.ColorStateList textColor(TextView v, android.content.res.ColorStateList requested) {
        Native n = writing || requested == null ? null : SAVED.get(v);
        if (n == null) return requested;
        int treated = textColor(v, requested.getDefaultColor());
        return android.content.res.ColorStateList.valueOf(treated);
    }

    /**
     * Hooks Samsung's configuration points: the TextView setters (filtered to tracked date views,
     * main thread) and the clock's inflation. Unhooked as a whole if any part fails.
     */
    static synchronized String install(Class<?> abs, java.util.function.BooleanSupplier on,
            java.util.function.Consumer<View> ownerInflated) {
        on(on);
        if (!intercepting) installSetters();
        if (INFLATE_HOOKS.containsKey(abs)) return "ok";
        try {
            ClockHooks.HookHandle hook = ClockHooks.hookMethod(
                    ClockContract.method(abs, "onFinishInflate", void.class), () -> new de.robv.android.xposed.XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable() || !mainThread()) return;
                    try {
                        View owner = (View) p.thisObject;
                        inflated(owner, enabled.getAsBoolean());
                        ownerInflated.accept(owner);
                    } catch (RuntimeException e) {
                        ClockHooks.trace("CLOCK_DATE", "inflate", "fallback=" + e.getClass().getSimpleName());
                    }
                }
            });
            INFLATE_HOOKS.put(abs, hook);
            return intercepting ? "ok" : "partial:noSetters";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.trace("CLOCK_DATE", "install", "inflate=unavailable reason=" + e.getClass().getSimpleName());
            return "fallback:AbsClockView#onFinishInflate";
        }
    }

    static synchronized void disposeInflate(Class<?> abs) {
        if (abs == null) return;
        ClockHooks.HookHandle hook = INFLATE_HOOKS.remove(abs);
        if (hook != null) {
            try {
                hook.unhook();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static final Map<Class<?>, ClockHooks.HookHandle> INFLATE_HOOKS = new WeakHashMap<>();
    private static volatile java.util.function.BooleanSupplier enabled = () -> false;

    private static void on(java.util.function.BooleanSupplier on) {
        enabled = on;
    }

    /** Process-wide, once: the TextView setters, filtered to tracked date views on the main thread. */
    private static void installSetters() {
        java.util.List<ClockHooks.HookHandle> hooks = new java.util.ArrayList<>();
        try {
            hooks.add(ClockHooks.hookMethod(
                    TextView.class.getDeclaredMethod("setTextColor", int.class), () -> new de.robv.android.xposed.XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (mainThread() && tracked(p.thisObject)) p.args[0] = textColor((TextView) p.thisObject, (int) p.args[0]);
                }
            }));
            hooks.add(ClockHooks.hookMethod(
                    TextView.class.getDeclaredMethod("setTextColor", android.content.res.ColorStateList.class),
                    () -> new de.robv.android.xposed.XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (mainThread() && tracked(p.thisObject)) {
                        p.args[0] = textColor((TextView) p.thisObject, (android.content.res.ColorStateList) p.args[0]);
                    }
                }
            }));
            hooks.add(ClockHooks.hookMethod(
                    TextView.class.getDeclaredMethod("setTypeface", Typeface.class), () -> new de.robv.android.xposed.XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (mainThread() && tracked(p.thisObject)) p.args[0] = typeface((TextView) p.thisObject, (Typeface) p.args[0]);
                }
            }));
            intercepting = true;
            ClockHooks.trace("CLOCK_DATE", "install", "setters=hooked");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            for (ClockHooks.HookHandle h : hooks) h.unhook();
            intercepting = false;
            ClockHooks.trace("CLOCK_DATE", "install", "setters=unavailable reason=" + e.getClass().getSimpleName());
        }
    }

    private static boolean mainThread() {
        return android.os.Looper.myLooper() == android.os.Looper.getMainLooper();
    }

    // ---- Owner-level entry points.

    /**
     * R20 editor P0: the date is styled only in the lock screen's SystemUI. In Dressroom the
     * R19 build re-applied it hundreds of times per stage during manual resize; the editor keeps
     * Samsung's date, so its native measurement and controls are untouched.
     */
    static boolean installable(boolean editorProcess) {
        return !editorProcess;
    }

    /** Owners whose date is styled, for settings changes (main thread). */
    private static final Map<View, Boolean> OWNERS = new WeakHashMap<>();

    /**
     * The clock was inflated: its date is styled before the first frame, and again at its layout
     * passes (a recreated child, a Samsung transform). Never from a draw: the numerals' onDraw no
     * longer reaches this class. Layout passes write nothing when nothing changed, and the
     * transform (pivot, scale, translation) never requests a layout.
     */
    static void inflated(View owner, boolean on) {
        if (owner == null) return;
        if (!OWNERS.containsKey(owner)) {
            OWNERS.put(owner, Boolean.TRUE);
            owner.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                boolean now = enabled.getAsBoolean();
                if (now || styled()) apply(v, now, now ? Style.current() : null);
            });
        }
        if (!on && !styled()) return;
        apply(owner, on, on ? Style.current() : null);
    }

    /** Test seam: an owner with its date views already resolved. */
    static void track(View owner, TextView[] views) {
        OWNERS.put(owner, Boolean.TRUE);
        VIEWS.put(owner, views);
    }

    /** A settings change: every known owner, at once, outside any draw (main thread). */
    static void refresh(boolean on, Style style) {
        for (View owner : new java.util.ArrayList<>(OWNERS.keySet())) {
            TextView[] views = VIEWS.get(owner);
            if (views != null) styleViews(views, on, style, owner);
            else if (on) apply(owner, true, style);
        }
    }

    static void refresh() {
        boolean on = enabled.getAsBoolean();
        if (on || styled()) refresh(on, on ? Style.current() : null);
    }

    /** Applies or restores the date style on one clock owner (cheap when nothing changed). */
    static void apply(View owner, boolean on, Style style) {
        if (owner == null) return;
        // Resolved per owner, again after inflation/recreation: a missing view is never cached.
        TextView[] views = VIEWS.get(owner);
        if (views == null || !resolved(owner, views)) {
            views = find(owner);
            if (resolved(owner, views)) VIEWS.put(owner, views);
            else VIEWS.remove(owner);
            ClockHooks.trace("CLOCK_DATE", "owner=" + Integer.toHexString(System.identityHashCode(owner)),
                    "resolved date=" + (views[0] != null) + " local=" + (views[1] != null) + " on=" + on);
        }
        styleViews(views, on, style, owner);
    }

    static void styleViews(TextView[] views, boolean on, Style style, View owner) {
        for (TextView v : views) {
            if (v == null) continue;
            if (on) style(v, style, owner);
            else restore(v);
            LockLayout.auditDate(v, owner);
        }
    }

    /** Every found view still belongs to this owner (no detached or recreated child). */
    private static boolean resolved(View owner, TextView[] views) {
        if (views[0] == null) return false;
        for (TextView v : views) {
            if (v == null) continue;
            for (android.view.ViewParent p = v.getParent(); ; p = p.getParent()) {
                if (p == owner) break;
                if (!(p instanceof View)) return false;
            }
        }
        return true;
    }

    private static TextView[] find(View owner) {
        TextView[] out = new TextView[IDS.length];
        String pkg = ClockContract.AOD; // the clock views are inflated from the AOD plugin's layouts
        for (int i = 0; i < IDS.length; i++) {
            int id = owner.getResources().getIdentifier(IDS[i], "id", pkg);
            View v = id == 0 ? null : owner.findViewById(id);
            out[i] = v instanceof TextView t ? t : null;
        }
        return out;
    }

    static int alphaColor(int color, boolean glass) {
        return alphaColor(color, glass ? GLASS_ALPHA : 1f);
    }

    static int alphaColor(int color, float alpha) {
        if (alpha >= 1f) return color;
        int a = Math.round((color >>> 24) * alpha);
        return (color & 0x00ffffff) | (a << 24);
    }

    static void style(TextView v, boolean glass) {
        style(v, Style.of(glass), null);
    }

    /**
     * Styles one date view. The first call captures Samsung's values from a view the module has
     * not touched; later Samsung writes arrive through the interception. Writes happen only when
     * the style changes, or when another writer replaced the module's transform.
     */
    static void style(TextView v, Style style, View owner) {
        Native n = SAVED.get(v);
        boolean fresh = n == null;
        if (fresh) {
            n = new Native();
            n.color = v.getCurrentTextColor();
            n.face = v.getTypeface();
            n.scaleX = v.getScaleX();
            n.scaleY = v.getScaleY();
            n.translation = v.getTranslationY();
            n.direction = direction(v, owner);
            SAVED.put(v, n);
            Native tracked = n;
            n.layout = (view, l, t, r, b, ol, ot, or, ob) -> relayout((TextView) view, tracked, owner);
            v.addOnLayoutChangeListener(n.layout);
        } else {
            // Not the module's own transform any more: whoever wrote it is the new base.
            if (v.getScaleX() != n.shownScaleX) n.scaleX = v.getScaleX();
            if (v.getScaleY() != n.shownScaleY) n.scaleY = v.getScaleY();
            if (v.getTranslationY() != n.shownTranslation) n.translation = v.getTranslationY();
            if (!intercepting) {
                if (v.getCurrentTextColor() != n.shownColor) n.color = v.getCurrentTextColor();
                Typeface now = v.getTypeface();
                if (now != null && !FACES.containsValue(now)) n.face = now;
            }
        }
        boolean kept = !fresh && v.getScaleX() == n.shownScaleX && v.getScaleY() == n.shownScaleY
                && v.getTranslationY() == n.shownTranslation
                && (intercepting || (v.getCurrentTextColor() == n.shownColor && v.getTypeface() == face(style.weight())));
        if (!fresh && style.equals(n.style) && kept) return;
        Style previous = n.style;
        n.style = style;
        StringBuilder why = new StringBuilder();
        writing = true;
        try {
            if (fresh || previous.weight() != style.weight() || v.getTypeface() != face(style.weight())) {
                v.setTypeface(face(style.weight()));
                why.append("face,");
            }
            int color = alphaColor(n.color, style.alpha());
            if (v.getCurrentTextColor() != color) {
                v.setTextColor(color);
                why.append("color,");
            }
            n.shownColor = v.getCurrentTextColor();
        } finally {
            writing = false;
        }
        transform(v, n);
        why.append(fresh ? "capture" : previous.equals(style) ? "transform" : "style");
        ClockHooks.trace("CLOCK_DATE", "applied", "why=" + why + " wght=" + style.weight()
                + " alpha=" + (v.getCurrentTextColor() >>> 24) + " scale=" + Math.round(style.size() * 100)
                + "% samsungPx=" + Math.round(v.getTextSize()) + " gap=" + Math.round(style.gap() * n.direction));
    }

    /** Scale about the text's visual centre (x) and the edge facing the figures (y): the gap does not move. */
    private static void transform(TextView v, Native n) {
        float k = n.style.size();
        int w = v.getWidth(), h = v.getHeight();
        if (w > 0 && h > 0) {
            v.setPivotX(pivotX(v, w));
            v.setPivotY(n.direction < 0 ? h : 0);
        }
        v.setScaleX(n.scaleX * k);
        v.setScaleY(n.scaleY * k);
        v.setTranslationY(n.translation + n.direction * n.style.gap());
        n.shownScaleX = v.getScaleX();
        n.shownScaleY = v.getScaleY();
        n.shownTranslation = v.getTranslationY();
    }

    /**
     * R21: the text's visual centre (its laid-out lines, padding included), not the view's gravity
     * or width: the 70 % date scaled about the view's start edge sat left of the clock. Before the
     * first layout, the view's centre.
     */
    static float pivotX(TextView v, int w) {
        android.text.Layout l = v.getLayout();
        if (l == null || l.getLineCount() == 0) return w / 2f;
        float left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
        for (int i = 0; i < l.getLineCount(); i++) {
            left = Math.min(left, l.getLineLeft(i));
            right = Math.max(right, l.getLineRight(i));
        }
        if (!(right > left)) return w / 2f;
        return v.getCompoundPaddingLeft() - v.getScrollX() + (left + right) / 2f;
    }

    private static void relayout(TextView v, Native n, View owner) {
        if (SAVED.get(v) != n || n.style == null) return;
        int direction = direction(v, owner);
        if (direction != n.direction && v.getTranslationY() == n.shownTranslation) n.direction = direction;
        transform(v, n);
    }

    /** -1 when the date sits above the figures (away = up), +1 below. Layout time only. */
    private static int direction(TextView v, View owner) {
        if (owner == null || owner.getHeight() == 0 || v.getHeight() == 0) return -1;
        int[] a = new int[2], b = new int[2];
        v.getLocationInWindow(a);
        owner.getLocationInWindow(b);
        float center = a[1] - v.getTranslationY() + v.getHeight() / 2f - b[1];
        return center < owner.getHeight() / 2f ? -1 : 1;
    }

    /** Puts back exactly what Samsung last asked for. */
    static void restore(TextView v) {
        Native n = SAVED.remove(v);
        if (n == null) return;
        if (n.layout != null) v.removeOnLayoutChangeListener(n.layout);
        writing = true;
        try {
            v.setTypeface(n.face);
            v.setTextColor(n.color);
        } finally {
            writing = false;
        }
        if (v.getScaleX() == n.shownScaleX) v.setScaleX(n.scaleX);
        if (v.getScaleY() == n.shownScaleY) v.setScaleY(n.scaleY);
        if (v.getTranslationY() == n.shownTranslation) v.setTranslationY(n.translation);
        ClockHooks.trace("CLOCK_DATE", "restored", "samsungFace=" + (v.getTypeface() == n.face));
    }

    static boolean styled() {
        return !SAVED.isEmpty();
    }

    /** Option off: every styled date goes back to Samsung's. */
    static void restoreAll() {
        for (TextView v : SAVED.keySet().toArray(new TextView[0])) restore(v);
    }

    private ClockDate() {}
}
