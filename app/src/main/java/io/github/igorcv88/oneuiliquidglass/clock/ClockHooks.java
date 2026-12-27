package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewParent;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicLong;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class ClockHooks {
    private static final String TAG = "OULG_CLOCK";
    private static final String PLUGIN_MANAGER = "com.android.systemui.facewidget.plugin.PluginFaceWidgetManager";
    private static final String PLUGIN_INTERFACE = "com.android.systemui.plugins.Plugin";
    private static final String PLUGIN = "com.samsung.android.app.facewidget.plugin.PluginKeyguardStatusViewImpl";
    private static final AtomicLong TRACE_IDS = new AtomicLong();
    private static final String TRANSACTION = "oulg.clock.draw";

    /**
     * The lock wallpaper's current scene token (WallpaperScene: scene id, or wake epoch), under which
     * the clock's texture and LockWallpaperTone are valid. Main thread; cached 250 ms.
     */
    public static String lockSceneToken(android.content.Context context) {
        return WallpaperScene.token(context);
    }
    private static final String SCOPE = "oulg.clock.widgetScope";
    private static final String DEPTH = "oulg.clock.depth";
    private static final Set<String> TIME_IDS = Set.of("common_hour", "common_minute", "common_colon",
            "common_sec_colon", "common_second", "common_hourMin", "common_hourMinSec", "common_hour10th",
            "common_hour1st", "common_minute10th", "common_minute1st", "common_stretch_hour10th",
            "common_stretch_hour1st", "common_stretch_colon", "common_stretch_minute10th", "common_stretch_minute1st");
    private static final Map<View, Glyph> GLYPHS = new WeakHashMap<>();
    /** Every digit slot that reached onDraw, admitted or not: a toggle must re-record all of them. */
    private static final Map<View, Boolean> SEEN = new WeakHashMap<>();
    private static final Map<String, Long> LAST_EVENTS = new HashMap<>();
    private static final Paint OUTLINE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Field worker: visible slots first, bounded droppable prewarm lane second. */
    private static final GeometryJobs.Worker FIELDS = new GeometryJobs.Worker("oulg-clock-path");
    /** Main thread only. Exact fields per glyph shape, shared by all slots and reused across minutes. */
    /**
     * Round 14: 8 MB held about eleven tall fields once the raster went to 448 px (two ARGB rasters,
     * ~0.7 MB each glyph), so the prewarmed figures evicted one another and the next minute's digit
     * started flat. 24 MB keeps the eleven figures for a few sizes/weights; still bounded.
     */
    private static final GeometryCache CACHE = new GeometryCache(24L << 20);
    /** Shapes whose field is being computed (main thread only). */
    private static final Set<Contour> PENDING = new java.util.HashSet<>();
    /** Bounded re-records after a transient rejection, per slot (main thread only). */
    private static final Map<View, Integer> RECOVERY = new WeakHashMap<>();
    private static final int RECOVERY_LIMIT = 6;
    private static final long RECOVERY_DELAY_MS = 250L;
    private static GlyphGlass.Geometry flat;
    private static volatile GlyphGlass.Profile profile;

    /** The owner's material, rebuilt only when the configuration changes. */
    static GlyphGlass.Profile profile() {
        GlyphGlass.Profile p = profile;
        if (p == null) profile = p = GlyphGlass.Profile.of(ClockSettings.values(ConfigClient::override));
        return p;
    }
    private static boolean depthWasOff = true;
    private static String lastDepthModeConfig;
    /** Expansion the last Depth measurement used (StretchExclusion.expansion). */
    private static float depthExpansion = Float.NaN;
    /** R20: padlock and clock-top settings the Depth heights were measured for (the lift). */
    private static String depthComposition = LockLayout.compositionKey();
    private static final int VISIBLE_GLYPH_LIMIT = 16;
    private static volatile ClockBackdrop backdrop;
    private static volatile Binding binding;
    private static volatile boolean unlockedShade;
    private static volatile boolean deferredLayerCapture;

    // A show-when-locked activity can wake the display with keyguard still locked.
    // In BAR_SHADE the layer below SystemUI can be the activity itself.
    static boolean layerCaptureAllowed() {
        if (!unlockedShade) return true;
        deferredLayerCapture = true;
        return false;
    }

    /** Round 12: see {@link ShadeOverLock}. Released: measured again at rest. */
    public static void onShadeOverLock(boolean on) {
        if (editorProcess || ShadeOverLock.on == on) return;
        ShadeOverLock.on = on;
        if (!on) invalidateGlyphs();
    }

    /** The same SystemUI status transition already observed by notification hooks. */
    public static void onStatusBarStateChanged(boolean unlocked) {
        if (editorProcess) return;
        unlockedShade = unlocked;
        if (!unlocked) {
            if (deferredLayerCapture) MAIN.post(() -> {
                if (unlockedShade || !deferredLayerCapture) return;
                deferredLayerCapture = false;
                ClockBackdrop source = backdrop;
                if (source != null && enabled(ProductFlags.CLOCK_GLASS)) {
                    source.verify("keyguardReturn");
                    invalidateGlyphs();
                }
            });
            return;
        }
        Runnable release = () -> {
            Binding current = binding;
            if (current != null && unlockedShade) current.pathBlur.clear();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) release.run();
        else MAIN.post(release);
    }
    /** Pure-Java hook disposal handle (decoupled from compileOnly Xposed API for host tests). */
    interface HookHandle {
        void unhook();
    }

    /** Hook installation abstraction: XposedBridge in production, fake registrar in host tests. */
    interface HookRegistrar {
        HookHandle hook(Member member, Object callback);
        void deoptimize(Method method);
    }

    private static final HookRegistrar XPOSED_HOOKS = new HookRegistrar() {
        @Override public HookHandle hook(Member member, Object callback) {
            XC_MethodHook hook = (XC_MethodHook) ((java.util.function.Supplier<?>) callback).get();
            XC_MethodHook.Unhook unhook = XposedBridge.hookMethod(member, hook);
            return unhook::unhook;
        }

        @Override public void deoptimize(Method method) {
            try {
                XposedBridge.class.getMethod("deoptimizeMethod", Member.class).invoke(null, method);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                event("CLOCK_DEOPT_UNAVAILABLE", method.getName());
            }
        }
    };

    static volatile HookRegistrar hookRegistrar = XPOSED_HOOKS;

    static HookHandle hookMethod(Member member, java.util.function.Supplier<XC_MethodHook> callback) {
        return hookRegistrar.hook(member, callback);
    }

    private static final AtomicLong BINDING_GENERATIONS = new AtomicLong();
    private static volatile Context lastSystemUiContext;
    private static boolean installed;
    /** Dressroom process: the lock-screen editor's clock (same AOD plugin code, editor scene backdrop). */
    static volatile boolean editorProcess;
    private static volatile EditorBackdrop editor;

    private static String processLabel() {
        return editorProcess ? "editor" : "systemui";
    }

    private static void admissionEvent(String eventName, String reason, long observedVersion,
            long generation, String target) {
        StringBuilder detail = new StringBuilder();
        detail.append("reason=").append(reason)
                .append(" process=").append(processLabel())
                .append(" observedVersion=").append(observedVersion)
                .append(" supportedVersions=").append(ClockContract.supportedAodVersionsText())
                .append(" generation=").append(generation);
        if (target != null && !target.isEmpty()) detail.append(" target=").append(target);
        eventRateLimited(eventName + ":" + reason, eventName, detail.toString());
    }

    private static long queryAodVersion(Context context) throws PackageManager.NameNotFoundException {
        if (context == null || context.getPackageManager() == null) {
            throw new PackageManager.NameNotFoundException(ClockContract.AOD);
        }
        return context.getPackageManager().getPackageInfo(ClockContract.AOD, 0).getLongVersionCode();
    }

    /**
     * Lock-screen editor (Dressroom). Dressroom's ClockManager loads the AOD APK's ClockProvider into
     * its own process through a PathClassLoader; the editor's clock views are those classes. The
     * same glyph hooks are bound to that loader once {@code ClockManager.loadPlugin} returns, with the
     * editor scene as backdrop and depth source. Configuration is read, never reported, from here.
     */
    public static synchronized void installEditor(ClassLoader dressroom) {
        if (installed) return;
        editorProcess = true;
        if (!ClockContract.supportedDevice()) {
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "unsupportedDevice", -1L, 0L, null);
            return;
        }
        installed = true;
        try {
            Class<?> manager = Class.forName("com.samsung.android.clockpack.plugins.clock.ClockManager", false, dressroom);
            Method load = manager.getDeclaredMethod("loadPlugin", android.content.ComponentName.class);
            Field app = manager.getDeclaredField("appContext");
            app.setAccessible(true);
            hookMethod(load, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object provider = p.getResult();
                    if (provider == null) return;
                    android.content.ComponentName component = (android.content.ComponentName) p.args[0];
                    trace("CLOCK_EDITOR_PLUGIN", "component=" + (component == null ? null : component.flattenToShortString()),
                            "provider=" + provider.getClass().getSimpleName());
                    if (component == null || !ClockContract.AOD.equals(component.getPackageName())) return;
                    try {
                        Context context = (Context) app.get(p.thisObject);
                        if (context == null) {
                            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "nullContext", -1L, 0L, "ClockManager#appContext");
                            return;
                        }
                        io.github.igorcv88.oneuiliquidglass.config.ConfigClient.startReadOnly(context);
                        bindEditor(context, provider.getClass().getClassLoader(), dressroom);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "hookFailure", -1L, 0L, e.getClass().getSimpleName());
                    }
                }
            });
            Method view = manager.getDeclaredMethod("getClockView", int.class, int.class);
            hookMethod(view, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object clock = p.getResult();
                    trace("CLOCK_EDITOR_CLOCKVIEW", "type=" + p.args[0] + " category=" + p.args[1],
                            "view=" + (clock == null ? "null" : clock.getClass().getSimpleName()) + " bound=" + (binding != null));
                    if (clock == null) return;
                    ClassLoader clockLoader = clock.getClass().getClassLoader();
                    Binding current = binding;
                    if (current != null && !current.disposed && current.active && current.loader == clockLoader) return;
                    // The provider may come from Dressroom's static cache (no loadPlugin this time),
                    // or a new loader may have replaced an earlier one.
                    try {
                        Context context = (Context) app.get(p.thisObject);
                        if (context == null) {
                            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "nullContext", -1L, 0L, "ClockManager#appContext");
                            return;
                        }
                        io.github.igorcv88.oneuiliquidglass.config.ConfigClient.startReadOnly(context);
                        bindEditor(context, clockLoader, dressroom);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                        admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "hookFailure", -1L, 0L, "bind:" + e.getClass().getSimpleName());
                    }
                }
            });
            trace("CLOCK_EDITOR_INSTALLED", "process=" + android.app.Application.getProcessName(), "build=" + BuildId.get());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "contractMismatch", -1L, 0L, e.getClass().getSimpleName());
        }
    }

    /** Dressroom process: the editor's stretch pipeline (its own classes, not the AOD plugin's). */
    public static void installEditorStretch(ClassLoader dressroom) {
        if (!ClockContract.supportedDevice()) return;
        EditorStretchArea.install(dressroom);
        EditorNativeSubject.install(dressroom);
    }

    static synchronized boolean bindEditor(Context context, ClassLoader loader, ClassLoader dressroom) {
        if (loader == null) {
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "nullLoader", -1L, 0L, null);
            return false;
        }
        Binding existing = binding;
        if (existing != null && !existing.disposed && existing.loader == loader) {
            existing.active = true;
            existing.prime();
            return true;
        }
        long version;
        try {
            version = queryAodVersion(context);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            if (existing != null) {
                existing.dispose("packageLookupFailed");
                binding = null;
            }
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "packageLookupFailed", -1L, 0L, ClockContract.AOD);
            return false;
        }
        ClockContract.AodVersionProfile profile = ClockContract.profileFor(version);
        if (profile == null) {
            if (existing != null) {
                existing.dispose("unsupportedAodVersion");
                binding = null;
            }
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "unsupportedAodVersion", version, 0L, null);
            return false;
        }
        ClockContract.CoreContract core;
        try {
            core = ClockContract.preflightCore(loader, profile, false);
        } catch (ClockContract.ContractException e) {
            if (existing != null) {
                existing.dispose("contractMismatch");
                binding = null;
            }
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "contractMismatch", version, 0L, e.target);
            return false;
        }
        long replacedGen = 0L;
        if (existing != null) {
            replacedGen = existing.generation;
            existing.dispose("replacedLoader");
            binding = null;
        }
        long gen = BINDING_GENERATIONS.incrementAndGet();
        try {
            if (dressroom != null) editor = new EditorBackdrop(dressroom);
            Binding next = new Binding(loader, profile, core, gen, true);
            binding = next;
            next.prime();
            trace("CLOCK_EDITOR_BOUND", "pluginVersion=" + version + " generation=" + gen
                    + (replacedGen > 0 ? " replacedGeneration=" + replacedGen : ""),
                    "capabilities=" + next.capabilitiesSummary + " build=" + BuildId.get());
            return true;
        } catch (RuntimeException | LinkageError e) {
            admissionEvent("CLOCK_EDITOR_UNAVAILABLE", "hookFailure", version, gen, e.getClass().getSimpleName());
            return false;
        }
    }

    /** Any attached glyph view (main thread), for a context. */
    static View anyGlyphView() {
        for (View v : GLYPHS.keySet()) if (v.isAttachedToWindow()) return v;
        return null;
    }

    static {
        OUTLINE.setStyle(Paint.Style.STROKE);
        OUTLINE.setStrokeWidth(1.5f);
        OUTLINE.setColor(0xff50f7ce);
    }

    public static synchronized void install(ClassLoader systemUi) {
        if (installed) return;
        if (!ClockContract.supportedDevice()) {
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "unsupportedDevice", -1L, 0L, null);
            return;
        }
        installed = true;
        try {
            Class<?> manager = ClockContract.owned(systemUi, PLUGIN_MANAGER);
            Class<?> plugin = ClockContract.owned(systemUi, PLUGIN_INTERFACE);
            Class<?> wrapper = ClockContract.owned(systemUi, "com.android.systemui.plugins.PluginWrapper");
            Method unwrap = ClockContract.method(wrapper, "getPlugin", Object.class);
            Method connected = ClockContract.method(manager, "onPluginConnected", void.class,
                    plugin, Context.class);
            Method disconnected = ClockContract.method(manager, "onPluginDisconnected", void.class, plugin);
            hookMethod(connected, () -> new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Context context = (Context) p.args[1];
                    Object instance = p.args[0];
                    if (instance == null || context == null) {
                        admissionEvent("CLOCK_LOADER_UNAVAILABLE", "nullPluginContext", -1L, 0L, PLUGIN_MANAGER);
                        return;
                    }
                    if (!ClockContract.AOD.equals(context.getPackageName())) return;
                    ClassLoader loader = pluginLoader(instance, wrapper, unwrap);
                    if (loader != null) bind(context, loader);
                }
            });
            hookMethod(disconnected, () -> new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args[0] == null) return;
                    ClassLoader loader = pluginLoader(p.args[0], wrapper, unwrap);
                    if (loader != null) disconnect(loader);
                }
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "contractMismatch", -1L, 0L, e.getClass().getSimpleName());
            return;
        }
        try {
            backdrop = new ClockBackdrop(systemUi);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            event("CLOCK_BACKDROP_UNAVAILABLE", e.getClass().getSimpleName());
        }
    }

    private static ClassLoader pluginLoader(Object instance, Class<?> wrapper, Method unwrap) {
        try {
            Object original = wrapper.isInstance(instance) ? unwrap.invoke(instance) : instance;
            if (original == null || !PLUGIN.equals(original.getClass().getName())) {
                String actual = original == null ? "null" : original.getClass().getName();
                admissionEvent("CLOCK_LOADER_UNAVAILABLE", "wrongPlugin", -1L, 0L, actual);
                return null;
            }
            return original.getClass().getClassLoader();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "contractMismatch", -1L, 0L, "PluginWrapper:" + e.getClass().getSimpleName());
            return null;
        }
    }

    static void deoptimize(Method method) {
        hookRegistrar.deoptimize(method);
    }

    static boolean loaderActive(ClassLoader loader) {
        Binding current = binding;
        return current != null && !current.disposed && current.active && current.loader == loader;
    }

    static synchronized void disconnect(ClassLoader loader) {
        Binding current = binding;
        if (current == null || current.disposed || current.loader != loader) return;
        current.deactivate("disconnect");
        admissionEvent("CLOCK_LOADER_DISCONNECTED", "disconnect", current.aodVersion, current.generation, null);
        if (!editorProcess) {
            ClockStatus.binding(lastSystemUiContext, ClockStatus.STATE_DISCONNECTED, current.aodVersion,
                    "disconnect", current.capabilitiesSummary, current.generation);
        }
    }

    @SuppressWarnings("deprecation")
    static synchronized boolean bind(Context context, ClassLoader instanceLoader) {
        Context appCtx = context == null ? null
                : (context.getApplicationContext() != null ? context.getApplicationContext() : context);
        if (appCtx != null) lastSystemUiContext = appCtx;
        ClassLoader loader = context == null ? null : context.getClassLoader();
        if (loader == null || instanceLoader == null) {
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "nullLoader", -1L, 0L, null);
            ClockStatus.binding(appCtx, ClockStatus.STATE_FALLBACK, -1L, "nullLoader", "renderer=fallback", 0L);
            return false;
        }
        if (loader != instanceLoader) {
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "contextLoaderMismatch", -1L, 0L,
                    loader.getClass().getSimpleName() + "!=" + instanceLoader.getClass().getSimpleName());
            ClockStatus.binding(appCtx, ClockStatus.STATE_FALLBACK, -1L, "contextLoaderMismatch", "renderer=fallback", 0L);
            return false;
        }
        Binding existing = binding;
        if (existing != null && !existing.disposed && existing.loader == loader) {
            boolean wasInactive = !existing.active;
            existing.active = true;
            existing.prime();
            MAIN.post(ClockHooks::reconcileSamsungBlur);
            if (wasInactive) {
                MAIN.post(ClockHooks::invalidateGlyphs);
                ClockStatus.binding(appCtx, ClockStatus.STATE_BOUND, existing.aodVersion,
                        existing.recorderAvailable() ? "ok" : "recorderContract",
                        existing.capabilitiesSummary, existing.generation);
                event("CLOCK_LOADER_RESOLVED", "reason=reconnectedSameLoader pluginVersion=" + existing.aodVersion
                        + " generation=" + existing.generation + " capabilities=" + existing.capabilitiesSummary
                        + " build=" + BuildId.get());
            }
            return true;
        }
        long version;
        try {
            version = queryAodVersion(context);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            if (existing != null) {
                existing.dispose("packageLookupFailed");
                binding = null;
            }
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "packageLookupFailed", -1L, 0L, ClockContract.AOD);
            ClockStatus.binding(appCtx, ClockStatus.STATE_FALLBACK, -1L, "packageLookupFailed", "renderer=fallback", 0L);
            return false;
        }
        ClockContract.AodVersionProfile profile = ClockContract.profileFor(version);
        if (profile == null) {
            if (existing != null) {
                existing.dispose("unsupportedAodVersion");
                binding = null;
            }
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "unsupportedAodVersion", version, 0L, null);
            ClockStatus.binding(appCtx, ClockStatus.STATE_FALLBACK, version, "unsupportedAodVersion", "renderer=fallback", 0L);
            return false;
        }
        ClockContract.CoreContract core;
        try {
            core = ClockContract.preflightCore(loader, profile, true);
        } catch (ClockContract.ContractException e) {
            if (existing != null) {
                existing.dispose("contractMismatch");
                binding = null;
            }
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "contractMismatch", version, 0L, e.target);
            ClockStatus.binding(appCtx, ClockStatus.STATE_FALLBACK, version, "contractMismatch:" + e.target,
                    "renderer=fallback", 0L);
            return false;
        }
        long replacedGen = 0L;
        if (existing != null) {
            replacedGen = existing.generation;
            existing.dispose("replacedLoader");
            binding = null;
        }
        long gen = BINDING_GENERATIONS.incrementAndGet();
        try {
            Binding next = new Binding(loader, profile, core, gen, false);
            binding = next;
            next.prime();
            MAIN.post(ClockHooks::reconcileSamsungBlur);
            MAIN.post(ClockHooks::invalidateGlyphs);
            ClockStatus.binding(appCtx, ClockStatus.STATE_BOUND, version,
                    next.recorderAvailable() ? "ok" : "recorderContract",
                    next.capabilitiesSummary, gen);
            event("CLOCK_LOADER_RESOLVED", "pluginVersion=" + version + " generation=" + gen
                    + (replacedGen > 0 ? " replacedGeneration=" + replacedGen : "")
                    + " capabilities=" + next.capabilitiesSummary + " build=" + BuildId.get());
            return true;
        } catch (RuntimeException | LinkageError e) {
            admissionEvent("CLOCK_LOADER_UNAVAILABLE", "hookFailure", version, gen, e.getClass().getSimpleName());
            ClockStatus.binding(appCtx, ClockStatus.STATE_FALLBACK, version, "hookFailure:" + e.getClass().getSimpleName(),
                    "renderer=fallback", gen);
            return false;
        }
    }

    /** Host-test helper: disposes any active binding and resets lifecycle state cleanly. */
    static synchronized void resetForTest() {
        Binding current = binding;
        if (current != null) {
            current.dispose("testReset");
            binding = null;
        }
        installed = false;
        editorProcess = false;
        editor = null;
        lastSystemUiContext = null;
        hookRegistrar = XPOSED_HOOKS;
        synchronized (LAST_EVENTS) {
            LAST_EVENTS.clear();
        }
        ClockStatus.resetForTest();
    }

    static Binding currentBindingForTest() {
        return binding;
    }

    /** Depth layout per scene (round 13): which layout each scene's stretch heights were solved with. */
    static final DepthPolicy DEPTH_POLICY = new DepthPolicy();

    /** Screen on (any thread): once the lock screen is up, the texture's content is checked. */
    static void woke(boolean revalidate) {
        if (editorProcess || !installed) return;
        if (revalidate) {
            // Static wallpaper past its refresh bound: keep the texture, re-check it in the background.
            MAIN.post(() -> {
                ClockBackdrop source = backdrop;
                if (source != null && enabled(ProductFlags.CLOCK_GLASS)) source.revalidate("staticExpiry");
            });
        }
        MAIN.postDelayed(() -> {
            ClockBackdrop source = backdrop;
            if (source != null && enabled(ProductFlags.CLOCK_GLASS)) source.verify("wake");
        }, 800L);
    }

    /** A wallpaper was set (any thread): new mask content revision, scenes measured again. */
    static void wallpaperSaved() {
        if (editorProcess || !installed) return;
        MAIN.post(() -> {
            DEPTH_POLICY.wallpaperSaved();
            WakeGeometry.clear();
            DepthSource.contentChanged();
            event("CLOCK_WALLPAPER_SAVED", "contentRevision+1");
            invalidateGlyphs();
        });
    }

    /** The lock wallpaper's scene changed (any thread): its stretch layout follows the Depth policy. */
    static void sceneChanged(String token) {
        if (editorProcess || !installed) return;
        // R19: the scene's mask (and so the notification region) is current before this draw ends.
        if (Looper.myLooper() == Looper.getMainLooper()) DepthSource.sceneShown(token);
        else MAIN.post(() -> DepthSource.sceneShown(token));
        MAIN.post(() -> depthScene(token, "scene"));
    }

    /**
     * Main thread. Depth is the collection's preference, not the saved scene's: a scene shown with a
     * layout other than the requested one (measured before, by Samsung or by the editor on defaults)
     * is measured again by Samsung's own manager, once per scene and layout (bounded retries).
     */
    static void depthScene(String token, String why) {
        if (editorProcess || !installed) return;
        // Before the first snapshot every flag reads off: nothing is re-measured on defaults.
        if (ConfigClient.revision() == 0) return;
        boolean depth = enabled(ProductFlags.CLOCK_DEPTH);
        String before = DEPTH_POLICY.measured(token);
        boolean measure = DEPTH_POLICY.needsMeasure(token, depth,
                ConfigClient.override(ProductFlags.CLOCK_DEPTH) != null);
        String line = "requested=" + DepthPolicy.mode(depth) + " measured=" + before + " action="
                + (measure ? "remeasure" : "none") + " " + DepthSource.state(token);
        // One line per change of scene state (not per config/mask callback).
        if (measure || !(token + line).equals(lastPolicyLine)) {
            lastPolicyLine = token + line;
            trace("CLOCK_DEPTH_POLICY", "scene=" + token, line + " why=" + why);
        }
        if (measure) StretchExclusion.remeasure(why + ":" + token);
    }

    private static String lastPolicyLine;
    private static java.lang.ref.WeakReference<View> lastDepthOwner = new java.lang.ref.WeakReference<>(null);

    /**
     * R19: the heights Samsung is about to apply to the clock (wake spring, any thread). Compared
     * with the scene's confirmed Depth heights; a mismatch (a native edit rewrote them under the
     * same scene id) measures the scene again.
     */
    static void depthApplied(java.util.List<?> heights) {
        if (editorProcess || !installed || !enabled(ProductFlags.CLOCK_DEPTH)) return;
        // R20: the scene is read where Samsung applies the heights, and must still be the scene on
        // screen when they are compared; otherwise this is a transition and nothing is re-measured.
        String atSpring = WallpaperScene.last();
        MAIN.post(() -> {
            String token = WallpaperScene.last();
            if (!DepthPolicy.sameScene(atSpring, token)) {
                trace("CLOCK_DEPTH_APPLIED", "scene=" + token, "result=SKIPPED transitionFrom=" + atSpring);
                return;
            }
            DepthPolicy.Applied r = DEPTH_POLICY.applied(token, heights);
            if (r == DepthPolicy.Applied.UNKNOWN) return;
            trace("CLOCK_DEPTH_APPLIED", "scene=" + token, "result=" + r + " applied=" + heights);
            if (r == DepthPolicy.Applied.MISMATCH) depthScene(token, "appliedMismatch");
        });
    }

    /** Solver answered without heights for this scene (any thread): unconfirmed, retried later. */
    static void depthUnconfirmed(String token) {
        DEPTH_POLICY.unconfirmed(token);
        if (editorProcess || !installed || token == null) return;
        MAIN.postDelayed(() -> {
            if (token.equals(WallpaperScene.last())) depthScene(token, "unconfirmed");
        }, 1000L);
    }

    private static void reconcileSamsungBlur() {
        Binding b = binding;
        SamsungClockBlur.reconcile(b == null ? null : b.pathBlur);
    }

    /** SystemUI's clock with the plugin bound, a valid drawing path, and clock glass on: the module owns the body. */
    static boolean ownsClockBody() {
        Binding b = binding;
        return SamsungClockBlur.suppress(editorProcess, b != null, b != null && b.canDrawGlass(),
                enabled(ProductFlags.CLOCK_GLASS));
    }

    static boolean enabled(String flag) {
        return "1".equals(ConfigClient.override("enabled")) && ConfigClient.flag(flag);
    }

    /** R30: a composition-only switch must not request a new backdrop or native solve. */
    public static void landscapeExperimentChanged() {
        if (editorProcess || !installed) return;
        trace("CLOCK_LANDSCAPE_EXPERIMENT", "config", "mode=" + LandscapeExperiment.current()
                + " revision=" + ConfigClient.revision() + " scene=" + WallpaperScene.last());
        GLYPHS.forEach((view, glyph) -> {
            if (glyph.depthMask != null && glyph.depthMask.route().startsWith("sky")) view.invalidate();
        });
        SEEN.keySet().forEach(View::invalidate);
    }

    public static void onConfigChanged() {
        if (editorProcess) {
            // Round 13: proof that the editor reads the user's flags (it ran on defaults before).
            trace("CLOCK_EDITOR_CONFIG", "revision=" + ConfigClient.revision(),
                    "enabled=" + "1".equals(ConfigClient.override("enabled"))
                            + " glass=" + enabled(ProductFlags.CLOCK_GLASS)
                            + " depth=" + enabled(ProductFlags.CLOCK_DEPTH)
                            + " fill=" + enabled(ProductFlags.CLOCK_FILL)
                            + " expansion=" + Math.round(StretchExclusion.expansion() * 100) + "%"
                            + " " + EditorStretchArea.status());
            EditorStretchArea.configChanged();
        } else {
            NotificationAnchor.configChanged();
            StretchBounce.configChanged();
            LockLayout.configChanged();
            MAIN.post(ClockDate::refresh);
        }
        if (!installed) return;
        String modeConfig = "revision=" + ConfigClient.revision() + " raw="
                + ConfigClient.override(ClockSettings.DEPTH_MODE) + " requested=" + DepthSource.modeName(DepthSource.mode());
        if (!modeConfig.equals(lastDepthModeConfig)) {
            lastDepthModeConfig = modeConfig;
            trace("CLOCK_DEPTH_CONFIG", "consumer=" + (editorProcess ? "editor" : "systemui"), modeConfig);
        }
        // Material parameters: rebuilt once per configuration change; glyph shaders follow on redraw.
        java.util.Map<String, Double> values = ClockSettings.values(ConfigClient::override);
        GlyphGlass.Profile next = GlyphGlass.Profile.of(values);
        if (!next.equals(profile)) {
            profile = next;
            // Every effective value SystemUI now uses (slider changes included), and the basic
            // controls' percent, so a physical log shows what the shader received.
            StringBuilder v = new StringBuilder();
            for (java.util.Map.Entry<String, Double> e : values.entrySet())
                v.append(e.getKey().substring("clock.".length())).append('=').append(e.getValue()).append(' ');
            for (String k : ClockSettings.SIMPLE)
                v.append(k.substring(k.lastIndexOf('.') + 1)).append("%=")
                        .append(Math.round(ClockSettings.percent(k, values.get(k)))).append(' ');
            trace("CLOCK_MATERIAL_PROFILE", "revision=" + ConfigClient.revision(), v.toString().trim());
        }
        Binding current = binding;
        if (current != null) {
            current.prime();
            if (current.adaptive != null) current.adaptive.configurationChanged();
        }
        ClockBackdrop source = backdrop;
        if (source != null) source.configurationChanged();
        if (!enabled(ProductFlags.CLOCK_DATE)) MAIN.post(ClockDate::restoreAll);
        invalidateGlyphs();
    }

    static void invalidateGlyphs() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(ClockHooks::invalidateGlyphs);
            return;
        }
        boolean clearGlass = !enabled(ProductFlags.CLOCK_GLASS);
        Binding bound = binding;
        // Glass off: the module's body goes too, Samsung's clock is back to its own state.
        if (clearGlass && bound != null && (bound.pathBlur.installed() || bound.installPosted)) bound.pathBlur.clear();
        // After the module's body is gone: Samsung's clock blur back, or taken over (round 12).
        SamsungClockBlur.reconcile(bound == null ? null : bound.pathBlur);
        boolean clearDepth = !enabled(ProductFlags.CLOCK_DEPTH);
        boolean geometryChanged = !editorProcess && WakeGeometry.layoutChanged();
        if (clearDepth != depthWasOff) {
            depthWasOff = clearDepth;
            depthExpansion = StretchExclusion.expansion();
            depthComposition = LockLayout.compositionKey();
            // The stretch solver measures again now, with (or without) the subject obstacle.
            StretchExclusion.remeasure(clearDepth ? "depthOff" : "depthOn");
            // Switched on again: the mask producer starts over (failures and backoff forgotten).
            if (!clearDepth) DepthSource.wallpaperChanged();
        } else if (!clearDepth && !editorProcess && (geometryChanged
                || StretchExclusion.expansion() != depthExpansion || !LockLayout.compositionKey().equals(depthComposition))) {
            // A new layout preference must invalidate other scenes too, not only today's photo.
            depthExpansion = StretchExclusion.expansion();
            depthComposition = LockLayout.compositionKey();
            DEPTH_POLICY.wallpaperSaved();
            StretchExclusion.remeasure("geometry expansion=" + Math.round(depthExpansion * 100)
                    + " composition=" + depthComposition);
        } else if (!editorProcess) {
            // Same preference: the scene on screen still follows it (first snapshot after a start).
            String scene = WallpaperScene.last();
            if (scene != null) depthScene(scene, "config");
        }
        GLYPHS.forEach((view, state) -> {
            if (clearGlass) {
                state.clearOptics();
                state.rimShader = null;
            }
            if (clearDepth) {
                // Native again: no clip, no blur-path subtraction, no movement tracking.
                state.depthTracked = false;
                state.depthLocal = null;
            }
            view.invalidate();
        });
        SEEN.keySet().forEach(View::invalidate);
    }

    public static void event(String name, String detail) {
        eventRateLimited(name, name, detail);
    }

    private static void eventRateLimited(String bucket, String name, String detail) {
        long now = SystemClock.uptimeMillis();
        synchronized (LAST_EVENTS) {
            Long last = LAST_EVENTS.get(bucket);
            if (last != null && now - last < 2000) return;
            LAST_EVENTS.put(bucket, now);
        }
        Log.i(TAG, name + " " + detail);
    }

    static long nextTraceId() { return TRACE_IDS.incrementAndGet(); }

    static void trace(String event, String context, String details) {
        Log.i(TAG, event + " " + context + " " + details);
    }

    static final class Binding {
        final ClassLoader loader;
        final long generation;
        final long aodVersion;
        final boolean forEditor;
        volatile boolean active = true;
        volatile boolean disposed;
        final Class<?> horizontal, vertical, abs, noPadding, basic;
        final Field dozing, dozeAmount, mediaExpanded, blur, paddingMode, rotate, translateX, translateY, stroked,
                nativeOutline;
        final Method category, noPaddingPath, basicPath, parentDraw, glyphDraw;
        final AdaptiveClock adaptive;
        final Method recorderText, recorderPath;
        final String capabilitiesSummary;
        final List<HookHandle> coreHooks = new ArrayList<>(5);
        final List<HookHandle> recorderHooks = new ArrayList<>(2);
        volatile boolean recordingHooks;
        private boolean recorderRequested;
        private boolean prepared;
        final GlyphRouter router = new GlyphRouter();

        Binding(ClassLoader loader, ClockContract.AodVersionProfile profile, ClockContract.CoreContract core,
                long generation, boolean forEditor) {
            this.loader = loader;
            this.generation = generation;
            this.aodVersion = profile.versionCode();
            this.forEditor = forEditor;
            abs = core.abs();
            horizontal = core.horizontal();
            vertical = core.vertical();
            noPadding = core.noPadding();
            basic = core.basic();
            category = core.category();
            dozing = core.dozing();
            dozeAmount = core.dozeAmount();
            blur = core.blur();
            mediaExpanded = core.mediaExpanded();
            paddingMode = core.paddingMode();
            rotate = core.rotate();
            stroked = core.stroked();
            nativeOutline = core.nativeOutline();
            translateX = core.translateX();
            translateY = core.translateY();
            noPaddingPath = core.noPaddingPath();
            basicPath = core.basicPath();
            parentDraw = core.parentDraw();
            glyphDraw = core.glyphDraw();
            Method plainDraw = core.plainDraw();

            // Transaction: install mandatory core renderer hooks first; roll back all on any failure
            // before any optional installer runs.
            List<HookHandle> hooks = new ArrayList<>(5);
            try {
                hooks.add(hookMethod(parentDraw, () -> new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        begin(p);
                    }

                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        end(p);
                    }
                }));
                hooks.add(hookMethod(glyphDraw, () -> new XC_MethodHook() {
                    // Captures the OEM palette shader before the shadow pass removes it.
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (!active || disposed || Looper.myLooper() != Looper.getMainLooper()
                                || (!enabled(ProductFlags.CLOCK_GLASS) && !enabled(ProductFlags.CLOCK_FILL))) return;
                        TextView view = (TextView) p.thisObject;
                        p.setObjectExtra(SCOPE, Boolean.TRUE);
                        p.setObjectExtra(SCOPE + ".previous", router.enterWidget(view, view.getPaint()));
                    }

                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (p.getObjectExtra(SCOPE) == null) return;
                        router.exitWidget((GlyphFill.Scope) p.getObjectExtra(SCOPE + ".previous"));
                    }
                }));
                hooks.add(hookMethod(glyphDraw, () -> new XC_MethodHook() {
                    // Depth: the subject clips the whole slot transaction (shadow pass, body pass,
                    // fill, glass refraction and rim, outline), so nothing of the glyph stays on it.
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (!active || disposed || Looper.myLooper() != Looper.getMainLooper()
                                || !enabled(ProductFlags.CLOCK_DEPTH)) return;
                        try {
                            DepthMask.Cut cut = depthBegin((TextView) p.thisObject, (Canvas) p.args[0]);
                            if (cut != null) p.setObjectExtra(DEPTH, cut);
                        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                            event("CLOCK_DEPTH_FALLBACK_NATIVE", "reason=" + e.getClass().getSimpleName());
                        }
                    }

                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (p.getObjectExtra(DEPTH) instanceof DepthMask.Cut cut) {
                            try {
                                Canvas canvas = (Canvas) p.args[0];
                                DepthMask.endCut(canvas, cut, !p.hasThrowable());
                                if (!p.hasThrowable() && p.thisObject instanceof TextView slot) {
                                    Glyph glyph = GLYPHS.get(slot);
                                    DepthReport report = glyph == null || glyph.depthMask == null ? null
                                            : new DepthReport(glyph.depthMask, cut.experiment(), cut.matte() != null,
                                                    cut.erase() != null);
                                    if (report != null && !report.equals(reportedDepth.put(slot, report))) {
                                        String route = cut.matte() != null ? "photoCoverage"
                                                : cut.erase() != null ? "antialiasedLayer" : "nativeClip";
                                        trace("CLOCK_DEPTH_COMPOSE", "scene=" + glyph.depthMask.scene(),
                                                "source=" + glyph.depthMask.route() + " route=" + route
                                                        + " experiment=" + (cut.experiment() == null ? "subject" : cut.experiment())
                                                        + " maskKey=" + DepthSource.hash(glyph.depthMask.identity())
                                                        + " maskInstance=" + Integer.toHexString(System.identityHashCode(glyph.depthMask))
                                                        + " slot=" + glyph.slotTag()
                                                        + " blend=" + (cut.matte() != null
                                                                ? cut.blend()
                                                                : cut.erase() != null ? "pathDstOut" : "clipOutPath")
                                                        + " hw=" + canvas.isHardwareAccelerated()
                                                        + " nativeBlur=" + glyph.nativeBlur + " moduleBlur=" + pathBlur.installed()
                                                        + (cut.matte() == null ? "" : " " + cut.matte().diagnostics)
                                                        + (cut.displayToLocal() == null ? "" : " inverse=" + cut.displayToLocal().toShortString()));
                                    }
                                }
                            } catch (RuntimeException e) {
                                event("CLOCK_DEPTH_FALLBACK_NATIVE", "reason=cutFinish:" + e.getClass().getSimpleName());
                            }
                        }
                    }
                }));
                hooks.add(hookMethod(noPaddingPath, () -> new XC_MethodHook() {
                    // Samsung's glyph blur host clips its SemBlur to this path: subtract the subject
                    // so no blur residue remains on it. A new Path; the native one is not mutated.
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (!active || disposed || p.hasThrowable() || !(p.getResult() instanceof Path path)
                                || !enabled(ProductFlags.CLOCK_DEPTH) || Looper.myLooper() != Looper.getMainLooper()) return;
                        Glyph glyph = GLYPHS.get((View) p.thisObject);
                        if (measuringDepth || glyph == null || glyph.depthLocal == null || !currentDepth((View) p.thisObject, glyph)) return;
                        LandscapeExperiment experiment = glyph.depthExperiment;
                        if (experiment != null && experiment.uncutBlur()) {
                            event("CLOCK_DEPTH_BLUR_PROBE", "mode=" + experiment + " policy=originalPath nativeBlur="
                                    + glyph.nativeBlur + " moduleBlur=" + pathBlur.installed());
                            return;
                        }
                        Path out = new Path(path);
                        if (out.op(glyph.depthLocal, Path.Op.DIFFERENCE)) {
                            p.setResult(out);
                            if (experiment != null) event("CLOCK_DEPTH_BLUR_PROBE", "mode=" + experiment
                                    + " policy=subtract nativeBlur=" + glyph.nativeBlur + " moduleBlur=" + pathBlur.installed());
                        }
                    }
                }));
                hooks.add(hookMethod(plainDraw, () -> new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (!active || disposed || p.hasThrowable() || !enabled(ProductFlags.CLOCK_GEOMETRY)) return;
                        TextView view = (TextView) p.thisObject;
                        try {
                            if (glyph(view) != null) tracePath(view, (Canvas) p.args[0], basicPath, false);
                        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                            event("CLOCK_FALLBACK_NATIVE", e.getClass().getSimpleName());
                        }
                    }
                }));
                coreHooks.addAll(hooks);
            } catch (RuntimeException | LinkageError e) {
                for (HookHandle hook : hooks) {
                    try {
                        hook.unhook();
                    } catch (RuntimeException ignored) {
                    }
                }
                throw e;
            }

            // Recorder contract (BaseRecordingCanvas): isolated so geometry diagnostics can still run
            // while glass drawing refuses safely and never suppresses OEM blur.
            Method text = null, path = null;
            String recorderState = "ok";
            try {
                Class<?> recorder = Class.forName("android.graphics.BaseRecordingCanvas", false, null);
                if (RecordingCanvas.class.getSuperclass() != recorder) {
                    throw new ClassNotFoundException("recording canvas lineage");
                }
                text = ClockContract.method(recorder, "drawText", void.class,
                        String.class, float.class, float.class, Paint.class);
                path = ClockContract.method(recorder, "drawPath", void.class, Path.class, Paint.class);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                recorderState = "fallback";
                event("CLOCK_DRAW_REJECTED", "reason=recorderContract detail=" + e.getClass().getSimpleName());
            }
            recorderText = text;
            recorderPath = path;

            // Optional capabilities: installed ONLY after core renderer transaction succeeds, each isolated.
            String stretchState = StretchExclusion.install(loader, profile);
            String bounceState = StretchBounce.install(loader, profile);
            String wakeState = WakeGeometry.install(loader, abs, horizontal, category);
            String positionState = "disabled";
            String dateState = "disabled";
            // R20 editor P0: the clock position (padlock, top) and the date style are the lock
            // screen's. In the editor they made manual resize unstable; it keeps Samsung's own.
            if (ClockDate.installable(forEditor)) {
                positionState = LockLayout.installPosition(loader, profile);
                dateState = ClockDate.install(abs, () -> active && !disposed && enabled(ProductFlags.CLOCK_DATE),
                        this::trackVisualOwner);
            }
            AdaptiveClock preset = null;
            String adaptiveState = "ok";
            try {
                preset = new AdaptiveClock(loader, ClockContract.owned(loader, profile.providerClass()),
                        abs, horizontal, vertical, noPadding, category);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                adaptiveState = "fallback";
                event("CLOCK_PRESET_FALLBACK", "contract:" + e.getClass().getSimpleName());
            }
            adaptive = preset;
            capabilitiesSummary = "renderer=ok,recorder=" + compactState(recorderState)
                    + ",adaptive=" + compactState(adaptiveState)
                    + ",stretch=" + compactState(stretchState)
                    + ",bounce=" + compactState(bounceState)
                    + ",wake=" + compactState(wakeState)
                    + ",position=" + compactState(positionState)
                    + ",date=" + compactState(dateState);
        }

        private static String compactState(String state) {
            if (state == null) return "fallback";
            if ("ok".equals(state) || "disabled".equals(state)) return state;
            if (state.startsWith("partial")) return "partial";
            return "fallback";
        }

        boolean recorderAvailable() {
            return recorderText != null && recorderPath != null;
        }

        boolean canDrawGlass() {
            return active && !disposed && recorderAvailable() && recordingHooks;
        }

        synchronized void prime() {
            if (disposed) return;
            updateRecorderHooks(active && (enabled(ProductFlags.CLOCK_GLASS) || enabled(ProductFlags.CLOCK_FILL)));
            if (!prepared && (enabled(ProductFlags.CLOCK_GLASS) || enabled(ProductFlags.CLOCK_FILL)
                    || enabled(ProductFlags.CLOCK_GEOMETRY))) {
                prepared = true;
                // Keep the audited widget-to-recorder calls observable under ART inlining.
                deoptimize(glyphDraw);
                deoptimize(parentDraw);
            }
            if (active && adaptive != null && enabled(ProductFlags.CLOCK_ADAPTIVE)) adaptive.prime();
        }

        synchronized void deactivate(String reason) {
            if (disposed) return;
            active = false;
            updateRecorderHooks(false);
            Runnable cleanup = () -> {
                restoreOwnedVisuals();
                pathBlur.clear();
                SamsungClockBlur.reconcile(null);
                GLYPHS.values().forEach(Glyph::clearOptics);
                invalidateGlyphs();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) cleanup.run();
            else MAIN.post(cleanup);
        }

        synchronized void dispose(String reason) {
            if (disposed) return;
            disposed = true;
            active = false;
            updateRecorderHooks(false);
            for (HookHandle hook : coreHooks) {
                try {
                    hook.unhook();
                } catch (RuntimeException ignored) {
                }
            }
            coreHooks.clear();
            if (adaptive != null) adaptive.dispose();
            StretchExclusion.dispose(loader);
            StretchBounce.dispose(loader);
            WakeGeometry.dispose(loader);
            if (ClockDate.installable(forEditor)) {
                LockLayout.disposePosition(loader);
                ClockDate.disposeInflate(abs);
            }
            Runnable cleanup = () -> {
                clearObservers();
                pathBlur.clear();
                SamsungClockBlur.reconcile(null);
                GLYPHS.values().forEach(Glyph::clearOptics);
                invalidateGlyphs();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) cleanup.run();
            else MAIN.post(cleanup);
        }

        private void updateRecorderHooks(boolean wanted) {
            if (wanted == recorderRequested) return;
            if (wanted && recorderText != null && recorderPath != null) {
                try {
                    recorderHooks.add(hookMethod(recorderText, () -> primitive(false)));
                    recorderHooks.add(hookMethod(recorderPath, () -> primitive(true)));
                    recorderRequested = true;
                    recordingHooks = true;
                    // Attaching the recorder hooks after the diagnostic ran must re-deoptimize the caller.
                    if (prepared) deoptimize(parentDraw);
                    return;
                } catch (RuntimeException | LinkageError e) {
                    event("CLOCK_DRAW_REJECTED", "reason=recorderHook detail=" + e.getClass().getSimpleName());
                }
            }
            recorderRequested = false;
            recordingHooks = false;
            for (HookHandle hook : recorderHooks) {
                try {
                    hook.unhook();
                } catch (RuntimeException ignored) {
                }
            }
            recorderHooks.clear();
        }

        private void begin(XC_MethodHook.MethodHookParam p) {
            if (!active || p.thisObject.getClass() != noPadding || Looper.myLooper() != Looper.getMainLooper()) return;
            if (SEEN.size() < 64) SEEN.put((View) p.thisObject, Boolean.TRUE);
            boolean diagnostic = enabled(ProductFlags.CLOCK_GEOMETRY);
            int mode = enabled(ProductFlags.CLOCK_GLASS) ? 2 : enabled(ProductFlags.CLOCK_FILL) ? 1 : 0;
            boolean preset = adaptive != null && enabled(ProductFlags.CLOCK_ADAPTIVE);
            if (!diagnostic && mode == 0 && !preset) return;
            TextView view = (TextView) p.thisObject;
            Canvas canvas = (Canvas) p.args[0];
            try {
                Paint paint = view.getPaint();
                diagnostic &= canvas.isHardwareAccelerated() && paint.getShader() == null;
                if (!diagnostic && mode == 0 && !preset) return;
                Glyph glyph = glyph(view);
                if (glyph == null) {
                    if (editorProcess && !java.util.Objects.equals(gateReason, editorLastReason)) {
                        editorLastReason = gateReason;
                        trace("CLOCK_EDITOR_GATE", "slot", "rejected reason=" + gateReason + " mode=" + mode + " preset=" + preset);
                    }
                    if (mode != 0) {
                        event("CLOCK_DRAW_REJECTED", "reason=" + gateReason);
                        recover(view, gateReason);
                    }
                    return;
                }
                RECOVERY.remove(view);
                if (preset) adaptive.observe(glyph.owner.get(), view, glyph.context);
                GlyphFill.Role role = router.role(view, paint);
                // The OEM shadow pass is native output by contract; only the body pass is requested.
                boolean requested = mode != 0 && role != GlyphFill.Role.SHADOW;
                String rejection = !requested ? null : !recordingHooks ? "recorderContract"
                        : GlyphFill.drawRejection(mode, canvas instanceof RecordingCanvas,
                                paddingMode.getBoolean(view), glyph.nativeBlur, role);
                int admitted = requested && rejection == null ? mode : 0;
                Draw draw = new Draw(view, glyph, canvas, diagnostic, admitted,
                        requested && glyph.shouldTrace(mode, rejection));
                if (requested) {
                    draw.log("CLOCK_MODE_REQUESTED", "mode=" + mode + " pass=" + role.name().toLowerCase());
                    draw.log(rejection == null ? "CLOCK_DRAW_ADMITTED" : "CLOCK_DRAW_REJECTED",
                            rejection == null ? "mode=" + mode : "reason=" + rejection);
                }
                if (!diagnostic && draw.mode == 0) return;
                draw.pass = router.begin(view, canvas, paint, role, draw.mode);
                draw.pass.opaque = draw.mode == 2 && glyph.nativeBlur;
                draw.pass.shadowOnly = role == GlyphFill.Role.SHADOW && draw.mode == 2
                        && (glyph.shader != null || glyph.rimShader != null);
                draw.pass.tag = draw;
                p.setObjectExtra(TRANSACTION, draw);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                event("CLOCK_FALLBACK_NATIVE", e.getClass().getSimpleName());
            }
        }

        private XC_MethodHook primitive(boolean path) {
            int paintIndex = path ? 1 : 3;
            return new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    GlyphRouter.Pass pass = router.active();
                    if (pass != null && pass.shadowOnly && !pass.reached && p.thisObject == pass.canvas
                            && p.args[paintIndex] == pass.widgetPaint && pass.tag instanceof Draw shadowDraw) {
                        // Pass A of a glass slot: native shadow, glyph interior clipped out.
                        pass.reached = true;
                        Paint paint = (Paint) p.args[paintIndex];
                        Path coverage = GlyphFill.coverage(paint, path, path ? p.args[0] : null,
                                path ? null : String.valueOf(p.args[0]), path ? 0f : (float) p.args[1],
                                path ? 0f : (float) p.args[2]);
                        Object[] nativeArgs = p.args.clone();
                        try {
                            GlyphFill.drawShadowOnly((Canvas) p.thisObject, coverage, () -> {
                                try {
                                    XposedBridge.invokeOriginalMethod(p.method, p.thisObject, nativeArgs);
                                } catch (ReflectiveOperationException e) {
                                    throw new IllegalStateException(e);
                                }
                            });
                            p.setResult(null);
                            shadowDraw.log("CLOCK_SHADOW_ONLY", "pass=shadow coverage=" + (coverage != null));
                        } catch (RuntimeException e) {
                            // Unchanged native primitive below.
                            shadowDraw.log("CLOCK_SHADOW_ONLY", "failed=" + e.getClass().getSimpleName());
                        }
                        return;
                    }
                    if (pass == null || pass.mode == 0 || pass.reached || p.thisObject != pass.canvas
                            || !(pass.tag instanceof Draw draw)) return;
                    Paint paint = (Paint) p.args[paintIndex];
                    try {
                        Object[] nativeArgs = p.args.clone();
                        Paint replacement = router.primitive(p.thisObject, paint, path,
                                path ? p.args[0] : null,
                                path ? 0f : (float) p.args[1], path ? 0f : (float) p.args[2],
                                stroked.getBoolean(draw.view), (Path) nativeOutline.get(draw.view),
                                (target, nativePaint, outline) -> material(draw, nativePaint, outline),
                                () -> GlyphFill.drawShadowOnly((Canvas) p.thisObject, GlyphFill.coverage(paint, path,
                                        path ? nativeArgs[0] : null, path ? null : String.valueOf(nativeArgs[0]),
                                        path ? 0f : (float) nativeArgs[1], path ? 0f : (float) nativeArgs[2]), () -> {
                                    try {
                                        XposedBridge.invokeOriginalMethod(p.method, p.thisObject, nativeArgs);
                                    } catch (ReflectiveOperationException e) {
                                        throw new IllegalStateException(e);
                                    }
                                }));
                        if (!pass.reached) return;
                        draw.log("CLOCK_PREPARE_HOOK_REACHED", "primitive=" + pass.primitive);
                        if (replacement == null) {
                            if (pass.outcome != null) {
                                draw.outcome(pass.outcome);
                                draw.log("CLOCK_PAINT_REJECTED", "reason=" + pass.outcome);
                            }
                            return;
                        }
                        p.args[paintIndex] = replacement;
                        p.setObjectExtra(TRANSACTION, draw);
                        draw.outcome("shader");
                        draw.log("CLOCK_SHADER_APPLIED", "mode=" + draw.mode + " pass="
                                + pass.role.name().toLowerCase() + " nativeShadow=" + pass.nativeShadowDrawn
                                + " nativeBlur=" + (pass.opaque ? "replaced" : "none"));
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError | OutOfMemoryError e) {
                        draw.glyph.clearOptics();
                        draw.glyph.retryAt = SystemClock.uptimeMillis() + 1000L;
                        draw.outcome(e.getClass().getSimpleName());
                        draw.log("CLOCK_DRAW_REJECTED", "reason=" + e.getClass().getSimpleName());
                    }
                }

                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.getObjectExtra(TRANSACTION) instanceof Draw draw && !p.hasThrowable()) {
                        draw.log("CLOCK_DRAW_COMMIT", "mode=" + draw.mode + " drawNs="
                                + (SystemClock.elapsedRealtimeNanos() - draw.started));
                        if (!editorProcess && draw.mode == 2) {
                            ClockStatus.drawConfirmed(draw.view.getContext(), generation);
                        }
                    }
                }
            };
        }

        /** Why the last {@link #glyph} call returned null (main thread only). */
        private String gateReason;
        private String ownerPhase = ClockGate.AWAKE;
        private final Map<View, String> phaseState = new WeakHashMap<>();

        /** Phase changes per owner (metadata only, rate-limited by change). */
        private void phaseTrace(View owner, String phase, boolean isDozing, float amount, int displayState, String category) {
            String bucket = phase + "|" + isDozing + "|" + Math.round(amount * 4) + "|" + displayState + "|" + category;
            if (bucket.equals(phaseState.put(owner, bucket))) return;
            // Round 13b: a phase change ends any rest; the frame a wake starts on can be the very
            // frame the previous sleep ended on (R13 capture: "atRest=true" on the growing clock).
            phaseEpoch++;
            String aodWallpaper = "?";
            try {
                aodWallpaper = String.valueOf(android.provider.Settings.System.getInt(owner.getContext().getContentResolver(),
                        "aod_show_lockscreen_wallpaper", -1));
            } catch (RuntimeException ignored) {
                // Setting unreadable: logged as unknown.
            }
            trace("CLOCK_PHASE", "owner=" + Integer.toHexString(System.identityHashCode(owner)), "phase=" + phase
                    + " dozing=" + isDozing + " dozeAmount=" + Math.round(amount * 100) / 100f + " display=" + displayState
                    + " category=" + category + " aodWallpaperSetting=" + aodWallpaper);
        }
        private String editorLastReason;

        private Glyph glyph(TextView view) throws ReflectiveOperationException {
            gateReason = ClockGate.view(view);
            if (gateReason != null) return null;
            View owner = null;
            for (ViewParent parent = view.getParent(); parent instanceof View ancestor; parent = ancestor.getParent()) {
                if (owner != null || !abs.isInstance(ancestor)) continue;
                if (ancestor.getClass() != horizontal && ancestor.getClass() != vertical) {
                    gateReason = "family";
                    return null;
                }
                Object role = category.invoke(ancestor);
                boolean isDozing = dozing.getBoolean(ancestor);
                float amount = dozeAmount.getFloat(ancestor);
                gateReason = ClockGate.owner(isDozing, amount, mediaExpanded.getBoolean(ancestor),
                        role instanceof Enum<?> e ? e.name() : null);
                if (gateReason != null) return null;
                owner = ancestor;
                ownerPhase = ClockGate.phase(isDozing, amount, view.getDisplay().getState());
                phaseTrace(ancestor, ownerPhase, isDozing, amount, view.getDisplay().getState(),
                        role instanceof Enum<?> e2 ? e2.name() : "?");
            }
            if (owner == null) {
                gateReason = "noOwner";
                return null;
            }
            Glyph state = GLYPHS.get(view);
            if (state == null) {
                KeyguardManager lock = view.getContext().getSystemService(KeyguardManager.class);
                if (lock == null || GLYPHS.size() >= VISIBLE_GLYPH_LIMIT) {
                    gateReason = "limit";
                    return null;
                }
                String id = view.getResources().getResourceEntryName(view.getId());
                if (!TIME_IDS.contains(id)) {
                    gateReason = "slot";
                    return null;
                }
                state = new Glyph(lock, owner, id);
                GLYPHS.put(view, state);
                view.addOnAttachStateChangeListener(DETACH);
                event("CLOCK_OWNER_ATTACH", "family=" + owner.getClass().getSimpleName() + " slot=" + id);
                if (!editorProcess && lastDepthOwner.get() != owner) {
                    // A recreated owner/plugin: Depth attempts start over (round 14, no permanent give-up).
                    lastDepthOwner = new java.lang.ref.WeakReference<>(owner);
                    DEPTH_POLICY.ownerChanged();
                    String scene = WallpaperScene.last();
                    if (scene != null) MAIN.post(() -> depthScene(scene, "owner"));
                }
            }
            if (editorProcess) {
                // Editor: the canvas clock only, never the picker's thumbnails.
                if (editorThumbnail(owner)) {
                    gateReason = "thumbnail";
                    return null;
                }
            } else if (!state.lock.isKeyguardLocked()) {
                gateReason = "keyguard";
                return null;
            }
            state.nativeBlur = Boolean.TRUE.equals(blur.get(owner));
            if (!editorProcess) trackVisualOwner(owner);
            state.phase = ownerPhase;
            return state;
        }

        private final android.graphics.RectF thumbBox = new android.graphics.RectF();
        private final Map<View, String> editorOwnerState = new WeakHashMap<>();
        private final Matrix thumbMatrix = new Matrix();

        /**
         * Picker thumbnails (font/style chips) are drawn below a quarter of the display width; the
         * editor's lock preview card shows the clock at 40-60% (round-11 physical capture: 43%), so
         * the round-11 45% rule rejected the real canvas.
         */
        private boolean editorThumbnail(View owner) {
            android.view.Display display = owner.getDisplay();
            if (display == null) return true;
            android.graphics.Point real = new android.graphics.Point();
            display.getRealSize(real);
            thumbMatrix.reset();
            owner.transformMatrixToGlobal(thumbMatrix);
            thumbBox.set(0, 0, owner.getWidth(), owner.getHeight());
            thumbMatrix.mapRect(thumbBox);
            boolean thumb = thumbBox.width() < real.x * .25f;
            String state = (thumb ? "thumbnail" : "canvas") + " width=" + Math.round(100f * thumbBox.width() / real.x) + "%";
            if (!state.equals(editorOwnerState.put(owner, state))) {
                trace("CLOCK_EDITOR_GATE", "owner=" + Integer.toHexString(System.identityHashCode(owner)), state);
            }
            return thumb;
        }

        private record Occlusion(String geometry, DepthSource.Choices masks, int mode, DepthSource.Mask clip,
                String status, boolean settled) {}
        private final Map<View, Occlusion> ownerDepth = new WeakHashMap<>();
        /** Round 13: the geometry an owner was last measured at and since when (DepthCommit). */
        private record Resting(String geometry, long since, int epoch) {}
        private int phaseEpoch;
        private final Map<View, Resting> ownerRest = new WeakHashMap<>();
        private record DepthReport(DepthSource.Mask mask, LandscapeExperiment experiment, boolean matte, boolean layer) {}
        private final Map<View, DepthReport> reportedDepth = new WeakHashMap<>();
        private final Map<View, DepthSource.Mask> appliedDepth = new WeakHashMap<>();
        private boolean measuringDepth;

        /** Every visible digit/colon slot of an owner, in layout order. */
        private List<TextView> ownerSlots(View owner) {
            List<TextView> out = new ArrayList<>();
            collectSlots(owner, out);
            return out;
        }

        private void collectSlots(View v, List<TextView> out) {
            if (v.getClass() == noPadding && v.isShown() && v.getWidth() > 0 && v.getId() != View.NO_ID) {
                try {
                    if (TIME_IDS.contains(v.getResources().getResourceEntryName(v.getId()))) out.add((TextView) v);
                } catch (RuntimeException ignored) {
                    // No entry name: not a clock slot.
                }
                return;
            }
            if (v instanceof android.view.ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) collectSlots(g.getChildAt(i), out);
        }

        /** One decision for all slots, based on their current outlines in display pixels. */
        private DepthSource.Mask ownerClip(View owner, DepthSource.Choices masks, int mode,
                DepthSource.Frame frame) throws ReflectiveOperationException {
            List<TextView> slots = ownerSlots(owner);
            StringBuilder key = new StringBuilder();
            float[] values = new float[9];
            int[] root = new int[2];
            owner.getRootView().getLocationOnScreen(root);
            List<Matrix> transforms = new ArrayList<>(slots.size());
            for (TextView v : slots) {
                Matrix t = new Matrix();
                v.transformMatrixToGlobal(t);
                t.postTranslate(root[0], root[1]);
                t.getValues(values);
                transforms.add(t);
                key.append('|').append(v.getId()).append(':').append(v.getText()).append(':')
                        .append(System.identityHashCode(v.getPaint().getTypeface())).append(':').append(v.getTextSize())
                        .append(':').append(v.getWidth()).append('x').append(v.getHeight());
                for (float f : values) key.append(',').append(Math.round(f * 4));
            }
            boolean pendingForeground = mode == DepthSource.MODE_AUTO && DepthSource.pendingForeground(frame);
            String geometry = key.append("|foregroundPending=").append(pendingForeground).toString();
            // Round 13: a scene's automatic choice is replaced only by a measurement at rest.
            String sceneKey = frame == null ? null
                    : frame.scene() + "|" + mode + "|" + DepthSource.hash(frame.identity());
            long now = android.os.SystemClock.uptimeMillis();
            Resting rest = ownerRest.get(owner);
            if (rest == null || !rest.geometry().equals(geometry) || rest.epoch() != phaseEpoch) {
                rest = new Resting(geometry, now, phaseEpoch);
                ownerRest.put(owner, rest);
                if (sceneKey != null) {
                    final List<TextView> recheck = slots;
                    owner.postDelayed(() -> { for (TextView v : recheck) v.invalidate(); }, DepthCommit.SETTLE_MS + 16L);
                }
            }
            boolean settled = DepthCommit.settled(geometry, rest.geometry(), rest.since(), now);
            Occlusion last = ownerDepth.get(owner);
            if (last != null && last.mode() == mode && last.masks().equals(masks)
                    && last.geometry().equals(geometry) && (last.settled() || !settled)) return last.clip();
            if (last != null && ShadeOverLock.depthFrozen(ShadeOverLock.on, last.mode() == mode, last.masks().equals(masks))) return last.clip();

            // Record both candidates regardless of the requested mode. Manual selection is
            // still enforced below; a zero diagnostic no longer means "not measured".
            DepthSource.Mask subject = masks.subject();
            DepthSource.Mask landscape = masks.landscape();
            long[] areas = new long[3];
            if (subject != null || landscape != null) {
                // The path hook can itself subtract a previous cut. Measure the original glyphs.
                measuringDepth = true;
                try {
                    for (int i = 0; i < slots.size(); i++) {
                        TextView v = slots.get(i);
                        Matrix transform = transforms.get(i);
                        android.graphics.Rect box = DepthMask.displayBox(transform, v.getWidth(), v.getHeight());
                        Path outline = (Path) noPaddingPath.invoke(v);
                        if (outline == null || outline.isEmpty()) {
                            DepthMask.addCoverage(new android.graphics.Region(box), subject, landscape, areas);
                        } else {
                            Path onDisplay = new Path();
                            outline.transform(transform, onDisplay);
                            DepthMask.addCoverage(onDisplay, subject, landscape, areas);
                        }
                    }
                } finally {
                    measuringDepth = false;
                }
            }
            DepthSource.Mask selected = pendingForeground ? null
                    : DepthSource.select(masks, mode, areas[0], areas[1], areas[2]);
            long hidden = selected == subject ? areas[0] : areas[1];
            DepthSource.Mask clip = selected != null && (frame == null || hidden > 0)
                    && DepthMask.groupOccludes(hidden, areas[2]) ? selected : null;
            DepthCommit.Kind measuredKind = pendingForeground ? null
                    : clip == null ? DepthCommit.Kind.NONE : clip == subject ? DepthCommit.Kind.SUBJECT : DepthCommit.Kind.LANDSCAPE;
            DepthCommit.Kind drawn = DepthCommit.resolve(sceneKey, measuredKind, settled);
            boolean held = sceneKey != null && drawn != measuredKind;
            if (held) {
                DepthSource.Mask kept = drawn == DepthCommit.Kind.SUBJECT ? subject
                        : drawn == DepthCommit.Kind.LANDSCAPE ? landscape : null;
                if (drawn == null || drawn == DepthCommit.Kind.NONE || kept != null) clip = kept;
                else held = false;
            }
            String reason;
            if (selected != null) reason = clip != null ? "eligible" : hidden == 0 ? "noOverlap" : "legibility";
            else if (pendingForeground) reason = "foregroundPending";
            else if (mode == DepthSource.MODE_LANDSCAPE) reason = "landscapeUnavailable";
            else if (subject == null && landscape == null) reason = "noMask";
            else if (mode == DepthSource.MODE_AUTO && subject != null && areas[2] > 0
                    && areas[0] > areas[2] * .01 && !DepthMask.groupOccludes(areas[0], areas[2]))
                reason = "foregroundLegibility";
            else reason = "noLegibleOverlap";
            if (held) reason = "heldAtRest(measured=" + (measuredKind == null ? "pending" : measuredKind.name().toLowerCase(java.util.Locale.ROOT)) + "," + reason + ")";
            String status = "requested=" + DepthSource.modeName(mode)
                    + " effective=" + (clip == null ? "none" : clip.route()) + " reason=" + reason;
            ownerDepth.put(owner, new Occlusion(geometry, masks, mode, clip, status, settled));
            if (last == null || !last.masks().equals(masks) || !last.status().equals(status)) {
                String coverage = " subjectHidden=" + percent(areas[0], areas[2])
                        + "% landscapeHidden=" + percent(areas[1], areas[2]) + "% slots=" + slots.size()
                        + " atRest=" + settled + " committed=" + DepthCommit.committed(sceneKey);
                if (frame != null) {
                    trace("CLOCK_DEPTH_MODE", "key=" + DepthSource.hash(frame.identity()),
                            "scene=" + frame.scene() + " " + status + " sky=" + frame.skyStatus()
                                    + " subject=" + frame.subjectStatus() + " revision=" + ConfigClient.revision() + coverage);
                } else if (selected != null) {
                    trace("CLOCK_DEPTH_LEGIBILITY", "owner=" + Integer.toHexString(System.identityHashCode(owner)),
                            "clock hidden=" + percent(hidden, areas[2]) + "% slots=" + slots.size() + "/" + slots.size()
                                    + (clip == null ? " drawnWhole" : " occluded") + " scene=" + selected.scene()
                                    + " layout=" + DEPTH_POLICY.measured(selected.scene()));
                }
                if (last == null || last.clip() != clip) {
                    appliedDepth.remove(owner);
                    for (TextView v : slots) v.invalidate();
                }
            }
            return clip;
        }

        private int percent(long part, long total) {
            return total == 0 ? 0 : Math.round(100f * part / total);
        }

        private boolean currentDepth(View view, Glyph glyph) {
            DepthSource.Mask mask = glyph.depthMask;
            if (mask == null) return false;
            if (editorProcess) {
                EditorBackdrop scene = editor;
                DepthSource.Mask nativeMask = scene == null ? null : scene.mask();
                return nativeMask != null && mask.identity().equals(nativeMask.identity());
            }
            DepthSource.Frame frame = DepthSource.current();
            View owner = glyph.owner.get();
            Occlusion decision = ownerDepth.get(owner == null ? view : owner);
            return frame != null && decision != null && decision.mode() == DepthSource.mode()
                    && decision.masks() == frame.choices() && decision.clip() == mask;
        }

        private final Matrix depthMatrix = new Matrix();
        private final int[] depthRoot = new int[2];
        private final android.graphics.Point depthDisplay = new android.graphics.Point();

        /**
         * Clip out the wallpaper subject for this slot. The subject is in display pixels; it is mapped
         * into the slot through the slot's own view-to-display transform (ancestors' animated
         * translation and scale, window position), the transform the glass backdrop uses. Returns the
         * canvas save count, or null when the slot is drawn natively.
         */
        private DepthMask.Cut depthBegin(TextView view, Canvas canvas) throws ReflectiveOperationException {
            Glyph glyph = glyph(view);
            if (glyph == null) return null;
            // Round 14: the subject outline is also subtracted from Samsung's blur path; it must
            // never outlive the draw that decided it (AOD, another scene, another transform).
            glyph.depthLocal = null;
            glyph.depthMask = null;
            glyph.depthExperiment = null;
            // AOD: the wallpaper (and its subject) is not what the AOD shows; nothing to occlude.
            if (ClockGate.AOD.equals(glyph.phase)) return null;
            android.view.Display display = view.getDisplay();
            display.getRealSize(depthDisplay);
            DepthSource.Frame frame = null;
            DepthSource.Mask mask = null;
            if (editorProcess) {
                EditorBackdrop scene = editor;
                mask = scene == null ? null : scene.mask();
                if (mask == null || mask.width() != depthDisplay.x || mask.height() != depthDisplay.y) return null;
            } else {
                DepthSource.refresh(view.getContext(), depthDisplay.x, depthDisplay.y, display.getRotation());
                WallpaperScene.token(view.getContext());
                frame = DepthSource.current();
                if (frame == null) return null;
            }
            view.getRootView().getLocationOnScreen(depthRoot);
            depthMatrix.reset();
            view.transformMatrixToGlobal(depthMatrix);
            depthMatrix.postTranslate(depthRoot[0], depthRoot[1]);
            depthMatrix.getValues(glyph.viewValues);
            glyph.depthTracked = true;
            observe(view);
            android.graphics.Rect box = DepthMask.displayBox(depthMatrix, view.getWidth(), view.getHeight());
            View owner = glyph.owner.get();
            if (editorProcess) {
                if (!android.graphics.Rect.intersects(box, mask.bounds())) return null;
                if (owner != null) mask = ownerClip(owner, new DepthSource.Choices(mask, null), DepthSource.MODE_SUBJECT, null);
            } else {
                if (owner == null) owner = view;
                mask = ownerClip(owner, frame.choices(), DepthSource.mode(), frame);
            }
            if (mask == null || !android.graphics.Rect.intersects(box, mask.bounds())) return null;
            boolean landscape = !editorProcess && mask.route().startsWith("sky");
            LandscapeExperiment experiment = landscape ? LandscapeExperiment.current() : null;
            // D uses the original selection contour, not the expanded matte support path.
            Path local = DepthMask.local(experiment != null && experiment.nativeClip() ? mask.path() : mask.blurPath(),
                    depthMatrix);
            if (local == null) return null;
            DepthMask.Cut cut = DepthMask.beginCut(canvas, local, landscape, mask.matte(), depthMatrix, experiment);
            glyph.depthLocal = local;
            glyph.depthMask = mask;
            glyph.depthExperiment = experiment;
            if (experiment != null && experiment != LandscapeExperiment.B_REFERENCE && mask.matte() != null)
                mask.matte().requestDiagnostic(view.getContext(), mask.identity(), mask.scene());
            if (frame != null && appliedDepth.put(owner, mask) != mask) {
                trace("CLOCK_DEPTH_CLIP", "key=" + DepthSource.hash(mask.identity()),
                        "scene=" + mask.scene() + " applied=" + mask.route()
                                + " edge=" + (cut.matte() != null ? "photoCoverage" : landscape ? "antialiasedLayer" : "nativeClip"));
            }
            return cut;
        }

        /**
         * Glyph-local to display pixels: window transform (every ancestor's translation, scale and
         * rotation, including the ones gesture and notification animations set) plus the window's
         * position on screen.
         */
        private void displayTransform(TextView view, int rootLeft, int rootTop, Matrix transform)
                throws ReflectiveOperationException {
            transform.reset();
            view.transformMatrixToGlobal(transform);
            transform.postTranslate(rootLeft, rootTop);
            if (rotate.getBoolean(view)) {
                transform.preTranslate(view.getWidth(), 0);
                transform.preRotate(90f);
            }
            transform.preTranslate(translateX.getFloat(view), translateY.getFloat(view));
        }

        private final Matrix probe = new Matrix();
        private final float[] probeValues = new float[9];
        private final int[] probeRoot = new int[2];

        /**
         * Runs before every frame of a window that holds glass. The shader's screen position is
         * recorded with the display list, so a slot that only moved (a translation or scale animated
         * on an ancestor, which does not call onDraw) is re-recorded here; the wallpaper is not
         * touched. An unchanged slot costs one matrix comparison.
         */
        private final Map<View, KeyguardManager> visualOwners = new WeakHashMap<>();
        private final Map<View, View.OnAttachStateChangeListener> attachListeners = new WeakHashMap<>();

        private void trackVisualOwner(View owner) {
            if (disposed || editorProcess || owner.getClass() != horizontal) return;
            if (!visualOwners.containsKey(owner)) {
                KeyguardManager lock = owner.getContext().getSystemService(KeyguardManager.class);
                if (lock == null) return;
                visualOwners.put(owner, lock);
                View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) { if (!disposed) observe(v); }
                    @Override public void onViewDetachedFromWindow(View v) { if (!disposed) LockLayout.restoreVisual(v); }
                };
                attachListeners.put(owner, listener);
                owner.addOnAttachStateChangeListener(listener);
                if (owner.isAttachedToWindow()) observe(owner);
            }
        }

        /** Resolve the clock's live layout before the display list is recorded. */
        /** True when a clock's geometry was corrected and this frame must not be drawn. */
        private boolean alignVisualOwners() throws ReflectiveOperationException {
            if (disposed || !active) return false;
            boolean corrected = false;
            java.util.Set<View> kept = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            if (enabled(ProductFlags.CLOCK_DEPTH)) {
                boolean align = LockLayout.iconHidden() && LockLayout.fraction() > 0f;
                for (Map.Entry<View, KeyguardManager> entry : visualOwners.entrySet()) {
                    View owner = entry.getKey();
                    if (owner == null || !owner.isAttachedToWindow() || !owner.isShown()
                            || !entry.getValue().isKeyguardLocked() || owner.getDisplay() == null
                            || owner.getDisplay().getState() != android.view.Display.STATE_ON
                            || mediaExpanded.getBoolean(owner)) continue;
                    Object role = category.invoke(owner);
                    if (!(role instanceof Enum<?> e) || !"LOCK_SCREEN".equals(e.name())) continue;
                    String phase = ClockGate.phase(dozing.getBoolean(owner), dozeAmount.getFloat(owner),
                            android.view.Display.STATE_ON);
                    if (ClockGate.AWAKE.equals(phase)) {
                        if (WakeGeometry.correct(owner)) corrected = true;
                        else WakeGeometry.observe(owner);
                    } else if (align) {
                        boolean window = WallpaperScene.wakeGeometryWindow();
                        if (!ClockGate.alignDuringWake(phase, window, false)) {
                            android.os.PowerManager power = owner.getContext().getSystemService(android.os.PowerManager.class);
                            if (!ClockGate.alignDuringWake(phase, window, power != null && power.isInteractive())) continue;
                        }
                    }
                    if (!align) continue;
                    kept.add(owner);
                    android.graphics.RectF bounds = new android.graphics.RectF();
                    int[] root = new int[2];
                    owner.getRootView().getLocationOnScreen(root);
                    // The depth hook must not return an already clipped outline here.
                    measuringDepth = true;
                    try {
                        for (TextView slot : ownerSlots(owner)) {
                            Path raw = (Path) noPaddingPath.invoke(slot);
                            if (raw == null || raw.isEmpty()) continue;
                            Matrix m = new Matrix();
                            slot.transformMatrixToGlobal(m);
                            m.postTranslate(root[0], root[1]);
                            android.graphics.RectF rect = new android.graphics.RectF();
                            raw.computeBounds(rect, true);
                            m.mapRect(rect);
                            if (!rect.isEmpty()) bounds.union(rect);
                        }
                    } finally {
                        measuringDepth = false;
                    }
                    boolean dateFound = false;
                    for (String name : ClockDate.IDS) {
                        int id = owner.getResources().getIdentifier(name, "id", ClockContract.AOD);
                        View child = id == 0 ? null : owner.findViewById(id);
                        if (!(child instanceof TextView date) || !date.isShown()) continue;
                        android.graphics.RectF rect = LockLayout.dateLineBox(date);
                        if (rect == null || rect.isEmpty()) continue;
                        Matrix m = new Matrix();
                        date.transformMatrixToGlobal(m);
                        m.postTranslate(root[0], root[1]);
                        m.mapRect(rect);
                        bounds.union(rect);
                        dateFound = true;
                    }
                    // A transient missing date should not jump the clock during inflation.
                    if (dateFound) LockLayout.alignVisual(owner, bounds);
                    long first = WallpaperScene.wakeStage("nativeLayout");
                    if (first >= 0) trace("CLOCK_WAKE_GEOMETRY", "preDraw",
                            "afterScreenOnMs=" + first + " size=" + owner.getWidth() + "x" + owner.getHeight()
                                    + " layout=" + bounds.toShortString() + " translationY=" + owner.getTranslationY());
                }
            }
            LockLayout.restoreVisualExcept(kept);
            return corrected;
        }

        final android.view.ViewTreeObserver.OnPreDrawListener reposition = () -> {
            if (disposed || !active) return true;
            try {
                reconcilePathBody();
                // Round 12: the wrong heights are never drawn; the corrected layout is (one traversal).
                if (!editorProcess && alignVisualOwners()) return false;
                for (Map.Entry<View, Glyph> entry : GLYPHS.entrySet()) {
                    Glyph glyph = entry.getValue();
                    boolean lit = glyph.shader != null || glyph.rimShader != null;
                    if ((!lit && !glyph.depthTracked) || !(entry.getKey() instanceof TextView view)
                            || !view.isAttachedToWindow()) continue;
                    view.getRootView().getLocationOnScreen(probeRoot);
                    boolean moved = false;
                    if (lit) {
                        displayTransform(view, probeRoot[0], probeRoot[1], probe);
                        probe.getValues(probeValues);
                        moved = moved(glyph.matrixValues, probeValues);
                    }
                    if (!moved && glyph.depthTracked) {
                        probe.reset();
                        view.transformMatrixToGlobal(probe);
                        probe.postTranslate(probeRoot[0], probeRoot[1]);
                        probe.getValues(probeValues);
                        moved = moved(glyph.viewValues, probeValues);
                    }
                    // Notification dimming changes the scrims without redrawing the clock.
                    if (!moved && lit && ScrimState.read(view).differs(glyph.dim)) moved = true;
                    if (moved) {
                        glyph.repositions++;
                        view.invalidate();
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                event("CLOCK_FALLBACK_NATIVE", "reposition " + e.getClass().getSimpleName());
            }
            return true;
        };
        private final Map<android.view.ViewTreeObserver, Boolean> observed = new WeakHashMap<>();

        void observe(View view) {
            if (disposed || view == null) return;
            android.view.ViewTreeObserver observer = view.getViewTreeObserver();
            if (!observer.isAlive() || observed.containsKey(observer)) return;
            observer.addOnPreDrawListener(reposition);
            observed.put(observer, Boolean.TRUE);
        }

        private void restoreOwnedVisuals() {
            for (View owner : new ArrayList<>(visualOwners.keySet())) {
                if (owner != null) LockLayout.restoreVisual(owner);
            }
        }

        private void clearObservers() {
            for (android.view.ViewTreeObserver observer : new ArrayList<>(observed.keySet())) {
                if (observer != null && observer.isAlive()) {
                    try {
                        observer.removeOnPreDrawListener(reposition);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            observed.clear();
            for (Map.Entry<View, View.OnAttachStateChangeListener> entry : new ArrayList<>(attachListeners.entrySet())) {
                View owner = entry.getKey();
                if (owner != null) {
                    try {
                        owner.removeOnAttachStateChangeListener(entry.getValue());
                    } catch (RuntimeException ignored) {
                    }
                    LockLayout.restoreVisual(owner);
                }
            }
            attachListeners.clear();
            visualOwners.clear();
        }

        int observedCountForTest() {
            return observed.size();
        }

        private Shader material(Draw draw, Paint paint, Path outline) throws ReflectiveOperationException {
            TextView view = draw.view;
            if (draw.mode == 1) return GlyphFill.diagnosticFill(view.getTextSize());
            ClockBackdrop source = backdrop;
            EditorBackdrop scene = editor;
            View sceneOwner = draw.glyph.owner.get();
            // AOD: no acquisition and no wallpaper sample (doze must not capture or render the scene).
            ClockBackdrop.Placed placed = ClockGate.AOD.equals(draw.glyph.phase) ? null : editorProcess
                    ? (scene == null || sceneOwner == null ? null : scene.forView(view, sceneOwner))
                    : source == null ? null : source.forView(view);
            LockBackdropSource.Frame frame = placed == null ? null : placed.frame();
            Glyph glyph = draw.glyph;
            Shape key = new Shape(view.getText().toString(), paint.getTypeface(), paint.getTextSize(),
                    paint.getTextScaleX(), paint.getTextSkewX(), paint.getFlags(),
                    paint.getTextAlign(), paint.getTextLocales(), paint.isElegantTextHeight(),
                    view.getFontFeatureSettings(), view.getLetterSpacing(), paint.getStrokeWidth(), paint.getStyle(),
                    outline != null);
            if (key.text().isEmpty() || key.text().length() > 16) {
                draw.outcome("textLength");
                draw.log("CLOCK_DRAW_REJECTED", "reason=textLength");
                return null;
            }
            // The field is keyed by the effective contour, not by the Typeface object: Samsung builds
            // new typeface instances per slot and HEGT value, which used to change the key before a
            // field could be adopted (round 10: stretch slots flat for tens of seconds).
            RectF outlineBounds = null;
            if (outline != null) {
                outlineBounds = new RectF();
                outline.computeBounds(outlineBounds, true);
            }
            if (!key.equals(glyph.shape) || (outlineBounds != null && !outlineBounds.equals(glyph.outlineBounds))) {
                glyph.shape = key;
                glyph.outlineBounds = outlineBounds;
                Path path = effectivePath(key, paint, outline);
                Contour contour = path.isEmpty() ? null : Contour.of(path);
                if (contour != null && !contour.equals(glyph.contour)) {
                    GlyphGlass.Geometry cached = CACHE.get(contour);
                    float[] ratio = new float[1];
                    GlyphGlass.Geometry scaled = cached == null ? CACHE.scaled(contour, ratio) : null;
                    if (cached != null) {
                        glyph.adopt(contour, cached, "cached");
                    } else if (scaled != null) {
                        // Same figure at another size (wake / AOD transition): its field, scaled. Only a
                        // large change asks for an exact raster, in the background.
                        glyph.adopt(contour, scaled, "scaled");
                        event("CLOCK_GEOMETRY", "scaled " + glyph.slotTag() + " ratio=" + Math.round(ratio[0] * 100) / 100f);
                        if (Math.abs(ratio[0] - 1f) > SCALED_EXACT) JOBS.request(contour, () -> path, true);
                    } else {
                        // Never another glyph's field: flat glass until this one is exact.
                        glyph.adopt(contour, flat(), "flat");
                        glyph.flatPath = path;
                        if (!editorProcess) ClockStatus.geometry(view.getContext(), "provisional");
                        JOBS.request(contour, () -> path, true);
                    }
                }
                if (outline == null) prewarm(key, paint);
            }
            ensureExact(glyph);
            if (glyph.geometry == null) {
                draw.outcome("distancePending");
                draw.log("CLOCK_DRAW_REJECTED", "reason=distancePending");
                return null;
            }
            GlyphGlass.Profile profile = profile();
            if (ClockGate.AOD.equals(glyph.phase)) return discreet(draw, glyph, profile, "aod");
            if (frame == null) {
                return ClockGate.TRANSITION.equals(glyph.phase) ? discreet(draw, glyph, profile, "transition")
                        : continuity(draw, glyph, profile);
            }
            scheduleBodyClear();
            float gain = profile.amplitude();
            float lit = profile.intensity();
            // R18: the clock's slots switch to refraction together (ClockCoherence).
            long[] oldest = new long[1];
            int flatSiblings = flatSiblings(glyph, oldest);
            boolean held = ClockCoherence.hold("flat".equals(glyph.source), flatSiblings, oldest[0]);
            if (held && !glyph.holdPosted) {
                glyph.holdPosted = true;
                MAIN.postDelayed(() -> {
                    glyph.holdPosted = false;
                    view.invalidate();
                }, ClockCoherence.remaining(oldest[0]) + 1);
            }
            GlyphGlass.Geometry used = held ? flat() : glyph.geometry;
            if (glyph.shader == null || glyph.frame != frame || glyph.profile != profile
                    || glyph.shaderGeometry != used) {
                glyph.shader = GlyphGlass.create(profile, used, frame.bitmap(), frame.width(), frame.height(),
                        gain, lit);
                glyph.shaderGeometry = used;
                glyph.profile = profile;
                glyph.frame = frame;
                glyph.gain = gain;
                glyph.lit = lit;
            }
            Matrix transform = glyph.matrix;
            displayTransform(view, placed.rootLeft(), placed.rootTop(), transform);
            // Projection contract (round 14): the texture, its surface and the glyph's transform must
            // describe the same place. Mostly clamped or collapsed samples are not glass: the slot
            // takes the discreet material, never one texture colour spread over the clock.
            GlyphGlass.Projection projection = GlyphGlass.project(transform, sampledBox(glyph, view),
                    placed.surfaceLeft(), placed.surfaceTop(), frame.width(), frame.height(),
                    frame.bitmap().getWidth(), frame.bitmap().getHeight());
            if (!projection.ok()) {
                event("CLOCK_PROJECTION_REJECTED", glyph.slotTag() + " gen=" + frame.revision() + " route="
                        + frame.route() + " frame=" + frame.width() + "x" + frame.height() + " tex="
                        + frame.bitmap().getWidth() + "x" + frame.bitmap().getHeight() + " surfaceOrigin="
                        + placed.surfaceLeft() + "," + placed.surfaceTop() + " root=" + placed.rootLeft() + ","
                        + placed.rootTop() + " " + projection.describe() + " m=" + matrixHash(transform));
                glyph.shader = null;
                glyph.frame = null;
                return discreet(draw, glyph, profile, "projection");
            }
            glyph.dim = ScrimState.read(view);
            GlyphGlass.dim(glyph.shader, glyph.dim.color(), glyph.dim.alpha());
            if (GlyphGlass.position(glyph.shader, transform, placed.surfaceLeft(), placed.surfaceTop(),
                    glyph.matrixValues)) {
                observe(view);
                boolean flatField = "flat".equals(glyph.source) || held;
                route(frame.route().startsWith("capture") ? "D" : "A", frame.route(), true);
                if (!flatField && !editorProcess) {
                    long ms = WallpaperScene.wakeStage("refraction");
                    if (ms >= 0) trace("CLOCK_WAKE_LATENCY", "stage=firstRefraction", "ms=" + ms + " " + glyph.slotTag()
                            + " gen=" + frame.revision() + " proxy=draw");
                }
                // Flat = the field is pending: transmission only, no bevel, no displacement. Logged as
                // such, never as refraction (round 14: 180 "refraction" events had ampPx=0).
                draw.log("CLOCK_GLASS_MATERIAL", "material=" + (held ? "transmissionHeld siblings=" + flatSiblings
                        : flatField ? "transmissionFlatPending" : "refraction")
                        + " gen=" + frame.revision() + " route=" + frame.route()
                        + " surfaceOrigin=" + placed.surfaceLeft() + "," + placed.surfaceTop() + " frame=" + frame.width()
                        + "x" + frame.height() + " tex=" + frame.bitmap().getWidth() + "x" + frame.bitmap().getHeight()
                        + " " + projection.describe() + " bevel="
                        + Math.round(glyph.geometry.bevel() * 10) / 10f + effective(glyph, profile) + " geometry=" + glyph.source
                        + " repositions=" + glyph.repositions + " dim=" + Math.round(glyph.dim.alpha() * 100) + "%");
                return glyph.shader;
            }
            draw.outcome("transform");
            draw.log("CLOCK_DRAW_REJECTED", "reason=transform");
            return null;
        }

        final ClockPathBlur pathBlur = new ClockPathBlur();
        private String route;
        private boolean installPosted;

        private boolean bodyAllowed(View owner) {
            if (!active || !enabled(ProductFlags.CLOCK_GLASS) || owner == null
                    || ClockGate.view(owner) != null || (!editorProcess && unlockedShade)) return false;
            try {
                if (!editorProcess) {
                    KeyguardManager lock = owner.getContext().getSystemService(KeyguardManager.class);
                    if (lock == null || !lock.isKeyguardLocked()) return false;
                }
                Object role = category.invoke(owner);
                return ClockGate.owner(dozing.getBoolean(owner), dozeAmount.getFloat(owner),
                        mediaExpanded.getBoolean(owner), role instanceof Enum<?> e ? e.name() : null) == null
                        && ClockGate.AWAKE.equals(ClockGate.phase(dozing.getBoolean(owner),
                                dozeAmount.getFloat(owner), owner.getDisplay().getState()))
                        && (!Boolean.TRUE.equals(blur.get(owner)) || SamsungClockBlur.suppressing());
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return false;
            }
        }

        /** Only while a module body is owned, and on the existing window pre-draw. */
        private void reconcilePathBody() {
            if (!pathBlur.installed()) return;
            View owner = pathBlur.owner();
            if (!pathBlur.owns(owner) || !bodyAllowed(owner)) { pathBlur.clear(); return; }
            for (Map.Entry<View, Glyph> entry : GLYPHS.entrySet()) {
                if (entry.getValue().owner.get() == owner && ClockGate.view(entry.getKey()) == null) return;
            }
            pathBlur.clear();
        }

        private void scheduleBodyClear() {
            if (!pathBlur.installed() && !installPosted) return;
            long epoch = pathBlur.generation();
            MAIN.post(() -> { if (pathBlur.generation() == epoch) pathBlur.clear(); });
        }

        private void scheduleBodyInstall(View owner, GlyphGlass.Profile profile) {
            if (owner == null || installPosted) return;
            installPosted = true;
            long epoch = pathBlur.generation();
            MAIN.post(() -> {
                installPosted = false;
                if (pathBlur.generation() == epoch) installBody(owner, profile);
            });
        }

        /** Logs the route actually used, once per change: A/D refract, B does not, native is Samsung's. */
        private void route(String tier, String detail, boolean refraction) {
            // Wake latency proxy (round 13): screen-on to the first draw recorded with a glass route.
            // Not the presented frame; one line per wake.
            if (!editorProcess && !"native".equals(tier)) {
                long waited = WallpaperScene.wakeLatency();
                if (waited >= 0) trace("CLOCK_WAKE_LATENCY", "tier=" + tier, "firstGlassDrawMs=" + waited
                        + " route=" + detail + " epochAdvanced=" + WallpaperScene.lastWakeAdvanced() + " wake=" + WallpaperScene.lastWakeAction() + " proxy=draw");
            }
            String next = tier + ":" + detail;
            if (next.equals(route)) return;
            route = next;
            trace("CLOCK_ROUTE", "tier=" + tier, "route=" + detail + " refraction=" + refraction);
            Glyph any = GLYPHS.isEmpty() ? null : GLYPHS.values().iterator().next();
            View owner = any == null ? null : any.owner.get();
            // The editor's own route is not the lock screen's: only SystemUI reports to the app.
            if (!editorProcess) ClockStatus.route(owner == null ? null : owner.getContext(), tier, detail, refraction);
        }

        /**
         * No texture: route B when a glyph-path blur body exists (Samsung's own clock blur, or the
         * module's path blur installed on Samsung's blur container), with the profile's light only;
         * otherwise Samsung's native drawing for this frame (route 4). The module's body is installed
         * outside the draw; until it is, the slot stays native, so there is never a frame with a
         * light-only glyph over no body.
         */
        /**
         * Discreet material for the lock/wake animation without a valid texture, and for the AOD: the
         * profile's light and translucent body only, no wallpaper sample (no refraction claimed over
         * pixels that are not there). The paint keeps its native alpha (AOD gray level, burn-in and
         * transition alpha apply once); the shape follows every native transform (pixel shift
         * included). One static display list: nothing renders continuously.
         */
        private Shader discreet(Draw draw, Glyph glyph, GlyphGlass.Profile profile, String why)
                throws ReflectiveOperationException {
            TextView view = draw.view;
            glyph.frame = null;
            scheduleBodyClear();
            if (glyph.rimShader == null || glyph.rimGeometry != glyph.geometry || glyph.rimProfile != profile) {
                glyph.rimShader = GlyphGlass.rimOnly(profile, glyph.geometry);
                glyph.rimGeometry = glyph.geometry;
                glyph.rimProfile = profile;
            }
            int[] root = new int[2];
            view.getRootView().getLocationOnScreen(root);
            displayTransform(view, root[0], root[1], glyph.matrix);
            glyph.dim = ClockGate.AOD.equals(why) ? ScrimState.Dim.NONE : ScrimState.read(view);
            GlyphGlass.dim(glyph.rimShader, glyph.dim.color(), glyph.dim.alpha());
            if (!GlyphGlass.position(glyph.rimShader, glyph.matrix, 0, 0, glyph.matrixValues)) return null;
            glyph.shader = null;
            draw.pass.opaque = false;
            observe(view);
            draw.log("CLOCK_GLASS_MATERIAL", "material=discreet phase=" + why + " geometry=" + glyph.source);
            return glyph.rimShader;
        }

        private Shader continuity(Draw draw, Glyph glyph, GlyphGlass.Profile profile) throws ReflectiveOperationException {
            TextView view = draw.view;
            glyph.frame = null;
            View owner = glyph.owner.get();
            // Samsung's clock blur is the body only where the module leaves it (the editor).
            boolean samsungBody = glyph.nativeBlur && !SamsungClockBlur.suppressing();
            if (samsungBody) scheduleBodyClear();
            if (!samsungBody && !pathBlur.owns(owner)) {
                scheduleBodyInstall(owner, profile);
                glyph.shader = null;
                route("native", samsungBody ? "samsungBlurPending" : "bodyPending", false);
                draw.outcome("wallpaper");
                draw.log("CLOCK_DRAW_REJECTED", "reason=wallpaper continuity=native");
                return null;
            }
            if (!samsungBody) {
                // Follow minute changes and stretch: refresh the body's outline after this draw.
                scheduleBodyInstall(owner, profile);
            }
            if (glyph.rimShader == null || glyph.rimGeometry != glyph.geometry || glyph.rimProfile != profile) {
                glyph.rimShader = GlyphGlass.rimOnly(profile, glyph.geometry);
                glyph.rimGeometry = glyph.geometry;
                glyph.rimProfile = profile;
            }
            int[] root = new int[2];
            view.getRootView().getLocationOnScreen(root);
            displayTransform(view, root[0], root[1], glyph.matrix);
            glyph.dim = ScrimState.read(view);
            GlyphGlass.dim(glyph.rimShader, glyph.dim.color(), glyph.dim.alpha());
            if (!GlyphGlass.position(glyph.rimShader, glyph.matrix, 0, 0, glyph.matrixValues)) return null;
            glyph.shader = null;
            draw.pass.opaque = true;
            observe(view);
            route("B", samsungBody ? "samsungBlur" : "modulePathBlur", false);
            draw.log("CLOCK_GLASS_MATERIAL", "material=rimOnly route=" + (samsungBody ? "samsungBlur" : "modulePathBlur")
                    + " bevel=" + Math.round(glyph.geometry.bevel() * 10) / 10f);
            return glyph.rimShader;
        }

        /** Main thread, outside a draw: the module's glyph-path blur body for one clock owner. */
        private void installBody(View owner, GlyphGlass.Profile profile) {
            if (!bodyAllowed(owner)) {
                if (pathBlur.owner() == owner) pathBlur.clear();
                return;
            }
            java.util.List<Path> outlines = new ArrayList<>();
            java.util.List<Matrix> matrices = new ArrayList<>();
            int[] root = new int[2];
            try {
                for (Map.Entry<View, Glyph> e : GLYPHS.entrySet()) {
                    View v = e.getKey();
                    if (e.getValue().owner.get() != owner || !v.isAttachedToWindow() || !v.isShown()) continue;
                    Path outline = (Path) noPaddingPath.invoke(v);
                    if (outline == null || outline.isEmpty()) continue;
                    v.getRootView().getLocationOnScreen(root);
                    Matrix m = new Matrix();
                    v.transformMatrixToGlobal(m);
                    m.postTranslate(root[0], root[1]);
                    outlines.add(outline);
                    matrices.add(m);
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                event("CLOCK_ROUTE", "tier=native reason=outline " + e.getClass().getSimpleName());
                if (pathBlur.owner() == owner) pathBlur.clear();
                return;
            }
            if (outlines.isEmpty()) {
                if (pathBlur.owner() == owner) pathBlur.clear();
                return;
            }
            View host = owner.getRootView().findViewWithTag(ClockPathBlur.CONTAINER_TAG);
            int[] at = new int[2];
            if (host != null) host.getLocationOnScreen(at);
            String failure = pathBlur.install(owner,
                    ClockPathBlur.union(outlines, matrices, at[0], at[1]), ClockPathBlur.radius(profile.blurSigma()));
            if (failure != null) event("CLOCK_ROUTE", "tier=native bodyUnavailable=" + failure);
            else invalidateGlyphs();
        }

        private void end(XC_MethodHook.MethodHookParam p) {
            Object extra = p.getObjectExtra(TRANSACTION);
            if (!(extra instanceof Draw draw)) return;
            router.end(draw.pass);
            if (draw.mode != 0 && !draw.pass.reached) {
                draw.outcome("recordingPrimitiveNotReached");
                draw.log("CLOCK_DRAW_REJECTED", "reason=recordingPrimitiveNotReached");
            }
            if (draw.diagnostic && !p.hasThrowable()) {
                try {
                    tracePath(draw.view, draw.canvas, noPaddingPath, rotate.getBoolean(draw.view));
                } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                    event("CLOCK_FALLBACK_NATIVE", e.getClass().getSimpleName());
                }
            }
        }

        private void tracePath(TextView view, Canvas canvas, Method path, boolean rotated)
                throws ReflectiveOperationException {
            Path nativePath = (Path) path.invoke(view);
            if (nativePath == null || nativePath.isEmpty()) return;
            int save = canvas.save();
            try {
                if (rotated) {
                    canvas.translate(view.getWidth(), 0);
                    canvas.rotate(90f);
                }
                canvas.drawPath(nativePath, OUTLINE);
            } finally {
                canvas.restoreToCount(save);
            }
            event("CLOCK_GLYPH_PATH_READY", "overlay=true");
        }
    }

    /**
     * Effective optics in display pixels for the log: the glyph's median half-stroke through its
     * current scale, the profile's bevel clamp, and min(amplitude, foldLimit x bevel).
     */
    static String effective(Glyph glyph, GlyphGlass.Profile profile) {
        // Flat geometry has no contour field yet: no bevel, no displacement (round 13: the log read
        // ampPx=0.7(foldCap) there, which is the minimum bevel's cap, not a refraction limit).
        if (glyph.geometry == null || glyph.geometry.halfStroke() <= 0f) return " bevelPx=0 ampPx=0/" + profile.amplitude() + "(flat)";
        float[] m = glyph.matrixValues;
        float scale = (float) Math.sqrt(Math.abs(m[0] * m[4] - m[1] * m[3]));
        float half = glyph.geometry.halfStroke() * (scale > 0 ? scale : 1f);
        float bevel = GlyphGlass.effectiveBevel(half, profile.bevelRatio(), profile.bevelMin(), profile.bevelMax(),
                profile.amplitude());
        float amp = Math.min(profile.amplitude(), GlyphGlass.FOLD_LIMIT * bevel);
        return " bevelPx=" + Math.round(bevel * 10) / 10f + " ampPx=" + Math.round(amp * 10) / 10f + "/"
                + profile.amplitude() + (amp < profile.amplitude() - .05f ? "(foldCap)" : "");
    }

    /** Glyph-local box the shader samples for: the field's box, else the outline's, else the view. */
    static RectF sampledBox(Glyph glyph, View view) {
        GlyphGlass.Geometry g = glyph.geometry;
        if (g != null && g.halfStroke() > 0f && g.scale() > 0f) {
            return new RectF(g.left() + 2f / g.scale(), g.top() + 2f / g.scale(),
                    g.left() + (g.distance().getWidth() - 2f) / g.scale(), g.top() + (g.distance().getHeight() - 2f) / g.scale());
        }
        if (glyph.outlineBounds != null && !glyph.outlineBounds.isEmpty()) return new RectF(glyph.outlineBounds);
        return new RectF(0, 0, Math.max(1, view.getWidth()), Math.max(1, view.getHeight()));
    }

    /** Short hash of a transform (identity of the projection in logs, not its values). */
    static String matrixHash(Matrix m) {
        float[] v = new float[9];
        m.getValues(v);
        return Integer.toHexString(java.util.Arrays.hashCode(v));
    }

    static boolean moved(float[] recorded, float[] now) {
        for (int i = 0; i < 9; i++) if (Math.abs(recorded[i] - now[i]) > (i == 2 || i == 5 ? .25f : 1e-4f)) return true;
        return false;
    }

    private static GlyphGlass.Geometry flat() {
        if (flat == null) flat = GlyphGlass.flat();
        return flat;
    }

    /** Re-record a slot a few times after a rejection that ends by itself (bounded, per streak). */
    private static void recover(View view, String reason) {
        if (reason == null || !ClockGate.transientReason(reason)) return;
        int count = RECOVERY.getOrDefault(view, 0);
        if (count >= RECOVERY_LIMIT) return;
        RECOVERY.put(view, count + 1);
        view.postInvalidateDelayed(RECOVERY_DELAY_MS * (count + 1));
    }

    /** The path the slot actually fills: the text path, or the OEM outline after its stroke. */
    static Path effectivePath(Shape key, Paint paint, Path outline) {
        Path path = new Path();
        if (outline == null) paint.getTextPath(key.text(), 0, key.text().length(), 0f, 0f, path);
        else if (!paint.getFillPath(outline, path)) path.set(outline);
        return path;
    }

    /** Text shapes already prewarmed (their contours are computed on the worker). Main thread. */
    /** Prewarmed shape -> its contour (null while queued); main thread. */
    private static final java.util.Map<Shape, Contour> PREWARMED = new java.util.HashMap<>();

    /**
     * Digit slots cycle through ten glyphs with the same paint: once one is drawn, the others (and
     * the colon) are computed in the background, so a minute change finds its field ready. Only for
     * text-drawn slots: a stroked slot's outline comes from the OEM and cannot be predicted.
     */
    private static void prewarm(Shape key, Paint paint) {
        if (key.text().length() != 1) return;
        Paint copy = new Paint(paint);
        for (char c : "0123456789:".toCharArray()) {
            Shape next = key.withText(String.valueOf(c));
            if (next.equals(key)) continue;
            // Prewarmed and still cached: nothing to do. Evicted since: prewarm again (round 14: the
            // shape stayed marked done after its field left the cache, so it was never redone).
            Contour done = PREWARMED.get(next);
            if (done != null && CACHE.contains(done)) continue;
            if (done == null && PREWARMED.containsKey(next)) continue; // queued, not finished
            if (PREWARMED.size() > 512) PREWARMED.clear();
            PREWARMED.put(next, null);
            // Optional work on its own bounded lane: refusal never touches a visible slot's job.
            boolean queued = FIELDS.execute(false, () -> {
                Path path = new Path();
                copy.getTextPath(next.text(), 0, 1, 0f, 0f, path);
                if (path.isEmpty()) return;
                Contour contour = Contour.of(path);
                GlyphGlass.Geometry geometry = rasterizeQuietly(path);
                MAIN.post(() -> {
                    if (geometry == null) {
                        PREWARMED.remove(next);
                        return;
                    }
                    PREWARMED.put(next, contour);
                    prewarmed(contour, geometry);
                });
            });
            if (!queued) PREWARMED.remove(next);
        }
    }

    /** A prewarmed field: cached, and adopted by any slot already flat on that contour. */
    private static void prewarmed(Contour key, GlyphGlass.Geometry geometry) {
        if (!CACHE.contains(key)) CACHE.put(key, geometry);
        if (JOBS.pending(key)) return; // the visible job completes and reports itself
        adoptExact(key, geometry, 0, 0, "prewarm");
    }

    /**
     * Every draw of a flat slot: the cache first (a prewarm or another slot may have produced the
     * field), otherwise ask again. The job state decides (pending, backoff, cool-down), so this is
     * cheap and independent of any Shape change. A slot flat for over 1.5 s is reported once.
     */
    private static void ensureExact(Glyph glyph) {
        if (!"flat".equals(glyph.source) || glyph.contour == null) return;
        GlyphGlass.Geometry cached = CACHE.get(glyph.contour);
        if (cached != null) {
            adoptExact(glyph.contour, cached, glyph.flatSince, 0, "cache");
            return;
        }
        Path path = glyph.flatPath;
        if (path != null) JOBS.request(glyph.contour, () -> path, true);
        long flatMs = SystemClock.uptimeMillis() - glyph.flatSince;
        if (glyph.flatSince != 0 && flatMs > 1500 && !glyph.stuckReported) {
            glyph.stuckReported = true;
            event("CLOCK_GEOMETRY", "stuckFlat " + glyph.slotTag() + " flatMs=" + flatMs + " pending="
                    + JOBS.pending(glyph.contour) + " failures=" + JOBS.failures(glyph.contour) + " queued=" + FIELDS.queued());
        }
    }

    /** Scale change above which a scaled field is replaced by an exact raster (in the background). */
    static final float SCALED_EXACT = .15f;

    /** Contours some slot shows flat now (main thread writes, the field worker reads). */
    private static final java.util.Set<Contour> WANTED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Main thread: rebuilt from the slots after any field change (tens of slots at most). */
    static void refreshWanted() {
        java.util.Set<Contour> now = new java.util.HashSet<>();
        GLYPHS.forEach((view, glyph) -> {
            if (("flat".equals(glyph.source) || "scaled".equals(glyph.source)) && glyph.contour != null
                    && view.isAttachedToWindow()) now.add(glyph.contour);
        });
        WANTED.retainAll(now);
        WANTED.addAll(now);
    }

    private static final GeometryJobs JOBS = new GeometryJobs(FIELDS, MAIN::post, GlyphGlass::rasterize,
            SystemClock::uptimeMillis, new GeometryJobs.Listener() {
                @Override public void delivered(Contour key, GlyphGlass.Geometry geometry, long queuedAt, int attempt,
                        boolean visible) {
                    if (!CACHE.contains(key)) CACHE.put(key, geometry);
                    adoptExact(key, geometry, queuedAt, attempt, "job");
                }

                @Override public void failed(Contour key, int attempt, String reason) {
                    event("CLOCK_GEOMETRY", "failed attempt=" + attempt + " reason=" + reason + " queued=" + FIELDS.queued());
                    // At rest nothing draws: wake the flat slots on that contour after the backoff.
                    long delay = attempt < GeometryJobs.BACKOFF_MS.length ? GeometryJobs.BACKOFF_MS[attempt]
                            : GeometryJobs.COOLDOWN_MS;
                    MAIN.postDelayed(() -> GLYPHS.forEach((view, glyph) -> {
                        if (key.equals(glyph.contour) && "flat".equals(glyph.source)) view.invalidate();
                    }), delay + 16);
                }
            }, WANTED::contains);

    /** Adopts a delivered field on every slot showing that contour, with per-slot telemetry. */
    /** Flat slots of the same clock as {@code glyph}, attached; {@code oldest[0]} their longest wait (ms). */
    private static int flatSiblings(Glyph glyph, long[] oldest) {
        View owner = glyph.owner.get();
        long now = SystemClock.uptimeMillis();
        int count = 0;
        oldest[0] = -1;
        if (owner == null) return 0;
        for (Map.Entry<View, Glyph> e : GLYPHS.entrySet()) {
            Glyph other = e.getValue();
            if (other == glyph || other.owner.get() != owner || !"flat".equals(other.source)
                    || other.flatSince == 0 || !e.getKey().isAttachedToWindow()) continue;
            count++;
            oldest[0] = Math.max(oldest[0], now - other.flatSince);
        }
        return count;
    }

    /** A slot left flat: its held siblings in the same clock draw again (ClockCoherence). */
    private static void releaseSiblings(Glyph glyph) {
        View owner = glyph.owner.get();
        if (owner == null) return;
        GLYPHS.forEach((view, other) -> {
            if (other != glyph && other.owner.get() == owner && other.shaderGeometry != other.geometry) view.invalidate();
        });
    }

    private static void adoptExact(Contour key, GlyphGlass.Geometry geometry, long queuedAt, int attempt, String via) {
        long now = SystemClock.uptimeMillis();
        GLYPHS.forEach((view, glyph) -> {
            if (key.equals(glyph.contour) && glyph.geometry != geometry) {
                long flatMs = glyph.flatSince == 0 ? -1 : now - glyph.flatSince;
                glyph.adopt(key, geometry, "exact");
                glyph.flatPath = null;
                glyph.stuckReported = false;
                event("CLOCK_GEOMETRY", "exact " + glyph.slotTag() + " via=" + via + " flatMs=" + flatMs + " queueMs="
                        + (queuedAt == 0 ? -1 : now - queuedAt) + " attempt=" + attempt + " cache=" + CACHE.size()
                        + " queued=" + FIELDS.queued());
                if (!editorProcess) ClockStatus.geometry(view.getContext(), "exact");
                view.invalidate();
                releaseSiblings(glyph);
            }
        });
    }

    private static GlyphGlass.Geometry rasterizeQuietly(Path path) {
        try {
            return GlyphGlass.rasterize(path);
        } catch (RuntimeException | OutOfMemoryError e) {
            event("CLOCK_FALLBACK_NATIVE", "distanceBudget");
            return null;
        }
    }

    private record Shape(String text, Typeface typeface, float size, float scale, float skew,
            int flags, Paint.Align align, android.os.LocaleList locales, boolean elegant,
            String features, float spacing, float strokeWidth, Paint.Style style, boolean outlined) {
        Shape withText(String other) {
            return new Shape(other, typeface, size, scale, skew, flags, align, locales, elegant, features, spacing,
                    strokeWidth, style, outlined);
        }
    }

    /** LRU by byte size; main thread only. */
    static final class GeometryCache {
        private final long budget;
        private long bytes;
        private final java.util.LinkedHashMap<Object, GlyphGlass.Geometry> entries =
                new java.util.LinkedHashMap<>(16, .75f, true);

        GeometryCache(long budget) {
            this.budget = budget;
        }

        GlyphGlass.Geometry get(Object key) {
            return entries.get(key);
        }

        /** Latest cached contour per shape hash (scale/translation invariant). */
        private final Map<Long, Contour> byShape = new HashMap<>();

        /**
         * A cached field of the same shape at another size, mapped onto {@code key}'s position and
         * size (the raster is shared; origin, scale and half stroke are rescaled). {@code ratio[0]}
         * receives the size ratio. Null when no such field is cached.
         */
        GlyphGlass.Geometry scaled(Contour key, float[] ratio) {
            Contour from = byShape.get(key.shape());
            if (from == null || from.equals(key)) return null;
            GlyphGlass.Geometry g = entries.get(from);
            if (g == null || from.height() <= 0f) return null;
            float k = key.height() / from.height();
            if (!(k > .25f && k < 4f)) return null;
            ratio[0] = k;
            return new GlyphGlass.Geometry(g.distance(), g.thickness(), key.leftPx() + k * (g.left() - from.leftPx()),
                    key.topPx() + k * (g.top() - from.topPx()), g.scale() / k, g.halfStroke() * k);
        }

        boolean contains(Object key) {
            return entries.containsKey(key);
        }

        void put(Object key, GlyphGlass.Geometry geometry) {
            if (key instanceof Contour c) byShape.put(c.shape(), c);
            GlyphGlass.Geometry old = entries.put(key, geometry);
            if (old != null) bytes -= size(old);
            bytes += size(geometry);
            var iterator = entries.entrySet().iterator();
            while (bytes > budget && entries.size() > 1 && iterator.hasNext()) {
                var eldest = iterator.next();
                if (eldest.getValue() == geometry) continue;
                bytes -= size(eldest.getValue());
                if (eldest.getKey() instanceof Contour c && c.equals(byShape.get(c.shape()))) byShape.remove(c.shape());
                iterator.remove();
            }
        }

        int size() {
            return entries.size();
        }

        long bytes() {
            return bytes;
        }

        private static long size(GlyphGlass.Geometry g) {
            return (long) g.distance().getAllocationByteCount() + g.thickness().getAllocationByteCount();
        }
    }

    private static final class Draw {
        final TextView view;
        final Glyph glyph;
        final Canvas canvas;
        GlyphRouter.Pass pass;
        final long started = SystemClock.elapsedRealtimeNanos();
        final boolean diagnostic;
        final int mode;
        long traceId;

        Draw(TextView view, Glyph glyph, Canvas canvas, boolean diagnostic, int mode, boolean tracing) {
            this.view = view;
            this.glyph = glyph;
            this.canvas = canvas;
            this.diagnostic = diagnostic;
            this.mode = mode;
            traceId = tracing ? nextTraceId() : 0;
        }

        void outcome(String outcome) {
            if (outcome.equals(glyph.lastOutcome)) return;
            glyph.lastOutcome = outcome;
            if (traceId != 0) return;
            traceId = nextTraceId();
            glyph.tracedAt = SystemClock.uptimeMillis();
            log("CLOCK_MODE_REQUESTED", "mode=" + mode);
            log("CLOCK_DRAW_ADMITTED", "mode=" + mode);
            if (pass != null && pass.reached) log("CLOCK_PREPARE_HOOK_REACHED", "primitive=" + pass.primitive);
        }

        void log(String event, String details) {
            if (traceId != 0) trace(event, glyph.context + " tx=" + traceId, details);
        }
    }

    private static final class Glyph {
        final KeyguardManager lock;
        final WeakReference<View> owner;
        final String context;
        long tracedAt;
        int lastMode;
        String lastRejection;
        String lastOutcome;
        final Matrix matrix = new Matrix();
        final float[] matrixValues = new float[9];
        boolean nativeBlur;
        long retryAt;
        Shape shape;
        /** The effective path while flat (to ask again without recomputing it). */
        Path flatPath;
        boolean stuckReported;
        final String slot;
        Contour contour;
        RectF outlineBounds;
        /** Identity of the mask {@link #depthLocal} was cut from. */
        DepthSource.Mask depthMask;
        long flatSince;
        GlyphGlass.Geometry geometry;
        RuntimeShader shader;
        /** The field {@link #shader} was built from (the flat one while held by ClockCoherence). */
        GlyphGlass.Geometry shaderGeometry;
        boolean holdPosted;
        LockBackdropSource.Frame frame;
        float gain, lit;
        GlyphGlass.Profile profile;
        RuntimeShader rimShader;
        /** Scrim composited into the last recorded glass; re-recorded when the scrims change. */
        ScrimState.Dim dim = ScrimState.Dim.NONE;
        GlyphGlass.Geometry rimGeometry;
        GlyphGlass.Profile rimProfile;
        /** awake | transition | aod (ClockGate.phase), set on every admission. */
        String phase = ClockGate.AWAKE;
        /** exact | cached | flat: where the current field came from (log only). */
        String source = "none";
        int repositions;
        /** Depth: view-to-display values at the last clip, and the subject in view coordinates. */
        final float[] viewValues = new float[9];
        boolean depthTracked;
        Path depthLocal;
        LandscapeExperiment depthExperiment;
        String hiddenKey;
        float hidden;
        long hiddenArea, paintedArea;

        Glyph(KeyguardManager lock, View owner, String slot) {
            this.lock = lock;
            this.owner = new WeakReference<>(owner);
            this.slot = slot;
            context = "owner=" + Integer.toHexString(System.identityHashCode(owner)) + " family="
                    + owner.getClass().getSimpleName() + " slot=" + slot;
        }

        boolean shouldTrace(int mode, String rejection) {
            long now = SystemClock.uptimeMillis();
            if (lastMode == mode && java.util.Objects.equals(lastRejection, rejection)
                    && now - tracedAt < 3000) return false;
            tracedAt = now;
            lastMode = mode;
            lastRejection = rejection;
            return true;
        }

        /** Switch fields atomically: the shader is rebuilt on the next draw, never dropped first. */
        void adopt(Contour key, GlyphGlass.Geometry next, String from) {
            contour = key;
            if (geometry != next) shader = null;
            geometry = next;
            source = from;
            flatSince = "flat".equals(from) ? SystemClock.uptimeMillis() : 0;
            if (Looper.myLooper() == Looper.getMainLooper()) refreshWanted();
        }

        /** Owner and slot id only (no clock text). */
        String slotTag() {
            View o = owner.get();
            return "owner=" + (o == null ? "-" : Integer.toHexString(System.identityHashCode(o))) + " slot=" + slot;
        }

        void clearOptics() {
            flatPath = null;
            shape = null;
            contour = null;
            outlineBounds = null;
            geometry = null;
            shader = null;
            frame = null;
        }
    }

    private static final View.OnAttachStateChangeListener DETACH = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View v) {}

        @Override public void onViewDetachedFromWindow(View v) {
            GLYPHS.remove(v);
            Binding current = binding;
            if (current != null) current.reconcilePathBody();
            v.removeOnAttachStateChangeListener(this);
            event("CLOCK_OWNER_RELEASED", "detached");
        }
    };

    private ClockHooks() {}
                                }
