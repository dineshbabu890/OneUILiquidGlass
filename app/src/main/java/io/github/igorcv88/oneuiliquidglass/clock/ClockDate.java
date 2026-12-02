package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Typeface;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Date line of the lock clock (AOD {@code common_date}, and {@code common_local_date} for an
 * alternate calendar) in the Apple style: Samsung draws it in its own clock font with no treatment,
 * which clashes with the OULG figures. With the Apple style on, it takes the system Roboto
 * (variable, wght 600: a semibold text face, as the reference lock screens pair with their figures)
 * and, with glass on, 85% text opacity so it sits with the translucent figures. Size, position,
 * colour choice, shadow and alignment stay Samsung's. Samsung's own typeface and colour are kept
 * per view and restored when the option is off. Main thread only.
 */
final class ClockDate {
    static final String[] IDS = {"common_date", "common_local_date"};
    static final int WEIGHT = 600;
    static final float GLASS_ALPHA = .85f;

    /** What Samsung set, and what the module set (to tell a Samsung change from ours). */
    private static final class Saved {
        Typeface typeface;
        int color;
        int applied;
        /** What the view kept after our setTypeface (Samsung's view may wrap or derive the face). */
        Typeface styledFace;
        boolean glass;
        boolean fresh = true;
    }

    private static final Map<TextView, Saved> SAVED = new WeakHashMap<>();
    private static final Map<View, TextView[]> VIEWS = new WeakHashMap<>();
    private static Typeface face;

    static Typeface face() {
        if (face != null) return face;
        Typeface built = null;
        File roboto = new File("/system/fonts/Roboto-Regular.ttf");
        try {
            if (roboto.canRead()) {
                built = new Typeface.Builder(roboto).setFontVariationSettings("'wght' " + WEIGHT).build();
            }
        } catch (RuntimeException ignored) {
            // Static or unreadable file: the family below.
        }
        if (built == null) built = Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), WEIGHT, false);
        face = built;
        return face;
    }

    /** Applies or restores the date style on one clock owner. */
    static void apply(View owner, boolean on, boolean glass) {
        if (owner == null) return;
        // Resolved per owner, again after inflation/recreation: a missing view is never cached.
        TextView[] views = VIEWS.get(owner);
        if (views == null || !resolved(owner, views)) {
            views = find(owner);
            if (resolved(owner, views)) VIEWS.put(owner, views);
            else VIEWS.remove(owner);
            ClockHooks.trace("CLOCK_DATE", "owner=" + Integer.toHexString(System.identityHashCode(owner)),
                    "resolved date=" + (views[0] != null) + " local=" + (views[1] != null) + " on=" + on);
        }
        for (TextView v : views) {
            if (v == null) continue;
            if (on) style(v, glass);
            else restore(v);
        }
    }

    /** Every found view still belongs to this owner (no detached or recreated child). */
    private static boolean resolved(View owner, TextView[] views) {
        if (views[0] == null) return false;
        for (TextView v : views) {
            if (v == null) continue;
            for (android.view.ViewParent p = v.getParent(); ; p = p.getParent()) {
                if (p == owner) break;
                if (!(p instanceof View)) return false;
            }
        }
        return true;
    }

    private static TextView[] find(View owner) {
        TextView[] out = new TextView[IDS.length];
        String pkg = ClockContract.AOD; // the clock views are inflated from the AOD plugin's layouts
        for (int i = 0; i < IDS.length; i++) {
            int id = owner.getResources().getIdentifier(IDS[i], "id", pkg);
            View v = id == 0 ? null : owner.findViewById(id);
            out[i] = v instanceof TextView t ? t : null;
        }
        return out;
    }

    static int alphaColor(int color, boolean glass) {
        if (!glass) return color;
        int a = Math.round((color >>> 24) * GLASS_ALPHA);
        return (color & 0x00ffffff) | (a << 24);
    }

    /**
     * Round 13: the physical log had ~60 000 {@code CLOCK_DATE applied ... face=false} lines in seven
     * minutes. Samsung's date view keeps a face derived from ours, so the identity check failed after
     * every set, the face was set again on every draw and each set invalidated the view: a redraw
     * loop. Now the face the view kept and the colour it shows after our set are remembered; the
     * style is written again only when Samsung changed them (or the glass state changed).
     */
    static void style(TextView v, boolean glass) {
        Saved s = SAVED.get(v);
        int current = v.getCurrentTextColor();
        if (s == null) {
            s = new Saved();
            s.typeface = v.getTypeface();
            s.color = current;
            s.applied = current;
            SAVED.put(v, s);
        } else if (current != s.applied) {
            s.color = current; // Samsung changed the colour (palette, adaptive colour): keep its choice.
        }
        boolean changed = false;
        Typeface now = v.getTypeface();
        if (now != face() && (s.styledFace == null || now != s.styledFace)) {
            s.typeface = now;
            v.setTypeface(face());
            s.styledFace = v.getTypeface();
            changed = true;
        }
        if (s.fresh || current != s.applied || s.glass != glass) {
            int want = alphaColor(s.color, glass);
            if (current != want) {
                v.setTextColor(want);
                changed = true;
            }
            s.applied = v.getCurrentTextColor();
            s.glass = glass;
            s.fresh = false;
        }
        if (changed) ClockHooks.trace("CLOCK_DATE", "applied", "wght=" + WEIGHT + " alpha="
                + (v.getCurrentTextColor() >>> 24) + " face=" + (v.getTypeface() == face())
                + " kept=" + (v.getTypeface() == s.styledFace));
    }

    static void restore(TextView v) {
        Saved s = SAVED.remove(v);
        if (s == null) return;
        if (v.getTypeface() == face() || v.getTypeface() == s.styledFace) v.setTypeface(s.typeface);
        if (v.getCurrentTextColor() == s.applied) v.setTextColor(s.color);
        ClockHooks.trace("CLOCK_DATE", "restored", "samsungFace=" + (v.getTypeface() == s.typeface));
    }

    static boolean styled() {
        return !SAVED.isEmpty();
    }

    /** Option off: every styled date goes back to Samsung's. */
    static void restoreAll() {
        for (TextView v : SAVED.keySet().toArray(new TextView[0])) restore(v);
    }

    private ClockDate() {}
}
