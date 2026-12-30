package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * The unlocked shade's contrast dim under light text (28/12/2026): black over the whole panel, only as
 * much as the text needs, and only when the other ink would not read either (ShadeInkPolicy.RESCUE is
 * tried first). Judged under the notifications' own text, never on the rest of the shade. It replaces the per-card contrast field, which darkened the glass itself and
 * left it greyer than the panel around it. The panel owns the dim; a card with its own blur
 * region, which replaces the panel's colour (ShadeExitDim), draws the same black over that region, so card and panel
 * keep one brightness and the glass adds none of its own.
 *
 * <p>Luma is Rec. 709 on sRGB codes, as in the rest of the shade's model, and black at alpha a scales a
 * code by 1 - a. {@link #TARGET} is the code white text reads on at 3:1. Below {@link #FROM} (about
 * 1.7:1, ShadeInkPolicy.RESCUE) nothing is dimmed; the share then grows to the whole need at
 * {@link #FULL} (about 1.35:1).
 *
 * <p>Pure state with an injected clock, main thread.
 */
public final class ShadeNeedDim {
    public static final float TARGET = .585f, FROM = .78f, FULL = .87f, MAX = .42f;
    /** Two consecutive samples this close confirm a new level; a target this close to the held one is it. */
    public static final float STEP = .05f;
    /** A confirmed change of an open shade eases over this long. */
    public static final long EASE_MS = 450;

    /** The dim light text needs over a backdrop of this luma: 0 for a mid, dark or unknown one. */
    public static float need(float luma) {
        if (!(luma > FROM)) return 0f;
        float c = Math.min(1f, luma), t = Math.min(1f, (c - FROM) / (FULL - FROM));
        return Math.min(MAX, (1f - TARGET / c) * t * t * (3f - 2f * t));
    }

    /** What light text needs on the notification that needs most: the bright side under its main text. */
    public static float need(java.util.List<ShadeInkPolicy.Card> cards) {
        float most = 0f;
        for (ShadeInkPolicy.Card c : cards) {
            if (!c.known() || c.key() == 0) continue;
            ShadeInkPolicy.Region text = c.primary().empty() ? c.secondary() : c.primary();
            most = Math.max(most, need(text.quantile(ShadeInkPolicy.COVERAGE)));
        }
        return most;
    }

    /**
     * The fill of a shade card while the panel is dimmed by {@code alpha} (0-255): the same black when the
     * card has its own blur region, whether or not the compositor refracts it. At 0, as whenever HDR content
     * is shown, the card's own fill is unchanged.
     */
    public static int cardFill(int own, boolean ownRegion, int alpha) {
        return ownRegion && alpha > 0 ? Math.min(255, alpha) << 24 : own;
    }

    private float from, to, pending = Float.NaN;
    private long startAt;

    /** The opening's own level, before any card is drawn: no easing here (DimRamp eases the onset). */
    public void start(float target) { from = to = target; pending = Float.NaN; startAt = 0; }

    /** A later sample of the same opening; returns whether the level starts moving. */
    public boolean offer(float target, long now) {
        if (Math.abs(target - to) < STEP && (target > 0f || to == 0f)) { pending = Float.NaN; return false; }
        if (Float.isNaN(pending) || Math.abs(target - pending) >= STEP) { pending = target; return false; }
        move(target, now);
        return true;
    }

    /** A decided change (the text's polarity, the fixed minimum): no confirmation. */
    public boolean move(float target, long now) {
        pending = Float.NaN;
        if (target == to) return false;
        from = value(now); to = target; startAt = now;
        return true;
    }

    public float value(long now) {
        if (from == to || now - startAt >= EASE_MS) return to;
        float t = Math.max(0f, (now - startAt) / (float) EASE_MS);
        return from + (to - from) * t * t * (3f - 2f * t);
    }
    public boolean moving(long now) { return from != to && now - startAt < EASE_MS; }
    public float target() { return to; }
}
