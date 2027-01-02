package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Field;
import java.util.WeakHashMap;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;

/**
 * Applies Dark Liquid Glass styling (translucent smoked fill + Fresnel rim + compositor blur
 * on panel overlays) to Samsung One Hand Operation + (com.samsung.android.sidegesturepad).
 */
public final class OhoHooks {
    public static final String PACKAGE = "com.samsung.android.sidegesturepad";
    public static final String KEY_ENABLED = "oho.enabled";
    private static final String FLUID_VIEW = "com.samsung.android.sidegesturepad.animation.SGPFluidAnimationView";
    private static final String ARROW_ONEUI_VIEW = "com.samsung.android.sidegesturepad.animation.SGPArrowOneUIStyleView";
    private static final String CONTROL_PANEL_VIEW = "com.samsung.android.sidegesturepad.controlpanel.SGPControlPanelView";
    private static final String TASK_SWITCHER_VIEW = "com.samsung.android.sidegesturepad.taskswitcher.SGPTaskSwitcherView";
    private static final String TAG = "OULG_OHO: ";

    private static volatile boolean installed;
    private static final WeakHashMap<View, Drawable> blurDrawables = new WeakHashMap<>();
    private static final WeakHashMap<View, Object> blurVris = new WeakHashMap<>();

    private OhoHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (OhoHooks.class) {
            if (installed) return;
            installed = true;
        }
        try {
            hookFluidView(cl);
            hookPanelView(cl, ARROW_ONEUI_VIEW, 40, 22f);
            hookPanelView(cl, CONTROL_PANEL_VIEW, 64, 26f);
            hookPanelView(cl, TASK_SWITCHER_VIEW, 64, 26f);
            XposedBridge.log(TAG + "hooks installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
    }

    private static final long PREFS_REFRESH_MS = 1_000L;
    private static volatile XSharedPreferences cachedPrefs;
    private static volatile long lastPrefsCheckAt;
    private static volatile boolean lastEnabled;

    static boolean isEnabled() {
        long now = android.os.SystemClock.uptimeMillis();
        if (lastPrefsCheckAt != 0L && now - lastPrefsCheckAt < PREFS_REFRESH_MS) {
            return lastEnabled;
        }
        lastPrefsCheckAt = now;
        try {
            XSharedPreferences prefs = cachedPrefs;
            if (prefs == null) {
                prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
                cachedPrefs = prefs;
            }
            prefs.reload();
            if (prefs.getFile().canRead()) {
                lastEnabled = prefs.getBoolean(Config.KEY_ENABLED, false)
                        && prefs.getBoolean(KEY_ENABLED, true);
                return lastEnabled;
            }
        } catch (Throwable ignored) {}
        lastEnabled = false;
        return false;
    }

    private static void hookFluidView(ClassLoader cl) {
        try {
            Class<?> cls = XposedHelpers.findClass(FLUID_VIEW, cl);
            Field pathField = XposedHelpers.findField(cls, "g");
            Field fillPaintField = XposedHelpers.findField(cls, "n");

            final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(2.2f);

            final Paint sepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            sepPaint.setStyle(Paint.Style.STROKE);
            sepPaint.setStrokeWidth(1.4f);
            sepPaint.setColor(0x2E000000);

            final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            sheenPaint.setStyle(Paint.Style.FILL);

            XposedBridge.hookAllMethods(cls, "dispatchDraw", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    try {
                        Paint fill = (Paint) fillPaintField.get(param.thisObject);
                        if (fill != null) {
                            int orig = fill.getColor();
                            param.setObjectExtra("origColor", orig);
                            // Deep translucent smoked glass fill instead of solid color
                            fill.setColor(0x78141820);
                        }
                    } catch (Throwable ignored) {}
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    try {
                        View v = (View) param.thisObject;
                        Canvas canvas = (Canvas) param.args[0];
                        Path path = (Path) pathField.get(v);
                        if (path != null && !path.isEmpty() && canvas != null && v.getHeight() > 0) {
                            sheenPaint.setShader(new LinearGradient(0, 0, 0, v.getHeight(),
                                    new int[]{0x26FFFFFF, 0x06FFFFFF, 0x00000000},
                                    new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
                            canvas.drawPath(path, sheenPaint);
                            canvas.drawPath(path, sepPaint);

                            rimPaint.setShader(new LinearGradient(0, 0, 0, v.getHeight(),
                                    new int[]{0x99FFFFFF, 0x26FFFFFF, 0x4DFFFFFF},
                                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                            canvas.drawPath(path, rimPaint);
                        }
                        Object orig = param.getObjectExtra("origColor");
                        if (orig instanceof Integer) {
                            Paint fill = (Paint) fillPaintField.get(v);
                            if (fill != null) fill.setColor((Integer) orig);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookFluidView failed: " + t);
        }
    }

    private static void hookPanelView(ClassLoader cl, String className, int blurPx, float fallbackRadiusDp) {
        try {
            Class<?> cls = XposedHelpers.findClass(className, cl);
            XposedBridge.hookAllMethods(cls, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    View v = (View) param.thisObject;
                    v.post(() -> applyGlassToPanel(v, blurPx, fallbackRadiusDp));
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "hookPanelView(" + className + ") failed: " + t);
        }
    }

    private static void applyGlassToPanel(View v, int blurPx, float fallbackRadiusDp) {
        if (v == null || !v.isAttachedToWindow() || !isEnabled()) return;
        try {
            boolean dark = (v.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            int tint = dark ? 0x7514161A : 0x55FFFFFF;
            float fallbackPx = fallbackRadiusDp * v.getResources().getDisplayMetrics().density;

            View target = findBgTarget(v);
            if (target == null) target = v;
            Drawable bg = target.getBackground();
            if (bg instanceof OhoGlassDrawable) {
                Drawable blur = blurOf(target, blurPx, ((OhoGlassDrawable) bg).radius);
                ((OhoGlassDrawable) bg).update(blur, tint, dark);
            } else {
                float r = extractRadius(bg, fallbackPx);
                Drawable blur = blurOf(target, blurPx, r);
                target.setBackground(new OhoGlassDrawable(blur, tint, r, dark));
            }
        } catch (Throwable ignored) {}
    }

    private static View findBgTarget(View v) {
        if (v.getBackground() != null && !(v.getBackground() instanceof ColorDrawable
                && ((ColorDrawable) v.getBackground()).getAlpha() == 0)) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View c = vg.getChildAt(i);
                if (c.getBackground() != null && c.getWidth() >= v.getWidth() * 0.7f) {
                    return c;
                }
            }
        }
        return null;
    }

    private static float extractRadius(Drawable bg, float fallback) {
        if (bg instanceof GradientDrawable) {
            float r = ((GradientDrawable) bg).getCornerRadius();
            if (r > 0) return r;
        }
        return fallback;
    }

    private static Drawable blurOf(View view, int blurPx, float radiusPx) {
        Object vri = null;
        try { vri = View.class.getMethod("getViewRootImpl").invoke(view); } catch (Throwable ignored) {}
        Drawable blur = blurDrawables.get(view);
        if (blur == null || (vri != null && blurVris.get(view) != vri)) {
            if (vri != null) {
                try {
                    Object created = vri.getClass().getMethod("createBackgroundBlurDrawable").invoke(vri);
                    if (created instanceof Drawable) {
                        blur = (Drawable) created;
                        blurDrawables.put(view, blur);
                        blurVris.put(view, vri);
                    }
                } catch (Throwable ignored) {}
            }
        }
        if (blur != null) {
            float r = io.github.igorcv88.oneuiliquidglass.glass.QuickSettingsGlass.unifiedBlurRadius(radiusPx);
            try { blur.getClass().getMethod("setBlurRadius", int.class).invoke(blur, blurPx); } catch (Throwable ignored) {}
            try { blur.getClass().getMethod("setCornerRadius", float.class).invoke(blur, r); } catch (Throwable ignored) {}
        }
        return blur;
    }

    private static final class OhoGlassDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rect = new RectF();
        private Drawable blur;
        private int tintColor;
        final float radius;
        private boolean dark;

        OhoGlassDrawable(Drawable blur, int tintColor, float radius, boolean dark) {
            this.blur = blur;
            this.tintColor = tintColor;
            this.radius = radius;
            this.dark = dark;
            fillPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
        }

        void update(Drawable blur, int tintColor, boolean dark) {
            if (this.blur == blur && this.tintColor == tintColor && this.dark == dark) return;
            this.blur = blur;
            this.tintColor = tintColor;
            this.dark = dark;
            rebuild(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuild(bounds);
        }

        private void rebuild(Rect b) {
            if (b.isEmpty()) return;
            rect.set(b);
            clipPath.rewind();
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
            fillPaint.setColor(tintColor);
            rimPaint.setStrokeWidth(2.0f);
            int top = dark ? 0x66FFFFFF : 0x99FFFFFF;
            int bot = dark ? 0x22FFFFFF : 0x44FFFFFF;
            rimPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{top, bot}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (blur != null) {
                try { blur.setBounds(b); blur.draw(canvas); } catch (Throwable ignored) {}
            }
            canvas.drawPath(clipPath, fillPaint);
            canvas.drawPath(clipPath, rimPaint);
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
