package io.github.igorcv88.oneuiliquidglass.ui;

import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.igorcv88.oneuiliquidglass.R;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Icon;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Slider;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Theme;
import io.github.igorcv88.oneuiliquidglass.ui.kit.Ui;

/**
 * A basic clock control (Refraction, Blur, Lighting intensity): a percent slider over the canonical
 * physical parameter ({@link ClockSettings#SIMPLE}). The slider writes default × percent on the
 * parameter's grid; a value set in the advanced row that is not on the slider's grid is shown as
 * custom with its exact physical value and is never rewritten by merely showing it.
 */
@android.annotation.SuppressLint("ViewConstructor")
final class ClockSimpleRow extends LinearLayout {
    final ClockSettings.Param param;
    private final Host host;
    private final Theme t;
    private final TextView value;
    private final FrameLayout reset;
    private final Slider slider;
    private final ClockParamRow.Listener listener;
    private boolean dragging;

    ClockSimpleRow(Host host, String key, String title, ClockParamRow.Listener listener) {
        super(host.activity());
        this.host = host;
        this.t = host.theme();
        this.param = ClockSettings.param(key);
        this.listener = listener;
        setOrientation(VERTICAL);
        setPadding(t.dp(20), t.dp(12), t.dp(8), t.dp(2));
        LinearLayout line = Ui.row(host.activity());
        line.addView(Ui.text(host.activity(), t, title, Theme.BODY, t.ink, false),
                new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        value = Ui.text(host.activity(), t, "", Theme.LABEL, t.inkMuted, true);
        value.setPadding(t.dp(8), 0, t.dp(4), 0);
        line.addView(value);
        reset = Ui.iconButton(host.activity(), t, Icon.RESET, t.inkFaint,
                host.activity().getString(R.string.control_reset_a11y, title));
        reset.setOnClickListener(v -> listener.commit(param.key(), param.defaultText()));
        line.addView(reset);
        line.setMinimumHeight(t.dp(40));
        addView(line, Ui.match());
        slider = new Slider(host.activity(), t);
        int steps = (ClockSettings.SIMPLE_MAX - ClockSettings.SIMPLE_MIN) / ClockSettings.SIMPLE_STEP;
        slider.configure(steps, index(100), false);
        slider.describe(title, i -> percentAt(i) + "%");
        slider.listener(new Slider.Listener() {
            @Override public void start() {
                dragging = true;
            }

            @Override public void change(int index, boolean fromUser) {
                if (!fromUser) return;
                double v = Double.parseDouble(ClockSettings.fromPercent(param.key(), percentAt(index)));
                value.setText(percentAt(index) + "%");
                listener.preview(param.key(), v);
            }

            @Override public void stop(int index) {
                dragging = false;
                listener.commit(param.key(), ClockSettings.fromPercent(param.key(), percentAt(index)));
            }
        });
        LayoutParams sp = Ui.match();
        sp.rightMargin = t.dp(12);
        addView(slider, sp);
    }

    private static int percentAt(int index) {
        return ClockSettings.SIMPLE_MIN + index * ClockSettings.SIMPLE_STEP;
    }

    private static int index(double percent) {
        double c = Math.max(ClockSettings.SIMPLE_MIN, Math.min(ClockSettings.SIMPLE_MAX, percent));
        return (int) Math.round((c - ClockSettings.SIMPLE_MIN) / ClockSettings.SIMPLE_STEP);
    }

    /** Text for a physical value: its percent, or custom with the exact value off the slider grid. */
    String text(double v) {
        double pct = ClockSettings.percent(param.key(), v);
        Integer step = ClockSettings.simplePercent(param.key(), v);
        if (step != null) return step + "%";
        String exact = param.format(v).replace('.', ',') + (param.unit().isEmpty() ? ""
                : param.unit().equals("×") ? "×" : " " + param.unit());
        return host.activity().getString(R.string.clock_simple_custom,
                java.math.BigDecimal.valueOf(pct).setScale(1, java.math.RoundingMode.HALF_UP).stripTrailingZeros()
                        .toPlainString().replace('.', ',') + "% · " + exact);
    }

    void bind(double v, boolean stored) {
        if (dragging) return;
        value.setText(text(v));
        boolean changed = stored && Math.abs(v - param.def()) > param.step() / 2;
        value.setTextColor(changed ? t.accent : t.inkMuted);
        reset.setVisibility(changed ? VISIBLE : INVISIBLE);
        Integer step = ClockSettings.simplePercent(param.key(), v);
        slider.set(index(step != null ? step : ClockSettings.percent(param.key(), v)));
    }

    /** Dimmed with a reason when the live route cannot show this term (B/native refraction). */
    void available(boolean on) {
        setAlpha(on ? 1f : .5f);
    }
}
