package io.github.igorcv88.oneuiliquidglass.hooks;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.CompoundButton;
import android.widget.SeekBar;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Applies translucent Liquid Glass styling to Settings preference cards and improves contrast on
 * switches/sliders when bright accents blend into light thumbs.
 */
public final class SettingsHooks {
    public static final String PACKAGE = "com.android.settings";
    public static final String KEY_ENABLED = "settings.enabled";
    private static final String TAG = "OULG_SETTINGS: ";
    private static final int MAX_CONSECUTIVE_ERRORS = 5;

    private static volatile boolean installed;
    private static volatile boolean tripped;
    private static volatile boolean lastEnabled = true;
    private static int consecutiveErrors;
    private static final Set<View> trackedDecors = Collections.newSetFromMap(new WeakHashMap<>());

    private SettingsHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (SettingsHooks.class) {
            if (installed) return;
            installed = true;
        }
        try {
            Class<?> actCls = XposedHelpers.findClass("android.app.Activity", cl);
            XposedBridge.hookAllMethods(actCls, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (tripped || !(param.thisObject instanceof Activity)) return;
                    Activity act = (Activity) param.thisObject;
                    if (!PACKAGE.equals(act.getPackageName())) return;
                    Window w = act.getWindow();
                    if (w == null) return;
                    View decor = w.getDecorView();
                    if (decor != null) decor.post(() -> track(decor));
                }
            });
            Probe.log("SETTINGS_HOOKS", "ready");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "install failed: " + t);
        }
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

    private static void track(View decor) {
        if (tripped || decor == null) return;
        if (trackedDecors.add(decor)) {
            decor.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    scan(decor);
                }
            });
            decor.getViewTreeObserver().addOnScrollChangedListener(new ViewTreeObserver.OnScrollChangedListener() {
                @Override public void onScrollChanged() {
                    scan(decor);
                }
            });
        }
        scan(decor);
    }

    private static void scan(View decor) {
        if (tripped || decor == null || !decor.isAttachedToWindow() || !isEnabled()) return;
        try {
            boolean dark = (decor.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            float rimStrength = readFloat(dark ? "qs.darkrim" : "qs.lightrim", 0f);
            float glintStrength = readFloat("qs.glint", 0f);
            int baseColor = dark
                    ? readRgba("qs.tiledarkon", 0x58141820)
                    : readRgba("qs.tilelighton", 0x48FFFFFF);
            int cardAlpha = Math.max(55, Math.min(130, Math.round(Color.alpha(baseColor) * 0.75f)));
            int cardFill = (baseColor & 0x00FFFFFF) | (cardAlpha << 24);
            float radiusPx = 22f * decor.getResources().getDisplayMetrics().density;

            walk(decor, cardFill, radiusPx, dark, rimStrength, glintStrength, false, 0);
            consecutiveErrors = 0;
        } catch (Throwable t) {
            if (++consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                tripped = true;
                XposedBridge.log(TAG + "circuit breaker tripped: " + t);
            }
        }
    }

    private static void walk(View v, int cardFill, float radiusPx, boolean dark,
                             float rimStrength, float glintStrength, boolean inList, int depth) {
        if (v == null || !v.isShown() || depth > 14) return;
        String cls = v.getClass().getName();
        boolean isList = inList || cls.contains("RecyclerView") || cls.endsWith("ListView");

        if (v instanceof CompoundButton && v.getClass().getSimpleName().contains("Switch")) {
            styleSwitch((CompoundButton) v, dark);
        } else if (v instanceof SeekBar) {
            styleSeekBar((SeekBar) v, dark);
        } else if (isList && v instanceof ViewGroup && v.getWidth() > 0 && v.getHeight() > 0) {
            Drawable bg = v.getBackground();
            if (bg instanceof CardGlassDrawable) {
                ((CardGlassDrawable) bg).update(cardFill, dark, rimStrength, glintStrength);
            } else if (isCardContainer(v, bg)) {
                float r = extractRadius(bg, radiusPx);
                v.setBackground(new CardGlassDrawable(cardFill, r, dark, rimStrength, glintStrength));
            }
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                walk(vg.getChildAt(i), cardFill, radiusPx, dark, rimStrength, glintStrength, isList, depth + 1);
            }
        }
    }

    private static boolean isCardContainer(View v, Drawable bg) {
        if (bg == null) return false;
        if (bg instanceof GradientDrawable) return true;
        if (bg instanceof ColorDrawable && ((ColorDrawable) bg).getAlpha() > 0) {
            float density = v.getResources().getDisplayMetrics().density;
            return v.getWidth() >= 200 * density && v.getHeight() >= 44 * density && v.getHeight() <= 260 * density;
        }
        return false;
    }

    private static void styleSwitch(CompoundButton sw, boolean dark) {
        try {
            if (!(sw instanceof android.widget.Switch)) return;
            android.widget.Switch s = (android.widget.Switch) sw;
            ColorStateList trackTint = s.getTrackTintList();
            if (trackTint == null) return;
            int color = trackTint.getColorForState(s.getDrawableState(), trackTint.getDefaultColor());
            if (isNearWhite(color)) {
                s.setTrackTintList(ColorStateList.valueOf(darken(color, dark ? 0.65f : 0.78f)));
                s.setTrackTintMode(PorterDuff.Mode.SRC_IN);
            }
        } catch (Throwable ignored) {}
    }

    private static void styleSeekBar(SeekBar bar, boolean dark) {
        try {
            ColorStateList bgTint = bar.getProgressBackgroundTintList();
            if (bgTint != null) {
                int c = bgTint.getDefaultColor();
                if (isNearWhite(c)) {
                    bar.setProgressBackgroundTintList(ColorStateList.valueOf(darken(c, dark ? 0.55f : 0.72f)));
                }
            }
        } catch (Throwable ignored) {}
    }

    private static boolean isNearWhite(int c) {
        return Color.alpha(c) > 80 && Color.red(c) > 215 && Color.green(c) > 215 && Color.blue(c) > 215;
    }

    private static int darken(int c, float factor) {
        return Color.argb(Color.alpha(c),
                Math.round(Color.red(c) * factor),
                Math.round(Color.green(c) * factor),
                Math.round(Color.blue(c) * factor));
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
                return Color.argb((int) (rgba & 0xFF), (int) ((rgba >> 24) & 0xFF),
                        (int) ((rgba >> 16) & 0xFF), (int) ((rgba >> 8) & 0xFF));
            }
        } catch (Throwable ignored) {}
        return defArgb;
    }

    private static final class CardGlassDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int fillColor;
        private float radius;
        private boolean dark;
        private float rimStrength;
        private float glintStrength;

        CardGlassDrawable(int fillColor, float radius, boolean dark, float rimStrength, float glintStrength) {
            this.fillColor = fillColor;
            this.radius = radius;
            this.dark = dark;
            this.rimStrength = rimStrength;
            this.glintStrength = glintStrength;
            fillPaint.setStyle(Paint.Style.FILL);
            sheenPaint.setStyle(Paint.Style.FILL);
            rimPaint.setStyle(Paint.Style.STROKE);
        }

        void update(int fillColor, boolean dark, float rimStrength, float glintStrength) {
            if (this.fillColor == fillColor && this.dark == dark
                    && Math.abs(this.rimStrength - rimStrength) < 0.01f
                    && Math.abs(this.glintStrength - glintStrength) < 0.01f) return;
            this.fillColor = fillColor;
            this.dark = dark;
            this.rimStrength = rimStrength;
            this.glintStrength = glintStrength;
            rebuild(getBounds());
            invalidateSelf();
        }

        @Override protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            rebuild(bounds);
        }

        private void rebuild(Rect b) {
            if (b.isEmpty()) return;
            rect.set(b.left + 0.5f, b.top + 0.5f, b.right - 0.5f, b.bottom - 0.5f);
            fillPaint.setColor(fillColor);

            int sheenA = Math.round(Math.min(1f, glintStrength) * 44f);
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{Color.argb(sheenA, 255, 255, 255), 0x00FFFFFF},
                    new float[]{0f, 0.45f}, Shader.TileMode.CLAMP));

            rimPaint.setStrokeWidth(1.5f);
            float rScale = Math.max(0f, Math.min(1f, rimStrength * 1.2f));
            rimPaint.setColor(Color.argb(Math.round((dark ? 110 : 160) * rScale), 255, 255, 255));
        }

        @Override public void draw(Canvas canvas) {
            if (rect.isEmpty()) return;
            canvas.drawRoundRect(rect, radius, radius, fillPaint);
            if (glintStrength > 0.01f) canvas.drawRoundRect(rect, radius, radius, sheenPaint);
            if (rimStrength > 0.01f) canvas.drawRoundRect(rect, radius, radius, rimPaint);
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { fillPaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
