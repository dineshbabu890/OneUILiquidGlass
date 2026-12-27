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
    private static final List<ClockHooks.HookHandle> HOOKS = new java.util.ArrayList<>();
    private static ClassLoader boundLoader;
    private static Field processed;
    private static Method trigger;
    private static Object source;
    private static Field heights;

    static synchronized String install(ClassLoader aod, ClockContract.AodVersionProfile profile) {
        if (aod == null || profile == null) return "fallback:nullLoader";
        if (boundLoader == aod && !HOOKS.isEmpty()) return areaInstalled ? "ok" : "partial:noArea";
        dispose(boundLoader);
        String step = profile.solverClass();
        List<ClockHooks.HookHandle> acquired = new java.util.ArrayList<>();
        try {
            Class<?> solver = ClockContract.owned(aod, profile.solverClass());
            step = profile.solverResultClass();
            Class<?> result = ClockContract.owned(aod, profile.solverResultClass());
            step = "StretchMeasureData";
            Class<?> data = ClockContract.api(aod, "com.samsung.android.clockpack.plugins.clock.StretchMeasureData");
            step = profile.solverClass() + "#a";
            Method solve = ClockContract.method(solver, "a", result, String.class, Region.class, result, data, Rect.class);
            step = profile.solverResultClass() + "#g:List";
            Field heightsField = ClockContract.field(result, "g", List.class);
            step = profile.managerClass();
            Class<?> manager = ClockContract.owned(aod, profile.managerClass());
            step = profile.triggerEnumClass();
            Class<?> trigger97 = ClockContract.owned(aod, profile.triggerEnumClass());
            step = "WallpaperDataBundle";
            Class<?> bundle = Class.forName("com.samsung.android.sdk.aodservice.entities.wallpaper.WallpaperDataBundle",
                    false, aod);
            step = profile.managerClass() + "#T:ConcurrentHashMap";
            Field processedField = ClockContract.field(manager, "T", ConcurrentHashMap.class);
            step = profile.managerClass() + "#u";
            Method triggerMethod = ClockContract.method(manager, "u", void.class, manager, Integer.class, bundle, boolean.class,
                    trigger97, int.class);
            triggerMethod.setAccessible(true);
            Object chosen = null;
            Object[] enumConstants = trigger97.getEnumConstants();
            if (enumConstants == null || enumConstants.length == 0) {
                throw new ClockContract.ContractException(profile.triggerEnumClass(), "no enum constants");
            }
            for (Object v : enumConstants) {
                if ("CLOCK_DATA_CHANGED".equals(((Enum<?>) v).name())) chosen = v;
            }
            Object triggerSource = chosen != null ? chosen : enumConstants[0];

            step = "hook:" + profile.solverClass() + "#a";
            acquired.add(ClockHooks.hookMethod(solve, () -> new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.loaderActive(aod)) return;
                    boolean depth = ClockHooks.enabled(io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH);
                    Region region = (Region) p.args[1];
                    p.setObjectExtra("mode", depth ? "depth" : "samsung");
                    p.setObjectExtra("in", StretchArea.describe(region));
                    // Round 17: bt2 already built the region from a subject-free background (the
                    // movable area minus widgets and shortcuts): it goes to the solver as it is.
                    // Without the area hook, the old envelope layout stays as the fallback.
                    if (!depth || region == null) return;
                    String scene = String.valueOf(p.args[0]);
                    Region layout = areaInstalled ? LAYOUTS.take(region, scene) : null;
                    String source = layout != null ? "area" : "envelope";
                    if (layout == null) layout = DepthSource.depthLayout(region);
                    Region uniform = layout;
                    try {
                        List<Rect> min = rectList(p.args[3], "getMinRects"), max = rectList(p.args[3], "getMaxRects");
                        if (min != null && max != null) {
                            Rect movable = p.args[4] instanceof Rect r ? r : null;
                            // Some editor layouts already use the freed top.
                            int lift = movable == null ? 0 : LockLayout.freed(movable.top);
                            if (lift > 0) p.setObjectExtra("oulg.freed", lift);
                            Rect[] lows = min.toArray(new Rect[0]), highs = max.toArray(new Rect[0]);
                            int limit = StretchArea.initialLimit(movable, layout, highs, lift);
                            float fraction = expansion();
                            StretchArea.Expansion e = StretchArea.expand(layout, lows, highs, fraction, lift, limit);
                            if (limit != Integer.MAX_VALUE) source += " initialLimit=" + limit;
                            uniform = e.layout();
                            if (lift > 0 && e.target() > 0 && movable != null) {
                                p.setObjectExtra("oulg.budget", new Budget(layout, lows, highs, fraction, lift, e.target()));
                            }
                            source += " target=" + e.target() + " lift=" + lift;
                            // Beyond Samsung's max rects: the solver caps at them, so it is given taller
                            // ones for this call only (Samsung's own rects restored after it).
                            if (e.beyond()) source += swapMax(p, max, e.max()) ? " beyondMax" : " beyondMax=refused";
                        }
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        source += "+noUniform";
                    }
                    // Only the solver's input changes: callers keep their semantic region (the clock
                    // position suggester passes the same object to PositionSuggestionConfig).
                    p.args[1] = uniform;
                    p.setObjectExtra("layout", source + " expansion=" + Math.round(expansion() * 100) + "% "
                            + StretchArea.describe(uniform));
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.loaderActive(aod)) return;
                    restoreMax(p);
                    Object out = p.getResult();
                    Rect movable = p.args[4] instanceof Rect r ? r : null;
                    if (out != null && !p.hasThrowable() && movable != null
                            && p.getObjectExtra("oulg.budget") instanceof Budget budget) {
                        out = correctBudget(p, out, movable, budget);
                    }
                    if (out != null && !p.hasThrowable() && p.getObjectExtra("oulg.freed") instanceof Integer
                            && movable != null) placeResult(out, movable);
                    List<?> h = null;
                    try {
                        h = out == null ? null : (List<?>) heightsField.get(out);
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Heights unreadable: logged as such.
                    }
                    // Round 14: a call is not a result. R22: heights alone are not either. Only heights
                    // whose rect Samsung's manager accepts (ws3's rule) confirm the scene's layout; the
                    // save (yc6) and the drawing are recorded as their own stages.
                    Rect clock = out == null || p.hasThrowable() ? null : resultRect(out);
                    StretchSave.Stage stage = p.hasThrowable() || out == null ? null
                            : StretchSave.LEDGER.solved(String.valueOf(p.args[0]), h, clock, movable);
                    boolean confirmed = stage == StretchSave.Stage.VALID;
                    if (confirmed)
                        ClockHooks.DEPTH_POLICY.solved(DepthPolicy.token(p.args[0]), (String) p.getObjectExtra("mode"), h);
                    else ClockHooks.depthUnconfirmed(DepthPolicy.token(p.args[0]));
                    ClockHooks.trace("CLOCK_DEPTH_SOLVER", "layout=" + p.getObjectExtra("mode") + " " + p.getObjectExtra("layout"),
                            ("depth".equals(p.getObjectExtra("mode")) ? "subjectAvoidance=off" : "subjectAvoidance=samsung")
                                    + " scene#" + Integer.toHexString(String.valueOf(p.args[0]).hashCode())
                                    + " heights=" + h + (p.hasThrowable() ? " threw" : "")
                                    + (confirmed ? " valid" : stage == StretchSave.Stage.REJECTED ? " rejected" : " unconfirmed"));
                    solveLog(p, h);
                }
            }));
            step = "hook:" + profile.managerClass() + "#<init>";
            for (java.lang.reflect.Constructor<?> c : manager.getDeclaredConstructors()) {
                acquired.add(ClockHooks.hookMethod(c, () -> new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (ClockHooks.loaderActive(aod)) MANAGERS.add(p.thisObject);
                    }
                }));
            }
            boundLoader = aod;
            heights = heightsField;
            processed = processedField;
            trigger = triggerMethod;
            source = triggerSource;
            HOOKS.addAll(acquired);
            boolean areaOk = installArea(aod, profile, result);
            boolean persistOk = installPersist(aod, profile);
            ClockHooks.event("CLOCK_DEPTH_SOLVER", "installed solver=" + profile.solverClass()
                    + " manager=" + profile.managerClass());
            if (areaOk && persistOk) return "ok";
            if (!areaOk && !persistOk) return "partial:noArea+noPersist";
            return areaOk ? "partial:noPersist" : "partial:noArea";
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            for (ClockHooks.HookHandle h : acquired) {
                try {
                    h.unhook();
                } catch (RuntimeException ignored) {
                }
            }
            ClockHooks.event("CLOCK_DEPTH_SOLVER", "unavailable " + e.getClass().getSimpleName() + " at=" + step);
            return "fallback:" + step;
        }
    }

    static synchronized void dispose(ClassLoader loader) {
        if (loader == null || boundLoader != loader) return;
        for (ClockHooks.HookHandle h : HOOKS) {
            try {
                h.unhook();
            } catch (RuntimeException ignored) {
            }
        }
        HOOKS.clear();
        MANAGERS.clear();
        boundLoader = null;
        areaInstalled = false;
        processed = null;
        trigger = null;
        source = null;
        heights = null;
        pad = null;
        scale = null;
    }

    private record Budget(Region nativeLayout, Rect[] min, Rect[] max, float fraction, int lift, int target) {}

    /**
     * Native ut0 can receive digit rectangles in either the original or the already lifted frame.
     * Measure the composition overhead from the first solve; if its usable range is over-budget,
     * run the native solver once more with the corrected range. Only the final native heights and
     * rectangle leave fa6; the existing ws3 validation is never bypassed.
     */
    private static Object correctBudget(XC_MethodHook.MethodHookParam p, Object first, Rect movable, Budget b) {
        if (b.fraction() <= 0f) return first;
        Rect solved = resultRect(first);
        int limit = StretchArea.usableLimit(movable, b.nativeLayout(), solved, b.target());
        if (limit == Integer.MAX_VALUE) return first;
        StretchArea.Expansion corrected = StretchArea.expand(b.nativeLayout(), b.min(), b.max(),
                b.fraction(), b.lift(), limit);
        if (corrected.target() >= b.target() || corrected.target() <= 0) return first;
        Object previousRegion = p.args[1];
        boolean replaced = false;
        try {
            List<Rect> max = rectList(p.args[3], "getMaxRects");
            if (max == null) return first;
            if (corrected.beyond()) {
                replaced = swapMax(p, max, corrected.max());
                if (!replaced) return first;
            }
            p.args[1] = corrected.layout();
            Object second = XposedBridge.invokeOriginalMethod(p.method, p.thisObject, p.args);
            Rect rect = second == null ? null : resultRect(second);
            boolean valid = rect != null && StretchSave.place(rect, movable).valid();
            ClockHooks.trace("CLOCK_STRETCH_BUDGET", "target=" + b.target(),
                    "bounded=" + corrected.target() + " limit=" + limit + " lift=" + b.lift()
                            + " before=" + (solved == null ? "none" : solved.toShortString())
                            + " after=" + (rect == null ? "none" : rect.toShortString()) + " valid=" + valid);
            if (valid) {
                p.setResult(second);
                p.setObjectExtra("layout", p.getObjectExtra("layout") + " budget=" + corrected.target());
                return second;
            }
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError fatal) throw fatal;
            ClockHooks.trace("CLOCK_STRETCH_BUDGET", "fallback", failure.getClass().getSimpleName());
        } finally {
            if (replaced) restoreMax(p);
            p.args[1] = previousRegion;
        }
        return first;
    }

    private static volatile boolean areaInstalled;
    private static Field pad, scale;
    /** Layout regions computed beside bt2's semantic result, taken by the matching fa6 call. */
    static final StretchArea.Stash LAYOUTS = new StretchArea.Stash(8);
    private static final ThreadLocal<Boolean> LAYOUT_CALL = new ThreadLocal<>();

    static float expansion() {
        return StretchArea.expansion(io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(
                io.github.igorcv88.oneuiliquidglass.config.ClockSettings.DEPTH_EXPANSION));
    }

    /**
     * Round 17 (B1, revised): {@code GetClockMovableAreaRegionUseCase.b} ({@code aod.bt2}) is never
     * altered: its region is semantic (vr3 hands it to {@code PositionSuggestionConfig.setRegion}
     * as well as to the solver). With Depth, the module calls bt2 a second time on the same use case
     * and arguments with the whole display as background (the movable area minus widgets and
     * shortcuts, no subject) and stashes that layout against the returned region object; the fa6
     * call that receives that very object swaps it in (identity + scene, one-shot).
     */
    private static boolean installArea(ClassLoader aod, ClockContract.AodVersionProfile profile, Class<?> result) {
        try {
            Class<?> area = ClockContract.owned(aod, profile.areaClass());
            Class<?> screen = ClockContract.owned(aod, profile.screenClass());
            Class<?> clock = ClockContract.owned(aod, profile.clockAreaClass());
            Method build = ClockContract.method(area, "b", Region.class, String.class, int.class, result, Region.class,
                    float.class);
            build.setAccessible(true);
            Field screenField = ClockContract.field(area, "c", screen);
            Field clockField = ClockContract.field(area, "b", clock);
            Method size = ClockContract.method(screen, "c", android.util.Size.class);
            Method movable = ClockContract.method(clock, "a", Rect.class);
            pad = ClockContract.field(result, "e", int.class);
            scale = ClockContract.field(result, "f", float.class);
            HOOKS.add(ClockHooks.hookMethod(build, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.loaderActive(aod) || Boolean.TRUE.equals(LAYOUT_CALL.get())) return; // The module's own layout call.
                    Region semantic = (Region) p.getResult();
                    boolean depth = ClockHooks.enabled(io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH);
                    String layoutState = "none";
                    if (depth && semantic != null && !p.hasThrowable()) {
                        Region background = (Region) p.args[3];
                        android.util.Size s = null;
                        try {
                            s = (android.util.Size) size.invoke(screenField.get(p.thisObject));
                        } catch (ReflectiveOperationException | RuntimeException e) {
                            // Size unreadable: the background's own bounds (the display, natively).
                        }
                        Region whole = s != null && s.getWidth() > 0 && s.getHeight() > 0
                                ? StretchArea.wholeDisplay(s.getWidth(), s.getHeight())
                                : background == null ? null : new Region(background.getBounds());
                        if (whole != null) {
                            LAYOUT_CALL.set(true);
                            try {
                                Region layout = (Region) build.invoke(p.thisObject, p.args[0], p.args[1], p.args[2], whole,
                                        p.args[4]);
                                if (layout != null) {
                                    LAYOUTS.put(semantic, String.valueOf(p.args[0]), layout);
                                    layoutState = StretchArea.describe(layout) + (s == null ? " size=unreadable" : "");
                                }
                            } catch (ReflectiveOperationException | RuntimeException e) {
                                layoutState = "failed " + e.getClass().getSimpleName();
                            } finally {
                                LAYOUT_CALL.remove();
                            }
                        }
                    }
                    String movableArea;
                    try {
                        Rect m = (Rect) movable.invoke(clockField.get(p.thisObject));
                        movableArea = m == null ? "null" : m.toShortString();
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        movableArea = "unreadable";
                    }
                    ClockHooks.trace("CLOCK_STRETCH_AREA", "scene#" + Integer.toHexString(String.valueOf(p.args[0]).hashCode()),
                            "mode=" + (depth ? "depth" : "samsung") + " background=" + StretchArea.describe((Region) p.args[3])
                                    + " movable=" + movableArea + " region=" + StretchArea.describe(semantic)
                                    + " layout=" + layoutState + (p.hasThrowable() ? " threw" : ""));
                }
            }));
            areaInstalled = true;
            ClockHooks.event("CLOCK_STRETCH_AREA", "installed area=" + profile.areaClass());
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_STRETCH_AREA", "unavailable " + e.getClass().getSimpleName() + " fallback=envelope");
            return false;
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

    /**
     * ut0's rect (its frame is not Samsung's old one any more, see StretchSave) gets its top at the area's
     * top, where getTopMargin draws the clock. Its height is kept and rt0.h is recomputed: one
     * geometry for the solver, ws3's validation, the saved bundle and the drawing.
     */
    private static void placeResult(Object result, Rect movable) {
        try {
            java.lang.reflect.Field k = ClockContract.field(result.getClass(), "k", Rect.class);
            java.lang.reflect.Field h = ClockContract.field(result.getClass(), "h", float.class);
            Rect solved = (Rect) k.get(result);
            if (solved == null) return;
            StretchSave.Placed placed = StretchSave.place(solved, movable);
            if (placed.valid()) {
                k.set(result, placed.clock());
                h.setFloat(result, placed.bottomRatio());
            }
            ClockHooks.trace("CLOCK_DEPTH_SOLVER", "placed", "solved=" + solved.toShortString() + " clock="
                    + placed.clock().toShortString() + " movable=" + movable.toShortString()
                    + " bottomRatio=" + placed.bottomRatio() + " valid=" + placed.valid());
        } catch (ReflectiveOperationException | RuntimeException e) {
            ClockHooks.trace("CLOCK_DEPTH_SOLVER", "placed", "unavailable " + e.getClass().getSimpleName());
        }
    }

    private static Rect resultRect(Object result) {
        try {
            return (Rect) ClockContract.field(result.getClass(), "k", Rect.class).get(result);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /**
     * aod.yc6.a(scene, gravity, hMargin, bottomRatio, heights, maxLimit, scale, areaRatio, q49): the
     * save ws3 makes only after its geometry check. Its call is the persistence stage.
     */
    private static boolean installPersist(ClassLoader aod, ClockContract.AodVersionProfile profile) {
        try {
            Class<?> saver = ClockContract.owned(aod, profile.saverClass());
            Class<?> q49 = ClockContract.owned(aod, profile.saverContextClass());
            Method save = ClockContract.method(saver, "a", String.class, String.class, Integer.class, Float.class,
                    Float.class, List.class, Float.class, Float.class, android.graphics.RectF.class, q49);
            HOOKS.add(ClockHooks.hookMethod(save, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (!ClockHooks.loaderActive(aod) || p.hasThrowable()) return;
                    StretchSave.Stage stage = StretchSave.LEDGER.persisted(String.valueOf(p.args[0]), (List<?>) p.args[4]);
                    if (stage == StretchSave.Stage.PERSISTED)
                        WakeGeometry.persisted(DepthPolicy.token(p.args[0]), (List<?>) p.args[4]);
                    ClockHooks.event("CLOCK_STRETCH_SAVE", "persisted scene#"
                            + Integer.toHexString(String.valueOf(p.args[0]).hashCode()) + " heights=" + p.args[4]
                            + " bottomRatio=" + p.args[3] + " " + StretchSave.LEDGER.describe()
                            + (stage == StretchSave.Stage.PERSISTED ? "" : " notTheLastValidSolve"));
                }
            }));
            ClockHooks.event("CLOCK_STRETCH_SAVE", "installed");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_STRETCH_SAVE", "unavailable " + e.getClass().getSimpleName() + ":" + e.getMessage());
            return false;
        }
    }

    /** Swaps the solver's max rects for this call; false when Samsung's list is immutable. */
    @SuppressWarnings("unchecked")

    private static boolean swapMax(XC_MethodHook.MethodHookParam p, List<Rect> list, Rect[] taller) {
        Rect[] saved = list.toArray(new Rect[0]);
        try {
            for (int i = 0; i < taller.length; i++) list.set(i, taller[i]);
        } catch (UnsupportedOperationException | IndexOutOfBoundsException e) {
            for (int i = 0; i < saved.length && i < list.size(); i++) {
                try {
                    list.set(i, saved[i]);
                } catch (RuntimeException ignored) {
                    break;
                }
            }
            return false;
        }
        p.setObjectExtra("oulg.maxList", list);
        p.setObjectExtra("oulg.maxSaved", saved);
        return true;
    }

    @SuppressWarnings("unchecked")
    private static void restoreMax(XC_MethodHook.MethodHookParam p) {
        Object list = p.getObjectExtra("oulg.maxList"), saved = p.getObjectExtra("oulg.maxSaved");
        if (!(list instanceof List<?> l) || !(saved instanceof Rect[] s)) return;
        for (int i = 0; i < s.length; i++) ((List<Rect>) l).set(i, s[i]);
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
