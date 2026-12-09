package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Dialog;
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
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;

/**
 * Applies Apple HIG-style Liquid Glass (ViewRootImpl.createBackgroundBlurDrawable + Quick Settings
 * dark tint + adaptive 35% bright-backdrop dimming + Fresnel rim) to Samsung's Volume Dialog.
 */
public final class VolumeHooks {
    public static final String KEY_ENABLED = "vol.enabled";
    private static final String TAG = "OULG_VOL: ";
    private static final int BLUR_PX = 80;

    private static volatile boolean installed;
    private static final Set<View> trackedDecors = Collections.newSetFromMap(new WeakHashMap<>());
    private static final WeakHashMap<View, Drawable> blurDrawables = new WeakHashMap<>();
    private static final WeakHashMap<View, Object> blurVris = new WeakHashMap<>();
    private static final WeakHashMap<View, Float> decorLuma = new WeakHashMap<>();

    private VolumeHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (VolumeHooks.class) {
            if (installed) return;
            installed = true;
        }
        try {
            XposedBridge.hookAllMethods(Dialog.class, "show", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Dialog) {
                        maybeHookDialog((Dialog) param.thisObject);
                    }
                }
            });
            Probe.log("VOLUME_HOOKS", "ready");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
    }

    private static boolean isEnabled() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                return prefs.getBoolean(Config.KEY_ENABLED, false)
                        && prefs.getBoolean(KEY_ENABLED, true);
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static void maybeHookDialog(Dialog dialog) {
        if (dialog == null || !isEnabled()) return;
        Window w = dialog.getWindow();
        if (w == null) return;
        String cls = dialog.getClass().getName().toLowerCase();
        String title = w.getAttributes() != null && w.getAttributes().getTitle() != null
                ? w.getAttributes().getTitle().toString().toLowerCase() : "";
        View decor = w.getDecorView();
        if (decor == null) return;

        if (!cls.contains("volume") && !title.contains("volume") && !hasVolumeChild(decor, 0)) {
            return;
        }
        w.setFormat(PixelFormat.TRANSLUCENT);
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        decor.post(() -> {
            track(decor);
            sampleOnce(decor);
        });
    }

    private static void sampleOnce(View decor) {
        try {
            ShadeTone.measureTransient(decor, luma -> {
                if (Double.isFinite(luma) && decor.isAttachedToWindow()) {
                    decorLuma.put(decor, (float) luma);
                    scan(decor);
                }
            });
        } catch (Throwable ignored) {}
    }

    private static boolean hasVolumeChild(View v, int depth) {
        if (v == null || depth > 4) return false;
        String name = entryName(v);
        if (name.startsWith("volume_") || name.contains("volume_dialog") || name.contains("volume_row")) {
            return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (hasVolumeChild(vg.getChildAt(i), depth + 1)) return true;
            }
        }
        return false;
    }

    private static void track(View decor) {
        if (trackedDecors.add(decor)) {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    scan(decor);
                }
            });
        }
        scan(decor);
    }

    private static void scan(View decor) {
        if (decor == null || !decor.isAttachedToWindow() || !isEnabled()) return;
        boolean dark = (decor.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        float rimStrength = readFloat("qs.darkrim", 0.18f);
        float glintStrength = readFloat("qs.glint", 0f);
        int baseTint = dark ? readRgba("qs.tiledarkon", 0x7514161A) : 0x45FFFFFF;

        // Apple HIG adaptive 35% dark dimming over bright backdrops (luma 0.38 -> 0.72).
        float luma = decorLuma.containsKey(decor) ? decorLuma.get(decor) : (dark ? 0.25f : 0.75f);
        float brightFactor = smoothstep(0.38f, 0.72f, luma);
        int dimAlpha = Math.round(brightFactor * 89f); // up to ~35% (89/255)
        int tintColor = compositeOver(Color.argb(dimAlpha, 10, 14, 20), baseTint);

        walkAndApply(decor, tintColor, rimStrength, glintStrength, brightFactor, dark, 0);
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    private static int compositeOver(int top, int bottom) {
        float aT = Color.alpha(top) / 255f;
        float aB = Color.alpha(bottom) / 255f;
        float outA = aT + aB * (1f - aT);
        if (outA <= 0.001f) return 0;
        int r = Math.round((Color.red(top) * aT + Color.red(bottom) * aB * (1f - aT)) / outA);
        int g = Math.round((Color.green(top) * aT + Color.green(bottom) * aB * (1f - aT)) / outA);
        int b = Math.round((Color.blue(top) * aT + Color.blue(bottom) * aB * (1f - aT)) / outA);
        return Color.argb(Math.round(outA * 255f), r, g, b);
    }

    private static void walkAndApply(View v, int tintColor, float rimStrength, float glintStrength,
                                     float brightFactor, boolean dark, int depth) {
        if (v == null || depth > 7) return;
        String name = entryName(v);
        String cls = v.getClass().getSimpleName().toLowerCase();
        Drawable bg = v.getBackground();

        boolean targetByName = name.equals("volume_dialog_background")
                || name.equals("ringer_buttons_background")
                || name.contains("volume_row_slider")
                || name.contains("volume_panel")
                || name.contains("volume_dialog_container")
                || name.contains("volume_background");
        boolean targetPanel = (bg instanceof GradientDrawable || bg instanceof LayerDrawable)
                && v.getWidth() > 0 && v.getHeight() > 0
                && !cls.contains("button") && !cls.contains("image") && !cls.contains("text")
                && !name.contains("thumb") && !name.contains("progress")
                && (targetByName || (v instanceof ViewGroup && v.getHeight() > v.getResources().getDisplayMetrics().density * 44));

        if (targetPanel && !(bg instanceof VolumeGlassDrawable)) {
            float radiusPx = extractRadius(bg, 26f * v.getResources().getDisplayMetrics().density);
            Drawable blur = blurOf(v, BLUR_PX, radiusPx);
            v.setBackground(new VolumeGlassDrawable(blur, tintColor, radiusPx, dark, rimStrength, glintStrength, brightFactor));
        } else if (bg instanceof VolumeGlassDrawable) {
            float radiusPx = ((VolumeGlassDrawable) bg).radius;
            Drawable blur = blurOf(v, BLUR_PX, radiusPx);
            ((VolumeGlassDrawable) bg).update(blur, tintColor, dark, rimStrength, glintStrength, brightFactor);
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                walkAndApply(vg.getChildAt(i), tintColor, rimStrength, glintStrength, brightFactor, dark, depth + 1);
            }
        }
    }

    private static float extractRadius(Drawable bg, float fallback) {
        if (bg instanceof GradientDrawable) {
            float r = ((GradientDrawable) bg).getCornerRadius();
            if (r > 0) return r;
            float[] radii = ((GradientDrawable) bg).getCornerRadii();
            if (radii != null && radii.length > 0 && radii[0] > 0) return radii[0];
        }
        return fallback;
    }

    private static String entryName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "";
        try { return v.getResources().getResourceEntryName(id); } catch (Throwable ignored) { return ""; }
    }

    private static float readFloat(String key, float def) {
        try {
            String raw = ConfigClient.override(key);
            if (raw != null && !raw.isEmpty()) return Float.parseFloat(raw.trim());
        } catch (Throwable ignored) {}
        return def;
    }

    private static int readRgba(String key, int defArgb) {
        try {
            String raw = ConfigClient.override(key);
            if (raw != null && raw.trim().length() == 8) {
                long rgba = Long.parseLong(raw.trim(), 16);
                int r = (int) ((rgba >> 24) & 0xFF);
                int g = (int) ((rgba >> 16) & 0xFF);
                int b = (int) ((rgba >> 8) & 0xFF);
                int a = (int) (rgba & 0xFF);
                return Color.argb(a, r, g, b);
            }
        } catch (Throwable ignored) {}
        return defArgb;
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
            try { blur.getClass().getMethod("setBlurRadius", int.class).invoke(blur, blurPx); } catch (Throwable ignored) {}
            try { blur.getClass().getMethod("setCornerRadius", float.class).invoke(blur, radiusPx); } catch (Throwable ignored) {}
        }
        return blur;
    }

    private static final class VolumeGlassDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rect = new RectF();
        private Drawable blur;
        private int tintColor;
        final float radius;
        private boolean dark;
        private float rimStrength;
        private float glintStrength;
        private float brightFactor;

        VolumeGlassDrawable(Drawable blur, int tintColor, float radius, boolean dark,
                            float rimStrength, float glintStrength, float brightFactor) {
            this.blur = blur;
            this.tintColor = tintColor;
            this.radius = radius;
            this.dark = dark;
            this.rimStrength = rimStrength;
            this.glintStrength = glintStrength;
            this.brightFactor = brightFactor;
            fillPaint.setStyle(Paint.Style.FILL);
            sheenPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
            sepPaint.setStyle(Paint.Style.STROKE);
        }

        void update(Drawable blur, int tintColor, boolean dark, float rimStrength,
                    float glintStrength, float brightFactor) {
            if (this.blur == blur && this.tintColor == tintColor && this.dark == dark
                    && this.rimStrength == rimStrength && this.glintStrength == glintStrength
                    && Math.abs(this.brightFactor - brightFactor) < 0.02f) return;
            this.blur = blur;
            this.tintColor = tintColor;
            this.dark = dark;
            this.rimStrength = rimStrength;
            this.glintStrength = glintStrength;
            this.brightFactor = brightFactor;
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

            int sheenA = Math.round(Math.min(1f, glintStrength) * 64);
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{Color.argb(sheenA, 255, 255, 255), 0x00FFFFFF},
                    new float[]{0f, 0.45f}, Shader.TileMode.CLAMP));

            rimPaint.setStrokeWidth(2.0f);
            float rScale = Math.max(0f, Math.min(1f, rimStrength * 1.4f));
            int rimTop = Color.argb(Math.round((dark ? 165 : 220) * rScale), 255, 255, 255);
            int rimMid = Color.argb(Math.round((dark ? 36 : 55) * rScale), 255, 255, 255);
            int rimBot = Color.argb(Math.round((dark ? 70 : 105) * rScale), 255, 255, 255);
            rimPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{rimTop, rimMid, rimBot}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));

            sepPaint.setStrokeWidth(1.5f);
            sepPaint.setColor(Color.argb(Math.round(brightFactor * 44f), 0, 0, 0));
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            if (blur != null) {
                try { blur.setBounds(b); blur.draw(canvas); } catch (Throwable ignored) {}
            }
            canvas.drawPath(clipPath, fillPaint);
            if (glintStrength > 0.01f) canvas.drawPath(clipPath, sheenPaint);
            if (brightFactor > 0.05f) canvas.drawPath(clipPath, sepPaint);
            if (rimStrength > 0.01f) canvas.drawPath(clipPath, rimPaint);
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
