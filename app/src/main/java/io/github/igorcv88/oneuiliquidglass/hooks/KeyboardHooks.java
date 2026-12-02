package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.inputmethodservice.InputMethodService;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.Window;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;

/** Applies Samsung compositor window blur + Liquid Glass rim to Samsung Keyboard (HoneyBoard). */
public final class KeyboardHooks {
    public static final String PACKAGE = "com.samsung.android.honeyboard";
    private static final String SERVICE = "com.samsung.android.honeyboard.service.HoneyBoardService";
    private static final String LAYOUT = "com.samsung.android.honeyboard.keyboard.view.HoneyBoardLayout";
    private static final String TAG = "OULG_KB: ";
    private static final int BLUR_RADIUS = 140;
    private static final float CORNER_DP = 26f;

    private static volatile boolean installed;

    private KeyboardHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (KeyboardHooks.class) {
            if (installed) return;
            installed = true;
        }
        try {
            Class<?> serviceCls = XposedHelpers.findClass(SERVICE, cl);
            XC_MethodHook refresh = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    applyFromService((InputMethodService) param.thisObject);
                }
            };
            XposedBridge.hookAllMethods(serviceCls, "onCreateInputView", refresh);
            XposedBridge.hookAllMethods(serviceCls, "onWindowShown", refresh);
            XposedBridge.hookAllMethods(serviceCls, "onStartInputView", refresh);

            Class<?> layoutCls = XposedHelpers.findClass(LAYOUT, cl);
            XposedBridge.hookAllMethods(layoutCls, "onAttachedToWindow", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    View v = (View) param.thisObject;
                    v.post(() -> applyToLayout(v));
                }
            });
            XposedBridge.log(TAG + "hooks installed");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
    }

    private static boolean isEnabled() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                return prefs.getBoolean(Config.KEY_ENABLED, true);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static void applyFromService(InputMethodService ims) {
        if (ims == null || !isEnabled()) return;
        try {
            Dialog d = ims.getWindow();
            if (d != null && d.getWindow() != null) {
                Window w = d.getWindow();
                w.setFormat(PixelFormat.TRANSLUCENT);
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                View decor = w.getDecorView();
                if (decor != null) {
                    View hb = findHoneyBoardLayout(decor);
                    if (hb != null) {
                        hb.post(() -> applyToLayout(hb));
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "service apply failed: " + t);
        }
    }

    private static View findHoneyBoardLayout(View root) {
        if (root == null) return null;
        if (LAYOUT.equals(root.getClass().getName())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findHoneyBoardLayout(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void applyToLayout(View layout) {
        if (layout == null || !isEnabled()) return;
        try {
            Context ctx = layout.getContext();
            boolean dark = (ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            float radiusPx = CORNER_DP * ctx.getResources().getDisplayMetrics().density;

            // Clear opaque solid backgrounds on HoneyBoardLayout and its wrapper ancestors.
            clearOpaqueAncestors(layout);
            layout.setBackground(new ColorDrawable(Color.TRANSPARENT));

            // Clip to rounded corners so the blur and rim match Liquid Glass geometry.
            layout.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            layout.setClipToOutline(true);

            // Apply Samsung real-time compositor window blur.
            int tint = dark ? 0x5212161E : 0x42FFFFFF;
            applySemBlur(layout, BLUR_RADIUS, tint, radiusPx);

            // Add a lightweight specular glass rim overlay (does not block touches).
            if (!(layout.getForeground() instanceof GlassRimDrawable)) {
                layout.setForeground(new GlassRimDrawable(radiusPx, dark));
            } else {
                ((GlassRimDrawable) layout.getForeground()).update(radiusPx, dark);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "layout apply failed: " + t);
        }
    }

    private static void clearOpaqueAncestors(View view) {
        ViewParent p = view.getParent();
        int depth = 0;
        while (p instanceof View && depth++ < 6) {
            View v = (View) p;
            Drawable bg = v.getBackground();
            if (bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() > 0) {
                v.setBackground(new ColorDrawable(Color.TRANSPARENT));
            }
            p = v.getParent();
        }
    }

    private static void applySemBlur(View host, int radius, int tint, float cornerRadiusPx) throws Exception {
        Class<?> infoCls = Class.forName("android.view.SemBlurInfo");
        Class<?> builderCls = Class.forName("android.view.SemBlurInfo$Builder");
        int modeWindow = infoCls.getField("BLUR_MODE_WINDOW").getInt(null);

        Object builder;
        try {
            Constructor<?> ctor = builderCls.getConstructor(int.class);
            builder = ctor.newInstance(modeWindow);
        } catch (NoSuchMethodException e) {
            builder = builderCls.getConstructor().newInstance();
            builderCls.getMethod("setBlurMode", int.class).invoke(builder, modeWindow);
        }

        try {
            builderCls.getMethod("setRadius", int.class).invoke(builder, radius);
        } catch (NoSuchMethodException e) {
            builderCls.getMethod("setBlurRadius", int.class).invoke(builder, radius);
        }
        try { builderCls.getMethod("setBackgroundColor", int.class).invoke(builder, tint); } catch (NoSuchMethodException ignored) {}
        try { builderCls.getMethod("setBackgroundCornerRadius", float.class).invoke(builder, cornerRadiusPx); } catch (NoSuchMethodException ignored) {}
        // Neutral color curve keeps live colors behind the keyboard vibrant instead of gray.
        try {
            builderCls.getMethod("setColorCurve", float.class, float.class, float.class, float.class, float.class, float.class)
                    .invoke(builder, 0f, 0f, 0f, 255f, 0f, 255f);
        } catch (NoSuchMethodException ignored) {}

        Object info = builderCls.getMethod("build").invoke(builder);
        Method semSetBlurInfo = View.class.getMethod("semSetBlurInfo", infoCls);
        semSetBlurInfo.invoke(host, info);
    }

    private static final class GlassRimDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float radius;
        private boolean dark;

        GlassRimDrawable(float radius, boolean dark) {
            this.radius = radius;
            this.dark = dark;
            paint.setStyle(Paint.Style.STROKE);
        }

        void update(float radius, boolean dark) {
            if (this.radius == radius && this.dark == dark) return;
            this.radius = radius;
            this.dark = dark;
            updateShader(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            updateShader(bounds);
        }

        private void updateShader(Rect b) {
            if (b.isEmpty()) return;
            float stroke = Math.max(2f, radius * 0.045f);
            paint.setStrokeWidth(stroke);
            float inset = stroke * 0.5f;
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            int top = dark ? 0x66FFFFFF : 0xAAFFFFFF;
            int mid = dark ? 0x1AFFFFFF : 0x33FFFFFF;
            int bot = dark ? 0x2EFFFFFF : 0x55FFFFFF;
            paint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{top, mid, bot}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            if (rect.isEmpty()) return;
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
