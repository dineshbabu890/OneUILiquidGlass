package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable;
import io.github.igorcv88.oneuiliquidglass.glass.Material;
import io.github.igorcv88.oneuiliquidglass.glass.ShadeTone;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import io.github.igorcv88.oneuiliquidglass.glass.ToastSurfaceContrast;

/** A tone lease scoped to one classified SystemUI text toast. Never touches app icons or duration. */
final class ToastTone {
    private static final long SAMPLE_MS = 400;
    private final WeakReference<View> root;
    private final LiveGlass glass;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Ink ink = new Ink();
    private WeakReference<View> host = new WeakReference<>(null);
    private LiveGlassDrawable drawable;
    private Boolean scene;
    private long nextSample;
    private int generation;
    private Runnable cancelSample;
    private final Runnable tick = this::sample;

    ToastTone(View root, LiveGlass glass) {
        this.root = new WeakReference<>(root);
        this.glass = glass;
    }

    void sync(View v, boolean shown) {
        LiveGlassDrawable g = glass.glassOf(v);
        if (!shown || g == null || !g.showsGlass() || !v.isAttachedToWindow()
                || !glass.allows(LiveSurface.TOAST)) {
            stop();
            return;
        }
        if (drawable != g) {
            stop();
            drawable = g;
            host = new WeakReference<>(v);
        }
        if (SystemClock.uptimeMillis() >= nextSample) sample();
    }

    private boolean active(View v) {
        return v != null && drawable != null && v.isAttachedToWindow() && v.isShown()
                && glass.glassOf(v) == drawable && drawable.showsGlass()
                && glass.allows(LiveSurface.TOAST);
    }

    private void sample() {
        View v = host.get();
        if (!active(v)) { stop(); return; }
        main.removeCallbacks(tick);
        if (v.getWidth() <= 0 || v.getHeight() <= 0 || LiveGlass.accumulatedAlpha(v) < .2f) {
            nextSample = SystemClock.uptimeMillis() + 48;
            main.postDelayed(tick, 48);
            return;
        }
        if (cancelSample != null) cancelSample.run();
        nextSample = SystemClock.uptimeMillis() + SAMPLE_MS;
        final int request = ++generation;
        cancelSample = ShadeTone.measureTransient(v, luma -> {
            View current = host.get(), content = root.get();
            if (request != generation || !active(current) || content == null) return;
            TextView label = firstText(content);
            if (label == null) return;
            boolean nativeLight = ink.nativeLight(label);
            Material m = ShadeTone.materialForInk((float) luma, scene, false, nativeLight);
            scene = m.light;
            int veil = m.swap ? m.veil : ShadeTone.overNative(m.veil, drawable.currentTint());
            // Text contrast alone does not separate a white pane from a white backdrop.
            // A dark-ink toast needs a small neutral density difference and a dark edge
            // component which cannot be cancelled by the additive white glass light.
            boolean darkInk = m.swap ? m.light : !nativeLight;
            int base = veil != 0 ? veil : drawable.currentTint();
            int separation = ToastSurfaceContrast.bodyVeil((float) luma, darkInk);
            if (separation != 0) veil = ShadeTone.overNative(separation, base);
            drawable.setContrastVeil(veil);
            int rimAlpha = ToastSurfaceContrast.rimAlpha((float) luma, darkInk);
            drawable.setToastSeparation(rimAlpha);
            Tuning t = Tuning.get();
            drawable.setContrastEdge(m.light, t.lightEdge, m.light ? t.lightOutline : 0f);
            if (m.swap) ink.apply(content, m.light ? Color.BLACK : Color.WHITE);
            else ink.restore();
            Probe.log("TOAST_CONTRAST", "luma=" + String.format(java.util.Locale.ROOT, "%.2f", luma)
                    + " light=" + m.light + " swap=" + m.swap
                    + " bodyVeil=" + Integer.toHexString(veil) + " rimAlpha=" + rimAlpha);
        });
        main.postDelayed(tick, SAMPLE_MS);
    }

    private void stop() {
        generation++;
        main.removeCallbacks(tick);
        if (cancelSample != null) { cancelSample.run(); cancelSample = null; }
        ink.restore();
        if (drawable != null) {
            drawable.setContrastVeil(0);
            drawable.setContrastEdge(false, 0f, 0f);
            drawable.setToastSeparation(0);
        }
        drawable = null;
        host.clear();
        scene = null;
        nextSample = 0;
    }

    private static TextView firstText(View view) {
        if (view instanceof TextView) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView found = firstText(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Keep the exact native ColorStateList, and do not overwrite a native rebind on restore. */
    static final class Ink {
        private static final class Saved {
            final ColorStateList nativeColors;
            int applied;
            Saved(ColorStateList colors, int applied) { nativeColors = colors; this.applied = applied; }
        }
        private final WeakHashMap<TextView, Saved> leases = new WeakHashMap<>();
        boolean nativeLight(TextView v) {
            Saved s = leases.get(v);
            int c = s == null ? v.getCurrentTextColor() : s.nativeColors.getDefaultColor();
            return Color.red(c) * .2126 + Color.green(c) * .7152 + Color.blue(c) * .0722 >= 128;
        }
        void apply(View root, int color) {
            if (root instanceof TextView) {
                TextView v = (TextView) root;
                Saved s = leases.get(v);
                if (s == null || v.getCurrentTextColor() != s.applied) {
                    s = new Saved(v.getTextColors(), color);
                    leases.put(v, s);
                }
                s.applied = color;
                if (v.getCurrentTextColor() != color) v.setTextColor(color);
            }
            if (root instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) root;
                for (int i = 0; i < g.getChildCount(); i++) apply(g.getChildAt(i), color);
            }
        }
        void restore() {
            for (java.util.Map.Entry<TextView, Saved> e : leases.entrySet()) {
                TextView v = e.getKey();
                Saved s = e.getValue();
                if (v != null && v.getCurrentTextColor() == s.applied) v.setTextColor(s.nativeColors);
            }
            leases.clear();
        }
    }
}
