package io.github.igorcv88.oneuiliquidglass.ui;

import android.content.SharedPreferences;
import android.view.*;
import android.widget.*;

import io.github.igorcv88.oneuiliquidglass.Config;
import io.github.igorcv88.oneuiliquidglass.R;
import io.github.igorcv88.oneuiliquidglass.config.*;
import io.github.igorcv88.oneuiliquidglass.hooks.DialogHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.ActionChipHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.SettingsHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.RippleHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.OhoHooks;
import io.github.igorcv88.oneuiliquidglass.hooks.VolumeHooks;
import io.github.igorcv88.oneuiliquidglass.live.CompositorValues;
import io.github.igorcv88.oneuiliquidglass.live.MaterialStatus;
import io.github.igorcv88.oneuiliquidglass.ui.kit.*;

import java.util.*;

/**
 * Início: state in one line, the master switch, the three surfaces with their own switch,
 * the test as the main action and styles. Pending icon edits can coexist with a lens notice.
 */
public final class HomePage implements Page {
    private final Host host;
    private final Theme t;
    private final ScrollView scroll;
    private final LinearLayout content, noticeSlot;
    private final TextView status;
    private final View statusDot;
    private final Toggle master;
    private final LinearLayout masterRow;
    private final Map<Controls.Surface, LinearLayout> rows = new EnumMap<>(Controls.Surface.class);
    private final Map<Controls.Surface, Toggle> toggles = new EnumMap<>(Controls.Surface.class);
    private final Toggle quickSettingsToggle;
    private final LinearLayout quickSettingsRow;
    /** Live update at the top, Now Bar and toasts: opt-ins of their own (hooks/ongoing). */
    private static final String[] LIVE_KEYS = {ProductFlags.LIVE_ACTIVITY, ProductFlags.NOW_BAR, ProductFlags.TOAST};
    private static final int[] LIVE_LABELS = {R.string.home_live_activity, R.string.now_bar, R.string.home_toast};
    private static final int[] LIVE_DESCRIPTIONS = {R.string.home_live_activity_desc, R.string.home_nowbar_desc,
            R.string.home_toast_desc};
    /** One "Clock" entry; every clock control lives on its own page (ClockSheet). */
    private LinearLayout clockRow;
    private Toggle clockToggle;
    private final Map<String, Toggle> liveToggles = new LinkedHashMap<>();
    private final Map<String, LinearLayout> liveRows = new LinkedHashMap<>();
    /** InstallerX Revived's own dialogs: a separate app, its own opt-in, native on unknown builds. */
    private final Toggle installerxToggle;
    private final LinearLayout installerxRow;
    private final MaterialPanel material;
    private final TextView testResult;
    private final Toggle traceToggle;
    private final LinearLayout traceRow;
    private String noticeKey = "";

