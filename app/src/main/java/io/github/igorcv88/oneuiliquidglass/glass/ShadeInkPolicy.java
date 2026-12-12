package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * PR239 WP3 (foreground-first, HANDOFF §3 and ADDENDUM "mixed backdrop"): the one Shade decision of
 * text polarity, secondary-text opacity and the exceptional per-card tonal correction, made jointly
 * for every card of an opening. Pure: no Android, no clocks (callers pass capture timestamps).
 *
 * <p>Contract:
 * <ol>
 *   <li>Every card is judged on the backdrop under its own text regions (primary and secondary), as
 *       the identity material composes it (sRGB-space blending, as the GPU blends SDR layers), never on
 *       a whole-screen mean and never on one p5/p95 extreme of a wide rectangle: a region's score is
 *       the contrast reached by {@link #COVERAGE} of its (area-weighted) samples.</li>
 *   <li>Both polarities are evaluated with identity material. One that makes every card legible is
 *       used; when both do, the current (stable) one is kept.</li>
 *   <li>Foreground first: the secondary text may become more opaque (never above
 *       {@link #SECONDARY_ALPHA_CAP}, so the hierarchy holds) before anything optical is considered.</li>
 *   <li>Only when both polarities still fail, each polarity's smallest per-card correction within the
 *       explicit budget ({@link #LIFT_MAX}/{@link #DARKEN_MIN}) is computed for the deficient cards
 *       only; legible cards keep exactly 1. Polarities are ranked lexicographically: severe residual
 *       cards, residual deficit (with a tolerance), optical cost, number of modified cards, stability.
 *       No weight lets a marginal numeric gain buy a large visual change.</li>
 *   <li>A correction that the budget cannot complete stops at the budget; the residual deficit is
 *       reported, never hidden behind a heavier veil.</li>
 * </ol>
 * Exceptional corrections are only offered when the caller says the evidence is reliable and the
 * transport can carry them ({@code allowCorrection}); otherwise every gain is exactly 1.</p>
 */
public final class ShadeInkPolicy {
    private ShadeInkPolicy() { }

    /** Reference contrast for normal text (WCAG 2.x); a target, not a mandate to ruin the glass. */
    public static final float TARGET = 4.5f;
    /** Below this a card is severely deficient (residual reported as severe). */
    public static final float SEVERE = 3.0f;
    /** Secondary text is legible at this contrast once its opacity has been raised within the cap. */
    public static final float SECONDARY_MIN = 3.0f;
    /** Share of a region's samples that must reach the contrast (its score is that quantile). */
    public static final float COVERAGE = 0.90f;
    /** Highest opacity secondary text is raised to: primary stays visibly stronger. */
    public static final float SECONDARY_ALPHA_CAP = 0.90f;
    /**
     * Provisional engineering budget of the exceptional correction (linear-light gain on the card's
     * body): at most +0.43 / -0.43 octave. Lifting a dark card for dark ink, darkening a light card
     * for light ink. Final perceptual acceptance is physical (Igor), not this number.
     */
    public static final float LIFT_MAX = 1.35f, DARKEN_MIN = 0.74f;
    /** A needed correction closer to identity than this (|ln g|) is not applied: identity holds. */
    public static final float IDENTITY_DEADBAND = 0.03f;
    /** Two residual deficits (sum of ln ratios) closer than this rank as equal. */
    static final float RESIDUAL_TOLERANCE = 0.05f;

    /**
     * An ink: the sRGB code (grey) and opacity of its primary text, and of its secondary text (the
     * weakest measured secondary colour: a grey and/or a translucent tone of the same side).
     */
    public record Ink(boolean light, float code, float primaryAlpha, float secondaryCode, float secondaryAlpha,
                      float secondaryCap) {
        public Ink {
            code = clamp(code);
            secondaryCode = Float.isFinite(secondaryCode) ? clamp(secondaryCode) : code;
            primaryAlpha = alphaOr(primaryAlpha, 1f);
            secondaryAlpha = alphaOr(secondaryAlpha, primaryAlpha);
            // The cap is what the foreground can really reach for this ink (its own alpha: no boost).
            secondaryCap = Float.isFinite(secondaryCap) ? Math.max(secondaryAlpha, Math.min(1f, secondaryCap)) : secondaryAlpha;
        }
        public Ink(boolean light, float code, float primaryAlpha, float secondaryCode, float secondaryAlpha) {
            this(light, code, primaryAlpha, secondaryCode, secondaryAlpha, SECONDARY_ALPHA_CAP);
        }
        public Ink(boolean light, float code, float primaryAlpha, float secondaryAlpha) {
            this(light, code, primaryAlpha, code, secondaryAlpha);
        }
    }

    /**
     * Backdrop under a text region as the identity material composes it: sRGB code values (0-1)
     * with their weights (area). Empty: the region is not on the capture.
     */
    public record Region(float[] code, float[] weight) {
        public Region {
            code = code == null ? new float[0] : code.clone();
            weight = weight == null ? new float[0] : weight.clone();
            if (weight.length != code.length) {
                float[] w = new float[code.length];
                Arrays.fill(w, 1f);
                weight = w;
            }
        }
        public static Region uniform(float code) { return new Region(new float[]{code}, new float[]{1f}); }
        public boolean empty() {
            for (float w : weight) if (w > 0f) return false;
            return true;
        }
    }

    /**
     * One card: {@code key} identifies its row for the caller; {@code relevance} is its text area
     * share (or 1); {@code measured} whether the regions come from the card's real text views (true)
     * or from the projected resting layout (false: never enough for an optical correction).
     */
    public record Card(long key, Region primary, Region secondary, float relevance, boolean measured) {
        public Card {
            relevance = Float.isFinite(relevance) && relevance > 0f ? relevance : 1f;
        }
    }

    /** One card under one polarity. {@code gain}: the correction (1: identity). */
    public record CardResult(long key, float primaryContrast, float secondaryContrast, float secondaryAlpha,
                             boolean legible, float gain, float residual, boolean severe) {
        public boolean corrected() { return gain != 1f; }
    }

    /** One polarity for the whole set. */
    public record Candidate(boolean lightInk, boolean legible, float secondaryAlpha, List<CardResult> cards,
                            float residual, int severe, float cost, int modified, float worstPrimary) { }

    /** The decision. {@code reason}: why this polarity; {@code light}/{@code dark}: both candidates. */
    public record Decision(boolean lightInk, float secondaryAlpha, List<CardResult> cards, String reason,
                           Candidate light, Candidate dark) {
        public Candidate chosen() { return lightInk ? light : dark; }
        /** The correction of {@code key} (1 when the card is unknown or legible). */
        public float gain(long key) {
            for (CardResult c : cards) if (c.key == key) return c.gain;
            return 1f;
        }
        public int correctedCards() {
            int n = 0;
            for (CardResult c : cards) if (c.corrected()) n++;
            return n;
        }
        public String describe() {
            Candidate c = chosen();
            return String.format(java.util.Locale.ROOT,
                    "ink=%s reason=%s cards=%d corrected=%d secAlpha=%.3f residual=%.4f severe=%d"
                            + " light[ok=%s worst=%.2f res=%.4f sev=%d cost=%.4f mod=%d]"
                            + " dark[ok=%s worst=%.2f res=%.4f sev=%d cost=%.4f mod=%d]",
                    lightInk ? "light" : "dark", reason, cards.size(), correctedCards(), secondaryAlpha,
                    c.residual, c.severe,
                    light.legible, light.worstPrimary, light.residual, light.severe, light.cost, light.modified,
                    dark.legible, dark.worstPrimary, dark.residual, dark.severe, dark.cost, dark.modified);
        }
    }

    // ---- photometry ----

    /** WCAG contrast of text {@code ink} at opacity {@code alpha} over backdrop code {@code back} (sRGB-space blend). */
    public static float contrast(float ink, float alpha, float back) {
        float b = clamp(back);
        float e = alpha * clamp(ink) + (1f - alpha) * b;
        float yb = RegionalTone.srgbToLinear(b), ye = RegionalTone.srgbToLinear(e);
        float hi = Math.max(yb, ye), lo = Math.min(yb, ye);
        return (hi + .05f) / (lo + .05f);
    }

    /** The backdrop code after a linear-light gain (white completes a lift past SDR white, as the compositor). */
    public static float gained(float code, float gain) {
        if (gain == 1f) return code;
        float y = RegionalTone.srgbToLinear(clamp(code)) * gain;
        return RegionalTone.linearToSrgb(Math.min(1f, Math.max(0f, y)));
    }

    /** The contrast {@link #COVERAGE} of the region's weighted samples reach (+inf for an empty region). */
    public static float score(Region r, float ink, float alpha, float gain) {
        int n = r.code.length;
        float[] c = new float[n];
        float total = 0f;
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            c[i] = contrast(ink, alpha, gained(r.code[i], gain));
            order[i] = i;
            total += Math.max(0f, r.weight[i]);
        }
        if (!(total > 0f)) return Float.POSITIVE_INFINITY;
        Arrays.sort(order, (a, b) -> Float.compare(c[a], c[b]));
        float rank = (1f - COVERAGE) * total, seen = 0f;
        for (Integer i : order) {
            seen += Math.max(0f, r.weight[i]);
            if (seen > rank) return c[i];
        }
        return c[order[n - 1]];
    }

    // ---- per card ----

    /** Smallest secondary opacity in [base, cap] reaching {@link #TARGET} (cap when it cannot). */
    static float secondaryAlpha(Region r, Ink ink, float gain) {
        float base = ink.secondaryAlpha;
        if (r.empty() || score(r, ink.secondaryCode, base, gain) >= TARGET) return base;
        float cap = ink.secondaryCap;
        if (score(r, ink.secondaryCode, cap, gain) < TARGET) return cap;
        float lo = base, hi = cap;
        for (int i = 0; i < 16; i++) {
            float mid = (lo + hi) * .5f;
            if (score(r, ink.secondaryCode, mid, gain) >= TARGET) hi = mid; else lo = mid;
        }
        return hi;
    }

    private static boolean legible(float primary, float secondary) {
        return primary >= TARGET && secondary >= SECONDARY_MIN;
    }

    /** ln-ratio shortfall of a card (0: legible). */
    private static float residual(float primary, float secondary) {
        float d = 0f;
        if (primary < TARGET) d += (float) Math.log(TARGET / Math.max(1f, primary));
        if (secondary < SECONDARY_MIN) d += (float) Math.log(SECONDARY_MIN / Math.max(1f, secondary));
        return d;
    }

    /** A card at gain {@code g} with the secondary opacity {@code alpha}. */
    private static CardResult at(Card card, Ink ink, float alpha, float g) {
        float p = card.primary.empty() ? Float.POSITIVE_INFINITY : score(card.primary, ink.code, ink.primaryAlpha, g);
        float s = card.secondary.empty() ? Float.POSITIVE_INFINITY : score(card.secondary, ink.secondaryCode, alpha, g);
        float res = residual(p, s);
        return new CardResult(card.key, p, s, alpha, legible(p, s), g, res, p < SEVERE);
    }

    /**
     * The smallest correction (|ln g|) within the budget that makes {@code card} legible under
     * {@code ink}; the budget's bound when none does and the bound improves it; 1 when nothing helps.
     */
    static float correction(Card card, Ink ink, float alpha) {
        float bound = ink.light ? DARKEN_MIN : LIFT_MAX;
        CardResult worst = at(card, ink, alpha, bound);
        CardResult none = at(card, ink, alpha, 1f);
        if (none.legible) return 1f;
        if (!worst.legible) return worst.residual < none.residual - 1e-4f ? bound : 1f;
        // Bisect on ln g between identity and the bound: legibility is monotone in the gain's direction.
        double lo = 0, hi = Math.log(bound);
        for (int i = 0; i < 20; i++) {
            double mid = (lo + hi) * .5;
            if (at(card, ink, alpha, (float) Math.exp(mid)).legible) hi = mid; else lo = mid;
        }
        return (float) Math.exp(hi);
    }

    /** Evaluates one polarity for every card. */
    public static Candidate evaluate(List<Card> cards, Ink ink, boolean allowCorrection) {
        // One secondary opacity for the whole panel (one hierarchy): the highest any card needs.
        float alpha = ink.secondaryAlpha;
        for (Card c : cards) if (!c.secondary.empty()) alpha = Math.max(alpha, secondaryAlpha(c.secondary, ink, 1f));
        List<CardResult> out = new ArrayList<>(cards.size());
        float residual = 0f, cost = 0f, worst = Float.POSITIVE_INFINITY;
        int severe = 0, modified = 0;
        boolean all = true;
        for (Card c : cards) {
            CardResult r = at(c, ink, alpha, 1f);
            if (!r.legible && allowCorrection && c.measured) {
                float g = correction(c, ink, alpha);
                if (Math.abs(Math.log(g)) >= IDENTITY_DEADBAND) r = at(c, ink, alpha, g);
            }
            out.add(r);
            all &= r.legible;
            residual += r.residual * c.relevance;
            if (r.severe) severe++;
            if (r.corrected()) { modified++; cost += (float) Math.abs(Math.log(r.gain)) * c.relevance; }
            worst = Math.min(worst, r.primaryContrast);
        }
        boolean identityLegible = all && modified == 0;
        return new Candidate(ink.light, identityLegible, alpha, java.util.Collections.unmodifiableList(out),
                residual, severe, cost, modified, worst);
    }

    /**
     * The joint decision. {@code current}: the polarity in use (null at an opening: no stability
     * preference); {@code nativeLight}: the theme's own polarity (the last tie-break).
     */
    public static Decision decide(List<Card> cards, Ink light, Ink dark, Boolean current, boolean nativeLight,
                                  boolean allowCorrection) {
        if (cards == null) cards = List.of();
        Candidate l = evaluate(cards, light, allowCorrection), d = evaluate(cards, dark, allowCorrection);
        Boolean pick;
        String reason;
        if (cards.isEmpty()) { pick = current != null ? current : nativeLight; reason = "noEvidence"; }
        else if (l.legible && d.legible) {
            pick = current != null ? current : l.worstPrimary >= d.worstPrimary ? Boolean.TRUE : Boolean.FALSE;
            reason = current != null ? "bothLegible:stable" : "bothLegible:margin";
        } else if (l.legible) { pick = true; reason = "lightLegible"; }
        else if (d.legible) { pick = false; reason = "darkLegible"; }
        else {
            int cmp = rank(l, d);
            if (cmp == 0) { pick = current != null ? current : nativeLight; reason = "neither:tie"; }
            else { pick = cmp < 0; reason = "neither:" + (cmp < 0 ? "light" : "dark") + "Better"; }
        }
        Candidate c = pick ? l : d;
        return new Decision(pick, c.secondaryAlpha, c.cards, reason, l, d);
    }

    /** &lt; 0: {@code a} is the better polarity; &gt; 0: {@code b}; 0: equal within tolerance. */
    static int rank(Candidate a, Candidate b) {
        if (a.severe != b.severe) return Integer.compare(a.severe, b.severe);
        if (Math.abs(a.residual - b.residual) > RESIDUAL_TOLERANCE) return Float.compare(a.residual, b.residual);
        if (Math.abs(a.cost - b.cost) > RESIDUAL_TOLERANCE) return Float.compare(a.cost, b.cost);
        return Integer.compare(a.modified, b.modified);
    }

    static float clamp(float v) { return Float.isFinite(v) ? Math.max(0f, Math.min(1f, v)) : 0f; }
    private static float alphaOr(float a, float fallback) { return Float.isFinite(a) && a > 0f ? Math.min(1f, a) : fallback; }
}
