package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.CaptureHub;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Refractive 2D shallow-water ripple overlay triggered on device unlock (originating from the
 * fingerprint sensor / side power button, or last touch) and on charger connection (originating
 * from the bottom-center USB-C port).
 *
 * <p>Uses {@link CaptureHub} for live full-display backdrop capture with self-layer exclusion,
 * {@link WaterWaveField} for fixed-timestep heightfield simulation, and {@link WaterWaveShader}
 * for AGSL Snell refraction with chromatic dispersion and minimal premultiplied alpha. Falls back
 * to a lightweight translucent ring if display capture is unavailable.</p>
 */
public final class RippleHooks {
    public static final String KEY_ENABLED = "ripple.enabled";
    private static final String TAG = "OULG_RIPPLE: ";
    private static final String WINDOW_TITLE = "OULGWaterRipple";
    private static final int TYPE_SECURE_SYSTEM_OVERLAY = 2015;
    private static final int TYPE_SYSTEM_OVERLAY = 2006;

    private static final long UNLOCK_DURATION_MS = 1100L;
    private static final long CHARGE_DURATION_MS = 950L;
    private static final long DEDUPE_MS = 900L;
    private static final long RECENT_MS = 3000L;
    private static final long STOCK_MUTE_MS = 2500L;
    private static final long GRACE_MS = 800L;
    private static final float CAPTURE_SCALE = 0.4f;
    private static final int CAPTURE_HZ = 30;
    private static final float REFRACTION_DP = 76f;
    private static final float FOLD8_SIDE_POWER_Y_FRAC = 0.44f;

    private static final String TRANSITION_REPO =
            "com.android.systemui.keyguard.data.repository.KeyguardTransitionRepositoryImpl";
    private static final String STATE_CONTROLLER =
            "com.android.systemui.statusbar.policy.KeyguardStateControllerImpl";
    private static final String UPDATE_MONITOR =
            "com.android.keyguard.KeyguardUpdateMonitor";
    private static final String AUTH_RIPPLE_VIEW =
            "com.android.systemui.biometrics.AuthRippleView";
    private static final String LIGHT_REVEAL_SCRIM =
            "com.android.systemui.statusbar.LightRevealScrim";
    private static final String SHADE_WINDOW_VIEW =
            "com.android.systemui.shade.NotificationShadeWindowView";
    private static final Set<String> LOCKED_STATES = new HashSet<>(Arrays.asList(
            "LOCKSCREEN", "AOD", "DOZING", "PRIMARY_BOUNCER", "ALTERNATE_BOUNCER"));

    private static volatile Handler mainHandler;
    private static Handler main() {
        Handler h = mainHandler;
        if (h == null) {
            synchronized (RippleHooks.class) {
                if (mainHandler == null) mainHandler = new Handler(Looper.getMainLooper());
                h = mainHandler;
            }
        }
        return h;
    }
    private static volatile boolean installed;
    private static volatile boolean receiverRegistered;
    private static volatile boolean lastEnabled = true;
    private static volatile Application appCtx;
    private static volatile long fingerprintAt;
    private static volatile long touchAt;
    private static volatile float touchX, touchY;
    private static volatile long unlockStartedAt;
    private static volatile long activeUntil;
    private static WaterRippleView activeView;

