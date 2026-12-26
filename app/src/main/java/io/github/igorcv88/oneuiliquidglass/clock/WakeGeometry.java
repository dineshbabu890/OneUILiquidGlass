package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.KeyguardManager;
import android.graphics.Point;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Warm wake geometry. A successful solver alone is not a cache entry: Samsung's save must
 * confirm the same heights, and a visible native FontData must subsequently corroborate them.
 * The setter/spring receives a new instance through the existing verified constructor; no
 * writes to Samsung's fields, no override in Dressroom, AOD or off-keyguard.
 */
final class WakeGeometry {
    record Saved(String token, String layout, List<Float> heights) {}
    record Key(String scene, String layout, String projection, String font) {}
    private static final Map<String, Saved> SAVED = bounded();
    private static final Map<Key, Saved> OBSERVED = bounded();
    private static Saved latest;
    private static String lastLayout;
    private static long generation;
    private record Observation(Object data, String scene, String projection, String layout, long generation) {}
    private static final Map<View, Observation> OBSERVATIONS = new WeakHashMap<>();

    /** Never resurrect a height from an earlier setting after the user changes it back. */
    static synchronized boolean layoutChanged() {
        String next = layoutKey();
        if (next.equals(lastLayout)) return false;
        boolean changed = lastLayout != null;
        lastLayout = next;
        if (changed) clear();
        return changed;
    }

