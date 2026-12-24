package io.github.igorcv88.oneuiliquidglass.ui;

import android.animation.ValueAnimator;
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
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.config.ConfigRepository;
import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardGlassShader;
import io.github.igorcv88.oneuiliquidglass.hooks.keyboard.KeyboardSuggestionAnimator;
import io.github.igorcv88.oneuiliquidglass.ui.keyboard.SmoothSuggestionsStudioView;
import io.github.igorcv88.oneuiliquidglass.ui.kit.*;

/**
 * Full Liquid Glass customization sheet for Samsung Keyboard, matching the controls from
 * vortexnode/GboardSamsung (AGSL keycaps, pressed-key lens, jelly spring, tilt-reactive light,
 * blur, backdrop density, popup density, thickness, depth, refraction, press squish, edge glare
 * & rim, glass body tint, chromatic dispersion, smooth suggestion animations, and reset to defaults)
 * plus existing One UI Liquid Glass profile integration.
 */
public final class KeyboardSheet extends Sheet {
    public static final String KEY_ENABLED = "kb.enabled";
    public static final String KEY_FOLLOW_PROFILE = "kb.follow_profile";
    public static final String KEY_PANEL_TINT = "kb.panel_tint";
    public static final String KEY_KEY_TINT = "kb.key_tint";
    public static final String KEY_ACCENT_TINT = "kb.accent_tint";
    public static final String KEY_BLUR = "kb.blur";
    public static final String KEY_REFLECTION = "kb.reflection";
    public static final String KEY_RIM = "kb.rim";

    // GboardSamsung Liquid Glass feature keys
    public static final String KEY_LENS_ENABLED = "kb.lens_enabled";
    public static final String KEY_JELLY_ENABLED = "kb.jelly_enabled";
    public static final String KEY_TILT_LIGHT = "kb.tilt_light";
    public static final String KEY_POPUP_OPACITY_ENABLED = "kb.popup_opacity_enabled";
    public static final String KEY_POPUP_OPACITY = "kb.popup_opacity";
    public static final String KEY_THICKNESS = "kb.thickness";
    public static final String KEY_DEPTH = "kb.depth";
    public static final String KEY_REFRACTION = "kb.refraction";
    public static final String KEY_PRESS_SQUISH = "kb.press_squish";
    public static final String KEY_DISPERSION = "kb.dispersion";
    public static final String KEY_SMOOTH_SUGGESTIONS = "kb.smooth_suggestions";
    public static final String KEY_SMOOTH_SUGGESTIONS_STYLE = "kb.smooth_suggestions_style";

    // Min bounds matching screenshot controls
    public static final int MIN_EDGE_GLARE = 20;
    public static final int MIN_BODY_TINT = 20;

    // Recommended defaults (matching vortexnode/GboardSamsung v20 defaults)
    public static final boolean DEF_LENS_ENABLED = true;
    public static final boolean DEF_JELLY_ENABLED = true;
    public static final boolean DEF_TILT_LIGHT = false;
    public static final int DEF_BLUR = 45;
    public static final int DEF_PANEL_TINT = 52;
    public static final boolean DEF_POPUP_OPACITY_ENABLED = false;
    public static final int DEF_POPUP_OPACITY = 95;
    public static final int DEF_THICKNESS = 58;
    public static final int DEF_DEPTH = 52;
    public static final int DEF_REFRACTION = 48;
    public static final int DEF_PRESS_SQUISH = 60;
    public static final int DEF_RIM = 92;
    public static final int DEF_KEY_TINT = 78;
    public static final int DEF_DISPERSION = 64;
    public static final int DEF_ACCENT_TINT = 57;
    public static final int DEF_REFLECTION = 43;
    public static final boolean DEF_SMOOTH_SUGGESTIONS = KeyboardSuggestionAnimator.DEF_ENABLED;
    public static final int DEF_SMOOTH_SUGGESTIONS_STYLE = KeyboardSuggestionAnimator.DEF_STYLE;

    private final Host host;
    private final SharedPreferences prefs;
    private final PreviewView preview;
    private final List<View> glassControls = new ArrayList<>();
    private final List<View> manualTintControls = new ArrayList<>();
    private final List<SliderBinding> sliderBindings = new ArrayList<>();

