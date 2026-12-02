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
import io.github.igorcv88.oneuiliquidglass.ui.KeyboardSheet;

/** Applies customizable Liquid Glass blur, tint, reflection, and rim to Samsung Keyboard. */
public final class KeyboardHooks {
    public static final String PACKAGE = "com.samsung.android.honeyboard";
    private static final String SERVICE = "com.samsung.android.honeyboard.service.HoneyBoardService";
    private static final String LAYOUT = "com.samsung.android.honeyboard.keyboard.view.HoneyBoardLayout";
    private static final String TAG = "OULG_KB: ";
    private static final float CORNER_DP = 26f;

    private static volatile boolean installed;
    private static volatile boolean loggedTree;

    private static final class Prefs {
        boolean enabled = true;
        int panelTint = KeyboardSheet.DEF_PANEL_TINT;
        int keyTint = KeyboardSheet.DEF_KEY_TINT;
        int accentTint = KeyboardSheet.DEF_ACCENT_TINT;
        int blur = KeyboardSheet.DEF_BLUR;
        int reflection = KeyboardSheet.DEF_REFLECTION;
        int rim = KeyboardSheet.DEF_RIM;
    }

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

    private static Prefs readPrefs() {
        Prefs out = new Prefs();
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                boolean master = prefs.getBoolean(Config.KEY_ENABLED, true);
                out.enabled = master && prefs.getBoolean(KeyboardSheet.KEY_ENABLED, true);
                out.panelTint = clamp(prefs.getInt(KeyboardSheet.KEY_PANEL_TINT, KeyboardSheet.DEF_PANEL_TINT));
                out.keyTint = clamp(prefs.getInt(KeyboardSheet.KEY_KEY_TINT, KeyboardSheet.DEF_KEY_TINT));
                out.accentTint = clamp(prefs.getInt(KeyboardSheet.KEY_ACCENT_TINT, KeyboardSheet.DEF_ACCENT_TINT));
                out.blur = clamp(prefs.getInt(KeyboardSheet.KEY_BLUR, KeyboardSheet.DEF_BLUR));
                out.reflection = clamp(prefs.getInt(KeyboardSheet.KEY_REFLECTION, KeyboardSheet.DEF_REFLECTION));
                out.rim = clamp(prefs.getInt(KeyboardSheet.KEY_RIM, KeyboardSheet.DEF_RIM));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static int clamp(int v) { return Math.max(0, Math.min(100, v)); }

    private static void applyFromService(InputMethodService ims) {
        if (ims == null) return;
        Prefs p = readPrefs();
        if (!p.enabled) return;
        try {
            Dialog d = ims.getWindow();
            if (d != null && d.getWindow() != null) {
                Window w = d.getWindow();
                w.setFormat(PixelFormat.TRANSLUCENT);
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int blurPx = Math.round(p.blur * 2.4f);
                WindowManager.LayoutParams lp = w.getAttributes();
                if (blurPx > 0) {
                    lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                    lp.setBlurBehindRadius(blurPx);
                    try { w.setBackgroundBlurRadius(blurPx); } catch (Throwable ignored) {}
                } else {
                    lp.flags &= ~WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                    lp.setBlurBehindRadius(0);
                }
                w.setAttributes(lp);

                View decor = w.getDecorView();
                if (decor != null) {
                    decor.setBackground(new ColorDrawable(Color.TRANSPARENT));
                    View hb = findHoneyBoardLayout(decor);
                    if (hb != null) {
                        hb.post(() -> applyToLayout(hb));
                        hb.postDelayed(() -> applyToLayout(hb), 150);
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
        if (layout == null) return;
        Prefs p = readPrefs();
        if (!p.enabled) {
            if (layout.getForeground() instanceof GlassRimDrawable) layout.setForeground(null);
            return;
        }
        try {
            Context ctx = layout.getContext();
            boolean dark = (ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            float radiusPx = CORNER_DP * ctx.getResources().getDisplayMetrics().density;

            if (!loggedTree && layout.getWidth() > 0 && layout instanceof ViewGroup) {
                loggedTree = true;
                dumpTree((ViewGroup) layout, 0);
            }

            clearOpaqueAncestors(layout);
            if (layout instanceof ViewGroup) {
                clearOpaqueInnerViews((ViewGroup) layout, layout.getWidth(), layout.getHeight(), 0, p);
            }

            layout.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            layout.setClipToOutline(true);

            int blurPx = Math.round(p.blur * 2.4f);
            int panelAlpha = Math.round(p.panelTint * 1.85f);
            int tint = dark
                    ? Color.argb(panelAlpha, 18, 22, 30)
                    : Color.argb(panelAlpha, 245, 248, 255);
            applySemBlur(layout, blurPx, tint, radiusPx);

            if (!(layout.getForeground() instanceof GlassRimDrawable)) {
                layout.setForeground(new GlassRimDrawable(radiusPx, dark, p.reflection, p.rim));
            } else {
                ((GlassRimDrawable) layout.getForeground()).update(radiusPx, dark, p.reflection, p.rim);
            }

            if (layout.getTag(0x6F756C67) == null) {
                layout.setTag(0x6F756C67, Boolean.TRUE);
                layout.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                    Drawable cur = v.getBackground();
                    if (cur == null || !cur.getClass().getName().contains("BlurDrawable")) {
                        v.post(() -> applyToLayout(v));
                    }
                });
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "layout apply failed: " + t);
        }
    }

    private static void dumpTree(ViewGroup group, int depth) {
        if (depth > 3) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c == null) continue;
            Drawable bg = c.getBackground();
            String idName = "";
            try {
                if (c.getId() != View.NO_ID) idName = c.getResources().getResourceEntryName(c.getId());
            } catch (Throwable ignored) {}
            XposedBridge.log(TAG + "d" + depth + " " + c.getClass().getName()
                    + " id=" + idName + " " + c.getWidth() + "x" + c.getHeight()
                    + " bg=" + (bg == null ? "null" : bg.getClass().getSimpleName()));
            if (c instanceof ViewGroup) dumpTree((ViewGroup) c, depth + 1);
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

    private static void clearOpaqueInnerViews(ViewGroup group, int rootW, int rootH, int depth, Prefs prefs) {
        if (depth > 5) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null) continue;
            String cls = child.getClass().getSimpleName().toLowerCase();
            if (cls.contains("keyview")) {
                Drawable bg = child.getBackground();
                if (bg != null) {
                    int alpha = Math.round(prefs.keyTint * 2.55f);
                    bg.mutate().setAlpha(Math.max(15, alpha));
                }
                continue;
            }
            if (cls.contains("button") || cls.contains("bubble") || cls.contains("popup") || cls.contains("textview")) {
                continue;
            }
            // Clear opaque backgrounds on ANY full-width container OR full-bleed background leaf view.
            boolean wideView = (rootW <= 0 || child.getWidth() >= rootW * 0.7f);
            boolean tallBg = (rootH > 0 && child.getHeight() >= rootH * 0.45f && wideView);
            boolean namedBg = cls.contains("background") || cls.contains("bg")
                    || cls.contains("toolbar") || cls.contains("container")
                    || cls.contains("holder") || cls.contains("keyboard");

            if ((child instanceof ViewGroup && wideView) || tallBg || namedBg) {
                Drawable bg = child.getBackground();
                if (bg != null && !(bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() == 0)) {
                    child.setBackground(new ColorDrawable(Color.TRANSPARENT));
                }
            }
            if (child instanceof ViewGroup) {
                clearOpaqueInnerViews((ViewGroup) child, rootW, rootH, depth + 1, prefs);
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
            builderCls.getMethod("setRadius", int.class).invoke(builder, Math.max(1, radius));
        } catch (NoSuchMethodException e) {
            builderCls.getMethod("setBlurRadius", int.class).invoke(builder, Math.max(1, radius));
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
        private int reflectionPct;
        private int rimPct;

        GlassRimDrawable(float radius, boolean dark, int reflectionPct, int rimPct) {
            this.radius = radius;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
            strokePaint.setStyle(Paint.Style.STROKE);
            sheenPaint.setStyle(Paint.Style.FILL);
        }

        void update(float radius, boolean dark, int reflectionPct, int rimPct) {
            if (this.radius == radius && this.dark == dark
                    && this.reflectionPct == reflectionPct && this.rimPct == rimPct) return;
            this.radius = radius;
            this.dark = dark;
            this.reflectionPct = reflectionPct;
            this.rimPct = rimPct;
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

            float rScale = rimPct / 100f;
            int rimTop = Color.argb(Math.round((dark ? 160 : 220) * rScale), 255, 255, 255);
            int rimMid = Color.argb(Math.round((dark ? 45 : 70) * rScale), 255, 255, 255);
            int rimBot = Color.argb(Math.round((dark ? 75 : 120) * rScale), 255, 255, 255);
            strokePaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{rimTop, rimMid, rimBot}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));

            float sScale = reflectionPct / 100f;
            int sheenTop = Color.argb(Math.round((dark ? 78 : 110) * sScale), 255, 255, 255);
            int sheenMid = Color.argb(Math.round((dark ? 22 : 34) * sScale), 255, 255, 255);
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{sheenTop, sheenMid, 0x00000000}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas canvas) {
            if (fillRect.isEmpty()) return;
            if (reflectionPct > 0) canvas.drawRoundRect(fillRect, radius, radius, sheenPaint);
            if (rimPct > 0) canvas.drawRoundRect(strokeRect, radius, radius, strokePaint);
        }
        @Override public void setAlpha(int alpha) { strokePaint.setAlpha(alpha); sheenPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { strokePaint.setColorFilter(cf); sheenPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