    private static <K,V> Map<K,V> bounded() {
        return new LinkedHashMap<>(16, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K,V> e) { return size() > 32; }
        };
    }

    static String layoutKey() {
        StringBuilder key = new StringBuilder();
        for (String flag : List.of(ProductFlags.CLOCK_DEPTH, ProductFlags.CLOCK_GLASS,
                ProductFlags.CLOCK_ADAPTIVE, ProductFlags.CLOCK_DATE, ClockSettings.DEPTH_EXPANSION,
                ClockSettings.CLOCK_TOP, ClockSettings.LOCK_ICON_HIDDEN, ClockSettings.DATE_SIZE,
                ClockSettings.DATE_WEIGHT, ClockSettings.DATE_GAP, ClockSettings.NOTIF_ANCHOR))
            key.append(flag).append('=').append(ConfigClient.override(flag)).append('|');
        return key.toString();
    }

    static synchronized void clear() {
        SAVED.clear();
        OBSERVED.clear();
        latest = null;
        generation++;
    }

    static List<Float> validHeights(List<?> values) {
        if (values == null || values.size() != 5) return null;
        ArrayList<Float> copy = new ArrayList<>(5);
        for (Object o : values) {
            if (!(o instanceof Number n)) return null;
            float v = n.floatValue();
            if (!Float.isFinite(v) || v <= .5f || v >= 4f) return null;
            copy.add(v);
        }
        return List.copyOf(copy);
    }

    static boolean equal(List<Float> a, List<Float> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (Math.abs(a.get(i) - b.get(i)) > .03f) return false;
        return true;
    }

    static synchronized void persisted(String token, List<?> heights) {
        if (ClockHooks.editorProcess || !ClockHooks.enabled(ProductFlags.CLOCK_DEPTH)
                || token == null || !DepthPolicy.DEPTH.equals(ClockHooks.DEPTH_POLICY.measured(token))) return;
        rememberSaved(token, layoutKey(), heights);
    }

    static synchronized void rememberSaved(String token, String layout, List<?> heights) {
        List<Float> values = validHeights(heights);
        if (token == null || layout == null || values == null) return;
        Saved next = new Saved(token, layout, values);
        Saved previous = SAVED.put(token, next);
        latest = next;
        if (!next.equals(previous)) generation++;
        if (previous != null && !previous.equals(next))
            OBSERVED.values().removeIf(v -> v.token().equals(token));
    }

    /**
     * Round 12 (PR 231): with a rotating collection Samsung reloads the clock's heights on every
     * wake outside the setter/spring window (2.375 for every scene, while each scene's confirmed
     * Depth heights are 2.068); the module re-measured after the first draw, so the clock grew and
     * shrank and its Depth switched 30-200 ms into every wake. The scene's saved heights, already
     * corroborated on screen for this font and projection, are the only ones it can receive here.
     */
    static synchronized List<Float> awakeCorrection(Key key, String scene, List<?> incoming) {
        List<Float> got = validHeights(incoming);
        if (got == null || key == null || scene == null) return null;
        Saved saved = SAVED.get(scene);
        if (saved == null || !saved.layout().equals(key.layout()) || equal(got, saved.heights())) return null;
        Saved confirmed = OBSERVED.get(key);
        return confirmed != null && confirmed.equals(saved) ? saved.heights() : null;
    }

    /**
     * First awake pre-draw (main thread): gives the clock its scene's confirmed heights through
     * Samsung's own setter before the frame is drawn. True when the frame must be skipped.
     */
    static boolean correct(View owner) {
        if (loader == null || setFont == null || !ClockHooks.loaderActive(loader)) return false;
        try {
            if (ClockHooks.editorProcess || !ClockHooks.enabled(ProductFlags.CLOCK_DEPTH)
                    || !ClockHooks.enabled(ProductFlags.CLOCK_GLASS)
                    || Looper.myLooper() != Looper.getMainLooper() || owner.getClass() != horizontal
                    || !owner.isAttachedToWindow() || mediaExpanded.getBoolean(owner) || dozing.getBoolean(owner)) return false;
            Display display = owner.getDisplay();
            if (display == null || display.getState() != Display.STATE_ON) return false;
            KeyguardManager lock = owner.getContext().getSystemService(KeyguardManager.class);
            if (lock == null || !lock.isKeyguardLocked() || !"LOCK_SCREEN".equals(String.valueOf(category.invoke(owner))))
                return false;
            Object data = currentData.get(owner);
            if (data == null || owner.getWidth() <= 0) return false;
            String scene = WallpaperScene.freshToken(owner.getContext());
            if (scene == null || !scene.startsWith("s")) return false;
            var metrics = owner.getResources().getDisplayMetrics();
            Point real = new Point();
            display.getRealSize(real);
            String projection = real.x + "x" + real.y + "/" + display.getRotation() + "/" + metrics.densityDpi
                    + "/width=" + owner.getWidth();
            int type = (int) getType.invoke(data);
            String path = (String) getPath.invoke(data);
            Integer weight = (Integer) getWeight.invoke(data), corners = (Integer) getCorners.invoke(data);
            Key key = new Key(scene, layoutKey(), projection,
                    owner.getClass().getName() + "|" + clockType.invoke(owner) + "|" + type + "|" + path + "|" + weight + "|" + corners);
            Object input = getHeights.invoke(data);
            List<Float> use = awakeCorrection(key, scene, input instanceof List<?> l ? l : null);
            if (use == null) return false;
            // Once per scene and incoming payload within a wake: a setter that did not take never
            // cancels frame after frame.
            String attempt = scene + "|" + projection + "|" + validHeights(input instanceof List<?> l ? l : null);
            long now = android.os.SystemClock.uptimeMillis();
            synchronized (WakeGeometry.class) {
                if (attempt.equals(lastCorrection) && now - lastCorrectionAt < CORRECTION_RETRY_MS) return false;
                lastCorrection = attempt;
                lastCorrectionAt = now;
            }
            setFont.invoke(owner, fontData.newInstance(type, path, weight, corners, new ArrayList<>(use)));
            ClockHooks.event("CLOCK_WAKE_GEOMETRY_CORRECTED", "scene=" + scene + " incoming="
                    + validHeights(input instanceof List<?> l ? l : null) + " applied=" + use);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            decision(owner, "correct", "fallback=" + e.getClass().getSimpleName());
            return false;
        }
    }

    /** Only a matching native payload can admit a new font/projection to the wake cache. */
    static synchronized List<Float> choose(Key key, String scene, boolean staticScene,
            List<?> incoming, boolean waking) {
        List<Float> got = validHeights(incoming);
        if (got == null || key == null || scene == null) return null;
        Saved saved = SAVED.get(scene);
        if (saved == null && staticScene) saved = latest;
        if (saved == null || !saved.layout().equals(key.layout())) return null;
        if (equal(got, saved.heights())) {
            if (!waking) OBSERVED.put(key, saved);
            return null;
        }
        Saved confirmed = OBSERVED.get(key);
        if (!waking || confirmed == null || !confirmed.equals(saved)) return null;
        return saved.heights();
    }

    private static ClassLoader loader;
    private static final List<ClockHooks.HookHandle> HOOKS = new ArrayList<>();
    private static Method getType, getPath, getWeight, getCorners, getHeights, category, clockType;
    private static Field currentData, mediaExpanded, dozing;
    private static final Map<View, String> LAST_DECISION = new WeakHashMap<>();
    private static Constructor<?> fontData;
    private static Method setFont;
    private static String lastCorrection;
    private static long lastCorrectionAt;
    static final long CORRECTION_RETRY_MS = 3000L;
    private static Class<?> horizontal;

    static synchronized String install(ClassLoader cl, Class<?> abs, Class<?> horizontalClass, Method role) {
        if (ClockHooks.editorProcess) return "disabled";
        if (cl == null) return "fallback:nullLoader";
        if (cl == loader && !HOOKS.isEmpty()) return "ok";
        dispose(loader);
        String step = StretchBounce.FONT_DATA;
        List<ClockHooks.HookHandle> acquired = new ArrayList<>();
        try {
            Class<?> data = ClockContract.api(cl, StretchBounce.FONT_DATA);
            step = "ClockFontData#getters";
            Method gType = ClockContract.method(data, "getFontType", int.class);
            Method gPath = ClockContract.method(data, "getFontPath", String.class);
            Method gWeight = ClockContract.method(data, "getFontWeight", Integer.class);
            Method gCorners = ClockContract.method(data, "getFontRoundedCorners", Integer.class);
            Method gHeights = ClockContract.method(data, "getFontHeights", List.class);
            step = "AbsClockView#getClockType";
            Method cType = ClockContract.method(abs, "getClockType", int.class);
            step = "AbsClockView#T0";
            Field cData = ClockContract.field(abs, "T0", data);
            step = "AbsClockView#s0";
            Field doz = ClockContract.field(abs, "s0", boolean.class);
            step = "AbsClockView#d1";
            Field media = ClockContract.field(abs, "d1", boolean.class);
            step = "ClockFontData#<init>";
            Constructor<?> ctor = data.getDeclaredConstructor(int.class, String.class, Integer.class, Integer.class, List.class);
            step = "AbsClockView#setFontType";
            Method setter = ClockContract.method(abs, "setFontType", void.class, data);
            acquired.add(ClockHooks.hookMethod(setter, () -> hook(cl, "setter")));
            getType = gType;
            getPath = gPath;
            getWeight = gWeight;
            getCorners = gCorners;
            getHeights = gHeights;
            clockType = cType;
            currentData = cData;
            dozing = doz;
            mediaExpanded = media;
            fontData = ctor;
            category = role;
            horizontal = horizontalClass;
            setFont = setter;
            clear();
            loader = cl;
            HOOKS.addAll(acquired);
            boolean springOk = false;
            try {
                Method spring = ClockContract.method(abs, "startSpringAnimation", void.class, data);
                HOOKS.add(ClockHooks.hookMethod(spring, () -> hook(cl, "spring")));
                springOk = true;
                ClockHooks.event("CLOCK_WAKE_GEOMETRY", "spring installed");
            } catch (ReflectiveOperationException | RuntimeException e) {
                ClockHooks.event("CLOCK_WAKE_GEOMETRY", "spring unavailable " + e.getClass().getSimpleName());
            }
            ClockHooks.event("CLOCK_WAKE_GEOMETRY", "setter installed");
            return springOk ? "ok" : "partial:noSpring";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            for (ClockHooks.HookHandle h : acquired) {
                try {
                    h.unhook();
                } catch (RuntimeException ignored) {
                }
            }
            ClockHooks.event("CLOCK_WAKE_GEOMETRY", "unavailable " + e.getClass().getSimpleName() + " at=" + step);
            return "fallback:" + step;
        }
    }

    static synchronized void dispose(ClassLoader cl) {
        if (cl == null || cl != loader) return;
        for (ClockHooks.HookHandle h : HOOKS) {
            try {
                h.unhook();
            } catch (RuntimeException ignored) {
            }
        }
        HOOKS.clear();
        loader = null;
        setFont = null;
        clear();
    }

    private static XC_MethodHook hook(ClassLoader cl, String stage) {
        return new XC_MethodHook(40) {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (cl != loader || !ClockHooks.loaderActive(cl) || !(p.thisObject instanceof View owner)) return;
                try {
                    Object input = p.args[0];
                    Object replacement = process(owner, input, stage, true);
                    if (replacement != null) p.args[0] = replacement;
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    ClockHooks.event("CLOCK_WAKE_GEOMETRY", stage + " fallback=" + e.getClass().getSimpleName());
                }
            }
        };
    }

    /** Read the native layout independently of the optical and segmentation pipelines. */
    static void observe(View owner) {
        if (loader == null || !ClockHooks.loaderActive(loader)) return;
        try {
            Object data = currentData.get(owner);
            if (data != null) process(owner, data, "layout", false);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            decision(owner, "layout", "fallback=" + e.getClass().getSimpleName());
        }
    }

    private static Object process(View owner, Object data, String stage, boolean replace)
            throws ReflectiveOperationException {
        if (ClockHooks.editorProcess || !ClockHooks.enabled(ProductFlags.CLOCK_DEPTH)
                || !ClockHooks.enabled(ProductFlags.CLOCK_GLASS) || data == null
                || Looper.myLooper() != Looper.getMainLooper() || owner.getClass() != horizontal
                || !owner.isAttachedToWindow() || mediaExpanded.getBoolean(owner)) return null;
        // HEGT is relative to the native slot width. Never corroborate or replay
        // a pre-editor height on an unmeasured or differently sized clock.
        if (owner.getWidth() <= 0) return null;
        boolean waking = WallpaperScene.wakeGeometryWindow();
        // The native setter may run before SCREEN_ON is delivered or while its owner is invisible.
        // AOD stays native. Only pre-draw of an awake owner can corroborate a cache entry.
        Display display = owner.getDisplay();
        if (display == null || display.getState() != Display.STATE_ON || dozing.getBoolean(owner)) {
            if (replace && waking) decision(owner, stage, "pending=displayOrDoze");
            return null;
        }
        if (replace && !waking) return null;
        KeyguardManager lock = owner.getContext().getSystemService(KeyguardManager.class);
        if (lock == null || !lock.isKeyguardLocked() || !"LOCK_SCREEN".equals(String.valueOf(category.invoke(owner))))
            return null;
        var metrics = owner.getResources().getDisplayMetrics();
        Point real = new Point();
        display.getRealSize(real);
        String projection = real.x + "x" + real.y + "/" + display.getRotation() + "/" + metrics.densityDpi
                    + "/width=" + owner.getWidth();
        String scene = WallpaperScene.token(owner.getContext());
        String layout = layoutKey();
        if (!replace) {
            synchronized (WakeGeometry.class) {
                Observation next = new Observation(data, scene, projection, layout, generation);
                if (next.equals(OBSERVATIONS.put(owner, next))) return null;
            }
        }
        // The rendering token has a short cache. Recheck the native id before admitting or
        // replaying heights so a transition never borrows geometry from the preceding photo.
        scene = WallpaperScene.freshToken(owner.getContext());
        boolean staticScene = scene.startsWith("w") && WallpaperScene.staticWithoutScene();
        if (!staticScene && !scene.startsWith("s")) return null;
        int type = (int) getType.invoke(data);
        String path = (String) getPath.invoke(data);
        Integer weight = (Integer) getWeight.invoke(data), corners = (Integer) getCorners.invoke(data);
        Key key = new Key(scene, layout, projection,
                owner.getClass().getName() + "|" + clockType.invoke(owner) + "|" + type + "|" + path + "|" + weight + "|" + corners);
        Object input = getHeights.invoke(data);
        if (!(input instanceof List<?> heights)) return null;
        List<Float> use = choose(key, scene, staticScene, heights, replace);
        if (replace) {
            decision(owner, stage, "scene=" + scene + " cache=" + (use == null ? "native" : "hit")
                    + " incoming=" + validHeights(heights) + " selected=" + use);
        } else {
            decision(owner, stage, "scene=" + scene + " owner=" + owner.getWidth() + "x" + owner.getHeight()
                    + " heights=" + validHeights(heights));
        }
        return use == null ? null : fontData.newInstance(type, path, weight, corners, new ArrayList<>(use));
    }

    private static void decision(View owner, String stage, String detail) {
        String previous = LAST_DECISION.put(owner, stage + detail);
        if (!(stage + detail).equals(previous))
            ClockHooks.trace("CLOCK_WAKE_GEOMETRY", stage, detail);
    }

    private WakeGeometry() {}
}
