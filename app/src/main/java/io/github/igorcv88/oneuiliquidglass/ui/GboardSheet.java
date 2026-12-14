package io.github.igorcv88.oneuiliquidglass.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigRepository;
import io.github.igorcv88.oneuiliquidglass.ui.kit.*;

/** Customization sheet for Gboard Samsung Liquid Glass (Tint + Glass sliders + live preview). */
public final class GboardSheet extends Sheet {
    public static final String KEY_ENABLED = "gboard.enabled";
    public static final String KEY_FOLLOW_PROFILE = "gboard.follow_profile";
    public static final String KEY_PANEL_TINT = "gboard.panel_tint";
    public static final String KEY_KEY_TINT = "gboard.key_tint";
    public static final String KEY_ACCENT_TINT = "gboard.accent_tint";
    public static final String KEY_BLUR = "gboard.blur";
    public static final String KEY_REFLECTION = "gboard.reflection";
    public static final String KEY_RIM = "gboard.rim";

    public static final int DEF_PANEL_TINT = 50;
    public static final int DEF_KEY_TINT = 25;
    public static final int DEF_ACCENT_TINT = 57;
    public static final int DEF_BLUR = 25;
    public static final int DEF_REFLECTION = 43;
    public static final int DEF_RIM = 0;

    private final SharedPreferences prefs;
    private final PreviewView preview;
    private final List<View> controls = new ArrayList<>();
    private final Toggle enabledToggle;
    private final Toggle followToggle;

