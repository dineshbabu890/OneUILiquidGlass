package io.github.igorcv88.oneuiliquidglass.ui;

import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.igorcv88.oneuiliquidglass.R;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Icon;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Sheet;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Slider;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Theme;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Ui;
import java.util.function.BiConsumer;

/**
 * One clock material parameter: name, exact value with unit (accent when changed), reset, and a
 * slider on the parameter's own step grid. Tapping the name or value opens an exact-value editor
 * with the explanation, range and default. The stored string is the number shown.
 */
@android.annotation.SuppressLint("ViewConstructor")
final class ClockParamRow extends LinearLayout {
    interface Listener {
        /** Live value while dragging (preview only). */
        void preview(String key, double value);
        /** Commit; returns the canonical stored value or null when refused. */
        String commit(String key, String raw);
    }

    final ClockSettings.Param param;
    private final Host host;
    private final Theme t;
    private final TextView value;
    private final FrameLayout reset;
    private final Slider slider;
    private final Listener listener;
    private final int steps;
    private double current;
    private boolean dragging;

    ClockParamRow(Host host, ClockSettings.Param param, Listener listener) {
        super(host.activity());
        this.host = host;
        this.t = host.theme();
        this.param = param;
        this.listener = listener;
        setOrientation(VERTICAL);
        setPadding(t.dp(20), t.dp(12), t.dp(8), t.dp(2));
        LinearLayout line = Ui.row(host.activity());
        TextView title = Ui.text(host.activity(), t, param.title(), Theme.BODY, t.ink, false);
        line.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        value = Ui.text(host.activity(), t, "", Theme.LABEL, t.inkMuted, true);
        value.setPadding(t.dp(8), 0, t.dp(4), 0);
        line.addView(value);
        reset = Ui.iconButton(host.activity(), t, Icon.RESET, t.inkFaint,
                host.activity().getString(R.string.control_reset_a11y, param.title()));
        reset.setOnClickListener(v -> commit(param.defaultText()));
        line.addView(reset);
        line.setOnClickListener(v -> openEditor());
        line.setBackground(Ui.ripple(t, null, t.dpf(12)));
        line.setMinimumHeight(t.dp(40));
        addView(line, Ui.match());
        steps = (int) Math.round((param.max() - param.min()) / param.step());
        slider = new Slider(host.activity(), t);
        slider.configure(steps, index(param.def()), false);
        slider.describe(param.title(), i -> text(valueAt(i)));
        slider.listener(new Slider.Listener() {
            @Override public void start() {
                dragging = true;
            }

            @Override public void change(int index, boolean fromUser) {
                double v = valueAt(index);
                value.setText(text(v));
                listener.preview(param.key(), v);
            }

            @Override public void stop(int index) {
                dragging = false;
                commit(param.format(valueAt(index)));
            }
        });
        LayoutParams sp = Ui.match();
        sp.rightMargin = t.dp(12);
        addView(slider, sp);
    }

    private double valueAt(int index) {
        return param.snap(param.min() + index * param.step());
    }

    private int index(double v) {
        return (int) Math.round((param.snap(v) - param.min()) / param.step());
    }

    String text(double v) {
        String n = param.format(v).replace('.', ',');
        return param.unit().isEmpty() ? n : param.unit().equals("×") ? n + "×" : n + " " + param.unit();
    }

    /** Shows a value from the model (never while the finger is on the slider). */
    void bind(double v, boolean stored) {
        current = v;
        if (dragging) return;
        value.setText(text(v));
        boolean changed = stored && Math.abs(v - param.def()) > param.step() / 2;
        value.setTextColor(changed ? t.accent : t.inkMuted);
        reset.setVisibility(changed ? VISIBLE : INVISIBLE);
        slider.set(index(v));
    }

    private void commit(String raw) {
        String saved = listener.commit(param.key(), raw);
        if (saved == null) {
            host.feedback(host.activity().getString(R.string.clock_param_invalid, text(param.min()), text(param.max())));
        }
    }

    private void openEditor() {
        Sheet sheet = new Sheet(host.activity(), t, param.title());
        sheet.text(param.help());
        sheet.text(host.activity().getString(R.string.clock_param_range, text(param.min()), text(param.max()),
                text(param.step()).replace(" " + param.unit(), ""), text(param.def())));
        EditText field = new EditText(host.activity());
        field.setText(param.format(current));
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setTextColor(t.ink);
        field.setTextSize(Theme.BODY);
        field.setBackground(Ui.rounded(t.surfaceLow, t.dpf(14)));
        field.setPadding(t.dp(14), t.dp(12), t.dp(14), t.dp(12));
        field.setMinHeight(t.dp(48));
        field.setHint(host.activity().getString(R.string.control_exact_value)
                + (param.unit().isEmpty() ? "" : " (" + param.unit() + ")"));
        sheet.body().addView(field, Ui.match(t.dp(8), t.dp(4)));
        Runnable apply = () -> {
            String raw = field.getText().toString().trim().replace(',', '.');
            try {
                String snapped = param.format(param.snap(Double.parseDouble(raw)));
                commit(snapped);
                sheet.dismiss();
            } catch (NumberFormatException e) {
                host.feedback(host.activity().getString(R.string.clock_param_invalid, text(param.min()), text(param.max())));
            }
        };
        field.setOnEditorActionListener((v, id, e) -> {
            if (id == EditorInfo.IME_ACTION_DONE) apply.run();
            return id == EditorInfo.IME_ACTION_DONE;
        });
        sheet.action(host.activity().getString(R.string.control_default, text(param.def())), Ui.ButtonStyle.OUTLINED, () -> {
            commit(param.defaultText());
            sheet.dismiss();
        });
        sheet.action(host.activity().getString(R.string.clock_param_apply), Ui.ButtonStyle.FILLED, apply);
        sheet.show();
    }
}
