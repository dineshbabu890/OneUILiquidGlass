package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.Objects;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;

/** One committed ink polarity for the verified ongoing Now Bar card, across both layouts.
 * The card's existing glass body is unchanged. Individual glyphs never sample independently.
 */
final class NowBarGroupTone {
    private static final long SAMPLE_MS = 1000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ToastTone.Ink ink = new ToastTone.Ink();
    private final NowBarIconLease compact, expanded, other, info;
    private final NowBarIconVisibilityBridge bridge;
    private WeakReference<View> root = new WeakReference<>(null);
    private WeakReference<View> host = new WeakReference<>(null);
    private String pkg;
    private Boolean scene;
    private boolean light;
    private long nextSample;
    private int generation;
    private Runnable cancelSample;
    private final Runnable tick = this::sample;
    private final int[] xy = new int[2];

    NowBarGroupTone(NowBarIconLease compact, NowBarIconLease expanded,
                    NowBarIconLease other, NowBarIconLease info, NowBarIconVisibilityBridge bridge) {
        this.compact = compact; this.expanded = expanded; this.other = other; this.info = info;
        this.bridge = bridge;
    }

    boolean light() { return light; }

    void sync(View card, View fill, boolean shown, String packageName) {
        if (!shown || card == null || fill == null) { stop(); return; }
        if (root.get() != card || host.get() != fill || !Objects.equals(pkg, packageName)) {
            stop();
            root = new WeakReference<>(card);
            host = new WeakReference<>(fill);
            pkg = packageName;
            TextView label = firstText(card);
            light = label != null && !ink.nativeLight(label);
        }
        // A native bind may replace text/color independently of the icon. Repair both in
        // the same traversal, before the new glyph is published with this same decision.
        apply(card, light);
        if (SystemClock.uptimeMillis() >= nextSample) sample();
    }

    private boolean active(View v) {
        View card = root.get();
        if (v == null || card == null || !v.isAttachedToWindow() || !v.isShown()
                || LiveGlass.accumulatedAlpha(v) < .05f
                || !(v.getBackground() instanceof LiveGlassDrawable)
                || !((LiveGlassDrawable) v.getBackground()).showsGlass()) return false;
        PowerManager pm = v.getContext().getSystemService(PowerManager.class);
        return pm == null || pm.isInteractive();
    }

    private void sample() {
        main.removeCallbacks(tick);
        View v = host.get();
        if (!active(v)) {
            cancel();
            nextSample = 0;
            return;
        }
        if (v.getWidth() <= 0 || v.getHeight() <= 0) {
            nextSample = SystemClock.uptimeMillis() + 80;
            main.postDelayed(tick, 80);
            return;
        }
        cancel();
        nextSample = SystemClock.uptimeMillis() + SAMPLE_MS;
        int epoch = generation;
        v.getLocationOnScreen(xy);
        final int x = xy[0], y = xy[1], w = v.getWidth(), h = v.getHeight();
        cancelSample = ShadeTone.measureTransient(v, luma -> {
            View current = host.get(), card = root.get();
            if (epoch != generation || !active(current) || card == null || !Double.isFinite(luma)) return;
            current.getLocationOnScreen(xy);
            if (Math.abs(xy[0] - x) > 8 || Math.abs(xy[1] - y) > 8
                    || Math.abs(current.getWidth() - w) > 8 || Math.abs(current.getHeight() - h) > 8) {
                // Expansion/movement made this measurement obsolete; keep the committed tone.
                nextSample = 0;
                main.removeCallbacks(tick);
                main.post(tick);
                return;
            }
            boolean next = ShadeTone.lightBackdrop((float) luma, scene);
            boolean changed = scene == null || next != light;
            scene = next;
            apply(card, next);
            if (changed) Probe.log("NOWBAR_GROUP_CONTRAST", "light=" + next
                    + " luma=" + String.format(java.util.Locale.ROOT, "%.2f", luma));
        });
        main.postDelayed(tick, SAMPLE_MS);
    }

    /** One main-thread commit for all text and all already eligible monochrome glyphs. */
    void apply(View card, boolean lightBackdrop) {
        light = lightBackdrop;
        ink.apply(card, light ? Color.BLACK : Color.WHITE);
        compact.applyTone(light);
        expanded.applyTone(light);
        other.applyTone(light);
        info.applyTone(light);
        syncBridge();
    }

    void syncBridge() {
        bridge.applyGroupTone(expanded.currentTarget(), light ? Color.BLACK : Color.WHITE);
    }

    private void cancel() {
        generation++;
        if (cancelSample != null) { cancelSample.run(); cancelSample = null; }
    }

    void stop() {
        main.removeCallbacks(tick);
        cancel();
        ink.restore();
        root.clear();
        host.clear();
        pkg = null;
        scene = null;
        light = false;
        nextSample = 0;
    }

    private static TextView firstText(View v) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof TextView) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView label = firstText(g.getChildAt(i));
                if (label != null) return label;
            }
        }
        return null;
    }
}
