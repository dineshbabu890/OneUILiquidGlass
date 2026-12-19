package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * SystemUI 17 (DZIF) image-wallpaper adapter for {@link LockBackdropSource}.
 *
 * <p>Contract from the decompiled SystemUI APK: {@code ImageEngine.drawFrameOnCanvas(Canvas, long,
 * Rect, Bitmap, ArrayList, float)} draws to the wallpaper surface when the canvas is null and into the
 * given canvas otherwise ({@code customCanvas}); {@code drawFullQualityFrame(Canvas, Rect)} loads the
 * stored image and runs it (used natively by onGetScreenshot); the source bitmap of a full-quality
 * draw is recycled right after it, so a reference kept from a hook is not a usable backdrop. The
 * keyguard zoom ({@code WallpaperAnimator.mCurrentScale}) starts at 0 until the first transition and
 * settles at 1 while the lock screen is shown.</p>
 */
final class ClockBackdrop {
    private static final String PACKAGE = "com.android.systemui.wallpaper.";
    private static final String IMAGE = PACKAGE + "engines.image.";
    /** WallpaperManager semantic flags: FLAG_LOCK and the main-display mode bit. */
    static final int LOCK = 2, MAIN_DISPLAY = 4;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Background content checks of the texture in use (round 15), separate from production. */
    private static final ExecutorService VERIFIER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "oulg-clock-verify");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "oulg-clock-backdrop");
        t.setDaemon(true);
        return t;
    });
    private static HandlerThread copyThread;
    /** AOSP WallpaperService.Engine: offsets last dispatched by WMS (dispatchWallpaperOffsets). */
    private static final Field PENDING_X = engineField("mPendingXOffset"), PENDING_Y = engineField("mPendingYOffset");

    private static Field engineField(String name) {
        try {
            Field f = android.service.wallpaper.WallpaperService.Engine.class.getDeclaredField(name);
            if (f.getType() != float.class) return null;
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private final Field source, wallpaperType, paint, animator, animationScale, sizeWarning, holder, lock,
            downScaled, itemSet, itemBitmap, itemCrops, itemScale, alive, callbackField;
    private final Method visible, which, sourceWhich, supplier, filterData, playing, drawFrame, fullQuality,
            appContext;
    private final Map<Object, Adapter> adapters = new WeakHashMap<>();
    final LockBackdropSource backdrop;

    ClockBackdrop(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> engine = ClockContract.owned(loader, IMAGE + "ImageEngine");
        Class<?> state = ClockContract.owned(loader, IMAGE + "ImageEngine$DrawState");
        Class<?> engineBase = ClockContract.owned(loader, PACKAGE + "engines.WallpaperEngine");
        Class<?> animation = ClockContract.owned(loader, PACKAGE + "engines.WallpaperAnimator");
        Class<?> imageSource = ClockContract.owned(loader, IMAGE + "ImageSource");
        Class<?> imageSupplier = ClockContract.owned(loader, IMAGE + "ImageSource$ImageSupplier");
        Class<?> manager = ClockContract.owned(loader, IMAGE + "DownScaledSourceBitmapManager");
        Class<?> item = ClockContract.owned(loader, IMAGE + "DownScaledSourceBitmapManager$Item");
        source = ClockContract.field(engine, "mWallpaperSource", imageSource);
        wallpaperType = ClockContract.field(imageSource, "mWallpaperType", int.class);
        paint = ClockContract.field(engine, "mBitmapPaint", Paint.class);
        animator = ClockContract.field(engine, "mWallpaperAnimator", animation);
        animationScale = ClockContract.field(animation, "mCurrentScale", float.class);
        sizeWarning = ClockContract.field(engine, "mIsWallpaperSizeWarningEnabled", boolean.class);
        holder = ClockContract.field(engine, "mSurfaceHolder", SurfaceHolder.class);
        lock = ClockContract.field(engine, "mLock", Object.class);
        alive = ClockContract.field(engine, "mIsEngineAlive", boolean.class);
        callbackField = engineBase.getDeclaredField("mCallback");
        callbackField.setAccessible(true);
        downScaled = ClockContract.field(engine, "mDownScaledSourceBitmapManager", manager);
        itemSet = ClockContract.field(manager, "mSourceBitmapSet", java.util.HashMap.class);
        itemBitmap = ClockContract.field(item, "mBitmap", Bitmap.class);
        itemCrops = ClockContract.field(item, "mCropRects", ArrayList.class);
        itemScale = ClockContract.field(item, "mScale", float.class);
        visible = ClockContract.method(engineBase, "isVisible", boolean.class);
        which = ClockContract.method(engineBase, "getWhich", int.class);
        sourceWhich = ClockContract.method(engineBase, "getSourceWhich", int.class);
        appContext = ClockContract.method(engineBase, "getAppContext", Context.class);
        supplier = ClockContract.method(imageSource, "getSupplier", imageSupplier);
        filterData = imageSupplier.getMethod("getFilterData");
        playing = ClockContract.method(animation, "isPlaying", boolean.class);
        drawFrame = ClockContract.method(engine, "drawFrameOnCanvas", state,
                Canvas.class, long.class, Rect.class, Bitmap.class, ArrayList.class, float.class);
        fullQuality = ClockContract.method(engine, "drawFullQualityFrame", void.class, Canvas.class, Rect.class);
        Method destroy = ClockContract.method(engine, "onDestroy", void.class);
        Method whichChanged = ClockContract.method(engine, "onWhichChanged", void.class, int.class);
        Method surfaceDestroyed = ClockContract.method(engine, "onSurfaceDestroyed", void.class, SurfaceHolder.class);
        Method surfaceChanged = ClockContract.method(engine, "onSurfaceChanged", void.class,
                SurfaceHolder.class, int.class, int.class, int.class);
        Method dimChanged = ClockContract.method(engine, "onApplyDarkModeDimSettingChanged", void.class);
        Method visibility = ClockContract.method(engine, "onVisibilityChanged", void.class, boolean.class);
        Method redraw = ClockContract.method(engine, "onSurfaceRedrawNeeded", void.class, SurfaceHolder.class);
        Method scaleChanged = ClockContract.method(animation, "onTransitionScaleChanged", void.class, float.class);

        backdrop = new LockBackdropSource(WORKER, MAIN::post, this::replay, new LockBackdropSource.Listener() {
            @Override public void backdropChanged(LockBackdropSource.Frame frame) {
                // R22: never rate-limited (event() drops a name repeated within 2 s; G5 lost them).
                ClockHooks.trace("CLOCK_BACKDROP_READY", "", "route=" + frame.route() + " gen=" + frame.revision()
                        + " surface=" + frame.width() + "x" + frame.height()
                        + " texture=" + frame.bitmap().getWidth() + "x" + frame.bitmap().getHeight()
                        + " config=" + frame.bitmap().getConfig());
                ClockHooks.invalidateGlyphs();
            }

            @Override public void backdropRejected(String stage, String reason, long revision, String route) {
                ClockHooks.trace("CLOCK_BACKDROP_REJECTED", "stage=" + stage, "reason=" + reason
                        + " gen=" + revision + (route == null ? "" : " route=" + route));
            }

            @Override public void backdropVerified(LockBackdropSource.Frame frame, String why, float diff, boolean replaced) {
                ClockHooks.trace("CLOCK_BACKDROP_VERIFY", "gen=" + frame.revision(), "why=" + why + " route="
                        + frame.route() + " scene=" + sceneOf(frame.identity()) + " diff="
                        + (diff < 0 ? "none" : String.valueOf(Math.round(diff * 1000) / 1000f))
                        + (replaced ? " replaced" : " kept"));
                // Different pixels under the same identity: the subject mask is of the old content.
                if (replaced) DepthSource.contentChanged();
            }

            @Override public void backdropReused(LockBackdropSource.Frame frame) {
                // Main thread, inside a draw: the slots of this frame take it; others follow.
                ClockHooks.trace("CLOCK_BACKDROP_REUSED", "gen=" + frame.revision(), "route=" + frame.route()
                        + " scene=" + sceneOf(frame.identity()));
                MAIN.post(ClockHooks::invalidateGlyphs);
            }
        });
        backdrop.verifier(VERIFIER);
        backdrop.setEnabled(glassEnabled());
        Context system = ManagerBackdrop.systemContext();
        if (system != null) installManager(system);

        List<XC_MethodHook.Unhook> hooks = new ArrayList<>();
        try {
            hooks.add(XposedBridge.hookMethod(drawFrame, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    // Surface draws only (canvas == null); our own custom-canvas draws are ignored.
                    if (p.args[0] != null || p.hasThrowable() || p.getResult() == null) return;
                    Object engineObject = p.thisObject;
                    LockBackdropSource.Observation seen;
                    try {
                        seen = observe(p.args);
                    } catch (RuntimeException e) {
                        seen = null;
                    }
                    LockBackdropSource.Observation observation = seen;
                    MAIN.post(() -> backdrop.nativeDrawn(adapter(engineObject), observation));
                }
            }));
            XC_MethodHook register = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object engineObject = p.thisObject;
                    MAIN.post(() -> {
                        backdrop.attach(adapter(engineObject));
                        ClockHooks.invalidateGlyphs();
                    });
                }
            };
            hooks.add(XposedBridge.hookMethod(visibility, register));
            hooks.add(XposedBridge.hookMethod(redraw, register));
            for (Method method : List.of(whichChanged, surfaceChanged, dimChanged)) {
                hooks.add(XposedBridge.hookMethod(method, invalidation(false)));
            }
            for (Method method : List.of(destroy, surfaceDestroyed)) {
                hooks.add(XposedBridge.hookMethod(method, invalidation(true)));
            }
            hooks.add(XposedBridge.hookMethod(scaleChanged, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    MAIN.post(ClockHooks::invalidateGlyphs);
                }
            }));
        } catch (RuntimeException | LinkageError e) {
            for (XC_MethodHook.Unhook hook : hooks) hook.unhook();
            throw e;
        }
    }

    private ManagerBackdrop manager;

    /**
     * Engine-independent route, and a wallpaper-change signal that does not depend on any engine:
     * WallpaperManager reports new colours for every wallpaper change, so the identity is re-read
     * and the texture rebuilt without waiting for (or requiring) an engine draw.
     */
    private FallbackBackdrop fallback;

    /** Main thread: content check of the texture in use (round 15), see LockBackdropSource.verify. */
    void verify(String why) {
        if (backdrop != null) backdrop.verify(why);
    }

    /** Main thread: the texture's identity holds but its content is due a check (LockBackdropSource.revalidate). */
    void revalidate(String why) {
        if (backdrop == null) return;
        String how = backdrop.revalidate();
        ClockHooks.trace("CLOCK_BACKDROP_REVALIDATE", "why=" + why, "how=" + how);
    }

    /** The scene token inside a frame identity ("...:s1a2b3c|state"), for logs. */
    static String sceneOf(String identity) {
        if (identity == null) return "-";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(":([sw][0-9a-f?]+)\\|").matcher(identity);
        return m.find() ? m.group(1) : "-";
    }

    private void installManager(Context context) {
        if (manager != null) return;
        manager = new ManagerBackdrop(context);
        LiveBackdrop live = LiveBackdrop.of(context);
        // Which provider shows the lock wallpaper: a binder read, cached for a second.
        long[] checkedAt = {0};
        boolean[] liveActive = {false};
        android.app.KeyguardManager keyguard = context.getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
        // Route D only on the shown lock screen (interactive, locked): the layers below SystemUI are
        // then the wallpaper, not an app.
        CaptureBackdrop capture = CaptureBackdrop.of(context, () -> keyguard != null && keyguard.isKeyguardLocked()
                && power != null && power.isInteractive() && ClockHooks.layerCaptureAllowed());
        capture.rotating = () -> {
            int type = manager.type(manager.which());
            WallpaperScene.lockType(type);
            return WallpaperScene.rotating(type);
        };
        fallback = new FallbackBackdrop(live, manager, capture, () -> {
            long now = SystemClock.uptimeMillis();
            if (checkedAt[0] == 0 || now - checkedAt[0] > 1000) {
                liveActive[0] = live.applicable();
                checkedAt[0] = now;
            }
            return liveActive[0];
        });
        if (Looper.myLooper() == Looper.getMainLooper()) backdrop.setFallback(fallback);
        else MAIN.post(() -> backdrop.setFallback(fallback));
        try {
            WallpaperManager.getInstance(context).addOnColorsChangedListener((colors, which) -> {
                checkedAt[0] = 0;
                fallback.forgetIdentity();
                adapters.values().forEach(Adapter::forgetIdentity);
                ClockHooks.event("CLOCK_BACKDROP_WALLPAPER_CHANGED", "which=" + which);
                retries.clear();
                backdrop.wallpaperChanged();
                DepthSource.wallpaperChanged();
                ClockHooks.invalidateGlyphs();
            }, MAIN);
        } catch (RuntimeException e) {
            ClockHooks.event("CLOCK_BACKDROP_REJECTED", "stage=install reason=colorsListener "
                    + e.getClass().getSimpleName());
        }
    }

    private XC_MethodHook invalidation(boolean destroyed) {
        return new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                Object engineObject = p.thisObject;
                MAIN.post(() -> {
                    backdrop.invalidate(adapter(engineObject), destroyed);
                    ClockHooks.invalidateGlyphs();
                });
            }
        };
    }

    private static LockBackdropSource.Observation observe(Object[] args) {
        Rect requested = (Rect) args[2];
        Bitmap bitmap = (Bitmap) args[3];
        List<Rect> hints = new ArrayList<>();
        if (args[4] instanceof ArrayList<?> list) for (Object o : list) if (o instanceof Rect r) hints.add(new Rect(r));
        if (bitmap == null || requested == null) return null;
        return new LockBackdropSource.Observation(hints, (float) args[5], bitmap.getWidth(), bitmap.getHeight(),
                requested.width(), requested.height());
    }

    synchronized Adapter adapter(Object engine) {
        return adapters.computeIfAbsent(engine, Adapter::new);
    }

    /** mCurrentScale is 0 until the first keyguard transition: no surface transform is applied then. */
    static boolean zooming(boolean playing, float scale) {
        return playing || (scale != 0f && Math.abs(scale - 1f) > 1e-4f);
    }

    static boolean glassEnabled() {
        return "1".equals(ConfigClient.override("enabled")) && ConfigClient.flag(ProductFlags.CLOCK_GLASS);
    }

    /** An admitted frame and where things sit on the display (display pixels). */
    record Placed(LockBackdropSource.Frame frame, int surfaceLeft, int surfaceTop, int rootLeft, int rootTop) {}

    /** Main thread. The placed frame for this glyph, or null with a correlated rejection reason. */
    Placed forView(View view) {
        // Only called for an admitted glass draw: the flag is on even if a config callback was missed
        // across a SystemUI restart.
        backdrop.setEnabled(true);
        if (manager == null) installManager(view.getContext().getApplicationContext());
        LockBackdropSource.Frame frame = backdrop.current();
        LockBackdropSource.Engine selected = backdrop.engine();
        android.view.Display display = view.getDisplay();
        View root = view.getRootView();
        int[] rootOnScreen = new int[2];
        root.getLocationOnScreen(rootOnScreen);
        android.graphics.Point real = new android.graphics.Point();
        if (display != null) display.getRealSize(real);
        LockBackdropSource.Admission verdict = LockBackdropSource.admission(frame, selected,
                display != null && display.getDisplayId() == 0,
                display != null && display.getRotation() == Surface.ROTATION_0, real.x, real.y,
                rootOnScreen[0], rootOnScreen[1], root.getWidth(), root.getHeight());
        String geometry = "display=" + real.x + "x" + real.y + " root=" + rootOnScreen[0] + "," + rootOnScreen[1]
                + "+" + root.getWidth() + "x" + root.getHeight()
                + (frame == null ? "" : " surface=" + verdict.surfaceLeft() + "," + verdict.surfaceTop() + "+"
                + frame.width() + "x" + frame.height() + " texture=" + frame.bitmap().getWidth() + "x"
                + frame.bitmap().getHeight())
                + " offsets=" + java.util.Arrays.toString(selected == null ? null : selected.wallpaperOffsets());
        state(selected, frame, verdict.reason(), geometry);
        if (verdict.admitted()) {
            retries.clear();
            return new Placed(frame, verdict.surfaceLeft(), verdict.surfaceTop(), rootOnScreen[0], rootOnScreen[1]);
        }
        if (frame != null) {
            ClockHooks.event("CLOCK_BACKDROP_REJECTED", "stage=forView reason=" + verdict.reason() + " gen="
                    + frame.revision() + " route=" + frame.route() + " " + geometry);
        }
        long now = SystemClock.uptimeMillis();
        if (now - statusAt > 10_000L) {
            statusAt = now;
            ClockHooks.event("CLOCK_PRODUCER_STATUS", backdrop.status() + " depth{" + DepthSource.status() + "} luma{"
                    + LumaAudit.last() + "} light{" + LumaAudit.effective() + "} stretch{" + StretchSave.LEDGER.describe()
                    + "}");
            ClockStatus.failure(view.getContext(), backdrop.lastFailure());
        }
        // A transient rejection must not leave the native display list in place, but a persistent one
        // must not turn into a redraw loop: at most three retries per reason and generation.
        String key = verdict.reason() + "@" + (frame == null ? -1 : frame.revision());
        int count = retries.merge(key, 1, Integer::sum);
        if (count <= 3) {
            MAIN.removeCallbacks(retry);
            MAIN.postDelayed(retry, 400L * count);
        }
        return null;
    }

    private final Map<String, Integer> retries = new java.util.HashMap<>();
    private long statusAt;
    private final Runnable retry = ClockHooks::invalidateGlyphs;
    private String lastState;

    /** Producer state per verdict change: isVisible, mIsEngineAlive, preview, selected vs frame engine. */
    private void state(LockBackdropSource.Engine selected, LockBackdropSource.Frame frame, String reason,
            String geometry) {
        String state = selected == null ? "engine=none" : selected instanceof Adapter a
                ? "engine=" + Integer.toHexString(System.identityHashCode(a.engine)) + " visible=" + selected.visible()
                + " alive=" + selected.alive() + " preview=" + selected.preview() + " which=" + a.flags()
                : "engine=fallback id=" + selected.wallpaperIdentity() + " size="
                + java.util.Arrays.toString(selected.surfaceSize());
        state += frame == null ? " frame=none" : " frameEngine=" + Integer.toHexString(System.identityHashCode(
                frame.engine() instanceof Adapter a ? a.engine : frame.engine())) + " frameGen=" + frame.revision()
                + " identityMatch=" + (selected != null && java.util.Objects.equals(frame.identity(),
                LockBackdropSource.identity(selected)));
        state += " verdict=" + (reason == null ? "admitted" : reason) + " " + geometry;
        if (state.equals(lastState)) return;
        lastState = state;
        ClockHooks.event("CLOCK_BACKDROP_STATE", state);
    }

    void configurationChanged() {
        backdrop.setBlur(ClockHooks.profile().blurSigma());
        backdrop.setEnabled(glassEnabled());
        if (glassEnabled()) backdrop.request();
    }

    /** Samsung's wallpaper dim amount (hidden WallpaperManager API), or "?" when unreadable. */
    private static String dim(WallpaperManager wm) {
        try {
            Object v = WallpaperManager.class.getMethod("getWallpaperDimAmount").invoke(wm);
            return v instanceof Float f ? String.format(java.util.Locale.ROOT, "%.3f", f) : "?";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "?";
        }
    }

    /** Route 3 of {@link LockBackdropSource}: WallpaperManager + the observed native projection. */
    @android.annotation.SuppressLint("MissingPermission")
    private String replay(Canvas canvas, LockBackdropSource.Observation seen) {
        if (!(backdrop.engine() instanceof Adapter engine)) return "!noEngine";
        if (android.os.Build.VERSION.SDK_INT < 34) return "!sdk";
        try {
            Object image = source.get(engine.engine);
            String filter = (String) filterData.invoke(supplier.invoke(image));
            if (filter != null && !filter.isEmpty()) return "!colorDecorFilter";
            Context context = (Context) appContext.invoke(engine.engine);
            WallpaperManager wm = context.getSystemService(WallpaperManager.class);
            int flag = wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0 ? WallpaperManager.FLAG_LOCK
                    : WallpaperManager.FLAG_SYSTEM;
            if (wm.getWallpaperInfo(flag) != null) return "!live";
            Drawable drawable = wm.getDrawable(flag);
            if (!(drawable instanceof BitmapDrawable bd) || bd.getBitmap() == null) return "!noImage";
            Bitmap bitmap = bd.getBitmap();
            // The observed hints are in original-image pixels times the observed bitmap scale.
            // Without an observation (R20 luminance audit), the engine's no-hint centre crop.
            List<Rect> hints = seen == null ? List.of() : seen.hints();
            float scale = seen == null ? 1f
                    : bitmap.getWidth() / (seen.bitmapWidth() / Math.max(seen.scale(), 1e-6f));
            Matrix matrix = NativeProjection.matrix(bitmap.getWidth(), bitmap.getHeight(), hints, scale,
                    canvas.getWidth(), canvas.getHeight());
            if (matrix == null) return "!projection";
            Paint nativePaint = new Paint((Paint) paint.get(engine.engine));
            canvas.drawBitmap(bitmap, matrix, nativePaint);
            return (seen == null ? "wallpaperManager:centerCrop" : "wallpaperManager") + ":dim=" + dim(wm);
        } catch (ReflectiveOperationException | RuntimeException | OutOfMemoryError e) {
            return "!" + e.getClass().getSimpleName();
        }
    }

    /** One SystemUI ImageEngine, read through the audited DZIF fields. */
    final class Adapter implements LockBackdropSource.Engine {
        final Object engine;

        Adapter(Object engine) {
            this.engine = engine;
        }

        @Override public boolean mainLock() {
            try {
                int flags = (int) which.invoke(engine);
                return (flags & LOCK) != 0 && (flags & MAIN_DISPLAY) != 0;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return false;
            }
        }

        @Override public boolean visible() {
            try {
                return Boolean.TRUE.equals(visible.invoke(engine));
            } catch (ReflectiveOperationException | RuntimeException e) {
                return false;
            }
        }

        @Override public boolean alive() {
            try {
                return alive.getBoolean(engine);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return false;
            }
        }

        int flags() {
            try {
                return (int) which.invoke(engine);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return -1;
            }
        }

        private android.service.wallpaper.WallpaperService.Engine outer;

        /** The owning WallpaperService.Engine, reached through ImageEngine.mCallback's outer reference. */
        android.service.wallpaper.WallpaperService.Engine outer() {
            if (outer != null) return outer;
            try {
                Object callback = callbackField.get(engine);
                for (Class<?> c = callback == null ? null : callback.getClass(); c != null; c = c.getSuperclass()) {
                    for (Field f : c.getDeclaredFields()) {
                        if (!android.service.wallpaper.WallpaperService.Engine.class.isAssignableFrom(f.getType())) continue;
                        f.setAccessible(true);
                        if (f.get(callback) instanceof android.service.wallpaper.WallpaperService.Engine e) {
                            return outer = e;
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                // Unknown: preview and offsets report unknown.
            }
            return null;
        }

        @Override public boolean preview() {
            android.service.wallpaper.WallpaperService.Engine e = outer();
            return e != null && e.isPreview();
        }

        @Override public float[] wallpaperOffsets() {
            android.service.wallpaper.WallpaperService.Engine e = outer();
            if (e == null || PENDING_X == null || PENDING_Y == null) return null;
            try {
                return new float[] {PENDING_X.getFloat(e), PENDING_Y.getFloat(e)};
            } catch (IllegalAccessException | RuntimeException failure) {
                return null;
            }
        }

        private String idCache;
        private long idAt;

        void forgetIdentity() {
            idCache = null;
        }

        /** WallpaperManager ids are a binder call: re-read at most once a second. */
        @Override public String wallpaperIdentity() {
            long now = SystemClock.uptimeMillis();
            Context sceneContext;
            try {
                sceneContext = (Context) appContext.invoke(engine);
            } catch (ReflectiveOperationException | RuntimeException e) {
                sceneContext = null;
            }
            String scene = sceneContext == null ? "s?" : WallpaperScene.token(sceneContext);
            if (idCache != null && now - idAt < 1000) return idCache + ":" + scene;
            String id;
            try {
                Context context = (Context) appContext.invoke(engine);
                WallpaperManager wm = context.getSystemService(WallpaperManager.class);
                id = flags() + ":" + wm.getWallpaperId(WallpaperManager.FLAG_LOCK) + ":"
                        + wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
            } catch (ReflectiveOperationException | RuntimeException e) {
                id = flags() + ":unknown";
            }
            idCache = id;
            idAt = now;
            return id + ":" + scene;
        }

        @Override public int[] surfaceSize() {
            try {
                SurfaceHolder h = (SurfaceHolder) holder.get(engine);
                if (h == null || h.getSurface() == null || !h.getSurface().isValid()) return null;
                Rect frame = h.getSurfaceFrame();
                return frame == null || frame.isEmpty() ? null : new int[] {frame.width(), frame.height()};
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        @Override public boolean transforming() {
            try {
                Object a = animator.get(engine);
                if (a == null) return false;
                return zooming(Boolean.TRUE.equals(playing.invoke(a)), animationScale.getFloat(a));
            } catch (ReflectiveOperationException | RuntimeException e) {
                return true;
            }
        }

        @Override public String stateKey() {
            try {
                Object image = source.get(engine);
                ColorFilter filter = ((Paint) paint.get(engine)).getColorFilter();
                // PorterDuffColorFilter implements equals/hashCode on colour and mode.
                String dim = filter == null ? "none" : filter.getClass().getSimpleName()
                        + Integer.toHexString(filter.hashCode());
                String decor = (String) filterData.invoke(supplier.invoke(image));
                return which.invoke(engine) + "|" + wallpaperType.getInt(image) + "|" + dim + "|"
                        + (decor == null ? 0 : decor.hashCode()) + "|" + sizeWarning.getBoolean(engine);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return "unknown";
            }
        }

        @Override public String drawNative(Bitmap target) {
            try {
                Canvas canvas = new Canvas(target);
                if (!alive.getBoolean(engine)) return "!engineDestroyed";
                synchronized (lock.get(engine)) {
                    Object set = itemSet.get(downScaled.get(engine));
                    Object item = set instanceof Map<?, ?> map ? map.get(sourceWhich.invoke(engine)) : null;
                    Bitmap bitmap = item == null ? null : (Bitmap) itemBitmap.get(item);
                    if (bitmap != null && !bitmap.isRecycled() && bitmap.getConfig() != Bitmap.Config.HARDWARE) {
                        drawFrame.invoke(engine, canvas, SystemClock.elapsedRealtime(), null, bitmap,
                                itemCrops.get(item), itemScale.getFloat(item));
                        if (LockBackdropSource.covered(target)) return "engine:downScaled";
                        target.eraseColor(0);
                    }
                    fullQuality.invoke(engine, canvas, null);
                    return "engine:fullQuality";
                }
            } catch (ReflectiveOperationException | RuntimeException | OutOfMemoryError e) {
                return "!engine:" + e.getClass().getSimpleName();
            }
        }

        @Override public String copySurface(Bitmap target) {
            try {
                SurfaceHolder h = (SurfaceHolder) holder.get(engine);
                Surface surface = h == null ? null : h.getSurface();
                if (surface == null || !surface.isValid()) return "!surface:invalid";
                int[] result = {-1};
                CountDownLatch done = new CountDownLatch(1);
                PixelCopy.request(surface, target, code -> { result[0] = code; done.countDown(); }, copyHandler());
                if (!done.await(500, TimeUnit.MILLISECONDS)) return "!surface:timeout";
                return result[0] == PixelCopy.SUCCESS ? "surface" : "!surface:" + result[0];
            } catch (ReflectiveOperationException | RuntimeException | InterruptedException e) {
                return "!surface:" + e.getClass().getSimpleName();
            }
        }
    }

    private static synchronized Handler copyHandler() {
        if (copyThread == null) {
            copyThread = new HandlerThread("oulg-clock-surface-copy");
            copyThread.start();
        }
        return new Handler(copyThread.getLooper());
    }
}
