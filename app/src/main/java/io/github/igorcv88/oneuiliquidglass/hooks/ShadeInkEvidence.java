package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Color;
import android.graphics.Rect;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import io.github.igorcv88.oneuiliquidglass.glass.ShadeInkPolicy;
import io.github.igorcv88.oneuiliquidglass.glass.ToneGrid;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * PR239 WP3: where a shade card's text really is and what it is drawn with, for
 * {@link ShadeInkPolicy}. Main thread, bounded walk, no pixel readback: the backdrop comes from the
 * shared capture's cells ({@link ToneGrid#cellMeans}) under the text's on-screen line extents.
 *
 * <p>Only the theme's own greys count (Foreground.themeTone): an app's accent colour, its icon and
 * artwork are its own and are neither judged nor recoloured. Colours are read in their native
 * form (a swapped view's colour is mirrored back), with the opacity of the view chain.</p>
 */
final class ShadeInkEvidence {
    private ShadeInkEvidence() { }

    /** Views walked per row, and backdrop samples per region (cells of ~120 x band px). */
    static final int MAX_VIEWS = 160, MAX_SAMPLES = 96;
    /** A grey this close (luma code) to its side's extreme at this opacity is primary text. */
    static final float PRIMARY_DISTANCE = .08f, PRIMARY_ALPHA = .95f;

    /** The text of one row. Rects are screen coordinates (left, top, right, bottom). */
    static final class Text {
        final List<int[]> primary = new ArrayList<>(), secondary = new ArrayList<>();
        /** The weakest secondary text in native colours (NaN: none). */
        float secondaryCode = Float.NaN, secondaryAlpha = Float.NaN;
        float area;
        boolean empty() { return primary.isEmpty() && secondary.isEmpty(); }
    }

    /** The identity-composed body for a backdrop code. */
    interface Compose { float body(float code); }

    static float luma(int c) {
        return (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f;
    }

    /** The visible theme-tone text of {@code row}, clipped to what the row shows. */
    static Text measure(View row, boolean swapped, boolean nativeLightText) {
        Text t = new Text();
        Rect clip = new Rect();
        if (row == null || !row.isShown() || !row.getGlobalVisibleRect(clip)) return t;
        int[] screen = new int[2], window = new int[2];
        row.getLocationOnScreen(screen);
        row.getLocationInWindow(window);
        clip.offset(screen[0] - window[0], screen[1] - window[1]);
        float extreme = nativeLightText ? 1f : 0x1d / 255f;
        float weakest = Float.POSITIVE_INFINITY;
        ArrayDeque<View> queue = new ArrayDeque<>();
        queue.add(row);
        int walked = 0;
        int[] at = new int[2];
        while (!queue.isEmpty() && walked++ < MAX_VIEWS) {
            View v = queue.poll();
            if (v.getVisibility() != View.VISIBLE || v.getAlpha() <= .01f) continue;
            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                CharSequence text = tv.getText();
                if (text == null || text.length() == 0 || tv.getWidth() <= 0 || tv.getHeight() <= 0) continue;
                int shown = tv.getCurrentTextColor();
                int nat = swapped ? Foreground.mirror(shown) : shown;
                if (!Foreground.themeTone(nat, nativeLightText)) continue;
                float alpha = Color.alpha(nat) / 255f * chainAlpha(v, row);
                if (alpha <= .05f) continue;
                tv.getLocationOnScreen(at);
                int left = at[0] + tv.getTotalPaddingLeft(), top = at[1] + tv.getTotalPaddingTop();
                Layout layout = tv.getLayout();
                int w = tv.getWidth() - tv.getTotalPaddingLeft() - tv.getTotalPaddingRight();
                int h = tv.getHeight() - tv.getTotalPaddingTop() - tv.getTotalPaddingBottom();
                if (layout != null) {
                    float lw = 0f;
                    for (int i = 0; i < layout.getLineCount(); i++) lw = Math.max(lw, layout.getLineWidth(i));
                    w = Math.min(w, (int) Math.ceil(lw));
                    h = Math.min(h, layout.getHeight());
                }
                int[] r = {Math.max(left, clip.left), Math.max(top, clip.top), Math.min(left + w, clip.right), Math.min(top + h, clip.bottom)};
                if (r[2] <= r[0] || r[3] <= r[1]) continue;
                float code = luma(nat), distance = Math.abs(code - extreme);
                t.area += (float) (r[2] - r[0]) * (r[3] - r[1]);
                if (distance <= PRIMARY_DISTANCE && alpha >= PRIMARY_ALPHA) t.primary.add(r);
                else {
                    t.secondary.add(r);
                    // Weakest: the least ink (opacity times closeness to the extreme).
                    float strength = alpha * (1f - distance);
                    if (strength < weakest) { weakest = strength; t.secondaryCode = code; t.secondaryAlpha = alpha; }
                }
            } else if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) queue.add(g.getChildAt(i));
            }
        }
        return t;
    }

    private static float chainAlpha(View v, View root) {
        float a = 1f;
        for (View p = v; p != null; ) {
            a *= p.getAlpha();
            if (p == root || !(p.getParent() instanceof View)) break;
            p = (View) p.getParent();
        }
        return Math.max(0f, Math.min(1f, a));
    }

    /** The identity body under {@code rects} as a policy region (cell means, area-weighted). */
    static ShadeInkPolicy.Region region(ToneGrid grid, List<int[]> rects, Compose compose) {
        float[] codes = new float[MAX_SAMPLES], weights = new float[MAX_SAMPLES];
        int n = 0;
        for (int[] r : rects) n = grid.cellMeans(r, codes, weights, n);
        float[] c = new float[n], w = new float[n];
        for (int i = 0; i < n; i++) { c[i] = compose.body(codes[i]); w[i] = weights[i]; }
        return new ShadeInkPolicy.Region(c, w);
    }

    /**
     * The projected text of a row at rest (before its first draw): the text column (18-85 % of the
     * width), primary in the upper, secondary in the lower part of the drawn height.
     */
    static void projected(int left, int top, int right, int bottom, List<int[]> primary, List<int[]> secondary) {
        int w = right - left, h = bottom - top;
        if (w <= 0 || h <= 0) return;
        int x0 = left + Math.round(w * .18f), x1 = left + Math.round(w * .85f);
        primary.add(new int[]{x0, top + Math.round(h * .18f), x1, top + Math.round(h * .50f)});
        secondary.add(new int[]{x0, top + Math.round(h * .50f), x1, top + Math.round(h * .82f)});
    }

    /**
     * The two inks: the native one as measured (defaults when nothing was), the other its mirror
     * (Foreground mirrors each grey, opacity kept). Index 0 light, 1 dark.
     */
    static ShadeInkPolicy.Ink[] inks(boolean nativeLightText, float secondaryCode, float secondaryAlpha) {
        float primary = nativeLightText ? 1f : 0x1d / 255f;
        float sc = Float.isFinite(secondaryCode) ? secondaryCode : primary;
        float sa = Float.isFinite(secondaryAlpha) ? secondaryAlpha : nativeLightText ? .78f : 1f;
        // Only a swapped (mirrored) translucent grey can be raised (Foreground.textAlphaFloor); the
        // native ink keeps the theme's own colours, so its cap is its own opacity.
        ShadeInkPolicy.Ink nat = new ShadeInkPolicy.Ink(nativeLightText, primary, 1f, sc, sa, sa);
        ShadeInkPolicy.Ink mirrored = new ShadeInkPolicy.Ink(!nativeLightText, 1f - primary, 1f, 1f - sc, sa,
                sa < .999f ? ShadeInkPolicy.SECONDARY_ALPHA_CAP : sa);
        return nativeLightText ? new ShadeInkPolicy.Ink[]{nat, mirrored} : new ShadeInkPolicy.Ink[]{mirrored, nat};
    }
}
