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
 * Where a shade card's text really is and what the theme draws it with, for {@link ShadeInkPolicy}.
 * Main thread, bounded walk, no pixel readback: the backdrop comes from the shared capture's cells
 * (their mean colour, {@link ToneGrid#cellColors}) under the text's on-screen line extents.
 *
 * <p>Only the theme's own greys count (Foreground.themeTone): an app's accent colour, its icon and
 * artwork are its own and are neither judged nor recoloured.</p>
 *
 * <p>Shade contrast after #239: the colours are the NATIVE ones as SystemUI set them
 * ({@link Foreground#nativeTextColor}: what our swap saved), never the colour on screen mirrored
 * back (that carried our own secondary floor into the next decision). The opacity is typographic:
 * the colour's alpha times the TextView's own alpha, never the row's or the panel's opening fade.</p>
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

    /** The identity-composed body (relative luminance as an sRGB code) for a backdrop colour. */
    interface Compose { float body(float r, float g, float b); }

    static float luma(int c) {
        return (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f;
    }

    /**
     * How the hook describes notification rows (the reflection stays there): which views are rows,
     * and the rows a row draws relative to its own top ({@code out[0..1]}: its top clip to its
     * drawn height less its bottom clip, mActualHeight and not the layout height: a collapsed group
     * laid out at 2281 px draws 231).
     */
    interface Rows {
        boolean isRow(View v);
        void drawn(View row, int[] out);
    }

    /** No nested rows; a row draws its whole height (plain views, tests). */
    static final Rows PLAIN = new Rows() {
        @Override public boolean isRow(View v) { return false; }
        @Override public void drawn(View row, int[] out) { out[0] = 0; out[1] = row.getHeight(); }
    };

    /**
     * One vote of the ink policy: a notification row (a stack row, or a row nested in a group) and
     * the theme-tone text that is its own: the text of a nested row belongs to that row, never also
     * to its parent. {@code parent}: the enclosing row's key (0 for a stack row).
     */
    static final class Unit {
        final View row;
        final long key, parent;
        final Text text = new Text();
        final int[] clip;
        Unit(View row, long parent, int[] clip) {
            this.row = row; this.key = System.identityHashCode(row); this.parent = parent; this.clip = clip;
        }
    }

    /** Views walked per stack row, nested rows included. */
    static final int MAX_UNIT_VIEWS = 400;

    /**
     * The text units of the stack row {@code top} placed with its top-left at {@code (x, y)} on screen
     * (its resting place during the opening, its place on screen once the stack is still): positions
     * come from the layout (offsets within the row, valid before the first draw and whatever the
     * opening's translation or fade), clipped to what each row and its enclosing rows draw and to
     * {@code viewport} (screen l, t, r, b). A nested row that is not VISIBLE, and its text, are not
     * counted; units with no theme-tone text are not returned (no vote).
     */
    static List<Unit> units(View top, int x, int y, int[] viewport, Rows rows, boolean nativeLightText) {
        List<Unit> out = new ArrayList<>();
        if (top == null) return out;
        int[] d = new int[2];
        rows.drawn(top, d);
        int[] clip = intersect(new int[]{x, y + d[0], x + top.getWidth(), y + d[1]}, viewport);
        if (clip == null) return out;
        Unit root = new Unit(top, 0, clip);
        out.add(root);
        float extreme = nativeLightText ? 1f : 0x1d / 255f;
        ArrayDeque<Object[]> queue = new ArrayDeque<>();
        queue.add(new Object[]{top, root, x, y});
        int walked = 0;
        while (!queue.isEmpty() && walked++ < MAX_UNIT_VIEWS) {
            Object[] e = queue.poll();
            View v = (View) e[0];
            Unit owner = (Unit) e[1];
            int vx = (Integer) e[2], vy = (Integer) e[3];
            // A child hidden by its own alpha is not drawn (a cross-faded alternative layout); the
            // stack row's own visibility and alpha are the opening's and never hide its text.
            if (v != top && (v.getVisibility() != View.VISIBLE || v.getAlpha() <= .01f)) continue;
            if (v != top && rows.isRow(v)) {
                rows.drawn(v, d);
                int[] c = intersect(new int[]{vx, vy + d[0], vx + v.getWidth(), vy + d[1]}, owner.clip);
                if (c == null) continue;
                Unit nested = new Unit(v, owner.key, c);
                out.add(nested);
                owner = nested;
            }
            if (v instanceof TextView) {
                text(owner.text, (TextView) v, vx, vy, owner.clip, nativeLightText, extreme);
            } else if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View c = g.getChildAt(i);
                    int cx = vx + c.getLeft() + Math.round(c.getTranslationX()) - g.getScrollX();
                    int cy = vy + c.getTop() + Math.round(c.getTranslationY()) - g.getScrollY();
                    // Nothing of a subtree outside what its row draws is read (cost bounded by what shows).
                    if (intersect(new int[]{cx, cy, cx + c.getWidth(), cy + c.getHeight()}, owner.clip) == null) continue;
                    queue.add(new Object[]{c, owner, cx, cy});
                }
            }
        }
        out.removeIf(u -> u.text.empty());
        return out;
    }

    /** One text view at screen {@code (x, y)}: its laid-out line extents, clipped. */
    private static void text(Text t, TextView tv, int x, int y, int[] clip, boolean nativeLightText, float extreme) {
        CharSequence text = tv.getText();
        if (text == null || text.length() == 0 || tv.getWidth() <= 0 || tv.getHeight() <= 0) return;
        int nat = Foreground.nativeTextColor(tv);
        if (!Foreground.themeTone(nat, nativeLightText)) return;
        float alpha = typographicAlpha(nat, tv.getAlpha());
        if (alpha <= .05f) return;
        int left = x + tv.getTotalPaddingLeft(), top = y + tv.getTotalPaddingTop();
        Layout layout = tv.getLayout();
        int w = tv.getWidth() - tv.getTotalPaddingLeft() - tv.getTotalPaddingRight();
        int h = tv.getHeight() - tv.getTotalPaddingTop() - tv.getTotalPaddingBottom();
        if (layout != null) {
            float lw = 0f;
            for (int i = 0; i < layout.getLineCount(); i++) lw = Math.max(lw, layout.getLineWidth(i));
            w = Math.min(w, (int) Math.ceil(lw));
            h = Math.min(h, layout.getHeight());
        }
        int[] r = intersect(new int[]{left, top, left + w, top + h}, clip);
        if (r == null) return;
        float code = luma(nat), distance = Math.abs(code - extreme);
        t.area += (float) (r[2] - r[0]) * (r[3] - r[1]);
        if (primary(distance, alpha)) t.primary.add(r);
        else {
            t.secondary.add(r);
            float strength = alpha * (1f - distance);
            float weakest = Float.isFinite(t.secondaryAlpha)
                    ? t.secondaryAlpha * (1f - Math.abs(t.secondaryCode - extreme)) : Float.POSITIVE_INFINITY;
            if (strength < weakest) { t.secondaryCode = code; t.secondaryAlpha = alpha; }
        }
    }

    /** {@code a} within {@code b} (l, t, r, b), or null when nothing is left. A null {@code b} clips nothing. */
    static int[] intersect(int[] a, int[] b) {
        if (a == null) return null;
        int[] r = b == null ? a.clone() : new int[]{Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.min(a[2], b[2]), Math.min(a[3], b[3])};
        return r[2] > r[0] && r[3] > r[1] ? r : null;
    }

    /** The visible theme-tone text of {@code row} on screen, as one unit (no nested rows). */
    static Text measure(View row, boolean nativeLightText) {
        Rect clip = new Rect();
        if (row == null || !row.isShown() || !row.getGlobalVisibleRect(clip)) return new Text();
        int[] screen = new int[2], window = new int[2];
        row.getLocationOnScreen(screen);
        row.getLocationInWindow(window);
        clip.offset(screen[0] - window[0], screen[1] - window[1]);
        List<Unit> u = units(row, screen[0], screen[1], new int[]{clip.left, clip.top, clip.right, clip.bottom}, PLAIN,
                nativeLightText);
        return u.isEmpty() ? new Text() : u.get(0).text;
    }

    /**
     * The text's own opacity: its colour's alpha times its view's static alpha. The row's and the
     * panel's opening fade (ancestors) are the window's transition, not the typography, and are never
     * used as a contrast target.
     */
    static float typographicAlpha(int nativeColor, float viewAlpha) {
        float a = Color.alpha(nativeColor) / 255f;
        float v = Float.isFinite(viewAlpha) ? Math.max(0f, Math.min(1f, viewAlpha)) : 1f;
        return a * v;
    }

    /** Primary: a grey close to its side's extreme, (nearly) opaque. */
    static boolean primary(float distance, float alpha) {
        return distance <= PRIMARY_DISTANCE && alpha >= PRIMARY_ALPHA;
    }

    /** The identity body under {@code rects} as a policy region (cell colours, area-weighted). */
    static ShadeInkPolicy.Region region(ToneGrid grid, List<int[]> rects, Compose compose) {
        float[] rgb = new float[3 * MAX_SAMPLES], weights = new float[MAX_SAMPLES];
        int n = 0;
        for (int[] r : rects) n = grid.cellColors(r, rgb, weights, n);
        float[] c = new float[n], w = new float[n];
        for (int i = 0; i < n; i++) { c[i] = compose.body(rgb[3 * i], rgb[3 * i + 1], rgb[3 * i + 2]); w[i] = weights[i]; }
        return new ShadeInkPolicy.Region(c, w);
    }

    /**
     * A policy card from text rects. {@code known} false when the card has text but none of it is on
     * the capture (a sampling gap, not a legible card).
     */
    static ShadeInkPolicy.Card card(long key, ToneGrid grid, List<int[]> primary, List<int[]> secondary,
                                    Compose compose, boolean measured) {
        ShadeInkPolicy.Region p = region(grid, primary, compose), s = region(grid, secondary, compose);
        boolean known = !(p.empty() && s.empty());
        return new ShadeInkPolicy.Card(key, p, s, 1f, measured, known);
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
     * The two inks: the native one as measured (theme defaults when nothing was), the other its
     * mirror (Foreground mirrors each grey, opacity kept). Index 0 light, 1 dark. The native ink's cap
     * is its own opacity (the theme's design is never boosted); only the mirrored translucent grey may
     * be raised (Foreground.textAlphaFloor) up to {@link ShadeInkPolicy#SECONDARY_ALPHA_CAP}.
     */
    static ShadeInkPolicy.Ink[] inks(boolean nativeLightText, float secondaryCode, float secondaryAlpha) {
        float primary = nativeLightText ? 1f : 0x1d / 255f;
        float sc = Float.isFinite(secondaryCode) ? secondaryCode : primary;
        float sa = Float.isFinite(secondaryAlpha) ? secondaryAlpha : nativeLightText ? .78f : 1f;
        ShadeInkPolicy.Ink nat = new ShadeInkPolicy.Ink(nativeLightText, primary, 1f, sc, sa, sa);
        ShadeInkPolicy.Ink mirrored = new ShadeInkPolicy.Ink(!nativeLightText, 1f - primary, 1f, 1f - sc, sa,
                sa < .999f ? Math.max(sa, ShadeInkPolicy.SECONDARY_ALPHA_CAP) : sa);
        return nativeLightText ? new ShadeInkPolicy.Ink[]{nat, mirrored} : new ShadeInkPolicy.Ink[]{mirrored, nat};
    }
}
