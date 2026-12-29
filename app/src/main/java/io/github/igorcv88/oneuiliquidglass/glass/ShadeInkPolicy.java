package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Shade contrast after #239: the photometric judgement of one Shade opening's text polarity, its
 * and secondary-text opacity. Optical adaptation runs in the compositor.
 *
 * <p>Contract (foreground first, native first):</p>
 * <ol>
 *   <li>Both inks are judged on the SAME identity material and the SAME population, without any
 *       correction: the first evaluation never contains an optical intervention.</li>
 *   <li>A card is judged on the backdrop under its own text regions; a region's score is the contrast
 *       {@link #COVERAGE} of its area-weighted samples reach (robust to a few outliers, not the extreme).
 *       Cards weigh equally (one notification, one unit; normalised), never by raw pixel area, so a
 *       projected row and a measured text extent are comparable.</li>
 *   <li>PR240 R3, asymmetric: the theme's native ink is the default in every scene; the other ink
 *       is admitted only on positive evidence that the native one is practically invisible over a
 *       predominantly light (resp. dark) scene ({@link #admission}). WCAG 4.5:1 is a reference
 *       reported in the logs, never a trigger.</li>
 *   <li>Secondary opacity is raised (mirrored ink only, within its cap) to {@link #SECONDARY_MIN}, the
 *       secondary text's own role, not to the primary target.</li>
 *   <li>Missing evidence is not legibility: a card whose text regions fall outside the capture is
 *       unknown, excluded from the shares and reported in {@link Candidate#coverage}.</li>
 * </ol>
 */
public final class ShadeInkPolicy {
    private ShadeInkPolicy() { }

    /** Reference contrast for normal text (WCAG 2.x): reported, never a trigger of an intervention. */
    public static final float TARGET = 4.5f;
    /** Below this a card's main text is severely deficient (WCAG's large-text / non-text floor). */
    public static final float SEVERE = 3.0f;
    /** Secondary text is legible at this contrast (its role: metadata, not the body). */
    public static final float SECONDARY_MIN = 3.0f;
    /** Share of a region's samples that must reach the contrast (its score is that quantile). */
    public static final float COVERAGE = 0.90f;
    /** Highest opacity mirrored secondary text is raised to: primary stays visibly stronger. */
    public static final float SECONDARY_ALPHA_CAP = 0.90f;
    /** Below this share of known cards the evidence is insufficient: native identity, no correction. */
    public static final float MIN_COVERAGE = 0.5f;
    /**
     * An ink: the sRGB code (grey) and opacity of its primary text, and of its secondary text (the
     * weakest measured secondary colour); {@code secondaryCap} the opacity the foreground can reach.
     */
    public record Ink(boolean light, float code, float primaryAlpha, float secondaryCode, float secondaryAlpha,
                      float secondaryCap) {
        public Ink {
            code = clamp(code);
            secondaryCode = Float.isFinite(secondaryCode) ? clamp(secondaryCode) : code;
            primaryAlpha = alphaOr(primaryAlpha, 1f);
            secondaryAlpha = alphaOr(secondaryAlpha, primaryAlpha);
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
     * Backdrop under a text region as the identity material composes it: luminance as sRGB codes (0-1)
     * with their weights. Sorted once at construction (no allocation when scored).
     */
    public static final class Region {
        final float[] code, weight;
        final float total;
        public Region(float[] code, float[] weight) {
            int n = code == null ? 0 : code.length;
            float[] c = new float[n], w = new float[n];
            for (int i = 0; i < n; i++) {
                c[i] = clamp(code[i]);
                w[i] = weight != null && weight.length == n ? Math.max(0f, finiteOr(weight[i], 0f)) : 1f;
            }
            // Sort by code (insertion: regions hold at most ~100 samples), weights along.
            for (int i = 1; i < n; i++) {
                float kc = c[i], kw = w[i];
                int j = i - 1;
                while (j >= 0 && c[j] > kc) { c[j + 1] = c[j]; w[j + 1] = w[j]; j--; }
                c[j + 1] = kc; w[j + 1] = kw;
            }
            float t = 0f;
            for (float x : w) t += x;
            this.code = c; this.weight = w; this.total = t;
        }
        public static Region uniform(float code) { return new Region(new float[]{code}, new float[]{1f}); }
        /** The darkest code with any weight (NaN when empty). */
        public float darkest() {
            for (int i = 0; i < code.length; i++) if (weight[i] > 0f) return code[i];
            return Float.NaN;
        }
        public boolean empty() { return !(total > 0f); }
        public int size() { return code.length; }
        public float[] codes() { return code.clone(); }
        /** The weighted {@code q} quantile of the codes (lower: the darker side). */
        public float quantile(float q) {
            if (empty()) return Float.NaN;
            float rank = Math.max(0f, Math.min(1f, q)) * total, seen = 0f;
            for (int i = 0; i < code.length; i++) {
                seen += weight[i];
                if (seen >= rank && weight[i] > 0f) return code[i];
            }
            return code[code.length - 1];
        }
    }

    /**
     * One card. {@code key}: its row for the caller. {@code relevance}: its weight (normalised by the
     * policy). {@code measured}: regions from the card's real text views (true) or the projected
     * resting layout (false: never enough for an optical correction). {@code known}: its regions were
     * on the capture (false: unknown, excluded and reported).
     */
    public record Card(long key, Region primary, Region secondary, float relevance, boolean measured, boolean known) {
        public Card {
            relevance = Float.isFinite(relevance) && relevance > 0f ? relevance : 1f;
            if (primary == null) primary = new Region(null, null);
            if (secondary == null) secondary = new Region(null, null);
            known = known && !(primary.empty() && secondary.empty());
        }
        public Card(long key, Region primary, Region secondary, float relevance, boolean measured) {
            this(key, primary, secondary, relevance, measured, true);
        }
    }

    public record CardResult(long key, float primaryContrast, float secondaryContrast, float secondaryAlpha,
                             boolean legible, float residual, boolean severe, boolean known) {
        /** The contrast of the card's main text: its primary, or its secondary when it has no primary. */
        public float main() { return Float.isFinite(primaryContrast) ? primaryContrast : secondaryContrast; }
    }

    /** One polarity for the whole set, at identity. {@code deficit}: mean ln(SEVERE / main) over the known cards. */
    public record Candidate(boolean lightInk, boolean legible, float secondaryAlpha, List<CardResult> cards,
                            float residual, int severe, float severeShare, float typical, float worstPrimary,
                            float coverage, float deficit) {
        /** Without a deficit (NaN: the tie rule cannot apply). */
        public Candidate(boolean lightInk, boolean legible, float secondaryAlpha, List<CardResult> cards,
                         float residual, int severe, float severeShare, float typical, float worstPrimary,
                         float coverage) {
            this(lightInk, legible, secondaryAlpha, cards, residual, severe, severeShare, typical, worstPrimary,
                    coverage, Float.NaN);
        }
    }

    /** The decision. {@code reason}: why this polarity; {@code light}/{@code dark}: both candidates. */
    public record Decision(boolean lightInk, float secondaryAlpha, List<CardResult> cards, String reason,
                           Candidate light, Candidate dark, Admission admission) {
        public Decision(boolean lightInk, float secondaryAlpha, List<CardResult> cards, String reason,
                        Candidate light, Candidate dark) {
            this(lightInk, secondaryAlpha, cards, reason, light, dark, null);
        }
        public Candidate chosen() { return lightInk ? light : dark; }
        public String describe() {
            Candidate c = chosen();
            return String.format(java.util.Locale.ROOT,
                    "candidate=%s reason=%s admission=[%s] cards=%d secAlpha=%.3f residual=%.4f severe=%d coverage=%.2f"
                            + " light[ok=%s worst=%.2f typ=%.2f sevShare=%.2f res=%.4f sev=%d def=%.3f]"
                            + " dark[ok=%s worst=%.2f typ=%.2f sevShare=%.2f res=%.4f sev=%d def=%.3f]",
                    lightInk ? "light" : "dark", reason, admission == null ? "-" : admission.describe(), cards.size(),
                    secondaryAlpha,
                    c.residual, c.severe, c.coverage,
                    light.legible, light.worstPrimary, light.typical, light.severeShare, light.residual, light.severe, light.deficit,
                    dark.legible, dark.worstPrimary, dark.typical, dark.severeShare, dark.residual, dark.severe, dark.deficit);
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

    /**
     * The contrast {@link #COVERAGE} of the region's weighted samples reach (NaN for an empty region:
     * no text of that kind, never "legible by default"). Exact and allocation-free: over the codes
     * (sorted once in {@link Region}) the contrast is unimodal, 1 where the gained backdrop equals the
     * ink's blended colour and rising monotonically on each side, so the contrasts in ascending order
     * are the merge of the two sides walked outwards from that pivot.
     */
    public static float score(Region r, float ink, float alpha, float gain) {
        if (r.empty()) return Float.NaN;
        int n = r.code.length;
        float target = clamp(ink);
        int pivot = 0;
        while (pivot < n && gained(r.code[pivot], gain) < target) pivot++;
        int lo = pivot - 1, hi = pivot;
        float rank = (1f - COVERAGE) * r.total, seen = 0f, last = Float.NaN;
        while (lo >= 0 || hi < n) {
            float cl = lo >= 0 ? contrast(ink, alpha, gained(r.code[lo], gain)) : Float.POSITIVE_INFINITY;
            float ch = hi < n ? contrast(ink, alpha, gained(r.code[hi], gain)) : Float.POSITIVE_INFINITY;
            int i;
            if (cl <= ch) { i = lo--; last = cl; } else { i = hi++; last = ch; }
            seen += r.weight[i];
            if (seen > rank) return last;
        }
        return last;
    }

    // ---- per card ----

    /** Smallest secondary opacity in [base, cap] reaching {@link #SECONDARY_MIN} (cap when it cannot). */
    static float secondaryAlpha(Region r, Ink ink) {
        float base = ink.secondaryAlpha;
        if (r.empty() || ink.secondaryCap <= base) return base;
        if (score(r, ink.secondaryCode, base, 1f) >= SECONDARY_MIN) return base;
        float cap = ink.secondaryCap;
        if (score(r, ink.secondaryCode, cap, 1f) < SECONDARY_MIN) return cap;
        float lo = base, hi = cap;
        for (int i = 0; i < 12; i++) {
            float mid = (lo + hi) * .5f;
            if (score(r, ink.secondaryCode, mid, 1f) >= SECONDARY_MIN) hi = mid; else lo = mid;
        }
        return hi;
    }

    private static float shortfall(float have, float want) {
        return Float.isFinite(have) && have < want ? (float) Math.log(want / Math.max(1f, have)) : 0f;
    }

    /** A card at gain {@code g} with the secondary opacity {@code alpha}. */
    static CardResult at(Card card, Ink ink, float alpha, float g) {
        if (!card.known) return new CardResult(card.key, Float.NaN, Float.NaN, alpha, false, 0f, false, false);
        float p = score(card.primary, ink.code, ink.primaryAlpha, g);
        float s = score(card.secondary, ink.secondaryCode, alpha, g);
        float main = Float.isFinite(p) ? p : s;
        boolean legible = (!Float.isFinite(p) || p >= TARGET) && (!Float.isFinite(s) || s >= SECONDARY_MIN);
        float res = shortfall(p, TARGET) + shortfall(s, SECONDARY_MIN);
        return new CardResult(card.key, p, s, alpha, legible, res, Float.isFinite(main) && main < SEVERE, true);
    }

    /** Evaluates one polarity for every card at identity (no correction). */
    public static Candidate evaluate(List<Card> cards, Ink ink) {
        return evaluate(cards, ink, Float.NaN);
    }

    /**
     * {@code fixedAlpha}: the secondary opacity actually drawn (a committed plan); NaN derives it
     * from the evidence (an opening's decision).
     */
    static Candidate evaluate(List<Card> cards, Ink ink, float fixedAlpha) {
        // One secondary opacity for the whole panel (one hierarchy): the highest any known card needs.
        float alpha = ink.secondaryAlpha;
        if (Float.isFinite(fixedAlpha)) alpha = clamp(fixedAlpha);
        else for (Card c : cards) if (c.known && !c.secondary.empty()) alpha = Math.max(alpha, secondaryAlpha(c.secondary, ink));
        List<CardResult> out = new ArrayList<>(cards.size());
        float weight = 0f, severeWeight = 0f, residual = 0f, worst = Float.POSITIVE_INFINITY, deficit = 0f;
        int severe = 0, known = 0;
        boolean all = true;
        float[] mains = new float[cards.size()], mainW = new float[cards.size()];
        int m = 0;
        for (Card c : cards) {
            CardResult r = at(c, ink, alpha, 1f);
            out.add(r);
            if (!r.known) continue;
            known++;
            weight += c.relevance;
            all &= r.legible;
            residual += r.residual * c.relevance;
            if (r.severe) { severe++; severeWeight += c.relevance; }
            float main = r.main();
            if (Float.isFinite(main) && main < SEVERE) deficit += c.relevance * (float) Math.log(SEVERE / Math.max(1f, main));
            if (Float.isFinite(main)) { worst = Math.min(worst, main); mains[m] = main; mainW[m++] = c.relevance; }
        }
        float share = weight > 0f ? severeWeight / weight : 0f;
        float typical = weightedMedian(mains, mainW, m);
        float coverage = cards.isEmpty() ? 0f : known / (float) cards.size();
        return new Candidate(ink.light, all && known > 0, alpha, java.util.Collections.unmodifiableList(out),
                weight > 0f ? residual / weight : 0f, severe, share, typical, worst, coverage,
                weight > 0f ? deficit / weight : Float.NaN);
    }

    private static float weightedMedian(float[] v, float[] w, int n) {
        if (n == 0) return Float.NaN;
        float[] c = Arrays.copyOf(v, n), ww = Arrays.copyOf(w, n);
        for (int i = 1; i < n; i++) {
            float kc = c[i], kw = ww[i];
            int j = i - 1;
            while (j >= 0 && c[j] > kc) { c[j + 1] = c[j]; ww[j + 1] = ww[j]; j--; }
            c[j + 1] = kc; ww[j + 1] = kw;
        }
        float total = 0f;
        for (int i = 0; i < n; i++) total += ww[i];
        float seen = 0f;
        for (int i = 0; i < n; i++) { seen += ww[i]; if (seen >= total * .5f) return c[i]; }
        return c[n - 1];
    }

    // ---- PR240 R3: asymmetric polarity ----

    /**
     * The native ink is the product's ink, in coloured, mid and mixed scenes alike. The other ink is
     * ADMITTED only on positive evidence that the native one is practically invisible over a
     * predominantly light (for a native light ink; dark for a native dark ink) scene, never because it
     * scores numerically better, wins the median or because most cards sit slightly below 3:1. The
     * admission is computed afresh on every opening from its own evidence and does not depend on the
     * previous opening, on memory or on the applied ink. All of:
     * <ul>
     *   <li><b>scene</b>: at least {@code SCENE_SHARE} of the whole-viewport lattice cells are where
     *       the native ink is severely deficient ({@link Scene#severeShare}: for white, cells lighter
     *       than L* ~62, where white falls to 3:1);</li>
     *   <li><b>cards</b>: on at least {@code ADMIT_SHARE} of the known cards the native main text is
     *       at most {@code CATASTROPHIC}:1 (practically invisible) AND the other ink reads there
     *       (&ge; {@link #SEVERE});</li>
     *   <li><b>depth</b>: the other ink's failures are shallower overall ({@link Candidate#deficit},
     *       mean ln(3/main): a card at 1:1 does not weigh like one at 2.9:1). No halving of counts
     *       (a 6&rarr;3 or 5&rarr;4 change over a light scene is admitted when the depth says so);</li>
     *   <li><b>robust</b>: the same with every backdrop and lattice cell &plusmn;{@link #ROBUST_LSTAR}
     *       L*, and, with at least {@link #ROBUST_MIN_UNITS} known cards, without any one of them.</li>
     * </ul>
     * Calibration (PR240 REPEAT collection, 21 openings): GOV scenes showed 0.44-0.89 of the cards at
     * &le; 1.5:1 in white with black reading there; TikTok/SoundCloud scenes at most 0.11 at the
     * decision (white's worst card 1.65:1), the controls up to 0.50 at rest but over a viewport whose
     * mean is about L*50, where the scene criterion fails.
     */
    public static final float CATASTROPHIC = 1.5f, ADMIT_SHARE = 1f / 3f, SCENE_SHARE = 0.5f;
    /**
     * A held other ink (ShadeInkMemory, an equivalent previous scene) is kept on a fresh native
     * decision only while it is still admissible in a weaker sense: at least {@code HOLD_SCENE_SHARE}
     * of the scene severe for the native ink, at least one card where the native ink is practically
     * invisible and the other reads, and the other ink's failures still shallower. It never promotes
     * the other ink and never blocks the return to the native one once that justification is gone.
     */
    public static final float HOLD_SCENE_SHARE = 0.35f;

    /**
     * The scene behind the shade as the whole-viewport lattice (ShadeBackdropBaseline cells, CIE L*).
     * Luminance only: a very luminous yellow counts as light, a deep blue as dark (no chroma veto).
     */
    public static final class Scene {
        final float[] lstar;
        public Scene(float[] lstar) { this.lstar = lstar == null ? new float[0] : lstar.clone(); }
        public static Scene uniform(float code, int cells) {
            float[] l = new float[cells];
            java.util.Arrays.fill(l, ShadeBackdropBaseline.lstar(RegionalTone.srgbToLinear(clamp(code))));
            return new Scene(l);
        }
        public int known() {
            int n = 0;
            for (float v : lstar) if (Float.isFinite(v)) n++;
            return n;
        }
        public float mean() {
            double s = 0; int n = 0;
            for (float v : lstar) if (Float.isFinite(v)) { s += v; n++; }
            return n == 0 ? Float.NaN : (float) (s / n);
        }
        /** Share of known cells over which {@code ink}'s primary text is below {@link #SEVERE}. */
        public float severeShare(Ink ink) {
            int n = 0, severe = 0;
            for (float v : lstar) {
                if (!Float.isFinite(v)) continue;
                n++;
                float code = RegionalTone.linearToSrgb(fromLstar(v));
                if (contrast(ink.code, ink.primaryAlpha, code) < SEVERE) severe++;
            }
            return n == 0 ? Float.NaN : severe / (float) n;
        }
        public Scene shifted(float dLstar) {
            float[] l = new float[lstar.length];
            for (int i = 0; i < l.length; i++) l[i] = Float.isFinite(lstar[i]) ? Math.max(0f, Math.min(100f, lstar[i] + dLstar)) : Float.NaN;
            return new Scene(l);
        }
        public String describe(Ink nativeInk) {
            float lo = Float.POSITIVE_INFINITY, hi = Float.NEGATIVE_INFINITY;
            for (float v : lstar) if (Float.isFinite(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
            // Light/dark distribution: share of cells below L*35, between, above L*65.
            int dark = 0, light = 0;
            for (float v : lstar) if (Float.isFinite(v)) { if (v < 35f) dark++; else if (v > 65f) light++; }
            int n = Math.max(1, known());
            return String.format(java.util.Locale.ROOT, "cells=%d mean=%.0f min=%.0f max=%.0f dist=%.2f/%.2f/%.2f nativeSevere=%.2f",
                    known(), mean(), known() == 0 ? Float.NaN : lo, known() == 0 ? Float.NaN : hi,
                    dark / (float) n, (n - dark - light) / (float) n, light / (float) n, severeShare(nativeInk));
        }
    }

    /** Why the other ink is or is not admitted, with the measures that decided it. */
    public record Admission(boolean admitted, String why, float sceneShare, float catastrophicShare,
                            float nativeDeficit, float otherDeficit) {
        static Admission no(String why) { return new Admission(false, why, Float.NaN, Float.NaN, Float.NaN, Float.NaN); }
        public String describe() {
            return String.format(java.util.Locale.ROOT, "%s scene=%.2f cat=%.2f def=%.3f/%.3f",
                    why, sceneShare, catastrophicShare, nativeDeficit, otherDeficit);
        }
    }

    /**
     * 28/12/2026 (owner): the text's colour is the first answer and the panel's dim only the last
     * (ShadeNeedDim). Where the native main text of some notification is at or below this contrast,
     * i.e. where the dim would start, the other ink is taken if it reads (&ge; {@link #SEVERE}) on
     * every notification. Judged on the cards alone, never on the rest of the shade.
     * 29/12/2026 captures: 2.0 turned every text black over a blue sky where one card gave white 1.94:1;
     * the owner keeps white there (and at 2.04:1). The white pages that need black give 1.1-1.4:1.
     */
    public static final float RESCUE = 1.7f;
    /** The other ink, once applied, is no longer readable at or below this contrast. */
    private static final float UNREAD = 2.0f;
    /** Slack of a rescue already applied: kept until the native ink reads or the other fails by this much. */
    private static final float RESCUE_SLACK = 0.25f;
    /** Contrast the native ink must gain over RESCUE to come back; 0.25 let a scene at the border alternate. */
    private static final float RESCUE_KEEP = 0.35f;
    /** How far under SEVERE an applied other ink may fall on a notification before the dim takes over. */
    static final float HOLD_READ_SLACK = 0.6f;

    static boolean rescues(List<Card> cards, Ink nat, Ink other, float slack) {
        return rescues(cards, nat, other, slack, slack);
    }
    static boolean rescues(List<Card> cards, Ink nat, Ink other, float slack, float keep) {
        Candidate n = evaluate(cards, nat), o = evaluate(cards, other);
        if (!(n.coverage >= MIN_COVERAGE)) return false;
        boolean needed = false;
        for (int i = 0; i < cards.size(); i++) {
            CardResult a = n.cards.get(i), b = o.cards.get(i);
            if (!a.known) continue;
            // The whole-capture stand-in (key 0) is not a notification.
            if (a.key == 0 || !(b.main() >= SEVERE - slack)) return false;
            needed |= a.main() <= RESCUE + keep;
        }
        return needed;
    }

    /** Whether {@code ink}'s main text reads (&ge; {@link #SEVERE} less {@code slack}) on every known notification. */
    static boolean readsOnAll(List<Card> cards, Ink ink, float slack) {
        for (CardResult r : evaluate(cards, ink).cards)
            if (r.known() && r.key() != 0 && !(r.main() >= SEVERE - slack)) return false;
        return true;
    }

    /**
     * Whether the other ink is ruled out because it fails on some notification while the panel's dim
     * (ShadeNeedDim) can make the native light text read on all of them. {@code dimmable}: that dim is
     * available (native light text, no HDR on screen). Without it the other ink's losses may still be
     * the smaller ones, so the admission alone decides.
     */
    private static boolean dimAnswers(List<Card> cards, Ink nat, Ink other, boolean dimmable, float slack) {
        return dimmable && nat.light() && cards != null && !readsOnAll(cards, other, slack);
    }

    /** {@link #admission(List, Ink, Ink, Scene)}, the other ink only where it reads on every notification if {@code dimmable}. */
    public static Admission admission(List<Card> cards, Ink nat, Ink other, Scene scene, boolean dimmable) {
        Admission a = admission(cards, nat, other, scene);
        return a.admitted && (dimAnswers(cards, nat, other, dimmable, 0f)
                || dimAnswers(perturbed(cards, -ROBUST_LSTAR), nat, other, dimmable, RESCUE_SLACK)) ? mixed(a) : a;
    }

    /** {@link #holdable(List, Ink, Ink, Scene)} under the same rule, with the slack of an ink already applied. */
    public static Admission holdable(List<Card> cards, Ink nat, Ink other, Scene scene, boolean dimmable) {
        Admission a = holdable(cards, nat, other, scene);
        return a.admitted && dimAnswers(cards, nat, other, dimmable, HOLD_READ_SLACK) ? mixed(a) : a;
    }

    private static Admission mixed(Admission a) {
        return new Admission(false, "mixed", a.sceneShare, a.catastrophicShare, a.nativeDeficit, a.otherDeficit);
    }

    /** Whether {@code ink}'s main text does not read ({@link #UNREAD}) on some notification. */
    static boolean unreadable(List<Card> cards, Ink ink) {
        for (CardResult r : evaluate(cards, ink).cards) if (r.known() && r.key() != 0 && r.main() <= UNREAD) return true;
        return false;
    }

    /** The admission of {@code other} against {@code nat} (see {@link #CATASTROPHIC} and {@link #RESCUE}). */
    public static Admission admission(List<Card> cards, Ink nat, Ink other, Scene scene) {
        Admission a = strictAdmission(cards, nat, other, scene);
        if (a.admitted || cards == null || !rescues(cards, nat, other, 0f)
                || !rescues(perturbed(cards, -ROBUST_LSTAR), nat, other, RESCUE_SLACK)
                || !rescues(perturbed(cards, ROBUST_LSTAR), nat, other, RESCUE_SLACK)) return a;
        return new Admission(true, "rescue", a.sceneShare, a.catastrophicShare, a.nativeDeficit, a.otherDeficit);
    }

    private static Admission strictAdmission(List<Card> cards, Ink nat, Ink other, Scene scene) {
        Admission a = admit(cards, nat, other, scene, SCENE_SHARE, ADMIT_SHARE);
        if (!a.admitted) return a;
        for (float d : new float[]{-ROBUST_LSTAR, ROBUST_LSTAR}) {
            Admission p = admit(perturbed(cards, d), nat, other, scene.shifted(d), SCENE_SHARE, ADMIT_SHARE);
            if (!p.admitted) return new Admission(false, "notRobust(" + (d < 0 ? "darker" : "lighter") + ":" + p.why + ")",
                    a.sceneShare, a.catastrophicShare, a.nativeDeficit, a.otherDeficit);
        }
        int known = 0;
        for (Card c : cards) if (c.known) known++;
        if (known >= ROBUST_MIN_UNITS) {
            int checked = 0;
            for (int i = 0; i < cards.size() && checked < ROBUST_MAX_LEAVE; i++) {
                if (!cards.get(i).known) continue;
                checked++;
                List<Card> less = new ArrayList<>(cards);
                less.remove(i);
                Admission p = admit(less, nat, other, scene, SCENE_SHARE, ADMIT_SHARE);
                if (!p.admitted) return new Admission(false, "notRobust(without:" + Long.toHexString(cards.get(i).key) + ":" + p.why + ")",
                        a.sceneShare, a.catastrophicShare, a.nativeDeficit, a.otherDeficit);
            }
        }
        return a;
    }

    /** Whether a held {@code other} ink is still admissible in the weaker sense of {@link #HOLD_SCENE_SHARE}. */
    public static Admission holdable(List<Card> cards, Ink nat, Ink other, Scene scene) {
        Admission a = admit(cards, nat, other, scene, HOLD_SCENE_SHARE, 1e-6f);
        if (a.admitted || cards == null || !rescues(cards, nat, other, RESCUE_SLACK, RESCUE_KEEP)) return a;
        return new Admission(true, "rescue", a.sceneShare, a.catastrophicShare, a.nativeDeficit, a.otherDeficit);
    }

    static Admission admit(List<Card> cards, Ink nat, Ink other, Scene scene, float sceneMin, float catMin) {
        if (cards == null || cards.isEmpty()) return Admission.no("noEvidence");
        if (scene == null || scene.known() < ShadeBackdropBaseline.MIN_CELLS) return Admission.no("noScene");
        Candidate n = evaluate(cards, nat), o = evaluate(cards, other);
        if (n.coverage < MIN_COVERAGE) return Admission.no("insufficient");
        float sceneShare = scene.severeShare(nat);
        float weight = 0f, cat = 0f;
        for (int i = 0; i < cards.size(); i++) {
            CardResult a = n.cards.get(i), b = o.cards.get(i);
            if (!a.known) continue;
            float w = cards.get(i).relevance;
            weight += w;
            if (a.main() <= CATASTROPHIC && b.main() >= SEVERE) cat += w;
        }
        float catShare = weight > 0f ? cat / weight : 0f;
        String why;
        if (!(sceneShare >= sceneMin)) why = "scene";
        else if (!(catShare >= catMin)) why = "cards";
        else if (!(Float.isFinite(n.deficit) && Float.isFinite(o.deficit) && o.deficit < n.deficit)) why = "deeper";
        else why = "admitted";
        return new Admission("admitted".equals(why), why, sceneShare, catShare, n.deficit, o.deficit);
    }

    /**
     * The polarity decision of an opening (identity material, no correction): the native ink unless
     * the other is {@link #admission admitted} on this evidence and this scene.
     */
    public static Decision decide(List<Card> cards, Ink light, Ink dark, boolean nativeLight, Scene scene) {
        return decide(cards, light, dark, nativeLight, scene, false);
    }

    /** {@code dimmable}: see {@link #admission(List, Ink, Ink, Scene, boolean)}. */
    public static Decision decide(List<Card> cards, Ink light, Ink dark, boolean nativeLight, Scene scene, boolean dimmable) {
        if (cards == null) cards = List.of();
        Candidate l = evaluate(cards, light), d = evaluate(cards, dark);
        Candidate nat = nativeLight ? l : d;
        Admission a;
        String reason;
        if (cards.isEmpty()) { a = Admission.no("noEvidence"); reason = "noEvidence"; }
        else if (nat.coverage < MIN_COVERAGE) { a = Admission.no("insufficient"); reason = "insufficient"; }
        else {
            a = admission(cards, nativeLight ? light : dark, nativeLight ? dark : light, scene, dimmable);
            reason = !a.admitted ? "native:" + a.why : "rescue".equals(a.why) ? "rescue" : "admit";
        }
        boolean pick = a.admitted != nativeLight;
        Candidate c = pick ? l : d;
        return new Decision(pick, c.secondaryAlpha, c.cards, reason, l, d, a);
    }

    /**
     * Lightness every card's backdrop (and every lattice cell) may move between two openings over an
     * equivalent scene without the admission moving: an admission must hold &plusmn;{@code ROBUST_LSTAR}
     * L* and, with at least {@code ROBUST_MIN_UNITS} known cards, without any single one.
     */
    public static final float ROBUST_LSTAR = 4f;
    public static final int ROBUST_MIN_UNITS = 5;
    /** At most this many leave-one-out variants are checked (larger stacks: the first ones). */
    static final int ROBUST_MAX_LEAVE = 24;

    /** Every card's backdrop moved by {@code dLstar} CIE L* (composition and geometry unchanged). */
    public static List<Card> perturbed(List<Card> cards, float dLstar) {
        List<Card> out = new ArrayList<>(cards.size());
        for (Card c : cards) out.add(new Card(c.key, shifted(c.primary, dLstar), shifted(c.secondary, dLstar),
                c.relevance, c.measured, c.known));
        return out;
    }

    static Region shifted(Region r, float dLstar) {
        float[] c = new float[r.code.length];
        for (int i = 0; i < c.length; i++) {
            float y = RegionalTone.srgbToLinear(r.code[i]);
            c[i] = RegionalTone.linearToSrgb(fromLstar(ShadeBackdropBaseline.lstar(y) + dLstar));
        }
        return new Region(c, r.weight);
    }

    static float fromLstar(float l) {
        double v = Math.max(0, Math.min(100, l));
        double f = (v + 16) / 116;
        double y = f > 6.0 / 29 ? f * f * f : (v / (24389.0 / 27));
        return (float) Math.max(0, Math.min(1, y));
    }

    /** The applied polarity {@code ink} at identity, as a decision (for its corrections). */
    public static Decision applied(List<Card> cards, Ink ink) {
        return applied(cards, ink, Float.NaN);
    }

    /**
     * The applied polarity at the plan's committed secondary opacity {@code alpha} (the one drawn),
     * so a correction is accepted only if the rendered foreground reaches the threshold.
     */
    public static Decision applied(List<Card> cards, Ink ink, float alpha) {
        Candidate c = evaluate(cards == null ? List.of() : cards, ink, alpha);
        return new Decision(ink.light, c.secondaryAlpha, c.cards, "applied", c, c);
    }

    static float clamp(float v) { return Float.isFinite(v) ? Math.max(0f, Math.min(1f, v)) : 0f; }
    private static float finiteOr(float v, float f) { return Float.isFinite(v) ? v : f; }
    private static float alphaOr(float a, float fallback) { return Float.isFinite(a) && a > 0f ? Math.min(1f, a) : fallback; }
}
