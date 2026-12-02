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
import android.view.WindowManager;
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
    private static final int BLUR_RADIUS = 120;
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
                w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                try {
                    w.setBackgroundBlurRadius(BLUR_RADIUS);
                } catch (Throwable ignored) {}
                View decor = w.getDecorView();
                if (decor != null) {
                    decor.setBackground(new ColorDrawable(Color.TRANSPARENT));
                    View hb = findHoneyBoardLayout(decor);
                    if (hb != null) {
                        hb.post(() -> applyToLayout(hb));
                        // Re-apply shortly after HoneyBoard finishes theme/background binding.
                        hb.postDelayed(() -> applyToLayout(hb), 120);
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

            // 1. Strip opaque solid backgrounds from ancestors above HoneyBoardLayout.
            clearOpaqueAncestors(layout);

            // 2. Strip opaque backgrounds from inner container ViewGroups inside HoneyBoardLayout
            //    (keeps individual keys, icons, and text views intact).
            if (layout instanceof ViewGroup) {
                clearOpaqueInnerContainers((ViewGroup) layout, layout.getWidth(), 0);
            }

            // 3. Clip to rounded corners.
            layout.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            layout.setClipToOutline(true);

            // 4. Apply Samsung real-time compositor window blur (re-apply if overwritten).
            int tint = dark ? 0x3D1C222D : 0x45FFFFFF;
            Drawable bg = layout.getBackground();
            boolean hasBlur = bg != null && bg.getClass().getName().contains("BlurDrawable");
            if (!hasBlur) {
                applySemBlur(layout, BLUR_RADIUS, tint, radiusPx);
            }

            // 5. Add Liquid Glass specular rim + subtle top-down glass sheen overlay.
            if (!(layout.getForeground() instanceof GlassRimDrawable)) {
                layout.setForeground(new GlassRimDrawable(radiusPx, dark));
            } else {
                ((GlassRimDrawable) layout.getForeground()).update(radiusPx, dark);
            }

            // 6. Keep blur alive if HoneyBoard re-lays out or swaps themes.
            if (layout.getTag(0x6F756C67) == null) {
                layout.setTag(0x6F756C67, Boolean.TRUE);
                layout.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                    Drawable cur = v.getBackground();
                    if (cur == null || !cur.getClass().getName().contains("BlurDrawable")) {
                        v.post(() -> applyToLayout(v));
                    } else if (v instanceof ViewGroup) {
                        clearOpaqueInnerContainers((ViewGroup) v, v.getWidth(), 0);
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "layout apply failed: " + t);
        }
    }

    private static void clearOpaqueAncestors(View view) {
        ViewParent p = view.getParent();
        int depth = 0;
        while (p instanceof View && depth++ < 8) {
            View v = (View) p;
            if (v.getBackground() != null) {
                v.setBackground(new ColorDrawable(Color.TRANSPARENT));
            }
            p = v.getParent();
        }
    }

    private static void clearOpaqueInnerContainers(ViewGroup group, int rootWidth, int depth) {
        if (depth > 5) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) continue;
            String cls = child.getClass().getSimpleName().toLowerCase();
            // Never strip backgrounds from individual key views, buttons, popups, or ripples.
            if (cls.contains("keyview") || cls.contains("button") || cls.contains("bubble") || cls.contains("popup")) {
                continue;
            }
            boolean wideContainer = (child instanceof ViewGroup)
                    && (rootWidth <= 0 || child.getWidth() >= rootWidth * 0.7f || child.getWidth() == 0);
            boolean namedBg = cls.contains("background") || cls.contains("bg")
                    || cls.contains("toolbar") || cls.contains("container")
                    || cls.contains("holder") || cls.contains("keyboard");

            if (wideContainer || namedBg) {
                Drawable bg = child.getBackground();
                if (bg != null && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    child.setBackground(new ColorDrawable(Color.TRANSPARENT));
                }
            }
            if (child instanceof ViewGroup) {
                clearOpaqueInnerContainers((ViewGroup) child, rootWidth, depth + 1);
            }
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
        try {
            builderCls.getMethod("setColorCurve", float.class, float.class, float.class, float.class, float.class, float.class)
                    .invoke(builder, 0f, 0f, 0f, 255f, 0f, 255f);
        } catch (NoSuchMethodException ignored) {}

        Object info = builderCls.getMethod("build").invoke(builder);
        Method semSetBlurInfo = View.class.getMethod("semSetBlurInfo", infoCls);
        semSetBlurInfo.invoke(host, info);
    }

    private static final class GlassRimDrawable extends Drawable {
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF strokeRect = new RectF();
        private final RectF fillRect = new RectF();
        private float radius;
        private boolean dark;

        GlassRimDrawable(float radius, boolean dark) {
            this.radius = radius;
            this.dark = dark;
            strokePaint.setStyle(Paint.Style.STROKE);
            sheenPaint.setStyle(Paint.Style.FILL);
        }

        void update(float radius, boolean dark) {
            if (this.radius == radius && this.dark == dark) return;
            this.radius = radius;
            this.dark = dark;
            updateShaders(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            updateShaders(bounds);
        }

        private void updateShaders(Rect b) {
            if (b.isEmpty()) return;
            float stroke = Math.max(2.5f, radius * 0.05f);
            strokePaint.setStrokeWidth(stroke);
            float inset = stroke * 0.5f;
            strokeRect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            fillRect.set(b.left, b.top, b.right, b.bottom);

            int rimTop = dark ? 0x7AFFFFFF : 0xCCFFFFFF;
            int rimMid = dark ? 0x1EFFFFFF : 0x3AFFFFFF;
            int rimBot = dark ? 0x33FFFFFF : 0x66FFFFFF;
            strokePaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{rimTop, rimMid, rimBot}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));

            // Subtle frosted top specular sheen so the surface reads as glass even over dark apps.
            int sheenTop = dark ? 0x26FFFFFF : 0x38FFFFFF;
            int sheenMid = dark ? 0x0AFFFFFF : 0x12FFFFFF;
            int sheenBot = dark ? 0x00000000 : 0x08FFFFFF;
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{sheenTop, sheenMid, sheenBot}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            if (fillRect.isEmpty()) return;
            canvas.drawRoundRect(fillRect, radius, radius, sheenPaint);
            canvas.drawRoundRect(strokeRect, radius, radius, strokePaint);
        }
        @Override public void setAlpha(int alpha) { strokePaint.setAlpha(alpha); sheenPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { strokePaint.setColorFilter(cf); sheenPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
