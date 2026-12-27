package io.github.igorcv88.oneuiliquidglass.ui;

import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.igorcv88.oneuiliquidglass.R;
import io.github.igorcv88.oneuiliquidglass.config.*;
import io.github.igorcv88.oneuiliquidglass.ui.kit.*;

/**
 * Clock: every lock-screen clock control in one place. Style (Samsung or Apple-style figures; the
 * native Samsung stretch editor keeps manual expansion), the depth effect (the wallpaper subject
 * occludes the figures), Liquid Glass with its three levels, and the diagnostics under Advanced.
 */
final class ClockSheet extends Sheet {
    private final Host host;

    ClockSheet(Host host) {
        super(host.activity(), host.theme(), host.activity().getString(R.string.clock_title));
        this.host = host;
        AppModel m = host.model();
        ControlState st = m.state();

        body().addView(Ui.section(activity, t, activity.getString(R.string.clock_style)));
        LinearLayout style = Ui.card(activity, t);
        style.setPadding(t.dp(16), t.dp(14), t.dp(16), t.dp(10));
        boolean apple = "1".equals(st.shown(ProductFlags.CLOCK_ADAPTIVE));
        Segmented styles = new Segmented(activity, t, new String[] {
                activity.getString(R.string.clock_style_samsung), activity.getString(R.string.clock_style_apple)},
                apple ? 1 : 0);
        styles.listener(i -> {
            m.flag(ProductFlags.CLOCK_ADAPTIVE, i == 1);
            host.feedback(activity.getString(i == 1 ? R.string.clock_style_apple_on : R.string.clock_style_samsung_on));
        });
        style.addView(styles, Ui.match());
        TextView styleNote = Ui.text(activity, t, activity.getString(R.string.clock_style_note), Theme.CAPTION, t.inkMuted, false);
        styleNote.setPadding(t.dp(4), t.dp(10), t.dp(4), 0);
        style.addView(styleNote);
        style.addView(Ui.divider(activity, t, 0));
        Toggle dateToggle = new Toggle(activity, t);
        dateToggle.set("1".equals(st.shown(ProductFlags.CLOCK_DATE)), true);
        dateToggle.listener((x, on) -> {
            m.flag(ProductFlags.CLOCK_DATE, on);
            host.feedback(activity.getString(on ? R.string.clock_date_on : R.string.clock_date_off));
        });
        LinearLayout date = Ui.listRow(activity, t, Icon.CLOCK, activity.getString(R.string.clock_date),
                activity.getString(R.string.clock_date_desc), dateToggle);
        date.setOnClickListener(v -> dateToggle.toggleByUser());
        style.addView(date);
        style.addView(Ui.divider(activity, t, 0));
        Toggle depthToggle = new Toggle(activity, t);
        depthToggle.set("1".equals(st.shown(ProductFlags.CLOCK_DEPTH)), true);
        depthToggle.listener((x, on) -> {
            m.flag(ProductFlags.CLOCK_DEPTH, on);
            host.feedback(activity.getString(on ? R.string.clock_depth_on : R.string.clock_depth_off));
        });
        LinearLayout depth = Ui.listRow(activity, t, Icon.LAYERS, activity.getString(R.string.clock_depth),
                activity.getString(R.string.clock_depth_desc), depthToggle);
        depth.setOnClickListener(v -> depthToggle.toggleByUser());
        style.addView(depth);
        // Depth geometry: one uniform expansion for every digit, the same value the editor preview
        // and the lock screen apply (ClockSettings.DEPTH_EXPANSION through StretchArea.uniformLayout).
        ClockParamRow expansion = new ClockParamRow(host, ClockSettings.param(ClockSettings.DEPTH_EXPANSION),
                new ClockParamRow.Listener() {
                    @Override public void preview(String key, double value) {
                        // Geometry is applied by Samsung's solver on the next measure, not live here.
                    }

                    @Override public String commit(String key, String raw) {
                        String saved = m.clockValue(key, raw);
                        refresh(m);
                        return saved;
                    }
                });
        rows.add(expansion);
        style.addView(Ui.divider(activity, t, 0));
        style.addView(expansion, Ui.match());
        // R17b: lock-screen notification position (SystemUI NotificationAnchor). Adaptativo (2) is
        // reserved and not offered until it ships.
        style.addView(Ui.divider(activity, t, 0));
        LinearLayout anchor = Ui.column(activity);
        anchor.setPadding(t.dp(14), t.dp(10), t.dp(14), t.dp(6));
        anchor.addView(Ui.text(activity, t, ClockSettings.param(ClockSettings.NOTIF_ANCHOR).title(), Theme.BODY, t.ink, true));
        LinearLayout anchorChoices = Ui.column(activity);
        anchor.addView(anchorChoices, Ui.match());
        anchorChoices(m, anchorChoices);
        style.addView(anchor, Ui.match());
        // R22: Depth mode (automatic, subject, landscape).
        style.addView(Ui.divider(activity, t, 0));
        LinearLayout depthMode = Ui.column(activity);
        depthMode.setPadding(t.dp(14), t.dp(10), t.dp(14), t.dp(6));
        depthMode.addView(Ui.text(activity, t, ClockSettings.param(ClockSettings.DEPTH_MODE).title(), Theme.BODY, t.ink, true));
        LinearLayout depthChoices = Ui.column(activity);
        depthMode.addView(depthChoices, Ui.match());
        choices(m, depthChoices, ClockSettings.DEPTH_MODE, DEPTH_MODES);
        style.addView(depthMode, Ui.match());
        style.addView(Ui.divider(activity, t, 0));
        LinearLayout experiment = Ui.column(activity);
        experiment.setPadding(t.dp(14), t.dp(10), t.dp(14), t.dp(6));
        experiment.addView(Ui.text(activity, t, "Diagnóstico de paisagem (R31)", Theme.BODY, t.ink, true));
        LinearLayout experimentChoices = Ui.column(activity);
        experiment.addView(experimentChoices, Ui.match());
        choices(m, experimentChoices, ClockSettings.LANDSCAPE_EXPERIMENT, LANDSCAPE_EXPERIMENTS);
        style.addView(experiment, Ui.match());
        // R19 layout controls: padlock, clock top, and the date's size, weight, gap and translucency.
        for (String key : new String[] {ClockSettings.LOCK_ICON_HIDDEN, ClockSettings.CLOCK_TOP, ClockSettings.DATE_SIZE,
                ClockSettings.DATE_WEIGHT, ClockSettings.DATE_GAP, ClockSettings.DATE_GLASS}) {
            ClockParamRow row = new ClockParamRow(host, ClockSettings.param(key), new ClockParamRow.Listener() {
                @Override public void preview(String k, double value) {
                    // Applied by SystemUI on commit (configuration change), not live here.
                }

                @Override public String commit(String k, String raw) {
                    String saved = m.clockValue(k, raw);
                    refresh(m);
                    return saved;
                }
            });
            rows.add(row);
            style.addView(Ui.divider(activity, t, 0));
            style.addView(row, Ui.match());
        }
        body().addView(style, Ui.match());

        body().addView(Ui.section(activity, t, activity.getString(R.string.clock_glass)));
        LinearLayout glass = Ui.card(activity, t);
        Toggle glassToggle = new Toggle(activity, t);
        glassToggle.set("1".equals(st.shown(ProductFlags.CLOCK_GLASS)), true);
        glassToggle.listener((x, on) -> {
            m.flag(ProductFlags.CLOCK_GLASS, on);
            host.feedback(activity.getString(on ? R.string.clock_glass_on : R.string.clock_glass_off));
        });
        glass.addView(Ui.switchRow(activity, t, Icon.LOCK, activity.getString(R.string.home_clock_glass),
                activity.getString(R.string.home_clock_glass_desc), glassToggle));
        body().addView(glass, Ui.match());
        material(m, apple);

        android.view.View[] advanced = Ui.disclosure(activity, t, Icon.INFO, activity.getString(R.string.clock_advanced),
                activity.getString(R.string.clock_advanced_desc), false, null);
        LinearLayout advancedCard = Ui.card(activity, t);
        advancedCard.addView(advanced[0]);
        LinearLayout diagnostics = (LinearLayout) advanced[1];
        flagRow(diagnostics, m, st, ProductFlags.CLOCK_FILL, R.string.home_clock_fill, R.string.home_clock_fill_desc);
        flagRow(diagnostics, m, st, ProductFlags.CLOCK_GEOMETRY, R.string.home_clock_geometry, R.string.home_clock_geometry_desc);
        advancedCard.addView(diagnostics);
        body().addView(advancedCard, Ui.match(t.dp(16), 0));
    }