    private final Toggle enabledToggle;
    private final Toggle lensToggle;
    private final Toggle jellyToggle;
    private final Toggle tiltToggle;
    private final Toggle customPopupToggle;
    private final Toggle smoothSuggestionsToggle;
    private final SmoothSuggestionsStudioView suggestionsStudio;
    private final Toggle followToggle;
    private View popupDensityRow;
    private View refractionRow;
    private View pressSquishRow;

    private static final class SliderBinding {
        final String key;
        final int minVal;
        final int defVal;
        final Slider slider;
        final TextView pct;

        SliderBinding(String key, int minVal, int defVal, Slider slider, TextView pct) {
            this.key = key;
            this.minVal = minVal;
            this.defVal = defVal;
            this.slider = slider;
            this.pct = pct;
        }

        void applyDefault() {
            slider.set(defVal - minVal);
            pct.setText(defVal + "%");
        }
    }

    public KeyboardSheet(Host host) {
        super(host.activity(), host.theme(), "Samsung Keyboard");
        this.host = host;
        Activity a = host.activity();
        prefs = Config.open(a);

        // Live interactive mini-keyboard preview (tap any key to test jelly spring & popup density)
        FrameLayout previewCard = new FrameLayout(a);
        previewCard.setBackground(Ui.rounded(t.surfaceLow, t.dpf(22)));
        previewCard.setClipToOutline(true);
        preview = new PreviewView(a);
        previewCard.addView(preview, new FrameLayout.LayoutParams(-1, t.dp(208)));
        body().addView(previewCard, Ui.match(t.dp(4), t.dp(12)));

        // Master toggle card: Use Liquid Glass Keys
        LinearLayout masterCard = Ui.card(a, t);
        enabledToggle = new Toggle(a, t);
        enabledToggle.set(prefs.getBoolean(KEY_ENABLED, true), false);
        masterCard.addView(Ui.switchRow(a, t, null,
                "Use Liquid Glass Keys",
                "Draw keys as transparent glass lenses (automatically disables conflicting key backgrounds).",
                enabledToggle));
        body().addView(masterCard, Ui.match(0, t.dp(8)));

        // Liquid Glass section
        body().addView(Ui.section(a, t, "Liquid Glass"));

        // Effect compatibility info card
        LinearLayout compatCard = Ui.card(a, t);
        LinearLayout compatBody = Ui.column(a);
        compatBody.setPadding(t.dp(18), t.dp(14), t.dp(18), t.dp(14));
        compatBody.addView(Ui.text(a, t, "Effect compatibility", Theme.LABEL, t.ink, true));
        TextView compatDesc = Ui.text(a, t,
                "Incompatible: Frosted Glass, AMOLED Black, Key Press Effects visuals, and Toolbar Round Chips (disabled automatically). Compatible: Custom Key Sounds, Smooth Suggestions, and Text Shortcuts.",
                Theme.CAPTION, t.inkMuted, false);
        LinearLayout.LayoutParams descLp = Ui.match(t.dp(4), 0);
        compatBody.addView(compatDesc, descLp);
        compatCard.addView(compatBody, Ui.match());
        body().addView(compatCard, Ui.match(0, t.dp(10)));

        // Feature toggles
        lensToggle = addToggleCard(a, "Pressed-key lens",
                "Magnify and refract the letter on the pressed key (Android 13+)",
                KEY_LENS_ENABLED, DEF_LENS_ENABLED);
        jellyToggle = addToggleCard(a, "Jelly press spring",
                "Adds an elastic bounce when pressing and releasing a key; the key compresses under your finger and springs back smoothly",
                KEY_JELLY_ENABLED, DEF_JELLY_ENABLED);
        tiltToggle = addToggleCard(a, "Tilt-reactive light",
                "Shift keycap glare using the gravity sensor (uses slightly more battery)",
                KEY_TILT_LIGHT, DEF_TILT_LIGHT);

        // Background blur & backdrop density
        addSliderCard(a, "Background blur",
                "Controls the blur radius of the app behind Liquid Glass (0% disables blur, 100% maximum blur)",
                KEY_BLUR, 0, 100, DEF_BLUR, true);
        addSliderCard(a, "Backdrop density",
                "Controls darkness of the transparent tint behind the keyboard panel (0% crystal clear, 100% dense smoky backdrop)",
                KEY_PANEL_TINT, 0, 100, DEF_PANEL_TINT, true);

        // Key popup density toggle + slider
        customPopupToggle = addToggleCard(a, "Custom key popup density",
                "Off by default to keep the standard glass popup (67% dark, 78% light). Turn on to adjust opacity manually.",
                KEY_POPUP_OPACITY_ENABLED, DEF_POPUP_OPACITY_ENABLED);
        popupDensityRow = addSliderCard(a, "Key popup density",
                "Controls opacity of the key-press popup background (higher values stop neighboring letters from showing through)",
                KEY_POPUP_OPACITY, 0, 100, DEF_POPUP_OPACITY, false);

        // Optical tuning sliders
        addSliderCard(a, "Thickness",
                "Controls the width of the bright glass bevel around each key; higher gives thicker glass edges, lower makes them razor-thin",
                KEY_THICKNESS, 0, 100, DEF_THICKNESS, false);
        addSliderCard(a, "Depth",
                "Controls the inner shadows and 3D volume inside each glass keycap; higher increases recess depth, lower makes keys flatter",
                KEY_DEPTH, 0, 100, DEF_DEPTH, false);
        refractionRow = addSliderCard(a, "Refraction",
                "Controls optical magnification and glass warping under your finger when pressing a key (Android 13+)",
                KEY_REFRACTION, 0, 100, DEF_REFRACTION, false);
        pressSquishRow = addSliderCard(a, "Press squish",
                "Controls how much the key stretches, compresses, and leans toward your finger on tap",
                KEY_PRESS_SQUISH, 0, 100, DEF_PRESS_SQUISH, false);
        addSliderCard(a, "Edge glare & rim",
                "Brightness of the glass rim and specular highlights (20-100%)",
                KEY_RIM, MIN_EDGE_GLARE, 100, DEF_RIM, true);
        addSliderCard(a, "Glass body tint",
                "Density of the smoky glass tint inside each key (20-100%)",
                KEY_KEY_TINT, MIN_BODY_TINT, 100, DEF_KEY_TINT, true);
        addSliderCard(a, "Chromatic dispersion",
                "Prismatic rainbow fringe around key edges and pressed lens (0-100%)",
                KEY_DISPERSION, 0, 100, DEF_DISPERSION, false);

        // Smooth suggestion animations section (matching vortexnode/GboardSamsung)
        body().addView(Ui.section(a, t, "Smooth suggestion animations"));
        smoothSuggestionsToggle = addToggleCard(a, "Smooth suggestion animations",
                "Add a subtle fade and slide animation when suggestion words update in the top strip.",
                KEY_SMOOTH_SUGGESTIONS, DEF_SMOOTH_SUGGESTIONS);
        LinearLayout studioCard = Ui.card(a, t);
        studioCard.setPadding(t.dp(12), t.dp(12), t.dp(12), t.dp(12));
        suggestionsStudio = new SmoothSuggestionsStudioView(
                a,
                t.dark,
                () -> prefs.getInt(KEY_SMOOTH_SUGGESTIONS_STYLE, DEF_SMOOTH_SUGGESTIONS_STYLE),
                style -> {
                    prefs.edit()
                            .putInt(KEY_SMOOTH_SUGGESTIONS_STYLE, style)
                            .putBoolean(KEY_SMOOTH_SUGGESTIONS, true)
                            .apply();
                    smoothSuggestionsToggle.set(true, true);
                    updateControlStates();
                });
        studioCard.addView(suggestionsStudio.root, Ui.match());
        body().addView(studioCard, Ui.match(0, t.dp(12)));

        // Reset all values to defaults
        LinearLayout resetCard = Ui.card(a, t);
        LinearLayout resetRow = Ui.listRow(a, t, Icon.RESET,
                "Reset all values to defaults",
                "Restore recommended sliders and toggles for Liquid Glass Keys",
                null);
        resetRow.setOnClickListener(v -> resetAllToDefaults());
        resetCard.addView(resetRow);
        body().addView(resetCard, Ui.match(0, t.dp(12)));

        // Legacy One UI Liquid Glass profile integration (preserved)
        body().addView(Ui.section(a, t, "One UI profile integration"));
        LinearLayout profileCard = Ui.card(a, t);
        followToggle = new Toggle(a, t);
        followToggle.set(prefs.getBoolean(KEY_FOLLOW_PROFILE, false), false);
        profileCard.addView(Ui.switchRow(a, t, null, "Follow SystemUI glass",
                "Use imported JSON profile instead of manual tint/blur/rim sliders", followToggle));
        addInlineSlider(a, profileCard, "Accent key tint", KEY_ACCENT_TINT, 0, 100, DEF_ACCENT_TINT);
        addInlineSlider(a, profileCard, "Reflection", KEY_REFLECTION, 0, 100, DEF_REFLECTION);
        body().addView(profileCard, Ui.match(0, t.dp(14)));

        // Listeners
        enabledToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_ENABLED, checked).apply();
            updateControlStates();
            preview.invalidate();
        });
        lensToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_LENS_ENABLED, checked).apply();
            updateControlStates();
            preview.invalidate();
        });
        jellyToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_JELLY_ENABLED, checked).apply();
            updateControlStates();
            preview.invalidate();
        });
        tiltToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_TILT_LIGHT, checked).apply();
            preview.invalidate();
        });
        customPopupToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_POPUP_OPACITY_ENABLED, checked).apply();
            updateControlStates();
            preview.invalidate();
        });
        smoothSuggestionsToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_SMOOTH_SUGGESTIONS, checked).apply();
            updateControlStates();
        });
        followToggle.listener((tg, checked) -> {
            prefs.edit().putBoolean(KEY_FOLLOW_PROFILE, checked).apply();
            updateControlStates();
            preview.invalidate();
        });

        updateControlStates();
    }

    private void resetAllToDefaults() {
        prefs.edit()
                .putBoolean(KEY_LENS_ENABLED, DEF_LENS_ENABLED)
                .putBoolean(KEY_JELLY_ENABLED, DEF_JELLY_ENABLED)
                .putBoolean(KEY_TILT_LIGHT, DEF_TILT_LIGHT)
                .putBoolean(KEY_POPUP_OPACITY_ENABLED, DEF_POPUP_OPACITY_ENABLED)
                .putBoolean(KEY_SMOOTH_SUGGESTIONS, DEF_SMOOTH_SUGGESTIONS)
                .putInt(KEY_SMOOTH_SUGGESTIONS_STYLE, DEF_SMOOTH_SUGGESTIONS_STYLE)
                .putInt(KEY_BLUR, DEF_BLUR)
                .putInt(KEY_PANEL_TINT, DEF_PANEL_TINT)
                .putInt(KEY_POPUP_OPACITY, DEF_POPUP_OPACITY)
                .putInt(KEY_THICKNESS, DEF_THICKNESS)
                .putInt(KEY_DEPTH, DEF_DEPTH)
                .putInt(KEY_REFRACTION, DEF_REFRACTION)
                .putInt(KEY_PRESS_SQUISH, DEF_PRESS_SQUISH)
                .putInt(KEY_RIM, DEF_RIM)
                .putInt(KEY_KEY_TINT, DEF_KEY_TINT)
                .putInt(KEY_DISPERSION, DEF_DISPERSION)
                .putInt(KEY_ACCENT_TINT, DEF_ACCENT_TINT)
                .putInt(KEY_REFLECTION, DEF_REFLECTION)
                .apply();
        lensToggle.set(DEF_LENS_ENABLED, true);
        jellyToggle.set(DEF_JELLY_ENABLED, true);
        tiltToggle.set(DEF_TILT_LIGHT, true);
        customPopupToggle.set(DEF_POPUP_OPACITY_ENABLED, true);
        smoothSuggestionsToggle.set(DEF_SMOOTH_SUGGESTIONS, true);
        suggestionsStudio.refresh();
        for (SliderBinding b : sliderBindings) b.applyDefault();
        updateControlStates();
        preview.invalidate();
        host.feedback("Liquid Glass defaults restored");
    }

    private void updateControlStates() {
        boolean on = prefs.getBoolean(KEY_ENABLED, true);
        boolean follow = prefs.getBoolean(KEY_FOLLOW_PROFILE, false);
        boolean customPopup = prefs.getBoolean(KEY_POPUP_OPACITY_ENABLED, DEF_POPUP_OPACITY_ENABLED);
        boolean smoothOn = prefs.getBoolean(KEY_SMOOTH_SUGGESTIONS, DEF_SMOOTH_SUGGESTIONS);
        boolean lensOn = prefs.getBoolean(KEY_LENS_ENABLED, DEF_LENS_ENABLED);
        boolean jellyOn = prefs.getBoolean(KEY_JELLY_ENABLED, DEF_JELLY_ENABLED);
        boolean api33 = Build.VERSION.SDK_INT >= 33;

        for (View v : glassControls) Ui.enable(v, on);
        for (View v : manualTintControls) Ui.enable(v, on && !follow);
        Ui.enable(followToggle, on);
        if (popupDensityRow != null) Ui.enable(popupDensityRow, on && customPopup);
        if (refractionRow != null) Ui.enable(refractionRow, on && lensOn && api33);
        if (pressSquishRow != null) Ui.enable(pressSquishRow, on && jellyOn);
        if (suggestionsStudio != null) Ui.enable(suggestionsStudio.root, on && smoothOn);
    }

    private Toggle addToggleCard(Activity a, String title, String subtitle, String key, boolean defVal) {
        LinearLayout card = Ui.card(a, t);
        Toggle toggle = new Toggle(a, t);
        toggle.set(prefs.getBoolean(key, defVal), false);
        LinearLayout row = Ui.switchRow(a, t, null, title, subtitle, toggle);
        card.addView(row);
        body().addView(card, Ui.match(0, t.dp(10)));
        glassControls.add(card);
        return toggle;
    }

    private View addSliderCard(
            Activity a,
            String label,
            String subtitle,
            String key,
            int minVal,
            int maxVal,
            int defVal,
            boolean overriddenByProfile) {
        LinearLayout card = Ui.card(a, t);
        LinearLayout block = buildSliderBlock(a, label, subtitle, key, minVal, maxVal, defVal);
        card.addView(block, Ui.match());
        body().addView(card, Ui.match(0, t.dp(10)));
        if (overriddenByProfile) manualTintControls.add(card);
        else glassControls.add(card);
        return card;
    }

    private void addInlineSlider(
            Activity a,
            LinearLayout card,
            String label,
            String key,
            int minVal,
            int maxVal,
            int defVal) {
        card.addView(Ui.divider(a, t, t.dp(18)));
        LinearLayout block = buildSliderBlock(a, label, null, key, minVal, maxVal, defVal);
        card.addView(block, Ui.match());
        manualTintControls.add(block);
    }

    private LinearLayout buildSliderBlock(
            Activity a,
            String label,
            String subtitle,
            String key,
            int minVal,
            int maxVal,
            int defVal) {
        LinearLayout block = Ui.column(a);
        block.setPadding(t.dp(18), t.dp(14), t.dp(14), t.dp(10));

        LinearLayout top = Ui.row(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(a, t, label, Theme.LABEL, t.ink, true);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        int cur = Math.max(minVal, Math.min(maxVal, prefs.getInt(key, defVal)));
        TextView pct = Ui.text(a, t, cur + "%", Theme.CAPTION, t.inkMuted, false);
        pct.setPadding(t.dp(8), 0, t.dp(6), 0);

        Slider slider = new Slider(a, t);
        slider.configure(maxVal - minVal, defVal - minVal, false);
        slider.set(cur - minVal);
        slider.describe(label, v -> (minVal + v) + "%");

        FrameLayout reset = Ui.iconButton(a, t, Icon.RESET, t.inkMuted, "Reset " + label);
        reset.setOnClickListener(v -> {
            slider.set(defVal - minVal);
            pct.setText(defVal + "%");
            prefs.edit().putInt(key, defVal).apply();
            preview.invalidate();
        });

        top.addView(reset);
        top.addView(pct);
        block.addView(top, Ui.match());

        if (subtitle != null) {
            TextView sub = Ui.text(a, t, subtitle, Theme.CAPTION, t.inkMuted, false);
            LinearLayout.LayoutParams subLp = Ui.match(t.dp(2), t.dp(4));
            subLp.rightMargin = t.dp(6);
            block.addView(sub, subLp);
        }

        slider.listener(new Slider.Listener() {
            @Override public void start() {}
            @Override public void change(int index, boolean fromUser) {
                int val = minVal + index;
                pct.setText(val + "%");
                if (fromUser) {
                    prefs.edit().putInt(key, val).apply();
                    preview.invalidate();
                }
            }
            @Override public void stop(int index) {
                prefs.edit().putInt(key, minVal + index).apply();
                preview.invalidate();
            }
        });
        block.addView(slider, Ui.match(t.dp(2), 0));
        sliderBindings.add(new SliderBinding(key, minVal, defVal, slider, pct));
        return block;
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

    /** Interactive mini-keyboard preview reflecting glass tint, thickness, depth, glare, dispersion, popup, and jelly bounce. */
    private final class PreviewView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float pressAnim;
        private ValueAnimator bounce;

        PreviewView(Context c) {
            super(c);
            textP.setColor(Color.WHITE);
            textP.setTextAlign(Paint.Align.CENTER);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                animatePreview(true);
                return true;
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                animatePreview(false);
                performClick();
                return true;
            }
            return super.onTouchEvent(event);
        }

        @Override public boolean performClick() {
            return super.performClick();
        }

        private void animatePreview(boolean down) {
            if (bounce != null) bounce.cancel();
            bounce = ValueAnimator.ofFloat(pressAnim, down ? 1f : 0f);
            bounce.setDuration(down ? 90L : 420L);
            bounce.setInterpolator(down
                    ? new PathInterpolator(0.2f, 0f, 0f, 1f)
                    : new PathInterpolator(0.3f, 1.35f, 0.6f, 1f));
            bounce.addUpdateListener(a -> {
                pressAnim = (Float) a.getAnimatedValue();
                invalidate();
            });
            bounce.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean enabled = prefs.getBoolean(KEY_ENABLED, true);
            boolean follow = prefs.getBoolean(KEY_FOLLOW_PROFILE, false);
            boolean jelly = prefs.getBoolean(KEY_JELLY_ENABLED, DEF_JELLY_ENABLED);
            boolean customPopup = prefs.getBoolean(KEY_POPUP_OPACITY_ENABLED, DEF_POPUP_OPACITY_ENABLED);
            int popupPct = prefs.getInt(KEY_POPUP_OPACITY, DEF_POPUP_OPACITY);

            float panelTint = (follow ? readDesiredAlphaPct(prefs, "panelcolor", 14) : prefs.getInt(KEY_PANEL_TINT, DEF_PANEL_TINT)) / 100f;
            float keyTint = (follow ? readDesiredAlphaPct(prefs, "qs.tiledarkon", 35) : prefs.getInt(KEY_KEY_TINT, DEF_KEY_TINT)) / 100f;
            float accentTint = (follow ? readDesiredAlphaPct(prefs, "qs.sliderdarkcolor", 47) : prefs.getInt(KEY_ACCENT_TINT, DEF_ACCENT_TINT)) / 100f;
            float rim = prefs.getInt(KEY_RIM, DEF_RIM) / 100f;
            float disp = prefs.getInt(KEY_DISPERSION, DEF_DISPERSION) / 100f;
            float thickF = KeyboardGlassShader.thicknessFactor(prefs.getInt(KEY_THICKNESS, DEF_THICKNESS));
            float depthF = KeyboardGlassShader.depthFactor(prefs.getInt(KEY_DEPTH, DEF_DEPTH));
            float squishF = KeyboardGlassShader.squishFactor(prefs.getInt(KEY_PRESS_SQUISH, DEF_PRESS_SQUISH));

            // Glowing orbs backdrop to reveal translucency and smoky tint
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, w, h, 0xFF0E1B2A, 0xFF0A121C, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, p);

            p.setShader(new RadialGradient(w * 0.30f, h * 0.56f, h * 0.48f, 0xCCBCE3FF, 0x00BCE3FF, Shader.TileMode.CLAMP));
            canvas.drawCircle(w * 0.30f, h * 0.56f, h * 0.48f, p);
            p.setShader(new RadialGradient(w * 0.78f, h * 0.46f, h * 0.36f, 0xCC4BA3FF, 0x004BA3FF, Shader.TileMode.CLAMP));
            canvas.drawCircle(w * 0.78f, h * 0.46f, h * 0.36f, p);
            p.setShader(null);

            // Keyboard panel silhouette (seamless slab covering toolbar/suggestions + keys)
            float pw = w * 0.78f, ph = h * 0.78f;
            float pl = (w - pw) * 0.5f, pt = (h - ph) * 0.72f;
            float pr = h * 0.10f;
            r.set(pl, pt, pl + pw, pt + ph);

            int panelAlpha = enabled ? Math.round(panelTint * 215) : 235;
            p.setColor(Color.argb(panelAlpha, 18, 22, 30));
            canvas.drawRoundRect(r, pr, pr, p);

            // Top seamless toolbar + suggestion pills strip inside the glass slab
            float padX = pw * 0.04f, padY = ph * 0.08f, gap = pw * 0.02f;
            float stripH = ph * 0.21f;
            float stripY = pt + padY;
            float stripCy = stripY + stripH * 0.5f;
            int bodyAlpha = enabled ? Math.round(25 + keyTint * 155) : 140;
            int accAlpha = enabled ? Math.round(55 + accentTint * 195) : 210;

            float circleR = Math.min(stripH * 0.44f, pw * 0.048f);
            float leftCx = pl + padX + circleR;
            float rightCx = pl + pw - padX - circleR;
            drawGlassCircle(canvas, leftCx, stripCy, circleR, enabled, bodyAlpha, rim, disp, thickF);
            drawGlassCircle(canvas, rightCx, stripCy, circleR, enabled, bodyAlpha, rim, disp, thickF);

            // Floating toolbar glyphs (grid dots on left, mic/more dots on right)
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(215, 255, 255, 255));
            float dotOff = circleR * 0.34f;
            float dotR = Math.max(1.2f, circleR * 0.14f);
            for (int dr = -1; dr <= 1; dr += 2) {
                for (int dc = -1; dc <= 1; dc += 2) {
                    canvas.drawCircle(leftCx + dc * dotOff, stripCy + dr * dotOff, dotR, p);
                }
            }
            for (int di = -1; di <= 1; di++) {
                canvas.drawCircle(rightCx + di * dotOff * 0.95f, stripCy, dotR, p);
            }

            // 3 floating liquid-glass suggestion pills between the circular toolbar buttons
            String[] words = {"jdhak", "urban", "udham"};
            float pillsLeft = leftCx + circleR + gap * 1.4f;
            float pillsRight = rightCx - circleR - gap * 1.4f;
            float pillGap = gap * 1.15f;
            float pillW = (pillsRight - pillsLeft - pillGap * 2f) / 3f;
            float pillH = stripH * 0.80f;
            textP.setTextSize(pillH * 0.44f);
            for (int i = 0; i < 3; i++) {
                float px = pillsLeft + i * (pillW + pillGap);
                r.set(px, stripCy - pillH * 0.5f, px + pillW, stripCy + pillH * 0.5f);
                drawGlassCap(canvas, r, pillH * 0.5f, enabled, bodyAlpha, depthF, thickF, rim, disp);
                p.setStyle(Paint.Style.FILL);
                textP.setColor(Color.argb(235, 255, 255, 255));
                canvas.drawText(words[i], r.centerX(), r.centerY() + pillH * 0.15f, textP);
            }

            // Keys below the seamless strip
            float keysTop = stripY + stripH + gap * 1.25f;
            float keysH = (pt + ph - padY) - keysTop;
            float kr = ph * 0.08f;
            float rowH = (keysH - gap * 2f) / 3f;
            float keyW = (pw - padX * 2f - gap * 6f) / 7f;
            String[] row0 = {"Q", "W", "E", "R", "T", "Y", "U"};
            String[] row1 = {"A", "S", "D", "F", "G", "H", "J"};
            textP.setTextSize(rowH * 0.48f);

            for (int row = 0; row < 2; row++) {
                float y = keysTop + row * (rowH + gap);
                for (int col = 0; col < 7; col++) {
                    float x = pl + padX + col * (keyW + gap);
                    boolean activeKey = row == 0 && col == 3;
                    float scale = (activeKey && jelly) ? 1f + 0.14f * pressAnim * squishF : 1f;
                    canvas.save();
                    canvas.translate(x + keyW * 0.5f, y + rowH * 0.5f);
                    canvas.scale(scale, scale);
                    r.set(-keyW * 0.5f, -rowH * 0.5f, keyW * 0.5f, rowH * 0.5f);

                    drawGlassCap(canvas, r, kr, enabled, bodyAlpha, depthF, thickF, rim, disp);
                    p.setStyle(Paint.Style.FILL);
                    textP.setColor(Color.argb(235, 255, 255, 255));
                    canvas.drawText(row == 0 ? row0[col] : row1[col], 0f, rowH * 0.16f, textP);
                    canvas.restore();
                }
            }

            // Bottom row
            float by = keysTop + 2f * (rowH + gap);
            float sideW = (pw - padX * 2f - gap * 2f) * 0.22f;
            float spaceW = (pw - padX * 2f - gap * 2f) - sideW * 2f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(accAlpha, 30, 136, 229));
            r.set(pl + padX, by, pl + padX + sideW, by + rowH);
            canvas.drawRoundRect(r, kr, kr, p);
            r.set(pl + pw - padX - sideW, by, pl + pw - padX, by + rowH);
            canvas.drawRoundRect(r, kr, kr, p);
            r.set(pl + padX + sideW + gap, by, pl + padX + sideW + gap + spaceW, by + rowH);
            drawGlassCap(canvas, r, kr, enabled, bodyAlpha, depthF, thickF, rim, disp);

            // Key-press popup preview bubble above "R" key
            if (enabled) {
                float popW = keyW * 1.40f, popH = rowH * 1.25f;
                float popX = pl + padX + 3f * (keyW + gap) + (keyW - popW) * 0.5f;
                float popY = Math.max(4f, pt - popH * 0.72f - pressAnim * 5f);
                r.set(popX, popY, popX + popW, popY + popH);
                int popAlpha = KeyboardGlassShader.popupAlpha(true, customPopup, popupPct);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.argb(popAlpha, 29, 35, 45));
                canvas.drawRoundRect(r, kr * 1.3f, kr * 1.3f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Math.max(1.2f, 1.8f * thickF));
                p.setColor(Color.argb(Math.round(rim * 200), 255, 255, 255));
                canvas.drawRoundRect(r, kr * 1.3f, kr * 1.3f, p);
                p.setStyle(Paint.Style.FILL);
                textP.setTextSize(popH * 0.55f);
                canvas.drawText("R", r.centerX(), r.centerY() + popH * 0.19f, textP);
            }
        }

        private void drawGlassCircle(
                Canvas canvas, float cx, float cy, float radius,
                boolean enabled, int bodyAlpha, float rim, float disp, float thickF) {
            r.set(cx - radius, cy - radius, cx + radius, cy + radius);
            drawGlassCap(canvas, r, radius, enabled, bodyAlpha, 0.8f, thickF, rim, disp);
        }

        private void drawGlassCap(
                Canvas canvas, RectF rect, float radius, boolean enabled,
                int bodyAlpha, float depthF, float thickF, float rim, float disp) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(Color.argb(bodyAlpha, 28, 34, 44));
            canvas.drawRoundRect(rect, radius, radius, p);

            if (!enabled) return;

            p.setColor(Color.argb(Math.min(180, Math.round(40 * depthF)), 255, 255, 255));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 2f * thickF));
            canvas.drawRoundRect(rect, radius, radius, p);

            p.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    new int[] {
                            Color.argb(Math.round(rim * 210), 255, 255, 255),
                            Color.argb(Math.round(rim * 45), 255, 255, 255),
                            Color.argb(Math.round(rim * 110), 255, 255, 255)
                    },
                    new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            p.setStrokeWidth(Math.max(1.2f, 2.2f * thickF));
            canvas.drawRoundRect(rect, radius, radius, p);

            if (disp > 0.02f) {
                p.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                        new int[] {
                                Color.argb(Math.round(disp * 95), 78, 203, 255),
                                0x00FFFFFF,
                                Color.argb(Math.round(disp * 95), 255, 120, 181)
                        }, null, Shader.TileMode.CLAMP));
                p.setStrokeWidth(1.5f);
                canvas.drawRoundRect(rect, radius, radius, p);
            }
            p.setShader(null);
        }
    }
}