    private RippleHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (RippleHooks.class) {
            if (installed) return;
            installed = true;
        }
        try {
            Class<?> appCls = XposedHelpers.findClass("android.app.Application", cl);
            XposedBridge.hookAllMethods(appCls, "onCreate", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (receiverRegistered || !(param.thisObject instanceof Application)) return;
                    Application app = (Application) param.thisObject;
                    if (!"com.android.systemui".equals(app.getPackageName())) return;
                    appCtx = app;
                    register(app);
                }
            });
            int hooks = 0;
            hooks += hookTransitionRepo(cl);
            hooks += hookStateController(cl);
            hooks += hookFingerprintAuth(cl);
            hooks += hookTouchTracker(cl);
            hooks += hookStockMute(cl, AUTH_RIPPLE_VIEW);
            hooks += hookStockMute(cl, LIGHT_REVEAL_SCRIM);
            Probe.log("RIPPLE_HOOKS", "ready hooks=" + hooks);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
    }

    private static int hookTransitionRepo(ClassLoader cl) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(TRANSITION_REPO, cl);
            if (cls == null) return 0;
            return XposedBridge.hookAllMethods(cls, "emitTransition", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0 || param.args[0] == null) return;
                    Object step = param.args[0];
                    String to = readStringField(step, "to");
                    String from = readStringField(step, "from");
                    String state = readStringField(step, "transitionState");
                    if (!"STARTED".equals(state)) return;
                    if ("GONE".equals(to) && from != null && LOCKED_STATES.contains(from)) {
                        main().post(RippleHooks::triggerUnlock);
                    } else if (to != null && LOCKED_STATES.contains(to)) {
                        main().post(RippleHooks::cancelActive);
                    }
                }
            }).size();
        } catch (Throwable t) {
            Probe.log("RIPPLE_HOOK_SKIP", "transitionRepo=" + t.getClass().getSimpleName());
            return 0;
        }
    }

    private static int hookStateController(ClassLoader cl) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(STATE_CONTROLLER, cl);
            if (cls == null) return 0;
            return XposedBridge.hookAllMethods(cls, "notifyKeyguardGoingAway", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && Boolean.TRUE.equals(param.args[0])) {
                        main().post(RippleHooks::triggerUnlock);
                    }
                }
            }).size();
        } catch (Throwable t) {
            Probe.log("RIPPLE_HOOK_SKIP", "stateController=" + t.getClass().getSimpleName());
            return 0;
        }
    }

    private static int hookFingerprintAuth(ClassLoader cl) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(UPDATE_MONITOR, cl);
            if (cls == null) return 0;
            return XposedBridge.hookAllMethods(cls, "onFingerprintAuthenticated", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    fingerprintAt = SystemClock.uptimeMillis();
                }
            }).size();
        } catch (Throwable t) {
            Probe.log("RIPPLE_HOOK_SKIP", "fingerprintAuth=" + t.getClass().getSimpleName());
            return 0;
        }
    }

    private static int hookTouchTracker(ClassLoader cl) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(SHADE_WINDOW_VIEW, cl);
            if (cls == null) return 0;
            return XposedBridge.hookAllMethods(cls, "dispatchTouchEvent", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof MotionEvent)) return;
                    MotionEvent ev = (MotionEvent) param.args[0];
                    int action = ev.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) {
                        touchX = ev.getRawX();
                        touchY = ev.getRawY();
                        touchAt = SystemClock.uptimeMillis();
                    }
                }
            }).size();
        } catch (Throwable t) {
            Probe.log("RIPPLE_HOOK_SKIP", "touchTracker=" + t.getClass().getSimpleName());
            return 0;
        }
    }

    private static int hookStockMute(ClassLoader cl, String className) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
            if (cls == null) return 0;
            return XposedBridge.hookAllMethods(cls, "onDraw", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (shouldMuteStock()) param.setResult(null);
                }
            }).size();
        } catch (Throwable t) {
            Probe.log("RIPPLE_HOOK_SKIP", className + "=" + t.getClass().getSimpleName());
            return 0;
        }
    }

    private static boolean shouldMuteStock() {
        if (!lastEnabled) return false;
        Application ctx = appCtx;
        if (ctx != null) {
            PowerManager pm = ctx.getSystemService(PowerManager.class);
            if (pm != null && !pm.isInteractive()) return false;
        }
        long now = SystemClock.uptimeMillis();
        return (activeView != null && now <= activeUntil) || (now - fingerprintAt < STOCK_MUTE_MS);
    }

    private static synchronized void register(Context ctx) {
        if (receiverRegistered) return;
        receiverRegistered = true;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (intent == null || !isEnabled()) return;
                String action = intent.getAction();
                if (Intent.ACTION_USER_PRESENT.equals(action)) {
                    main().post(RippleHooks::triggerUnlock);
                } else if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                    main().post(() -> showRipple(context, true));
                }
            }
        }, filter);
    }

    private static void triggerUnlock() {
        if (!isEnabled()) return;
        long now = SystemClock.uptimeMillis();
        if (now - unlockStartedAt < DEDUPE_MS) return;
        unlockStartedAt = now;
        Context ctx = appCtx;
        if (ctx != null) showRipple(ctx, false);
    }

    private static void cancelActive() {
        WaterRippleView v = activeView;
        if (v != null) v.finish();
    }

    private static boolean isEnabled() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                lastEnabled = prefs.getBoolean(Config.KEY_ENABLED, true)
                        && prefs.getBoolean(KEY_ENABLED, true);
            }
        } catch (Throwable ignored) {}
        return lastEnabled;
    }

    static boolean isReducedMotion(Context ctx) {
        try {
            return android.provider.Settings.Global.getFloat(
                    ctx.getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void showRipple(Context ctx, boolean charging) {
        if (isReducedMotion(ctx)) return;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            cancelActive();

            Rect bounds = wm.getMaximumWindowMetrics().getBounds();
            int w = Math.max(1, bounds.width());
            int h = Math.max(1, bounds.height());
            PointF origin = resolveOrigin(ctx, w, h, charging);
            long durationMs = charging ? CHARGE_DURATION_MS : UNLOCK_DURATION_MS;

            WaterRippleView view = new WaterRippleView(ctx, origin, charging, durationMs, finishedView -> {
                if (activeView == finishedView) {
                    activeView = null;
                    activeUntil = 0L;
                }
                main().post(() -> {
                    try {
                        if (finishedView.isAttachedToWindow()) wm.removeViewImmediate(finishedView);
                    } catch (Throwable ignored) {}
                });
            });

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    TYPE_SECURE_SYSTEM_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.setTitle(WINDOW_TITLE);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            if (Build.VERSION.SDK_INT >= 30) lp.setFitInsetsTypes(0);

            try {
                wm.addView(view, lp);
            } catch (Throwable fallback) {
                lp.type = TYPE_SYSTEM_OVERLAY;
                wm.addView(view, lp);
            }
            activeView = view;
            activeUntil = SystemClock.uptimeMillis() + durationMs + GRACE_MS;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "showRipple failed: " + t);
        }
    }

    private static PointF resolveOrigin(Context ctx, int width, int height, boolean charging) {
        if (charging) {
            return new PointF(width * 0.5f, height * 0.985f);
        }
        long now = SystemClock.uptimeMillis();
        if (now - fingerprintAt < RECENT_MS) {
            PointF sensor = readFingerprintPoint(ctx, width, height);
            if (sensor != null) return sensor;
            Display d = ctx.getDisplay();
            int rotation = d != null ? d.getRotation() : Surface.ROTATION_0;
            return sidePowerFallback(width, height, rotation);
        }
        if (now - touchAt < RECENT_MS) {
            return new PointF(clamp(touchX, 0f, width), clamp(touchY, 0f, height));
        }
        return new PointF(width * 0.5f, height * 0.5f);
    }

    /**
     * Rotation-aware placement for the Galaxy Z Fold 8 side-mounted fingerprint/power button.
     */
    static PointF sidePowerFallback(int width, int height, int rotation) {
        float[] xy = sidePowerFallbackCoords(width, height, rotation);
        return new PointF(xy[0], xy[1]);
    }

    static float[] sidePowerFallbackCoords(int width, int height, int rotation) {
        switch (rotation) {
            case Surface.ROTATION_90:
                return new float[]{width * FOLD8_SIDE_POWER_Y_FRAC, 0f};
            case Surface.ROTATION_270:
                return new float[]{width * (1f - FOLD8_SIDE_POWER_Y_FRAC), height};
            case Surface.ROTATION_180:
                return new float[]{0f, height * (1f - FOLD8_SIDE_POWER_Y_FRAC)};
            default:
                return new float[]{width, height * FOLD8_SIDE_POWER_Y_FRAC};
        }
    }

    private static PointF readFingerprintPoint(Context ctx, int width, int height) {
        try {
            Display display = ctx.getDisplay();
            int rotation = display != null ? display.getRotation() : Surface.ROTATION_0;
            Object mgr = ctx.getSystemService("fingerprint");
            if (mgr != null && display != null && rotation == Surface.ROTATION_0) {
                Method getProps = mgr.getClass().getMethod("getSensorPropertiesInternal");
                Object raw = getProps.invoke(mgr);
                if (raw instanceof List<?>) {
                    Object side = null, udfps = null;
                    for (Object item : (List<?>) raw) {
                        if (item == null) continue;
                        if (Boolean.TRUE.equals(callNoArg(item, "isAnySidefpsType"))) side = item;
                        else if (Boolean.TRUE.equals(callNoArg(item, "isAnyUdfpsType"))) udfps = item;
                    }
                    Object chosen = side != null ? side : udfps;
                    boolean isSide = chosen == side && side != null;
                    if (chosen != null) {
                        PointF p = readSensorLocation(chosen, display, width, height, isSide);
                        if (p != null) return p;
                        if (isSide) {
                            PointF dim = readSideSensorDimen(ctx, width, height);
                            if (dim != null) return dim;
                        }
                    }
                }
            }
            if (rotation == Surface.ROTATION_0) {
                return readSideSensorDimen(ctx, width, height);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static PointF readSensorLocation(Object sensor, Display display, int width, int height, boolean isSide) {
        Object loc = callNoArg(sensor, "getLocation");
        if (loc == null) return null;
        Integer xRaw = readIntField(loc, "sensorLocationX");
        Integer yRaw = readIntField(loc, "sensorLocationY");
        if (xRaw == null || yRaw == null || (xRaw <= 0 && yRaw <= 0)) return null;

        int naturalShort = 0;
        for (Display.Mode m : display.getSupportedModes()) {
            naturalShort = Math.max(naturalShort, Math.min(m.getPhysicalWidth(), m.getPhysicalHeight()));
        }
        float scale = naturalShort > 0 ? Math.min(width, height) / (float) naturalShort : 1f;
        float x = isSide && xRaw <= 0 ? width : xRaw * scale;
        float y = yRaw * scale;
        return new PointF(clamp(x, 0f, width), clamp(y, 0f, height));
    }

    private static PointF readSideSensorDimen(Context ctx, int width, int height) {
        Float y = readDimen(ctx, "physical_fingerprint_sensor_center_screen_location_y");
        if (y == null) y = readDimen(ctx, "physical_power_button_center_screen_location_y");
        if (y == null) return null;
        Float x = readDimen(ctx, "physical_fingerprint_sensor_center_screen_location_x");
        return new PointF(clamp(x != null ? x : width, 0f, width), clamp(y, 0f, height));
    }

    private static Float readDimen(Context ctx, String name) {
        try {
            int id = ctx.getResources().getIdentifier(name, "dimen", ctx.getPackageName());
            if (id == 0) return null;
            float val = ctx.getResources().getDimension(id);
            return val > 0f ? val : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object callNoArg(Object target, String name) {
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Integer readIntField(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            Object v = f.get(target);
            return v instanceof Integer ? (Integer) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readStringField(Object target, String name) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            Object v = f.get(target);
            return v != null ? v.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private interface DoneListener {
        void onFinished(WaterRippleView view);
    }

    private static final class WaterRippleView extends View implements CaptureHub.Client, Choreographer.FrameCallback {
        private final PointF origin;
        private final boolean charging;
        private final long durationMs;
        private final DoneListener onDone;

        private final WaterWaveField wave = new WaterWaveField();
        private final Matrix fieldMatrix = new Matrix();
        private final Matrix backdropMatrix = new Matrix();
        private final int[] screenXY = new int[2];

        private final RuntimeShader agsl;
        private final Paint shaderPaint = new Paint();
        private final Paint fallbackRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fallbackGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap emptyBmp;

        private CaptureHub.Frame frame;
        private Bitmap boundBitmap;
        private boolean fieldReady;
        private boolean captureUnavailable;
        private boolean finished;
        private long startNanos;
        private long lastNanos;
        private float elapsedSeconds;

        WaterRippleView(Context context, PointF origin, boolean charging, long durationMs, DoneListener onDone) {
            super(context);
            this.origin = origin;
            this.charging = charging;
            this.durationMs = Math.max(1L, durationMs);
            this.onDone = onDone;

            setWillNotDraw(false);
            fallbackRing.setStyle(Paint.Style.STROKE);
            fallbackGlow.setStyle(Paint.Style.FILL);

            RuntimeShader created = null;
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    created = new RuntimeShader(WaterWaveShader.SOURCE);
                    emptyBmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                    BitmapShader empty = new BitmapShader(emptyBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    created.setInputShader(WaterWaveShader.BACKDROP, empty);
                    created.setInputShader(WaterWaveShader.FIELD, empty);
                    shaderPaint.setShader(created);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "AGSL shader unavailable, using ring fallback: " + t);
                    created = null;
                }
            }
            this.agsl = created;
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (agsl != null) {
                CaptureHub.register(this);
                CaptureHub.kick();
            }
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override protected void onDetachedFromWindow() {
            cleanup();
            super.onDetachedFromWindow();
        }

        void finish() {
            if (finished) return;
            finished = true;
            cleanup();
            onDone.onFinished(this);
        }

        private void cleanup() {
            Choreographer.getInstance().removeFrameCallback(this);
            CaptureHub.unregister(this);
            if (frame != null) {
                frame.release();
                frame = null;
            }
            boundBitmap = null;
            wave.release();
            if (emptyBmp != null && !emptyBmp.isRecycled()) {
                emptyBmp.recycle();
                emptyBmp = null;
            }
        }

        @Override public void doFrame(long frameTimeNanos) {
            if (finished) return;
            try {
                if (agsl != null && !captureUnavailable && !fieldReady && getWidth() > 0 && getHeight() > 0) {
                    prepareField();
                }
                if (startNanos == 0L) {
                    startNanos = frameTimeNanos;
                    lastNanos = frameTimeNanos;
                }
                elapsedSeconds = (frameTimeNanos - startNanos) / 1_000_000_000f;
                if (elapsedSeconds * 1000f >= durationMs || !lastEnabled) {
                    finish();
                    return;
                }
                if (fieldReady && !captureUnavailable) {
                    float dt = (frameTimeNanos - lastNanos) / 1_000_000_000f;
                    float rate = 800f / Math.max(200f, durationMs);
                    wave.advance(dt, rate);
                    wave.upload();
                }
                lastNanos = frameTimeNanos;
                invalidate();
                Choreographer.getInstance().postFrameCallback(this);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "frame error: " + t);
                finish();
            }
        }

        private void prepareField() {
            getLocationOnScreen(screenXY);
            wave.reset(getWidth(), getHeight());
            float impulseScale = charging ? 0.92f : 1.0f;
            wave.impulse(origin.x - screenXY[0], origin.y - screenXY[1], impulseScale);
            wave.upload();
            Bitmap bmp = wave.getBitmap();
            if (bmp == null) return;
            wave.fieldMatrix(fieldMatrix);
            BitmapShader fieldShader = new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            fieldShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            fieldShader.setLocalMatrix(fieldMatrix);
            agsl.setInputShader(WaterWaveShader.FIELD, fieldShader);
            fieldReady = true;
        }

        private void bindBackdrop() {
            CaptureHub.Frame cur = frame;
            if (cur == null || cur.bitmap == boundBitmap || cur.bitmap.isRecycled()) return;
            BitmapShader bs = new BitmapShader(cur.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            bs.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            backdropMatrix.setScale(1f / cur.scale, 1f / cur.scale);
            backdropMatrix.postTranslate(cur.crop.left - screenXY[0], cur.crop.top - screenXY[1]);
            bs.setLocalMatrix(backdropMatrix);
            agsl.setInputShader(WaterWaveShader.BACKDROP, bs);
            boundBitmap = cur.bitmap;
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float progress = clamp((elapsedSeconds * 1000f) / durationMs, 0f, 1f);

            if (agsl != null && !captureUnavailable && fieldReady && frame != null) {
                bindBackdrop();
                if (boundBitmap != null && !boundBitmap.isRecycled()) {
                    float refractPx = REFRACTION_DP * getResources().getDisplayMetrics().density;
                    agsl.setFloatUniform(WaterWaveShader.PROGRESS, progress);
                    agsl.setFloatUniform(WaterWaveShader.REFRACTION, refractPx);
                    agsl.setFloatUniform(WaterWaveShader.CHARGING, charging ? 1f : 0f);
                    agsl.setFloatUniform(WaterWaveShader.RESOLUTION, (float) w, (float) h);
                    canvas.drawPaint(shaderPaint);
                    return;
                }
            }
            drawFallbackRing(canvas, w, h, progress);
        }

        private void drawFallbackRing(Canvas canvas, int w, int h, float progress) {
            float eased = 1f - (1f - progress) * (1f - progress);
            float maxR = (float) Math.hypot(w, h) * 0.85f;
            float r = Math.max(12f, maxR * eased);
            float alpha = (1f - progress) * (1f - progress);
            int baseR = charging ? 120 : 255;
            int baseG = charging ? 225 : 255;
            int baseB = 255;
            float bandWidth = Math.max(18f, r * 0.2f);
            fallbackGlow.setShader(new RadialGradient(origin.x, origin.y, r,
                    new int[]{0x00000000, Color.argb(Math.round(alpha * 38f), baseR, baseG, baseB), 0x00000000},
                    new float[]{Math.max(0f, 1f - (bandWidth / r)), 0.94f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(origin.x, origin.y, r, fallbackGlow);
            fallbackRing.setStrokeWidth(Math.max(2f, 5f * (1f - progress * 0.5f)));
            fallbackRing.setColor(Color.argb(Math.round(alpha * 95f), baseR, baseG, baseB));
            canvas.drawCircle(origin.x, origin.y, r * 0.94f, fallbackRing);
        }

        // ---- CaptureHub.Client ----
        @Override public View view() { return this; }
        @Override public int hz() { return CAPTURE_HZ; }
        @Override public float scale() { return CAPTURE_SCALE; }
        @Override public boolean fullDisplayCapture() { return true; }

        @Override public void onFrame(CaptureHub.Frame next) {
            if (finished || next == null) return;
            next.retain();
            CaptureHub.Frame old = frame;
            frame = next;
            if (old != null) old.release();
            invalidate();
        }

        @Override public void onUnavailable() {
            captureUnavailable = true;
            invalidate();
        }
    }
}
