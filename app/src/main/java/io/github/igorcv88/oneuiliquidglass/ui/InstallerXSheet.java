package io.github.igorcv88.oneuiliquidglass.ui;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.igorcv88.oneuiliquidglass.R;
import io.github.igorcv88.oneuiliquidglass.config.Applicability;
import io.github.igorcv88.oneuiliquidglass.config.ControlState;
import io.github.igorcv88.oneuiliquidglass.config.Controls;
import io.github.igorcv88.oneuiliquidglass.config.Mode;
import io.github.igorcv88.oneuiliquidglass.config.product.ProductLayout;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Sheet;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Theme;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * InstallerX: the operation dialog's own parameters (ProductLayout.installerx). The surface values
 * (ix.*) are read by InstallerX at each dialog; the compositor lens (sf.ix*) is compiled by the
 * compositor and published by the usual apply-and-restart. No value here is shared with another surface.
 */
final class InstallerXSheet extends Sheet {
    /** The rows that draw the surface; the rest belong to the compositor lens. */
    static final String[] SURFACE = {"ix.dim", "ix.tint", "ix.blur"};

    private final Host host;
    private final Theme t;
    private final List<ControlRow> rows = new ArrayList<>();
    private final TextView lensState;
    private final LinearLayout pendingSlot;
    private int displayedPending = -1;
    private final AppModel.Listener listener = this::bindRows;

    InstallerXSheet(Host host) {
        super(host.activity(), host.theme(), host.activity().getString(R.string.home_installerx));
        this.host = host;
        this.t = host.theme();
        Activity a = host.activity();
        LinearLayout body = body();
        TextView scope = Ui.text(a, t, a.getString(R.string.installerx_scope), Theme.CAPTION, t.inkMuted, false);
        scope.setPadding(t.dp(8), 0, t.dp(8), t.dp(4));
        body.addView(scope);
        List<String> surface = new ArrayList<>(), lens = new ArrayList<>();
        for (String key : ProductLayout.installerx()) (surface(key) ? surface : lens).add(key);
        section(body, a.getString(R.string.installerx_section_surface), surface);
        body.addView(Ui.section(a, t, a.getString(R.string.installerx_section_lens)));
        lensState = Ui.text(a, t, "", Theme.CAPTION, t.inkMuted, false);
        lensState.setPadding(t.dp(8), 0, t.dp(8), t.dp(6));
        body.addView(lensState);
        pendingSlot = Ui.column(a);
        body.addView(pendingSlot, Ui.match());
        card(body, lens);
        AppModel model = host.model();
        model.listen(listener);
        onClosed(() -> model.unlisten(listener));
        bindRows();
    }

    static boolean surface(String key) {
        for (String k : SURFACE) if (k.equals(key)) return true;
        return false;
    }

    private void section(LinearLayout body, String title, List<String> keys) {
        body.addView(Ui.section(host.activity(), t, title));
        card(body, keys);
    }

    private void card(LinearLayout body, List<String> keys) {
        LinearLayout card = Ui.card(host.activity(), t);
        boolean first = true;
        for (String key : keys) {
            Controls.Control c = Controls.get(key);
            if (c == null) throw new IllegalStateException("Missing InstallerX control: " + key);
            if (!first) card.addView(Ui.divider(host.activity(), t, t.dp(20)));
            first = false;
            ControlRow row = new ControlRow(host.activity(), host, c, TechnicalSheet.surfaceOf(c));
            card.addView(row, Ui.match());
            rows.add(row);
        }
        body.addView(card, Ui.match());
    }

    private void bindRows() {
        AppModel m = host.model();
        ControlState st = m.state();
        Applicability app = m.rules();
        EffectiveView view = m.effectiveView();
        for (ControlRow r : rows) r.bind(st, app, view.of(r.control.key, TechnicalSheet.surfaceOf(r.control)));
        Activity a = host.activity();
        lensState.setText(a.getString(compiled(st.shown("sf.clear"))
                ? R.string.installerx_lens_compiled : R.string.installerx_lens_absent));
        int pending = 0;
        if (m.mode() == Mode.DYNAMIC_LENS)
            for (Map.Entry<String, String> e : m.pendingCompositor().entrySet())
                if (e.getKey().startsWith("sf.ix")) pending++;
        if (pending != displayedPending) {
            displayedPending = pending;
            pendingSlot.removeAllViews();
            if (pending != 0) pendingSlot.addView(Ui.notice(a, t, Ui.Tone.INFO,
                    pending == 1 ? a.getString(R.string.home_lens_pending_one) : a.getString(R.string.home_lens_pending_many, pending),
                    a.getString(R.string.home_apply), host::openLens), Ui.match());
        }
        pendingSlot.setVisibility(pending == 0 ? View.GONE : View.VISIBLE);
    }

    /** sf.clear ix:1: the running compositor compiled the dialog lens. */
    static boolean compiled(String clear) {
        if (clear == null) return false;
        for (String token : clear.split(",")) if (token.trim().equals("ix:1")) return true;
        return false;
    }
}
