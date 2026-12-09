package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.TextView;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigClient;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Blends notification Smart Reply pills and action buttons with the parent glass notification
 * row using the active profile's tint, rim, and glint settings.
 */
public final class ActionChipHooks {
    public static final String KEY_ENABLED = "chips.enabled";
    private static final String TAG = "OULG_CHIPS: ";
    private static final String SMART_REPLY_VIEW = "com.android.systemui.statusbar.policy.SmartReplyView";
    private static final String ACTION_LIST_LAYOUT = "com.android.internal.widget.NotificationActionListLayout";
    private static final int MAX_CONSECUTIVE_ERRORS = 5;

    private static volatile boolean installed;
    private static volatile boolean tripped;
    private static volatile boolean lastEnabled = false;
    private static int consecutiveErrors;

    private ActionChipHooks() {}

    public static void install(ClassLoader cl) {
        synchronized (ActionChipHooks.class) {
            if (installed) return;
            installed = true;
        }
        XC_MethodHook onContainer = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (tripped || !(param.thisObject instanceof ViewGroup)) return;
                ViewGroup vg = (ViewGroup) param.thisObject;
                vg.post(() -> styleContainer(vg));
            }
        };
        int hooked = 0;
        try {
            Class<?> srv = XposedHelpers.findClass(SMART_REPLY_VIEW, cl);
            XposedBridge.hookAllMethods(srv, "onLayout", onContainer);
            XposedBridge.hookAllMethods(srv, "onAttachedToWindow", onContainer);
            hooked++;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "SmartReplyView hook skipped: " + t.getMessage());
        }
        try {
            Class<?> nall = XposedHelpers.findClass(ACTION_LIST_LAYOUT, cl);
            XposedBridge.hookAllMethods(nall, "onLayout", onContainer);
            XposedBridge.hookAllMethods(nall, "onAttachedToWindow", onContainer);
            hooked++;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "NotificationActionListLayout hook skipped: " + t.getMessage());
        }
        Probe.log("ACTION_CHIP_HOOKS", "ready targets=" + hooked);
    }

    static boolean isEnabled() {
        try {
            XSharedPreferences prefs = new XSharedPreferences(Config.PACKAGE, Config.PREFS);
            prefs.reload();
            if (prefs.getFile().canRead()) {
                lastEnabled = prefs.getBoolean(Config.KEY_ENABLED, false)
                        && prefs.getBoolean(KEY_ENABLED, true);
            } else { lastEnabled = "1".equals(ConfigClient.override("enabled")); }
        } catch (Throwable ignored) {}
        return lastEnabled;
    }

    private static boolean insideNotificationRow(View v) {
        ViewParent p = v.getParent();
        for (int depth = 0; p instanceof View && depth < 24; depth++) {
            if (p.getClass().getName().endsWith("ExpandableNotificationRow")) return true;
            p = p.getParent();
        }
        return false;
    }

    private static void styleContainer(ViewGroup container) {
        if (tripped || container == null || !container.isAttachedToWindow() || !isEnabled()) return;
        if (!insideNotificationRow(container)) return;
        try {
            boolean dark = (container.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            float rimStrength = readFloat(dark ? "qs.darkrim" : "qs.lightrim", 0f);
            float glintStrength = readFloat("qs.glint", 0f);
            int baseColor = dark
                    ? readRgba("qs.tiledarkon", 0x5A10141A)
                    : readRgba("qs.tilelighton", 0x48FFFFFF);
            int chipAlpha = Math.max(48, Math.min(115, Math.round(Color.alpha(baseColor) * 0.65f)));
            int fillColor = (baseColor & 0x00FFFFFF) | (chipAlpha << 24);
            int rippleColor = dark ? 0x33FFFFFF : 0x26000000;

            boolean isSmartReply = container.getClass().getName().endsWith("SmartReplyView");
            for (int i = 0; i < container.getChildCount(); i++) {
                View child = container.getChildAt(i);
                if (!(child instanceof Button) || !child.isShown() || child.getHeight() <= 0) continue;
                // Only style pill-backed chips (SmartReply buttons or emphasized action buttons with a background)
                Drawable bg = child.getBackground();
                if (!isSmartReply && bg == null) continue;
                applyChip((Button) child, fillColor, rippleColor, dark, rimStrength, glintStrength);
            }
            consecutiveErrors = 0;
        } catch (Throwable t) {
            if (++consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                tripped = true;
                XposedBridge.log(TAG + "circuit breaker tripped: " + t);
            }
        }
    }

    private static void applyChip(Button btn, int fillColor, int rippleColor, boolean dark,
                                  float rimStrength, float glintStrength) {
        Drawable bg = btn.getBackground();
        if (bg instanceof RippleDrawable) {
            Drawable content = ((RippleDrawable) bg).getNumberOfLayers() > 0
                    ? ((RippleDrawable) bg).getDrawable(0) : null;
            if (content instanceof ChipGlassDrawable) {
                ((ChipGlassDrawable) content).update(fillColor, dark, rimStrength, glintStrength);
                return;
            }
        } else if (bg instanceof ChipGlassDrawable) {
            ((ChipGlassDrawable) bg).update(fillColor, dark, rimStrength, glintStrength);
            return;
        }

        float radius = btn.getHeight() * 0.5f;
        if (bg instanceof GradientDrawable) {
            float gr = ((GradientDrawable) bg).getCornerRadius();
            if (gr > 0f) radius = gr;
        }
        ChipGlassDrawable glass = new ChipGlassDrawable(fillColor, radius, dark, rimStrength, glintStrength);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), glass, mask));
        btn.setBackgroundTintList(null);

        if (btn instanceof TextView) {
            int tc = btn.getCurrentTextColor();
            boolean looksDarkText = (Color.red(tc) + Color.green(tc) + Color.blue(tc)) < 320;
            if (dark && looksDarkText) btn.setTextColor(0xF2FFFFFF);
            else if (!dark && !looksDarkText) btn.setTextColor(0xE6111318);
        }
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

    private static final class ChipGlassDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int fillColor;
        private float radius;
        private boolean dark;
        private float rimStrength;
        private float glintStrength;

        ChipGlassDrawable(int fillColor, float radius, boolean dark, float rimStrength, float glintStrength) {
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
            rect.set(b.left + 0.75f, b.top + 0.75f, b.right - 0.75f, b.bottom - 0.75f);
            float r = Math.min(radius, Math.min(rect.width(), rect.height()) * 0.5f);
            radius = r;
            fillPaint.setColor(fillColor);

            int sheenA = Math.round(Math.min(1f, glintStrength) * 52f);
            sheenPaint.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{Color.argb(sheenA, 255, 255, 255), 0x00FFFFFF},
                    new float[]{0f, 0.5f}, Shader.TileMode.CLAMP));

            rimPaint.setStrokeWidth(1.5f);
            float rScale = Math.max(0f, Math.min(1f, rimStrength * 1.2f));
            rimPaint.setColor(Color.argb(Math.round((dark ? 115 : 165) * rScale), 255, 255, 255));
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