    public GboardSheet(Host host) {
        super(host.activity(), host.theme(), "Gboard Samsung");
        Activity a = host.activity();
        prefs = Config.open(a);

        // Live mini-keyboard preview card
        FrameLayout previewCard = new FrameLayout(a);
        previewCard.setBackground(Ui.rounded(t.surfaceLow, t.dpf(22)));
        previewCard.setClipToOutline(true);
        preview = new PreviewView(a);
        previewCard.addView(preview, new FrameLayout.LayoutParams(-1, t.dp(156)));
        body().addView(previewCard, Ui.match(t.dp(4), t.dp(12)));

        // Master keyboard toggle + Follow SystemUI glass toggle
        LinearLayout gateCard = Ui.card(a, t);
        enabledToggle = new Toggle(a, t);
        boolean on = prefs.getBoolean(KEY_ENABLED, true);
        enabledToggle.set(on, false);
        LinearLayout gateRow = Ui.switchRow(a, t, null, "Enabled",
                "Glass Gboard Samsung keys and panel", enabledToggle);
        gateCard.addView(gateRow);

        gateCard.addView(Ui.divider(a, t, t.dp(18)));
        followToggle = new Toggle(a, t);
        boolean follow = prefs.getBoolean(KEY_FOLLOW_PROFILE, false);
        followToggle.set(follow, false);
        LinearLayout followRow = Ui.switchRow(a, t, null, "Follow SystemUI glass",
                "Use imported JSON profile instead of manual sliders", followToggle);
        gateCard.addView(followRow);
        body().addView(gateCard, Ui.match());

        // Tint section
        body().addView(Ui.section(a, t, "Tint"));
        LinearLayout tintCard = Ui.card(a, t);
        addSlider(a, tintCard, "Panel tint", KEY_PANEL_TINT, DEF_PANEL_TINT, false);
        addSlider(a, tintCard, "Key tint", KEY_KEY_TINT, DEF_KEY_TINT, true);
        addSlider(a, tintCard, "Accent key tint", KEY_ACCENT_TINT, DEF_ACCENT_TINT, true);
        body().addView(tintCard, Ui.match());

        // Glass section
        body().addView(Ui.section(a, t, "Glass"));
        LinearLayout glassCard = Ui.card(a, t);
        addSlider(a, glassCard, "Blur", KEY_BLUR, DEF_BLUR, false);
        addSlider(a, glassCard, "Reflection", KEY_REFLECTION, DEF_REFLECTION, true);
        addSlider(a, glassCard, "Rim", KEY_RIM, DEF_RIM, true);
        body().addView(glassCard, Ui.match(0, t.dp(12)));

        enabledToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_ENABLED, checked).apply();
            updateControlStates();
            preview.invalidate();
        });
        followToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_FOLLOW_PROFILE, checked).apply();
            updateControlStates();
            preview.invalidate();
        });
        updateControlStates();
    }

    private void updateControlStates() {
        boolean on = prefs.getBoolean(KEY_ENABLED, true);
        boolean follow = prefs.getBoolean(KEY_FOLLOW_PROFILE, false);
        Ui.enable(followToggle, on);
        boolean manualActive = on && !follow;
        for (View v : controls) Ui.enable(v, manualActive);
    }

    private void addSlider(Activity a, LinearLayout card, String label, String key, int defVal, boolean divider) {
        if (divider) card.addView(Ui.divider(a, t, t.dp(18)));

        LinearLayout block = Ui.column(a);
        block.setPadding(t.dp(18), t.dp(14), t.dp(14), t.dp(10));

        LinearLayout top = Ui.row(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(a, t, label, Theme.LABEL, t.ink, true);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        int cur = prefs.getInt(key, defVal);
        TextView pct = Ui.text(a, t, cur + "%", Theme.CAPTION, t.inkMuted, false);
        pct.setPadding(t.dp(8), 0, t.dp(6), 0);

        Slider slider = new Slider(a, t);
        slider.configure(100, defVal, false);
        slider.set(cur);
        slider.describe(label, v -> v + "%");

        FrameLayout reset = Ui.iconButton(a, t, Icon.RESET, t.inkMuted, "Reset " + label);
        reset.setOnClickListener(v -> {
            slider.set(defVal);
            pct.setText(defVal + "%");
            prefs.edit().putInt(key, defVal).apply();
            preview.invalidate();
        });

        top.addView(reset);
        top.addView(pct);
        block.addView(top, Ui.match());

        slider.listener(new Slider.Listener() {
            @Override public void start() {}
            @Override public void change(int index, boolean fromUser) {
                pct.setText(index + "%");
                if (fromUser) {
                    prefs.edit().putInt(key, index).apply();
                    preview.invalidate();
                }
            }
            @Override public void stop(int index) {
                prefs.edit().putInt(key, index).apply();
                preview.invalidate();
            }
        });
        block.addView(slider, Ui.match(t.dp(2), 0));
        card.addView(block, Ui.match());
        controls.add(block);
    }

    private static int readDesiredAlphaPct(SharedPreferences p, String key, int defPct) {
        String raw = p.getString(ConfigRepository.PREFIX + key, null);
        if (raw == null) return defPct;
        String s = raw.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 8) {
            try {
                int a = Integer.parseInt(s.substring(6, 8), 16);
                return Math.max(0, Math.min(100, Math.round(a * 100f / 255f)));
            } catch (Throwable ignored) {}
        }
        return defPct;
    }

    private static float readDesiredFloat(SharedPreferences p, String key, float def) {
        String raw = p.getString(ConfigRepository.PREFIX + key, null);
        if (raw == null || raw.trim().isEmpty()) return def;
        try { return Float.parseFloat(raw.trim()); } catch (Throwable ignored) { return def; }
    }

    /** Lightweight visual preview of the keyboard glass panel, keys, accent keys, reflection, and rim. */
    private final class PreviewView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        PreviewView(Context c) { super(c); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean enabled = prefs.getBoolean(KEY_ENABLED, true);
            boolean follow = prefs.getBoolean(KEY_FOLLOW_PROFILE, false);

            float panelTint = (follow ? readDesiredAlphaPct(prefs, "panelcolor", 14) : prefs.getInt(KEY_PANEL_TINT, DEF_PANEL_TINT)) / 100f;
            float keyTint = (follow ? readDesiredAlphaPct(prefs, "qs.tiledarkon", 35) : prefs.getInt(KEY_KEY_TINT, DEF_KEY_TINT)) / 100f;
            float accentTint = (follow ? readDesiredAlphaPct(prefs, "qs.sliderdarkcolor", 47) : prefs.getInt(KEY_ACCENT_TINT, DEF_ACCENT_TINT)) / 100f;
            float reflection = follow
                    ? Math.max(0f, Math.min(1f, readDesiredFloat(prefs, "qs.glint", 0.08f) * 1.5f))
                    : prefs.getInt(KEY_REFLECTION, DEF_REFLECTION) / 100f;
            float rim = follow
                    ? Math.max(0f, Math.min(1f, readDesiredFloat(prefs, "qs.darkrim", 0.26f)))
                    : prefs.getInt(KEY_RIM, DEF_RIM) / 100f;

            // Background with glowing orbs to show translucency
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, w, h, 0xFF0E1B2A, 0xFF0A121C, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, p);

            p.setShader(new RadialGradient(w * 0.34f, h * 0.58f, h * 0.45f, 0xCCBCE3FF, 0x00BCE3FF, Shader.TileMode.CLAMP));
            canvas.drawCircle(w * 0.34f, h * 0.58f, h * 0.45f, p);
            p.setShader(new RadialGradient(w * 0.78f, h * 0.48f, h * 0.34f, 0xCC4BA3FF, 0x004BA3FF, Shader.TileMode.CLAMP));
            canvas.drawCircle(w * 0.78f, h * 0.48f, h * 0.34f, p);
            p.setShader(null);

            // Keyboard panel silhouette
            float pw = w * 0.68f, ph = h * 0.72f;
            float pl = (w - pw) * 0.5f, pt = (h - ph) * 0.55f;
            float pr = h * 0.12f;
            r.set(pl, pt, pl + pw, pt + ph);

            int panelAlpha = enabled ? Math.round(40 + panelTint * 190) : 230;
            p.setColor(Color.argb(panelAlpha, 22, 26, 34));
            canvas.drawRoundRect(r, pr, pr, p);

            // Reflection sheen
            if (enabled && reflection > 0.01f) {
                int reflA = Math.round(reflection * 95);
                p.setShader(new LinearGradient(0, pt, 0, pt + ph,
                        new int[]{Color.argb(reflA, 255, 255, 255), 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
                canvas.drawRoundRect(r, pr, pr, p);
                p.setShader(null);
            }

            // Key rows
            float padX = pw * 0.05f, padY = ph * 0.10f, gap = pw * 0.025f;
            float kr = ph * 0.07f;
            int keyAlpha = enabled ? Math.round(30 + keyTint * 185) : 140;
            int accAlpha = enabled ? Math.round(55 + accentTint * 195) : 210;
            float rowH = (ph - padY * 2 - gap * 2) / 3f;

            // 2 letter rows (7 keys each)
            p.setColor(Color.argb(keyAlpha, 120, 130, 145));
            float keyW = (pw - padX * 2 - gap * 6) / 7f;
            for (int row = 0; row < 2; row++) {
                float y = pt + padY + row * (rowH + gap);
                for (int col = 0; col < 7; col++) {
                    float x = pl + padX + col * (keyW + gap);
                    r.set(x, y, x + keyW, y + rowH);
                    canvas.drawRoundRect(r, kr, kr, p);
                }
            }
            // Bottom row: left accent, spacebar, right accent
            float by = pt + padY + 2 * (rowH + gap);
            float sideW = (pw - padX * 2 - gap * 2) * 0.22f;
            float spaceW = (pw - padX * 2 - gap * 2) - sideW * 2;
            p.setColor(Color.argb(accAlpha, 30, 136, 229));
            r.set(pl + padX, by, pl + padX + sideW, by + rowH);
            canvas.drawRoundRect(r, kr, kr, p);
            r.set(pl + pw - padX - sideW, by, pl + pw - padX, by + rowH);
            canvas.drawRoundRect(r, kr, kr, p);
            p.setColor(Color.argb(keyAlpha, 120, 130, 145));
            r.set(pl + padX + sideW + gap, by, pl + padX + sideW + gap + spaceW, by + rowH);
            canvas.drawRoundRect(r, kr, kr, p);

            // Rim stroke
            if (enabled && rim > 0.01f) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(2f, h * 0.014f));
                p.setColor(Color.argb(Math.round(rim * 220), 255, 255, 255));
                r.set(pl, pt, pl + pw, pt + ph);
                canvas.drawRoundRect(r, pr, pr, p);
            }
        }
    }
}
