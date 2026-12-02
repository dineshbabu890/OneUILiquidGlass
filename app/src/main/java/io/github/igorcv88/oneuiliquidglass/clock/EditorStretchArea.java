package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Rect;
import android.graphics.Region;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Editor (Dressroom) side of the Depth layout (round 17, C1 and A4).
 *
 * <p>Dressroom 3.0.10.38, decompiled: the editor never calls the AOD solver ({@code aod.fa6}). Its
 * {@code EditorStretchAreaMediatorImpl} ({@code p8.h0}) runs two pipelines of {@code ql.c} stages,
 * {@code PreviewStretchAreaDetector} ({@code mb.d}: ObjectRegion → wallpaperCropRect → … →
 * ExclusiveRegion → StretchMeasure) and {@code StretchBgRegionAreaProcess} ({@code mb.c}: BgRegion →
 * BgRegionCropRect → … → ExclusiveRegion → StretchMeasure). The crop stages turn the subject (or
 * Samsung's background region) into the free region in crop space; ExclusiveRegion subtracts the
 * editor's widget/shortcut area; StretchMeasure is the same algorithm as the AOD's ({@link
 * StretchArea#solve}). Its result reaches {@code ApplyStretchResultUseCase} ({@code vo.t}), which
 * writes {@code ClockStretchData.fontHeight} and {@code fontHeightRects}.</p>
 *
 * <p>With Depth, both crop stages answer the whole crop as free, so the preview grows into the same
 * area as the lock screen (exclusions still apply, after). Off: untouched. Stage identity is the
 * tag Samsung gives each stage ({@code "Stretch__" + name}), not the obfuscated class. Nothing of the
 * image is read; logs carry bounds and counts.</p>
 */
final class EditorStretchArea {
    static final long DRESSROOM_VERSION = 301038000L;
    private static boolean installed;
    private static volatile Boolean supported;
    private static Field tag;

    static synchronized void install(ClassLoader dressroom) {
        if (installed) return;
        installed = true;
        try {
            Class<?> stage = Class.forName("ql.c", false, dressroom);
            tag = ClockContract.field(stage, "a", String.class);
            int hooked = 0;
            for (String name : new String[] {"mb.a", "mb.b"}) {
                Class<?> c = Class.forName(name, false, dressroom);
                if (c.getSuperclass() != stage) throw new ClassNotFoundException(name + " stage");
                Method d = ClockContract.method(c, "d", Object.class, Object.class, Object.class);
                XposedBridge.hookMethod(d, HOOK);
                hooked++;
            }
            ClockHooks.event("CLOCK_EDITOR_STRETCH", "installed stages=" + hooked);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_EDITOR_STRETCH", "unavailable " + e.getClass().getSimpleName());
        }
    }

    /** Obfuscated names are pinned to the decompiled Dressroom build. */
    private static boolean supported() {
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

    private static final XC_MethodHook HOOK = new XC_MethodHook() {
        @Override protected void afterHookedMethod(MethodHookParam p) {
            if (p.hasThrowable() || !supported()) return;
            String name;
            try {
                name = (String) tag.get(p.thisObject);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return;
            }
            if (StretchArea.editorFreeStage(name)) crop(p, name);
            else if (StretchArea.EDITOR_MEASURE.equals(name)) measured(p);
        }
    };

    private static void crop(XC_MethodHook.MethodHookParam p, String name) {
        Object out = p.getResult();
        if (!(out instanceof Region free) || !(p.args[1] instanceof Rect crop)) return;
        boolean depth = ClockHooks.enabled(ProductFlags.CLOCK_DEPTH);
        Region whole = depth ? StretchArea.wholeCrop(crop) : null;
        if (whole != null) p.setResult(whole);
        once("CLOCK_EDITOR_STRETCH_AREA", "stage=" + name.substring("Stretch__".length()),
                "mode=" + (depth ? "depth" : "samsung") + " crop=" + crop.width() + "x" + crop.height()
                        + " free=" + StretchArea.describe(free) + (whole != null ? "->whole" : "")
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

    private static final java.util.Map<String, String> LAST = new java.util.HashMap<>();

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