    private final java.util.List<ClockParamRow> rows = new java.util.ArrayList<>();
    private final java.util.Map<String, Double> live = new java.util.LinkedHashMap<>();
    private ClockPreviewView preview;

    /**
     * The clock material, parameter by parameter (ClockSettings): a live preview with the lock
     * screen's own shader, then the four groups with exact values, units, ranges and resets.
     */
    private void material(AppModel m, boolean apple) {
        ClockParamRow.Listener listener = new ClockParamRow.Listener() {
            @Override public void preview(String key, double value) {
                live.put(key, value);
                preview.values(live);
            }

            @Override public String commit(String key, String raw) {
                String saved = m.clockValue(key, raw);
                refresh(m);
                return saved;
            }
        };
        simple(listener);
        body().addView(Ui.section(activity, t, activity.getString(R.string.clock_preview)));
        LinearLayout card = Ui.card(activity, t);
        card.setPadding(t.dp(12), t.dp(12), t.dp(12), t.dp(10));
        android.graphics.Typeface face = apple ? io.github.igorcv88.oneuiliquidglass.clock.ClockMaterialPreview.adaptiveFace() : null;
        preview = new ClockPreviewView(activity, face != null ? face : android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(preview, Ui.match());
        String[] kinds = io.github.igorcv88.oneuiliquidglass.clock.ClockMaterialPreview.BACKDROPS;
        Segmented backdrops = new Segmented(activity, t, new String[] {
                activity.getString(R.string.clock_backdrop_swirl), activity.getString(R.string.clock_backdrop_dark),
                activity.getString(R.string.clock_backdrop_light), activity.getString(R.string.clock_backdrop_detail)}, 0);
        backdrops.listener(i -> preview.backdrop(kinds[i]));
        card.addView(backdrops, Ui.match(t.dp(10), 0));
        TextView note = Ui.text(activity, t, activity.getString(R.string.clock_preview_note), Theme.CAPTION, t.inkMuted, false);
        note.setPadding(t.dp(4), t.dp(8), t.dp(4), 0);
        card.addView(note);
        body().addView(card, Ui.match());

        formerContour(m);
        int[] titles = {R.string.clock_group_refraction, R.string.clock_group_bevel, R.string.clock_group_light,
                R.string.clock_group_body};
        Icon[] icons = {Icon.LENS, Icon.LAYERS, Icon.PULSE, Icon.CONTRAST};
        for (int g = 0; g < ClockSettings.GROUPS.size(); g++) {
            String group = ClockSettings.GROUPS.get(g);
            java.util.List<String> keys = new java.util.ArrayList<>();
            for (ClockSettings.Param p : ClockSettings.group(group)) keys.add(p.key());
            String pref = "group.clock." + group;
            String title = activity.getString(titles[g]);
            io.github.igorcv88.oneuiliquidglass.ui.surfaces.GroupSection section =
                    new io.github.igorcv88.oneuiliquidglass.ui.surfaces.GroupSection(activity, t, icons[g], title, keys,
                            m.ui.getBoolean(pref, false), now -> m.ui.edit().putBoolean(pref, now).apply(),
                            (holder, key) -> {
                                if (holder.getChildCount() > 0) holder.addView(Ui.divider(activity, t, t.dp(20)));
                                ClockParamRow row = new ClockParamRow(host, ClockSettings.param(key), listener);
                                rows.add(row);
                                holder.addView(row, Ui.match());
                            },
                            () -> restore(m, keys));
            body().addView(section.card, Ui.match(t.dp(12), 0));
        }
        TextView all = Ui.button(activity, t, activity.getString(R.string.clock_material_restore), Icon.RESET,
                Ui.ButtonStyle.TEXT, true);
        java.util.List<String> every = new java.util.ArrayList<>();
        for (String group : ClockSettings.GROUPS)
            for (ClockSettings.Param p : ClockSettings.group(group)) every.add(p.key());
        all.setOnClickListener(v -> restore(m, every));
        body().addView(all, Ui.match(t.dp(8), 0));
        refresh(m);
    }

    /** R22: restoring removes the stored values, so the code defaults apply and follow later updates. */
    private void restore(AppModel m, java.util.List<String> keys) {
        m.clockUnset(keys);
        host.feedback(activity.getString(R.string.preset_restored));
        refresh(m);
    }

    /**
     * R22: the contour values saved by an earlier "Restore" are the pre-R21 defaults; the owner
     * chooses, explicitly, to move them to the current ones. Nothing else is touched.
     */
    private void formerContour(AppModel m) {
        java.util.List<String> former = ClockSettings.formerDefaults(m::clockStored);
        if (former.isEmpty()) return;
        LinearLayout card = Ui.card(activity, t);
        TextView text = Ui.text(activity, t, activity.getString(R.string.clock_former_contour), Theme.BODY, t.ink, false);
        card.addView(text);
        TextView use = Ui.button(activity, t, activity.getString(R.string.clock_former_contour_apply), Icon.RESET,
                Ui.ButtonStyle.TEXT, true);
        use.setOnClickListener(v -> {
            m.clockUnset(former);
            card.setVisibility(android.view.View.GONE);
            host.feedback(activity.getString(R.string.preset_restored));
            refresh(m);
        });
        card.addView(use, Ui.match(t.dp(8), 0));
        body().addView(card, Ui.match(t.dp(12), 0));
    }

    private static final String[][] ANCHORS = {
            {"0", "Samsung", "Logo abaixo do relógio, como no sistema."},
            {"1", "Inferior", "Ancoradas embaixo, acima dos atalhos; o espaço sob o relógio fica livre."},
            {"2", "Adaptativo", "Abaixo do rosto ou da cabeça na foto; se não couberem, menos cartões visíveis e o restante na prateleira."}};

    private static final String[][] DEPTH_MODES = {
            {"0", "Automático", "Escolhe entre sujeito e paisagem pela parte do relógio que cada um cobre, sem perder a leitura."},
            {"1", "Sujeito", "Pessoa ou objeto detectado pela Samsung à frente do relógio; paisagem quando não houver."},
            {"2", "Paisagem", "Relógio atrás de montanhas, prédios e árvores e na frente do céu, também em fotos com pessoas."}};

    private static final String[][] LANDSCAPE_EXPERIMENTS = {
            {"1", "A — Matte sem sombra", "Cobertura fotográfica; sem a sombra R29."},
            {"0", "B — R29 (referência)", "Mesmo matte com a sombra atual. Padrão."},
            {"2", "C — Sem recorte binário do blur", "Igual a A; deixa o caminho de blur original, para isolar a subtração binária."},
            {"3", "D — Recorte como sujeito", "Contorno de paisagem pelo mesmo clipOutPath do sujeito; sem matte ou sombra."},
            {"4", "E — Matte regularizado", "Nova cobertura de paisagem, sem integração óptica."},
            {"5", "F — Matte e óptica do foreground", "Nova cobertura com influência localizada da cor real da paisagem."}};

    private void anchorChoices(AppModel m, LinearLayout holder) {
        choices(m, holder, ClockSettings.NOTIF_ANCHOR, ANCHORS);
    }

    /** One-of choice rows for an integer clock setting. */
    private void choices(AppModel m, LinearLayout holder, String key, String[][] options) {
        String stored = m.clockStored(key);
        String current;
        try {
            current = stored == null ? "0" : String.valueOf((int) Math.round(Double.parseDouble(stored)));
        } catch (NumberFormatException e) {
            current = "0";
        }
        holder.removeAllViews();
        for (String[] o : options) {
            boolean on = o[0].equals(current);
            LinearLayout r = Ui.row(activity);
            r.setMinimumHeight(t.dp(52));
            r.setPadding(t.dp(10), t.dp(6), t.dp(10), t.dp(6));
            r.setBackground(Ui.ripple(t, Ui.rounded(on ? t.accentSoft : 0, t.dpf(14)), t.dpf(14)));
            LinearLayout texts = Ui.column(activity);
            texts.addView(Ui.text(activity, t, o[1], Theme.BODY, t.ink, on));
            texts.addView(Ui.text(activity, t, o[2], Theme.CAPTION, t.inkMuted, false));
            r.addView(texts, new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Icon.View check = new Icon.View(activity, Icon.CHECK, t.accent);
            check.setVisibility(on ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
            r.addView(check, new LinearLayout.LayoutParams(t.dp(22), t.dp(22)));
            r.setOnClickListener(v -> {
                m.clockValue(key, o[0]);
                choices(m, holder, key, options);
            });
            r.setAccessibilityDelegate(new android.view.View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(android.view.View h,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(h, info);
                    info.setClassName(android.widget.RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(on);
                }
            });
            holder.addView(r, Ui.match());
        }
    }

    /** Rows and preview from the stored values (legacy levels resolved like SystemUI resolves them). */
    private void refresh(AppModel m) {
        java.util.Map<String, Double> values = ClockSettings.values(m::clockStored);
        live.clear();
        live.putAll(values);
        for (ClockParamRow row : rows) row.bind(values.get(row.param.key()), m.clockStored(row.param.key()) != null);
        for (ClockSimpleRow row : simple) row.bind(values.get(row.param.key()), m.clockStored(row.param.key()) != null);
        if (preview != null) preview.values(values);
    }

    private final java.util.List<ClockSimpleRow> simple = new java.util.ArrayList<>();

    /**
     * Route indicator and the three basic controls (canonical AMPLITUDE, BLUR_SIGMA, INTENSITY).
     * The route comes from SystemUI's last report (ClockStatus); on B or native the refraction
     * control is dimmed with the reason, the others stay live (B keeps blur body and lighting).
     */
    private void simple(ClockParamRow.Listener listener) {
        body().addView(Ui.section(activity, t, activity.getString(R.string.clock_simple)));
        LinearLayout card = Ui.card(activity, t);
        card.setPadding(0, t.dp(6), 0, t.dp(10));
        android.content.SharedPreferences status = activity.getSharedPreferences(
                io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.PREFS, android.content.Context.MODE_PRIVATE);
        String tier = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.TIER, null);
        boolean refraction = status.getBoolean(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REFRACTION, true);
        TextView route = Ui.text(activity, t, routeText(status), Theme.CAPTION, t.inkMuted, false);
        route.setPadding(t.dp(20), t.dp(8), t.dp(20), t.dp(4));
        card.addView(route);
        int[] titles = {R.string.clock_glass_refraction, R.string.clock_glass_blur, R.string.clock_glass_light};
        for (int i = 0; i < ClockSettings.SIMPLE.size(); i++) {
            ClockSimpleRow row = new ClockSimpleRow(host, ClockSettings.SIMPLE.get(i), activity.getString(titles[i]), listener);
            if (i == 0) row.available(tier == null || refraction);
            simple.add(row);
            card.addView(row, Ui.match());
        }
        if (tier != null && !refraction) {
            TextView why = Ui.text(activity, t, activity.getString(R.string.clock_route_no_refraction, tierName(tier)),
                    Theme.CAPTION, t.inkMuted, false);
            why.setPadding(t.dp(20), t.dp(4), t.dp(20), 0);
            card.addView(why);
        }
        TextView note = Ui.text(activity, t, activity.getString(R.string.clock_simple_note), Theme.CAPTION, t.inkMuted, false);
        note.setPadding(t.dp(20), t.dp(8), t.dp(20), 0);
        card.addView(note);
        body().addView(card, Ui.match());
    }

    private static String tierName(String tier) {
        return switch (tier) {
            case "direct" -> "A";
            case "capture" -> "D";
            case "samsungBlur", "pathBlur" -> "B";
            default -> tier;
        };
    }

    private long installedAodVersion() {
        try {
            return activity.getPackageManager()
                    .getPackageInfo(io.github.igorcv88.oneuiliquidglass.clock.ClockContract.AOD, 0)
                    .getLongVersionCode();
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
            return -1L;
        }
    }

    private String routeText(android.content.SharedPreferences status) {
        String bindingState = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.BINDING, null);
        long reportedAod = status.getLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.AOD_VERSION, -1L);
        long installedAod = installedAodVersion();
        long reportedAt = status.getLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.AT, 0L);
        long generation = status.getLong(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GENERATION, 0L);
        boolean confirmedDraw = status.getBoolean(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CONFIRMED_DRAW, false);
        String reason = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REASON, "none");
        String capabilities = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.CAPABILITIES, "none");
        String supported = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.SUPPORTED_VERSIONS,
                io.github.igorcv88.oneuiliquidglass.clock.ClockContract.supportedAodVersionsText());
        String tier = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.TIER, null);

        String kind = io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.classify(
                bindingState, reportedAod, installedAod, confirmedDraw, reportedAt);
        StringBuilder out = new StringBuilder();
        long effectiveAod = installedAod > 0L ? installedAod : reportedAod;
        String aodLabel = effectiveAod > 0L ? String.valueOf(effectiveAod) : "?";
        int compatRes = effectiveAod <= 0L ? R.string.clock_status_compat_unknown
                : (io.github.igorcv88.oneuiliquidglass.clock.ClockContract.supportsAodVersion(effectiveAod)
                        ? R.string.clock_status_compat_ok : R.string.clock_status_compat_unsupported);
        out.append(activity.getString(R.string.clock_status_aod_line, aodLabel, supported,
                activity.getString(compatRes)));

        switch (kind) {
            case "missing" -> out.append("\n").append(activity.getString(R.string.clock_route_none));
            case "stale" -> out.append("\n").append(activity.getString(R.string.clock_status_stale,
                    String.valueOf(reportedAod), String.valueOf(installedAod)));
            case "fallback" -> out.append("\n").append(activity.getString(R.string.clock_status_fallback, reason));
            case "disconnected" -> out.append("\n").append(activity.getString(R.string.clock_status_disconnected, reason));
            case "bound_unconfirmed" -> out.append("\n").append(activity.getString(R.string.clock_status_bound_unconfirmed,
                    generation, reason));
            case "confirmed" -> {
                String geometry = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.GEOMETRY, "none");
                String g = activity.getString("exact".equals(geometry) ? R.string.clock_geometry_exact
                        : "provisional".equals(geometry) ? R.string.clock_geometry_provisional : R.string.clock_geometry_none);
                boolean texture = status.getBoolean(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.REFRACTION, false);
                String routeName = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.ROUTE, "");
                out.append("\n").append(activity.getString(R.string.clock_route_state,
                        tierName(tier == null ? "native" : tier) + " (" + routeName + ")",
                        activity.getString(texture ? R.string.clock_route_texture : R.string.clock_route_no_texture), g));
            }
            default -> out.append("\n").append(activity.getString(R.string.clock_route_none));
        }

        if (!"missing".equals(kind) && !"none".equals(capabilities)) {
            out.append("\n").append(activity.getString(R.string.clock_status_capabilities, capabilities));
        }
        String failure = status.getString(io.github.igorcv88.oneuiliquidglass.clock.ClockStatus.FAILURE, "none");
        if (!"none".equals(failure)) {
            out.append("\n").append(activity.getString(R.string.clock_route_failure, failure));
        }
        out.append("\n").append(activity.getString(R.string.clock_status_scope_note));
        return out.toString();
    }

    private void flagRow(LinearLayout container, AppModel m, ControlState st, String key, int label, int description) {
        Toggle toggle = new Toggle(activity, t);
        toggle.set("1".equals(st.shown(key)), true);
        toggle.listener((x, on) -> {
            m.flag(key, on);
            host.feedback(activity.getString(on ? R.string.home_surface_enabled : R.string.home_surface_disabled,
                    activity.getString(label)));
        });
        LinearLayout row = Ui.listRow(activity, t, Icon.INFO, activity.getString(label), activity.getString(description), toggle);
        row.setOnClickListener(v -> toggle.toggleByUser());
        container.addView(Ui.divider(activity, t, t.dp(72)));
        container.addView(row);
    }
}
