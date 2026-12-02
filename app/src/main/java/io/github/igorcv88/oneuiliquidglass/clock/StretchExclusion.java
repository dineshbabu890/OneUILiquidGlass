package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Rect;
import android.graphics.Region;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Depth and Samsung's Adaptive Stretch are exclusive layouts (round 12, at the solver itself).
 *
 * <p>AOD 8.9.67.3, decompiled: {@code KeyguardClockStretchMeasureManager} ({@code aod.ys3}) fetches the
 * wallpaper background region (through the {@code aod.k49} cache), then
 * {@code RunStretchMeasureProcessUseCase.a} ({@code aod.fa6}) solves the per-digit heights
 * ({@code o97.a(region, min/max/default rects)} then {@code calculateStretchHeightList}) and
 * {@code SaveWallpaperDataBundleUseCase} persists them as the scene's {@code fontHeights}, which the
 * clock renders. {@code ys3.T} records the scenes already measured and skips them.</p>
 *
 * <p>Round 11 rewrote the WallpaperManager reply only when {@code k49} was on the stack and cleared
 * one cache: the k49 cache answered first and {@code ys3.T} skipped the measurement, so the persisted
 * per-digit heights stayed. Here, with Depth on, the solver itself receives the native region's
 * bounds with no subject obstacle (manual expansion, movable area and min/max rects unchanged), and
 * every toggle forgets {@code ys3.T} and asks Samsung's own manager to measure again, which also
 * re-persists Samsung's native heights when Depth goes off. Only the stretch solver is affected:
 * the clock-position use of the same region is untouched.</p>
 */
final class StretchExclusion {
    private static final Set<Object> MANAGERS = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static Field processed;
    private static Method trigger;
    private static Object source;
    private static Field heights;
    private static boolean installed;

