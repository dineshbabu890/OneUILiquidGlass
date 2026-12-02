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
            XposedBridge.hookMethod(solve, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    boolean depth = ClockHooks.enabled(io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH);
                    Region region = (Region) p.args[1];
                    p.setObjectExtra("mode", depth ? "depth" : "samsung");
                    if (depth && region != null) p.args[1] = DepthSource.depthLayout(region);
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
