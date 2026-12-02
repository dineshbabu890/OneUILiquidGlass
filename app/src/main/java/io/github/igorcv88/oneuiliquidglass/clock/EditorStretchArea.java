package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Rect;
import android.graphics.Region;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Editor (Dressroom) side of the Depth layout (round 17, C1 revised, and A4).
 *
 * <p>Dressroom 3.0.10.38, decompiled: the editor never calls the AOD solver ({@code aod.fa6}). Its
 * {@code EditorStretchAreaMediatorImpl} ({@code p8.h0}) runs two pipelines of {@code ql.c} stages
 * ({@code b} = next stage): {@code PreviewStretchAreaDetector} ({@code mb.d}: ObjectRegion →
 * wallpaperCropRect → DrawingSize → frameHideObject → FrameBase → FrameBottom → DrawingSize →
 * ExclusiveRegion → StretchMeasure → notify) and {@code StretchBgRegionAreaProcess} ({@code mb.c}:
 * BgRegion → BgRegionCropRect → … → ExclusiveRegion → StretchMeasure). StretchMeasure
 * ({@code mb.b} case 4, the AOD algorithm, {@link StretchArea#solve}) returns
 * {@code pl.a(type, measureData, resultRects, region)} whose region is its own input; the result
 * reaches {@code vo.t}, which writes {@code fontHeight}/{@code fontHeightRects} and stores that
 * region as {@code PositionSuggestionData.regionValue} (read back by the clock position flow).</p>
 *
 * <p>With Depth, no stage of the photo's semantic chain is changed. Only StretchMeasure's input is
 * swapped for the layout region (the last DrawingSize frame minus the ExclusiveRegion stage's
 * exclusion, no subject; {@link StretchArea#uniformLayout} with the lock screen's expansion), and
 * its result is rebuilt with the original semantic region, so regionValue keeps Samsung's meaning.
 * Sizes and exclusions are recorded per measure-stage instance (each pipeline owns its stages).
 * Off: untouched. Frame wallpapers whose frame paths clip the region are not modelled: that clip
 * is absent from the layout. Nothing of the image is read; logs carry bounds and counts.</p>
 */
final class EditorStretchArea {
    static final long DRESSROOM_VERSION = 301038000L;
    static final String EXCLUSIVE = "Stretch__ExclusiveRegionProcess";
    private static boolean installed;
    /** R19: install state for every config line (the install line is lost when Dressroom predates a log). */
    private static volatile String status = "notInstalled";
    /** R19: StretchMeasure runs seen by the pipeline (ql.c.e) vs. reached by the stage hook (d). */
    private static final java.util.concurrent.atomic.AtomicInteger RUNS = new java.util.concurrent.atomic.AtomicInteger(),
            HOOKED = new java.util.concurrent.atomic.AtomicInteger();

    static String status() {
        return "stretch=" + status + " measureRuns=" + RUNS.get() + " measureHooked=" + HOOKED.get()
                + " loader=" + loaderName;
    }

    private static volatile String loaderName = "none";
    private static volatile Boolean supported;
    private static Field tag, next;
    private static final Map<Object, int[]> SIZE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Region> EXCLUDED = Collections.synchronizedMap(new WeakHashMap<>());

    static synchronized void install(ClassLoader dressroom) {
        if (installed) return;
        installed = true;
        String step = "ql.c";
        try {
            Class<?> stage = Class.forName("ql.c", false, dressroom);
            step = "ql.c#a:String";
            tag = ClockContract.field(stage, "a", String.class);
            step = "ql.c#b:ql.c";
            next = ClockContract.field(stage, "b", stage);
            step = "ql.h";
            Class<?> drawing = Class.forName("ql.h", false, dressroom);
            if (drawing.getSuperclass() != stage) throw new ClassNotFoundException("ql.h extends " + drawing.getSuperclass());
            // R18 (E1 log: "unavailable NoSuchMethodException"): ql.h declares Region d(Region, Size);
            // its d(Object, Object) is the compiler's synthetic bridge, which the contract lookup
            // rightly skips. Every hook below was missing, so the editor ran Samsung's stretch.
            step = "ql.h#d(Region,Size):Region";
            XposedBridge.hookMethod(ClockContract.method(drawing, "d", Region.class, Region.class,
                    android.util.Size.class), SIZE_HOOK);
            int hooked = 1;
            for (String name : new String[] {"mb.a", "mb.b"}) {
                step = name;
                Class<?> c = Class.forName(name, false, dressroom);
                if (c.getSuperclass() != stage) throw new ClassNotFoundException(name + " extends " + c.getSuperclass());
                step = name + "#d(Object,Object):Object";
                Method d = ClockContract.method(c, "d", Object.class, Object.class, Object.class);
                XposedBridge.hookMethod(d, HOOK);
                hooked++;
            }
            // R19 (E2: Samsung's StretchMeasure ran 4084 times, no module stage line). The pipeline's
            // own executor, the final ql.c.e(long, Object), counts every run; deoptimized so the
            // virtual d() call it makes cannot be inlined past the stage hooks.
            step = "ql.c#e(long,Object):void";
            Method exec = ClockContract.method(stage, "e", void.class, long.class, Object.class);
            XposedBridge.hookMethod(exec, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!StretchArea.EDITOR_MEASURE.equals(tagOf(p.thisObject))) return;
                    RUNS.incrementAndGet();
                    lastMeasure = new java.lang.ref.WeakReference<>(p.thisObject);
                }
            });
            ClockHooks.deoptimize(exec);
            loaderName = dressroom.getClass().getSimpleName() + "@" + Integer.toHexString(System.identityHashCode(dressroom));
            status = "installed:" + hooked;
            ClockHooks.event("CLOCK_EDITOR_STRETCH", "installed stages=" + hooked + " process="
                    + android.app.Application.getProcessName() + " loader=" + loaderName);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            status = "unavailable:" + step;
            ClockHooks.event("CLOCK_EDITOR_STRETCH", "unavailable " + e.getClass().getSimpleName() + " at=" + step
                    + " detail=" + e.getMessage());
        }
    }

    /** Obfuscated names are pinned to the decompiled Dressroom build. */
    static boolean supported() {
        Boolean s = supported;
        if (s != null) return s;
        long version = -1;
        try {
            android.app.Application app = android.app.AndroidAppHelper.currentApplication();
            if (app != null) {
                version = app.getPackageManager().getPackageInfo(DepthProducer.PACKAGE, 0).getLongVersionCode();
                // The stretch pipeline may run before the clock plugin loads (where the editor's
                // configuration read starts otherwise): start it here too (idempotent).
                if (version == DRESSROOM_VERSION)
                    io.github.igorcv88.oneuiliquidglass.config.ConfigClient.startReadOnly(app);
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException ignored) {
            // Unknown version: not supported.
        }
        s = version == DRESSROOM_VERSION;
        supported = s;
        if (!s) ClockHooks.event("CLOCK_EDITOR_STRETCH", "unsupported dressroomVersion=" + version);
        return s;
    }

    private static String tagOf(Object stage) {
        try {
            return stage == null ? null : (String) tag.get(stage);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Object nextOf(Object stage) {
        try {
            return stage == null ? null : next.get(stage);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** The StretchMeasure stage reached from {@code stage} through ExclusiveRegion only, else null. */
    private static Object measureAfter(Object stage) {
        Object n = nextOf(stage);
        if (EXCLUSIVE.equals(tagOf(n))) n = nextOf(n);
        return StretchArea.EDITOR_MEASURE.equals(tagOf(n)) ? n : null;
    }

    /** Last DrawingSize before ExclusiveRegion: the frame the measure stage's rects live in. */
    private static final XC_MethodHook SIZE_HOOK = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || !supported()) return;
            Object measure = measureAfter(p.thisObject);
            if (measure != null && p.args[1] instanceof android.util.Size size)
                SIZE.put(measure, new int[] {size.getWidth(), size.getHeight()});
        }
    };

    private static final XC_MethodHook HOOK = new XC_MethodHook() {
        @Override protected void beforeHookedMethod(MethodHookParam p) {
            if (!supported()) return;
            String name = tagOf(p.thisObject);
            if (EXCLUSIVE.equals(name)) {
                Object measure = nextOf(p.thisObject);
                if (StretchArea.EDITOR_MEASURE.equals(tagOf(measure)))
                    EXCLUDED.put(measure, p.args[1] instanceof Region r ? new Region(r) : null);
            } else if (StretchArea.EDITOR_MEASURE.equals(name)) {
                HOOKED.incrementAndGet();
                lastMeasure = new java.lang.ref.WeakReference<>(p.thisObject);
                swapIn(p);
            }
        }

        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (!supported()) return;
            String name = tagOf(p.thisObject);
            if (StretchArea.editorFreeStage(name)) {
                crop(p, name);
            } else if (StretchArea.EDITOR_MEASURE.equals(name)) {
                restore(p);
                measured(p);
            }
        }
    };

    /** StretchMeasure input: the layout region (subject-free, uniform); the semantic one kept aside. */
    private static void swapIn(XC_MethodHook.MethodHookParam p) {
        if (io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision() == 0) {
            // R17b (owner: the preview ignored the expansion and stretched too far): the first
            // measure can run before the editor's first configuration read, i.e. with Depth "off"
            // and the default expansion. Measured again as soon as the configuration arrives.
            configPending = true;
            once("CLOCK_EDITOR_STRETCH_LAYOUT", "mode=pending", "reason=noConfig");
            return;
        }
        if (!ClockHooks.enabled(ProductFlags.CLOCK_DEPTH) || !(p.args[0] instanceof Region semantic) || p.args[1] == null)
            return;
        int[] size = SIZE.get(p.thisObject);
        if (size == null || size[0] <= 0 || size[1] <= 0) {
            once("CLOCK_EDITOR_STRETCH_LAYOUT", "mode=depth", "unavailable reason=noDrawingSize");
            return;
        }
        Region layout = new Region(0, 0, size[0], size[1]);
        Region excluded = EXCLUDED.get(p.thisObject);
        if (excluded != null && !excluded.isEmpty()) layout.op(excluded, Region.Op.DIFFERENCE);
        Region uniform = layout;
        float expansion = StretchExclusion.expansion();
        String beyond = "";
        try {
            Rect[] min = (Rect[]) field(p.args[1], "a"), max = (Rect[]) field(p.args[1], "b");
            StretchArea.Expansion e = StretchArea.expand(layout, min, max, expansion);
            uniform = e.layout();
            beyond = " target=" + e.target();
            if (e.beyond()) {
                // R19: same as the lock screen: taller max rects for this measure only.
                p.setObjectExtra("oulg.maxSaved", max.clone());
                p.setObjectExtra("oulg.maxArray", max);
                System.arraycopy(e.max(), 0, max, 0, max.length);
                beyond += " beyondMax";
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Rects unreadable: the subject-free layout without the uniform cap (logged: this
            // fills to Samsung's max rects whatever the expansion is).
            once("CLOCK_EDITOR_STRETCH_LAYOUT", "uniform", "unavailable " + e.getClass().getSimpleName());
        }
        p.setObjectExtra("oulg.semantic", semantic);
        p.args[0] = uniform;
        once("CLOCK_EDITOR_STRETCH_LAYOUT", "mode=depth", "frame=" + size[0] + "x" + size[1] + " excluded="
                + StretchArea.describe(excluded) + " semantic=" + StretchArea.describe(semantic) + " layout="
                + StretchArea.describe(uniform) + " expansion=" + Math.round(expansion * 100) + "%" + beyond);
    }

    /** The result carries the photo's semantic region again (regionValue); geometry from the layout. */
    private static void restore(XC_MethodHook.MethodHookParam p) {
        if (p.getObjectExtra("oulg.maxArray") instanceof Rect[] max && p.getObjectExtra("oulg.maxSaved") instanceof Rect[] s)
            System.arraycopy(s, 0, max, 0, max.length);
        Object semantic = p.getObjectExtra("oulg.semantic");
        Object out = p.getResult();
        if (semantic == null || out == null || p.hasThrowable()) return;
        try {
            for (java.lang.reflect.Constructor<?> c : out.getClass().getConstructors()) {
                Class<?>[] t = c.getParameterTypes();
                if (t.length == 4 && t[3] == Region.class) {
                    p.setResult(c.newInstance(field(out, "a"), field(out, "b"), field(out, "c"), semantic));
                    return;
                }
            }
            once("CLOCK_EDITOR_STRETCH_LAYOUT", "restore", "failed reason=noConstructor");
        } catch (ReflectiveOperationException | RuntimeException e) {
            once("CLOCK_EDITOR_STRETCH_LAYOUT", "restore", "failed " + e.getClass().getSimpleName());
        }
    }

    private static void crop(XC_MethodHook.MethodHookParam p, String name) {
        Object out = p.getResult();
        if (!(out instanceof Region free) || !(p.args[1] instanceof Rect crop)) return;
        once("CLOCK_EDITOR_STRETCH_AREA", "stage=" + name.substring("Stretch__".length()),
                "mode=" + (ClockHooks.enabled(ProductFlags.CLOCK_DEPTH) ? "depth" : "samsung") + " crop=" + crop.width()
                        + "x" + crop.height() + " free=" + StretchArea.describe(free) + " semantic=unchanged"
                        + " config=" + io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision());
    }

    /** A4: the editor's solver result (type, ceilings, result rects), geometry only. */
    private static void measured(XC_MethodHook.MethodHookParam p) {
        Object out = p.getResult();
        String detail;
        if (out == null) {
            detail = "result=null";
        } else {
            try {
                Object type = field(out, "a");
                Object data = field(out, "b");
                Rect[] result = (Rect[]) field(out, "c");
                Region region = (Region) field(out, "d");
                Rect[] min = (Rect[]) field(data, "a"), max = (Rect[]) field(data, "b");
                detail = "type=" + type + " region=" + StretchArea.describe(region) + " min=" + StretchArea.describe(min)
                        + " max=" + StretchArea.describe(max) + " result=" + StretchArea.describe(result)
                        + " ratio=" + (min == null || result == null ? "?" : StretchArea.heights(min, result, 0, 1f));
            } catch (ReflectiveOperationException | RuntimeException e) {
                detail = "unreadable " + e.getClass().getSimpleName();
            }
        }
        once("CLOCK_EDITOR_STRETCH_SOLVE", "mode=" + (ClockHooks.enabled(ProductFlags.CLOCK_DEPTH) ? "depth" : "samsung"),
                detail);
    }

    private static volatile java.lang.ref.WeakReference<Object> lastMeasure = new java.lang.ref.WeakReference<>(null);
    private static volatile boolean configPending;
    private static String applied;

    /**
     * Editor process, main thread, after a configuration change: when Depth or the expansion
     * changed (or the first measure ran before any configuration), the StretchMeasure stage is run
     * again with its own last input, through Dressroom's pipeline scheduler (`ql.f.b(stage)` →
     * requestProcess → `stage.e(now, stage.d)` on the pipeline's looper, confirmed in 301038000).
     * The preview then follows the slider without reopening the editor.
     */
    static void configChanged() {
        String now = ClockHooks.enabled(ProductFlags.CLOCK_DEPTH) + "|" + StretchExclusion.expansion();
        boolean pending = configPending;
        if (!pending && now.equals(applied)) return;
        boolean first = applied == null;
        applied = now;
        if (first && !pending) return;
        configPending = false;
        Object stage = lastMeasure.get();
        if (stage == null || tag == null) {
            ClockHooks.trace("CLOCK_EDITOR_STRETCH_REMEASURE", "skipped", "reason=noStage " + status());
            return;
        }
        try {
            Field executorField = tag.getDeclaringClass().getDeclaredField("f");
            executorField.setAccessible(true);
            Object executor = executorField.get(stage);
            if (executor == null) throw new NoSuchFieldException("executor");
            for (Method m : executor.getClass().getMethods()) {
                if (m.getName().equals("b") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isInstance(stage)) {
                    m.invoke(executor, stage);
                    synchronized (LAST) { LAST.clear(); }
                    ClockHooks.trace("CLOCK_EDITOR_STRETCH_REMEASURE", "requested",
                            "config=" + now + (pending ? " after=pending" : ""));
                    return;
                }
            }
            throw new NoSuchMethodException("b");
        } catch (ReflectiveOperationException | RuntimeException e) {
            ClockHooks.trace("CLOCK_EDITOR_STRETCH_REMEASURE", "failed", e.getClass().getSimpleName());
        }
    }

    private static final Map<String, String> LAST = new java.util.HashMap<>();

    /** The pipeline re-runs on every editor change: a line is logged only when it differs. */
    private static void once(String event, String context, String detail) {
        String line = context + " " + detail;
        synchronized (LAST) {
            if (line.equals(LAST.put(event + context, line))) return;
        }
        ClockHooks.trace(event, context, detail);
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private EditorStretchArea() {}
}