    static synchronized void install(ClassLoader aod) {
        if (installed) return;
        installed = true;
        try {
            Class<?> solver = ClockContract.owned(aod, "aod.fa6");
            Class<?> result = ClockContract.owned(aod, "aod.rt0");
            Class<?> data = ClockContract.api(aod, "com.samsung.android.clockpack.plugins.clock.StretchMeasureData");
            Method solve = ClockContract.method(solver, "a", result, String.class, Region.class, result, data, Rect.class);
            heights = ClockContract.field(result, "g", List.class);
            installArea(aod, result);
            XposedBridge.hookMethod(solve, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    boolean depth = ClockHooks.enabled(io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH);
                    Region region = (Region) p.args[1];
                    p.setObjectExtra("mode", depth ? "depth" : "samsung");
                    p.setObjectExtra("in", StretchArea.describe(region));
                    // Round 17: bt2 already built the region from a subject-free background (the
                    // movable area minus widgets and shortcuts): it goes to the solver as it is.
                    // Without the area hook, the old envelope layout stays as the fallback.
                    if (depth && region != null && !areaInstalled) p.args[1] = DepthSource.depthLayout(region);
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object out = p.getResult();
                    List<?> h = null;
                    try {
                        h = out == null ? null : (List<?>) heights.get(out);
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Heights unreadable: logged as such.
                    }
                    // Round 14: a call is not a result. Only heights that were actually solved confirm the
                    // scene's layout (35f9364f logged heights=null and was taken as measured).
                    boolean confirmed = !p.hasThrowable() && out != null && h != null && !h.isEmpty();
                    if (confirmed)
                        ClockHooks.DEPTH_POLICY.solved(DepthPolicy.token(p.args[0]), (String) p.getObjectExtra("mode"));
                    else ClockHooks.depthUnconfirmed(DepthPolicy.token(p.args[0]));
                    ClockHooks.trace("CLOCK_DEPTH_SOLVER", "layout=" + p.getObjectExtra("mode"),
                            ("depth".equals(p.getObjectExtra("mode")) ? "subjectAvoidance=off" : "subjectAvoidance=samsung")
                                    + " scene#" + Integer.toHexString(String.valueOf(p.args[0]).hashCode())
                                    + " heights=" + h + (p.hasThrowable() ? " threw" : "")
                                    + (confirmed ? " confirmed" : " unconfirmed"));
                    solveLog(p, h);
                }
            });
            Class<?> manager = ClockContract.owned(aod, "aod.ys3");
            Class<?> trigger97 = ClockContract.owned(aod, "aod.r97");
            Class<?> bundle = Class.forName("com.samsung.android.sdk.aodservice.entities.wallpaper.WallpaperDataBundle",
                    false, aod);
            processed = ClockContract.field(manager, "T", ConcurrentHashMap.class);
            trigger = ClockContract.method(manager, "u", void.class, manager, Integer.class, bundle, boolean.class,
                    trigger97, int.class);
            trigger.setAccessible(true);
            Object chosen = null;
            for (Object v : trigger97.getEnumConstants())
                if ("CLOCK_DATA_CHANGED".equals(((Enum<?>) v).name())) chosen = v;
            source = chosen != null ? chosen : trigger97.getEnumConstants()[0];
            for (java.lang.reflect.Constructor<?> c : manager.getDeclaredConstructors()) {
                XposedBridge.hookMethod(c, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        MANAGERS.add(p.thisObject);
                    }
                });
            }
            ClockHooks.event("CLOCK_DEPTH_SOLVER", "installed solver=aod.fa6 manager=aod.ys3");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_DEPTH_SOLVER", "unavailable " + e.getClass().getSimpleName());
        }
    }

    private static volatile boolean areaInstalled;
    private static Field pad, scale;

    /**
     * Round 17 (B1): with Depth, {@code GetClockMovableAreaRegionUseCase.b} ({@code aod.bt2}) gets the
     * whole display as background, so the stretch solver sees the movable area minus widgets and
     * shortcuts, and no subject. Off: untouched. Only stretch-measurement callers use {@code bt2.b}.
     */
    private static void installArea(ClassLoader aod, Class<?> result) {
        try {
            Class<?> area = ClockContract.owned(aod, "aod.bt2");
            Class<?> screen = ClockContract.owned(aod, "aod.gf6");
            Class<?> clock = ClockContract.owned(aod, "aod.gq0");
            Method build = ClockContract.method(area, "b", Region.class, String.class, int.class, result, Region.class,
                    float.class);
            Field screenField = ClockContract.field(area, "c", screen);
            Field clockField = ClockContract.field(area, "b", clock);
            Method size = ClockContract.method(screen, "c", android.util.Size.class);
            Method movable = ClockContract.method(clock, "a", Rect.class);
            pad = ClockContract.field(result, "e", int.class);
            scale = ClockContract.field(result, "f", float.class);
            XposedBridge.hookMethod(build, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.enabled(io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH)) return;
                    Region background = (Region) p.args[3];
                    if (background == null) return;
                    p.setObjectExtra("from", StretchArea.describe(background));
                    android.util.Size s = null;
                    try {
                        s = (android.util.Size) size.invoke(screenField.get(p.thisObject));
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        // Size unreadable: the background's own bounds (the display, natively).
                    }
                    boolean known = s != null && s.getWidth() > 0 && s.getHeight() > 0;
                    p.args[3] = known ? StretchArea.wholeDisplay(s.getWidth(), s.getHeight())
                            : new Region(background.getBounds());
                    if (!known) p.setObjectExtra("from", StretchArea.describe(background) + " size=unreadable");
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    String movableArea;
                    try {
                        Rect m = (Rect) movable.invoke(clockField.get(p.thisObject));
                        movableArea = m == null ? "null" : m.toShortString();
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        movableArea = "unreadable";
                    }
                    Object from = p.getObjectExtra("from");
                    ClockHooks.trace("CLOCK_STRETCH_AREA", "scene#" + Integer.toHexString(String.valueOf(p.args[0]).hashCode()),
                            "mode=" + (from == null ? "samsung" : "depth") + " background="
                                    + (from == null ? StretchArea.describe((Region) p.args[3]) : from + "->whole")
                                    + " movable=" + movableArea + " region=" + StretchArea.describe((Region) p.getResult())
                                    + (p.hasThrowable() ? " threw" : ""));
                }
            });
            areaInstalled = true;
            ClockHooks.event("CLOCK_STRETCH_AREA", "installed area=aod.bt2");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_STRETCH_AREA", "unavailable " + e.getClass().getSimpleName() + " fallback=envelope");
        }
    }

    /** A1: one line per solver call, geometry only: what went in, the ceilings, what came out. */
    private static void solveLog(XC_MethodHook.MethodHookParam p, List<?> h) {
        String detail;
        try {
            Object data = p.args[3];
            List<Rect> min = rectList(data, "getMinRects"), max = rectList(data, "getMaxRects"),
                    def = rectList(data, "getDefaultRects");
            Object out = p.getResult();
            String ceiling = "unreadable";
            Region given = (Region) p.args[1];
            if (given != null && min != null && max != null && def != null && !max.isEmpty()
                    && min.size() == max.size()) {
                StretchArea.Solve s = StretchArea.solve(given, min.toArray(new Rect[0]), max.toArray(new Rect[0]),
                        def.toArray(new Rect[0]));
                Object state = p.args[2];
                ceiling = s.type() + " maxHeights=" + (pad == null ? "?" : StretchArea.heights(min.toArray(new Rect[0]),
                        max.toArray(new Rect[0]), pad.getInt(state), scale.getFloat(state)));
            }
            detail = "in=" + p.getObjectExtra("in") + " given=" + StretchArea.describe(given)
                    + " movable=" + (p.args[4] == null ? "null" : ((Rect) p.args[4]).toShortString())
                    + " min=" + StretchArea.describe(min) + " max=" + StretchArea.describe(max)
                    + " def=" + StretchArea.describe(def) + " model=" + ceiling + " heights=" + h
                    + " out=" + (out == null ? "null" : "rt0");
        } catch (ReflectiveOperationException | RuntimeException e) {
            detail = "unreadable " + e.getClass().getSimpleName();
        }
        ClockHooks.trace("CLOCK_STRETCH_SOLVE", "scene#" + Integer.toHexString(String.valueOf(p.args[0]).hashCode())
                + " mode=" + p.getObjectExtra("mode"), detail);
    }

    @SuppressWarnings("unchecked")
    private static List<Rect> rectList(Object data, String getter) throws ReflectiveOperationException {
        if (data == null) return null;
        return (List<Rect>) data.getClass().getMethod(getter).invoke(data);
    }

    /** Main thread: forget measured scenes and let Samsung's manager measure again, now. */
    static void remeasure(String why) {
        if (trigger == null) return;
        Object[] managers;
        synchronized (MANAGERS) {
            managers = MANAGERS.toArray();
        }
        int done = 0;
        for (Object m : managers) {
            try {
                Map<?, ?> map = (Map<?, ?>) processed.get(m);
                if (map != null) map.clear();
                trigger.invoke(null, m, null, null, true, source, 0);
                done++;
            } catch (ReflectiveOperationException | RuntimeException e) {
                ClockHooks.trace("CLOCK_DEPTH_SOLVER", "remeasureFailed", e.getClass().getSimpleName());
            }
        }
        ClockHooks.trace("CLOCK_DEPTH_SOLVER", "remeasure", "reason=" + why + " managers=" + done + "/" + managers.length);
    }

    private StretchExclusion() {}
}
