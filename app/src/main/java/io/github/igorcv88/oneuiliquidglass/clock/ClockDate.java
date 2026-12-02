package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.util.Map;
import java.util.WeakHashMap;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;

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

    /**
     * R19 owner controls: size (fraction of Samsung's), weight (wght), the date–time gap (px, away
     * from the figures) and its own translucency (independent of the figures' glass).
     */
    record Style(float size, int weight, float gap, boolean glass) {
        static Style of(boolean glass) {
            return new Style(1f, WEIGHT, 0f, glass);
        }

        static Style current() {
            java.util.function.Function<String, String> c = io.github.igorcv88.oneuiliquidglass.config.ConfigClient::override;
            float density = android.content.res.Resources.getSystem().getDisplayMetrics().density;
            return new Style((float) (ClockSettings.value(ClockSettings.DATE_SIZE, c) / 100.0),
                    (int) Math.round(ClockSettings.value(ClockSettings.DATE_WEIGHT, c)),
                    (float) ClockSettings.value(ClockSettings.DATE_GAP, c) * density,
                    ClockSettings.value(ClockSettings.DATE_GLASS, c) >= .5);
        }

        /** Text opacity: 85 % at semibold and heavier, up to 95 % for thin weights (they lose contrast first). */
        float alpha() {
            if (!glass) return 1f;
            return Math.max(GLASS_ALPHA, Math.min(.95f, GLASS_ALPHA + (WEIGHT - weight) / 300f * .07f));
        }
    }

    /** What Samsung set, and what the module set (to tell a Samsung change from ours). */
    private static final class Saved {
        Typeface typeface;
        int color;
        int applied;
        /** What the view kept after our setTypeface (Samsung's view may wrap or derive the face). */
        Typeface styledFace;
        Style style;
        boolean fresh = true;
        /** Samsung's size and translation, and what the module set on top. */
        float size, appliedSize, translation, appliedTranslation;
    }

    private static final Map<TextView, Saved> SAVED = new WeakHashMap<>();
    private static final Map<View, TextView[]> VIEWS = new WeakHashMap<>();
    private static final Map<Integer, Typeface> FACES = new java.util.HashMap<>();

    static Typeface face() {
        return face(WEIGHT);
    }

    static Typeface face(int weight) {
        int w = Math.max(100, Math.min(900, weight));
        Typeface cached = FACES.get(w);
        if (cached != null) return cached;
        Typeface built = null;
        File roboto = new File("/system/fonts/Roboto-Regular.ttf");
        try {
            if (roboto.canRead()) {
                built = new Typeface.Builder(roboto).setFontVariationSettings("'wght' " + w).build();
            }
        } catch (RuntimeException ignored) {
            // Static or unreadable file: the family below.
        }
        if (built == null) built = Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), w, false);
        FACES.put(w, built);
        return built;
    }

    /** Applies or restores the date style on one clock owner. */
    static void apply(View owner, boolean on, Style style) {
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
            if (on) style(v, style, owner);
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
        return alphaColor(color, glass ? GLASS_ALPHA : 1f);
    }

    static int alphaColor(int color, float alpha) {
        if (alpha >= 1f) return color;
        int a = Math.round((color >>> 24) * alpha);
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
        style(v, Style.of(glass), null);
    }

    /**
     * R19: the R18 logs still had 48-458 {@code CLOCK_DATE applied} lines per stage, in pairs, 6 per
     * wake on average. Each line now names what was rewritten ({@code why=face|color|size|gap}) and
     * repeats of the same line are counted, not printed, so the next log shows what Samsung keeps
     * resetting.
     */
    static void style(TextView v, Style style, View owner) {
        Saved s = SAVED.get(v);
        int current = v.getCurrentTextColor();
        if (s == null) {
            s = new Saved();
            s.typeface = v.getTypeface();
            s.color = current;
            s.applied = current;
            s.size = v.getTextSize();
            s.appliedSize = s.size;
            s.translation = v.getTranslationY();
            s.appliedTranslation = s.translation;
            SAVED.put(v, s);
        } else if (current != s.applied) {
            s.color = current; // Samsung changed the colour (palette, adaptive colour): keep its choice.
        }
        StringBuilder why = new StringBuilder();
        Typeface want = face(style.weight());
        Typeface now = v.getTypeface();
        boolean weightChanged = s.style != null && s.style.weight() != style.weight();
        if (now != want && (s.styledFace == null || now != s.styledFace || weightChanged)) {
            if (s.styledFace == null || now != s.styledFace) s.typeface = now; // Samsung's own face
            v.setTypeface(want);
            s.styledFace = v.getTypeface();
            why.append("face,");
        }
        if (s.fresh || current != s.applied || s.style == null || s.style.alpha() != style.alpha()) {
            int color = alphaColor(s.color, style.alpha());
            if (current != color) {
                v.setTextColor(color);
                why.append("color,");
            }
            s.applied = v.getCurrentTextColor();
        }
        float size = v.getTextSize();
        if (size != s.appliedSize) s.size = size; // Samsung resized it (font scale, layout change)
        float targetSize = s.size * style.size();
        if (Math.abs(size - targetSize) > .5f) {
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetSize);
            why.append("size,");
        }
        s.appliedSize = v.getTextSize();
        float ty = v.getTranslationY();
        if (ty != s.appliedTranslation) s.translation = ty; // Samsung moved it
        float targetTy = s.translation + direction(v, owner) * style.gap();
        if (Math.abs(ty - targetTy) > .5f) {
            v.setTranslationY(targetTy);
            why.append("gap,");
        }
        s.appliedTranslation = v.getTranslationY();
        s.style = style;
        s.fresh = false;
        if (why.length() > 0) log("why=" + why.substring(0, why.length() - 1) + " wght=" + style.weight() + " alpha="
                + (v.getCurrentTextColor() >>> 24) + " size=" + Math.round(v.getTextSize()) + " gap="
                + Math.round(v.getTranslationY() - s.translation) + " kept=" + (v.getTypeface() == s.styledFace));
    }

    /** -1 when the date sits above the figures (away = up), +1 below. */
    private static int direction(TextView v, View owner) {
        if (owner == null || owner.getHeight() == 0) return -1;
        int[] a = new int[2], b = new int[2];
        v.getLocationInWindow(a);
        owner.getLocationInWindow(b);
        float center = a[1] - v.getTranslationY() + v.getHeight() / 2f - b[1];
        return center < owner.getHeight() / 2f ? -1 : 1;
    }

    private static String lastLog;
    private static int repeats;

    private static void log(String line) {
        if (line.equals(lastLog)) {
            repeats++;
            return;
        }
        ClockHooks.trace("CLOCK_DATE", "applied", line + (repeats > 0 ? " previousRepeats=" + repeats : ""));
        lastLog = line;
        repeats = 0;
    }

    static void restore(TextView v) {
        Saved s = SAVED.remove(v);
        if (s == null) return;
        if (v.getTypeface() == s.styledFace || FACES.containsValue(v.getTypeface())) v.setTypeface(s.typeface);
        if (v.getCurrentTextColor() == s.applied) v.setTextColor(s.color);
        if (v.getTextSize() == s.appliedSize) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, s.size);
        if (v.getTranslationY() == s.appliedTranslation) v.setTranslationY(s.translation);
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