    public HomePage(Host host) {
        this.host = host;
        t = host.theme();
        android.app.Activity a = host.activity();
        scroll = Ui.scroller(a);
        content = Ui.column(a);
        scroll.addView(content);

        LinearLayout header = Ui.row(a);
        // The launcher icon's layers in a rounded tile (an adaptive icon needs a launcher mask).
        FrameLayout logo = new FrameLayout(a);
        logo.setBackgroundResource(R.drawable.oulg_launcher_background);
        logo.setClipToOutline(true);
        logo.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), v.getWidth() * .3f);
            }
        });
        ImageView fg = new ImageView(a);
        fg.setImageResource(R.drawable.oulg_launcher_foreground);
        fg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        fg.setScaleX(1.5f);
        fg.setScaleY(1.5f);
        logo.addView(fg, new FrameLayout.LayoutParams(-1, -1));
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(t.dp(44), t.dp(44));
        lp.setMarginEnd(t.dp(12));
        header.addView(logo, lp);
        LinearLayout titles = Ui.column(a);
        TextView name = Ui.title(a, t, "Liquid Glass");
        name.setTextSize(Theme.TITLE + 2);
        titles.addView(name);
        LinearLayout statusLine = Ui.row(a);
        statusDot = new View(a);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(t.dp(8), t.dp(8));
        dp.setMarginEnd(t.dp(6));
        statusLine.addView(statusDot, dp);
        status = Ui.text(a, t, "", Theme.CAPTION, t.inkMuted, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusLine.addView(status);
        titles.addView(statusLine);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        content.addView(header, Ui.match(t.dp(8), t.dp(18)));

        LinearLayout masterCard = Ui.card(a, t);
        master = new Toggle(a, t);
        masterRow = Ui.switchRow(a, t, Icon.BELL, host.activity().getString(R.string.home_system_glass), "", master);
        master.listener((tg, on) -> {
            host.model().master(on);
            host.feedback(on ? host.activity().getString(R.string.home_glass_on) : host.activity().getString(R.string.home_glass_off));
        });
        masterCard.addView(masterRow);
        content.addView(masterCard, Ui.match());

        noticeSlot = Ui.column(a);
        content.addView(noticeSlot, Ui.match(t.dp(12), 0));

        material = new MaterialPanel(host);
        content.addView(material.view(), Ui.match(0, t.dp(4)));

        content.addView(Ui.section(a, t, a.getString(R.string.home_surfaces)));
        LinearLayout surfaces = Ui.card(a, t);
        Icon[] icons = {Icon.POPUP, Icon.LOCK, Icon.SHADE};
        for (Controls.Surface s : Controls.Surface.values()) {
            Toggle tg = new Toggle(a, t);
            String label = surfaceLabel(a, s);
            tg.setContentDescription(a.getString(R.string.home_surface_glass, label));
            tg.listener((x, on) -> {
                host.model().flag("surface." + s.id + ".enabled", on);
                host.feedback(a.getString(on ? R.string.home_surface_enabled : R.string.home_surface_disabled, label));
            });
            LinearLayout r = Ui.listRow(a, t, icons[s.ordinal()], label, "", tg);
            r.setOnClickListener(v -> host.showSurface(s));
            r.setContentDescription(null);
            if (s.ordinal() > 0) surfaces.addView(Ui.divider(a, t, t.dp(72)));
            surfaces.addView(r);
            rows.put(s, r);
            toggles.put(s, tg);
        }
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        quickSettingsToggle = new Toggle(a, t);
        quickSettingsToggle.setContentDescription(host.activity().getString(R.string.home_qs_glass));
        quickSettingsToggle.listener((tg, on) -> {
            host.model().flag(ProductFlags.QUICK_SETTINGS, on);
            host.feedback(on ? host.activity().getString(R.string.home_qs_on) : host.activity().getString(R.string.home_qs_off));
        });
        quickSettingsRow = Ui.listRow(a, t, Icon.SHADE, host.activity().getString(R.string.home_qs), host.activity().getString(R.string.home_qs_desc), quickSettingsToggle);
        quickSettingsRow.setOnClickListener(v -> host.showQuickSettings());
        surfaces.addView(quickSettingsRow);
        for (int i = 0; i < LIVE_KEYS.length; i++) {
            String key = LIVE_KEYS[i], label = a.getString(LIVE_LABELS[i]);
            Toggle tg = new Toggle(a, t);
            tg.setContentDescription(a.getString(R.string.home_surface_glass, label));
            tg.listener((x, on) -> {
                host.model().flag(key, on);
                host.feedback(a.getString(on ? R.string.home_surface_enabled : R.string.home_surface_disabled, label));
            });
            LinearLayout r = Ui.listRow(a, t, Icon.SHADE, label, a.getString(LIVE_DESCRIPTIONS[i]), tg);
            r.setOnClickListener(v -> tg.toggleByUser());
            surfaces.addView(Ui.divider(a, t, t.dp(72)));
            surfaces.addView(r);
            liveToggles.put(key, tg);
            liveRows.put(key, r);
        }
        if (io.github.igorcv88.oneuiliquidglass.clock.ClockContract.supportedDevice()) {
            clockToggle = new Toggle(a, t);
            clockToggle.setContentDescription(a.getString(R.string.home_clock_glass));
            clockToggle.listener((x, on) -> {
                host.model().flag(ProductFlags.CLOCK_GLASS, on);
                host.feedback(a.getString(on ? R.string.clock_glass_on : R.string.clock_glass_off));
            });
            // Same as every other row: the switch turns the surface on/off, the row opens its settings.
            clockRow = Ui.listRow(a, t, Icon.CLOCK, a.getString(R.string.clock_title), "", clockToggle);
            clockRow.setOnClickListener(v -> new ClockSheet(host).show());
            surfaces.addView(Ui.divider(a, t, t.dp(72)));
            surfaces.addView(clockRow);
        }
        LinearLayout keyboardRow = Ui.listRow(a, t, Icon.LAYERS, "Samsung Keyboard",
                "Glass Samsung Keyboard keys and panel", Ui.chevron(a, t));
        keyboardRow.setOnClickListener(v -> new KeyboardSheet(host).show());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(keyboardRow);

        LinearLayout gboardRow = Ui.listRow(a, t, Icon.LAYERS, "Gboard Samsung",
                "Glass Gboard Samsung keys and panel", Ui.chevron(a, t));
        gboardRow.setOnClickListener(v -> new GboardSheet(host).show());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(gboardRow);

        SharedPreferences hookPrefs = Config.open(a);

        Toggle volumeToggle = new Toggle(a, t);
        volumeToggle.set(hookPrefs.getBoolean(VolumeHooks.KEY_ENABLED, true), false);
        volumeToggle.listener((tg, on) -> hookPrefs.edit()
                .putBoolean(VolumeHooks.KEY_ENABLED, on).apply());
        LinearLayout volumeRow = Ui.listRow(a, t, Icon.PULSE, "Volume panel",
                "Mimics Quick Settings volume slider glass", volumeToggle);
        volumeRow.setOnClickListener(v -> volumeToggle.toggleByUser());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(volumeRow);

        Toggle dialogToggle = new Toggle(a, t);
        dialogToggle.set(hookPrefs.getBoolean(DialogHooks.KEY_ENABLED, true), false);
        dialogToggle.listener((tg, on) -> hookPrefs.edit()
                .putBoolean(DialogHooks.KEY_ENABLED, on).apply());
        LinearLayout dialogRow = Ui.listRow(a, t, Icon.POPUP, "SystemUI dialogs",
                "Glass SystemUI alerts and dialogs", dialogToggle);
        dialogRow.setOnClickListener(v -> dialogToggle.toggleByUser());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(dialogRow);

        Toggle ohoToggle = new Toggle(a, t);
        ohoToggle.set(hookPrefs.getBoolean(OhoHooks.KEY_ENABLED, true), false);
        ohoToggle.listener((tg, on) -> hookPrefs.edit()
                .putBoolean(OhoHooks.KEY_ENABLED, on).apply());
        LinearLayout ohoRow = Ui.listRow(a, t, Icon.LAYERS, "One Hand Operation +",
                "Liquid glass Curve animation and panels", ohoToggle);
        ohoRow.setOnClickListener(v -> ohoToggle.toggleByUser());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(ohoRow);

        Toggle chipsToggle = new Toggle(a, t);
        chipsToggle.set(hookPrefs.getBoolean(ActionChipHooks.KEY_ENABLED, true), false);
        chipsToggle.listener((tg, on) -> hookPrefs.edit()
                .putBoolean(ActionChipHooks.KEY_ENABLED, on).apply());
        LinearLayout chipsRow = Ui.listRow(a, t, Icon.POPUP, "Notification chips",
                "Blend smart-reply and action pills with glass cards", chipsToggle);
        chipsRow.setOnClickListener(v -> chipsToggle.toggleByUser());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(chipsRow);

        Toggle settingsToggle = new Toggle(a, t);
        settingsToggle.set(hookPrefs.getBoolean(SettingsHooks.KEY_ENABLED, true), false);
        settingsToggle.listener((tg, on) -> hookPrefs.edit()
                .putBoolean(SettingsHooks.KEY_ENABLED, on).apply());
        LinearLayout settingsRow = Ui.listRow(a, t, Icon.LAYERS, "Settings cards",
                "Glass Settings preference cards and contrast-safe controls", settingsToggle);
        settingsRow.setOnClickListener(v -> settingsToggle.toggleByUser());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(settingsRow);

        Toggle rippleToggle = new Toggle(a, t);
        rippleToggle.set(hookPrefs.getBoolean(RippleHooks.KEY_ENABLED, true), false);
        rippleToggle.listener((tg, on) -> hookPrefs.edit()
                .putBoolean(RippleHooks.KEY_ENABLED, on).apply());
        LinearLayout rippleRow = Ui.listRow(a, t, Icon.PULSE, "Water ripple",
                "Refractive water wave on unlock (fingerprint/power) and charging", rippleToggle);
        rippleRow.setOnClickListener(v -> rippleToggle.toggleByUser());
        surfaces.addView(Ui.divider(a, t, t.dp(72)));
        surfaces.addView(rippleRow);

        content.addView(surfaces, Ui.match());

        content.addView(Ui.section(a, t, a.getString(R.string.home_apps)));
        LinearLayout apps = Ui.card(a, t);
        installerxToggle = new Toggle(a, t);
        installerxToggle.setContentDescription(a.getString(R.string.home_installerx_glass));
        installerxToggle.listener((x, on) -> {
            host.model().flag(ProductFlags.INSTALLERX, on);
            String label = a.getString(R.string.home_installerx);
            host.feedback(a.getString(on ? R.string.home_surface_enabled : R.string.home_surface_disabled, label));
        });
        installerxRow = Ui.listRow(a, t, Icon.STACK, a.getString(R.string.home_installerx), "", installerxToggle);
        installerxRow.setOnClickListener(v -> new InstallerXSheet(host).show());
        apps.addView(installerxRow);
        content.addView(apps, Ui.match());

        content.addView(Ui.section(a, t, host.activity().getString(R.string.home_test)));
        LinearLayout test = Ui.card(a, t);
        test.setPadding(t.dp(16), t.dp(16), t.dp(16), t.dp(8));
        TextView send = Ui.button(a, t, host.activity().getString(R.string.home_test_notification), Icon.BELL, Ui.ButtonStyle.FILLED, false);
        send.setOnClickListener(v -> host.testNotification());
        test.addView(send, Ui.match());
        testResult = Ui.text(a, t, "", Theme.LABEL, t.inkMuted, false);
        testResult.setPadding(t.dp(6), t.dp(10), t.dp(6), 0);
        testResult.setVisibility(View.GONE);
        testResult.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        test.addView(testResult);
        TextView more = Ui.button(a, t, host.activity().getString(R.string.home_more_tests), null, Ui.ButtonStyle.TEXT, true);
        more.setOnClickListener(v -> host.openTestOptions());
        test.addView(more, Ui.match(t.dp(4), 0));
        test.addView(Ui.divider(a, t, t.dp(16)));
        traceToggle = new Toggle(a, t);
        traceToggle.setContentDescription(host.activity().getString(R.string.home_detailed_log));
        traceToggle.listener((toggle, on) -> {
            AppModel.Result result = host.model().save("trace", on ? "1" : "0");
            if (!result.ok) {
                if (result.conflict) host.openConflicts();
                else host.feedback(result.message);
            } else host.feedback(a.getString(on ? R.string.home_log_enabled : R.string.home_log_disabled));
        });
        traceRow = Ui.listRow(a, t, Icon.INFO, a.getString(R.string.home_log), host.activity().getString(R.string.home_diagnostic_desc), traceToggle);
        traceRow.setOnClickListener(v -> traceToggle.toggleByUser());
        test.addView(traceRow);
        content.addView(test, Ui.match());

        content.addView(Ui.section(a, t, a.getString(R.string.home_style)));
        LinearLayout style = Ui.card(a, t);
        LinearLayout presets = Ui.listRow(a, t, Icon.PALETTE, a.getString(R.string.styles), host.activity().getString(R.string.home_styles_desc), Ui.chevron(a, t));
        presets.setOnClickListener(v -> new PresetsSheet(host).show());
        style.addView(presets);
        content.addView(style, Ui.match());
    }

    /** Whether the installed InstallerX build has a shipped table; it is verified again when it opens. */
    static String installerxStatus(android.content.Context c) {
        io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxCompatibility.Status s =
                io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxCompatibility.check(c.getPackageManager());
        switch (s.kind) {
            case SUPPORTED: return c.getString(R.string.installerx_supported, s.build);
            case NOT_INSTALLED: return c.getString(R.string.installerx_not_installed);
            case TEST_ONLY: return c.getString(R.string.installerx_test_only);
            default: return c.getString(R.string.installerx_unsupported);
        }
    }

    static String surfaceLabel(android.content.Context c, Controls.Surface surface) {
        switch (surface) {
            case HEADSUP: return c.getString(R.string.surface_popup);
            case KEYGUARD: return c.getString(R.string.surface_lock);
            default: return c.getString(R.string.surface_shade);
        }
    }

    static String modeLabel(android.content.Context c, Mode mode) {
        switch (mode) {
            case DYNAMIC_LENS: return c.getString(R.string.mode_dynamic);
            case CAPTURE: return c.getString(R.string.mode_capture);
            case PLAIN_BLUR: return c.getString(R.string.mode_blur);
            default: return c.getString(R.string.mode_standard);
        }
    }

    public void showTestResult(String text, boolean problem) {
        testResult.setText(text);
        testResult.setTextColor(problem ? t.warn : t.inkMuted);
        Ui.reveal(testResult, true, t);
    }

    @Override
    public View view() {
        return scroll;
    }

    @Override
    public ScrollView scroller() {
        return scroll;
    }

    @Override
    public void insets(int top, int bottom) {
        content.setPadding(t.dp(16), top + t.dp(12), t.dp(16), bottom);
    }

    @Override
    public void bind() {
        AppModel m = host.model();
        ControlState st = m.state();
        Applicability app = st.applicability();
        master.set(st.enabled, true);
        Ui.setSubtitle(masterRow, st.enabled ? host.activity().getString(R.string.home_mode, modeLabel(host.activity(), app.mode)) : host.activity().getString(R.string.home_original_notifications));
        AppModel.Sync sync = m.sync();
        int dot;
        String line;
        if (!st.enabled) {
            line = host.activity().getString(R.string.home_off);
            dot = t.inkFaint;
        } else {
            int on = 0;
            for (Controls.Surface s : Controls.Surface.values()) if (app.surfaceOn(s)) on++;
            line = (on == 3 ? host.activity().getString(R.string.home_active_all) : on == 0 ? host.activity().getString(R.string.home_none_enabled) : host.activity().getString(R.string.home_active_count, on));
            switch (sync) {
                case SYNCED: dot = t.ok; break;
                case WAITING: dot = t.accent; line += host.activity().getString(R.string.home_sending); break;
                case NO_RESPONSE: dot = t.warn; line += host.activity().getString(R.string.home_no_response); break;
                case NOT_DETECTED: dot = t.warn; line = host.activity().getString(R.string.home_module_missing); break;
                default: dot = t.inkFaint;
            }
        }
        status.setText(line);
        statusDot.setBackground(Ui.rounded(dot, t.dpf(4)));
        for (Controls.Surface s : Controls.Surface.values()) {
            boolean on = app.surfaceOn(s);
            Toggle tg = toggles.get(s);
            tg.set(on, true);
            Ui.enable(tg, st.enabled);
            int changed = 0;
            for (Controls.Control c : Controls.all())
                if (c.on(s) && c.section != Controls.Section.ENERGY && c.section != Controls.Section.INSTALLERX && Controls.editable(c.key) && c.tier != Controls.Tier.TECHNICAL && GlassMaterial.visible(c.key, s, st::shown) && st.saved.containsKey(c.key) && st.changed(c.key)) changed++;
            String sub = !st.enabled ? host.activity().getString(R.string.home_glass_off) : !on ? host.activity().getString(R.string.home_off) : changed == 0 ? host.activity().getString(R.string.home_default) : changed == 1 ? host.activity().getString(R.string.home_custom_one) : host.activity().getString(R.string.home_custom_many, changed);
            Ui.setSubtitle(rows.get(s), sub);
        }
        boolean quickOn = "1".equals(st.shown(ProductFlags.QUICK_SETTINGS));
        quickSettingsToggle.set(quickOn, true);
        Ui.enable(quickSettingsToggle, st.enabled);
        Ui.setSubtitle(quickSettingsRow, !st.enabled ? host.activity().getString(R.string.home_glass_off) : quickOn
                ? host.activity().getString(R.string.home_qs_active) : host.activity().getString(R.string.home_experimental));
        for (Map.Entry<String, Toggle> e : liveToggles.entrySet()) {
            boolean on = "1".equals(st.shown(e.getKey()));
            e.getValue().set(on, true);
            Ui.enable(e.getValue(), st.enabled);
            Ui.setSubtitle(liveRows.get(e.getKey()), !st.enabled ? host.activity().getString(R.string.home_glass_off) : on
                    ? host.activity().getString(R.string.home_verify) : host.activity().getString(R.string.home_experimental));
        }
        boolean installerxOn = "1".equals(st.shown(ProductFlags.INSTALLERX));
        installerxToggle.set(installerxOn, true);
        Ui.enable(installerxToggle, st.enabled);
        String compat = installerxStatus(host.activity());
        Ui.setSubtitle(installerxRow, !st.enabled ? host.activity().getString(R.string.home_glass_off)
                : installerxOn ? host.activity().getString(R.string.installerx_on, compat) : compat);
        if (clockRow != null) {
            boolean glass = "1".equals(st.shown(ProductFlags.CLOCK_GLASS));
            clockToggle.set(glass, true);
            Ui.enable(clockToggle, st.enabled);
            boolean apple = "1".equals(st.shown(ProductFlags.CLOCK_ADAPTIVE));
            Ui.setSubtitle(clockRow, host.activity().getString(R.string.clock_summary,
                    host.activity().getString(apple ? R.string.clock_style_apple : R.string.clock_style_samsung),
                    host.activity().getString(glass ? R.string.clock_glass_on_short : R.string.clock_glass_off_short)));
        }
        boolean traceRequested = "1".equals(st.shown("trace"));
        traceToggle.set(traceRequested, true);
        AppModel.Sync traceSync = m.sync();
        Ui.setSubtitle(traceRow, !traceRequested ? host.activity().getString(R.string.home_off) : traceSync == AppModel.Sync.SYNCED
                ? host.activity().getString(R.string.home_system_received) : traceSync == AppModel.Sync.WAITING
                ? host.activity().getString(R.string.home_trace_enabling) : host.activity().getString(R.string.home_unconfirmed));
        material.bind();
        notice(st, sync);
    }

    /** Pending icon edits and, independently, the most useful general notice. */
    private void notice(ControlState st, AppModel.Sync sync) {
        AppModel m = host.model();
        android.app.Activity a = host.activity();
        String key;
        LinearLayout n = null;
        Map<String, String> pending = m.mode() == Mode.DYNAMIC_LENS ? m.pendingCompositor() : Collections.emptyMap();
        List<String> conflicts = m.conflicts();
        int pendingIcons = m.pendingIcons().size();
        CompositorValues.Outcome last = m.lastApply();
        if (last == CompositorValues.Outcome.NOT_LOADED) {
            key = "lens-failed";
            n = Ui.notice(a, t, Ui.Tone.ERROR, a.getString(R.string.home_lens_failed), a.getString(R.string.home_details), host::openLens);
        } else if (!pending.isEmpty()) {
            key = "pending" + pending.size();
            n = Ui.notice(a, t, Ui.Tone.INFO, pending.size() == 1 ? a.getString(R.string.home_lens_pending_one) : a.getString(R.string.home_lens_pending_many, pending.size()), a.getString(R.string.home_apply), host::openLens);
        // The material card immediately below already explains this exact unverified state.
        // Do not display an identical lens warning above it; independent errors/pending
        // settings retain their own Home notices.
        } else if (m.mode() == Mode.DYNAMIC_LENS && m.compositorUnverified()
                && m.materialStatus() != MaterialStatus.UNCONFIRMED) {
            key = "lens-unverified";
            n = Ui.notice(a, t, Ui.Tone.WARN,
                    a.getString(R.string.home_lens_unverified),
                    a.getString(R.string.home_check), host::openLens);
        } else if (st.enabled && sync == AppModel.Sync.NOT_DETECTED) {
            key = "detect";
            n = Ui.notice(a, t, Ui.Tone.WARN, a.getString(R.string.home_not_read), a.getString(R.string.home_how), host::openSync);
        } else if (st.enabled && sync == AppModel.Sync.NO_RESPONSE) {
            key = "sync";
            n = Ui.notice(a, t, Ui.Tone.WARN, a.getString(R.string.home_unconfirmed_changes), a.getString(R.string.home_resolve), host::openSync);
        } else if (!conflicts.isEmpty()) {
            key = "conflict" + conflicts.size();
            n = Ui.notice(a, t, Ui.Tone.INFO, conflicts.size() == 1 ? a.getString(R.string.home_conflict_one) : a.getString(R.string.home_conflict_many, conflicts.size()), a.getString(R.string.home_review), host::openConflicts);
        } else key = "";
        EnergyReport energy = EnergySection.report(a);
        boolean energyNotice = EnergySection.homeNotice(energy, sync);
        String combinedKey = key + ":icons:" + pendingIcons + ":energy:" + (energyNotice ? energy.reason : "");
        if (combinedKey.equals(noticeKey)) return;
        noticeKey = combinedKey;
        noticeSlot.removeAllViews();
        if (energyNotice) noticeSlot.addView(Ui.notice(a, t, Ui.Tone.WARN, a.getString(R.string.energy_home_notice),
                a.getString(R.string.home_review), host::showEnergy), Ui.match());
        if (pendingIcons != 0) noticeSlot.addView(Ui.notice(a, t, Ui.Tone.INFO,
                a.getResources().getQuantityString(R.plurals.icons_pending, pendingIcons, pendingIcons),
                a.getString(R.string.home_apply), () -> InfoSheets.applyIcons(host)), Ui.match());
        if (n != null) noticeSlot.addView(n, Ui.match());
    }
}
