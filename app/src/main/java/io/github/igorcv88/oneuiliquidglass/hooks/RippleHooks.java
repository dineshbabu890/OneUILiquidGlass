package io.github.igorcv88.oneuiliquidglass.hooks;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Lightweight water-ripple overlay on device unlock and charger connection, using SystemUI's
 * Application context with a non-touchable system overlay window.
 */
public final class RippleHooks {
    public static final String KEY_ENABLED = "ripple.enabled";
    private static final String TAG = "OULG_RIPPLE: ";
    private static final int TYPE_SECURE_SYSTEM_OVERLAY = 2015;
    private static final int TYPE_SYSTEM_OVERLAY = 2006;
    private static final long DURATION_MS = 650L;

    private static volatile boolean installed;
    private static volatile boolean receiverRegistered;
    private static volatile boolean lastEnabled = true;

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
                    register(app);
                }
            });
            Probe.log("RIPPLE_HOOKS", "ready");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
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
                    showRipple(context, 0.5f, 0.72f, false);
                } else if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                    showRipple(context, 0.5f, 0.96f, true);
                }
            }
        }, filter);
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

    private static void showRipple(Context ctx, float originXFrac, float originYFrac, boolean charging) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
                if (wm == null) return;
                RippleView view = new RippleView(ctx, originXFrac, originYFrac, charging);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        TYPE_SECURE_SYSTEM_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                        PixelFormat.TRANSLUCENT);
                lp.setTitle("OULGWaterRipple");
                try {
                    wm.addView(view, lp);
                } catch (Throwable fallback) {
                    lp.type = TYPE_SYSTEM_OVERLAY;
                    wm.addView(view, lp);
                }
                view.start(() -> {
                    try { wm.removeViewImmediate(view); } catch (Throwable ignored) {}
                });
            } catch (Throwable t) {
                XposedBridge.log(TAG + "showRipple failed: " + t);
            }
        });
    }

    private static final class RippleView extends View {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float originXFrac;
        private final float originYFrac;
        private final boolean charging;
        private float progress;

        RippleView(Context context, float originXFrac, float originYFrac, boolean charging) {
            super(context);
            this.originXFrac = originXFrac;
            this.originYFrac = originYFrac;
            this.charging = charging;
            ringPaint.setStyle(Paint.Style.STROKE);
            glowPaint.setStyle(Paint.Style.FILL);
        }

        void start(Runnable onDone) {
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(DURATION_MS);
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> {
                progress = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) { onDone.run(); }
                @Override public void onAnimationCancel(Animator animation) { onDone.run(); }
            });
            anim.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * originXFrac;
            float cy = h * originYFrac;
            float maxR = (float) Math.hypot(w, h) * 0.72f;
            float r = Math.max(12f, maxR * progress);
            float alpha = (1f - progress);
            alpha = alpha * alpha;

            int baseR = charging ? 130 : 255;
            int baseG = charging ? 225 : 255;
            int baseB = 255;

            int edgeAlpha = Math.round(alpha * 115f);
            int innerAlpha = Math.round(alpha * 42f);
            float bandWidth = Math.max(18f, r * 0.22f);

            glowPaint.setShader(new RadialGradient(cx, cy, r,
                    new int[]{0x00000000, Color.argb(innerAlpha, baseR, baseG, baseB), 0x00000000},
                    new float[]{Math.max(0f, 1f - (bandWidth / r)), 0.94f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, glowPaint);

            ringPaint.setStrokeWidth(Math.max(2f, 6f * (1f - progress * 0.5f)));
            ringPaint.setColor(Color.argb(edgeAlpha, baseR, baseG, baseB));
            canvas.drawCircle(cx, cy, r * 0.94f, ringPaint);
        }
    }
}
