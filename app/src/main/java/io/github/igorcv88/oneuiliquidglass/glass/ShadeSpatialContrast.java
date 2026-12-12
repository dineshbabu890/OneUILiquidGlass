package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PR 235 R5i: the unlocked shade's legibility over a heterogeneous backdrop, without per-card palettes.
 *
 * <p>R5h (device: rejected) gave each card its own material, decided on geometry cached from the
 * previous session and confirmed on its own clock: cards of one stack showed different glass, and
 * corrections landed 0.5-2 s after the opening. R5i keeps one material per generation (the R5g
 * collective decision) and uses the capture's two-dimensional cells in two stateless ways:</p>
 * <ul>
 * <li>{@link #stack}: the cells of the stack's predictable region (from the live stack, never a
 *   previous session) as readings; {@link #aggregate} turns them into the common decision's basis
 *   (light ink judged on the bright side of an area, dark ink on its dark side, at the area-weighted
 *   {@link #RISK} quantile). The optical weight and the illumination stay whole-viewport.</li>
 * <li>{@link #plate}: where the common material still leaves a card's text short (a bright part of the
 *   backdrop under light ink, a dark part under dark ink), the smallest uniform plate behind that
 *   card's text (black under light ink, white under dark ink) that brings the area to the model's own
 *   threshold (shadecap / shadelift). It is a function of the generation's capture, the decision and
 *   the text's position now: no state, no timer, no confirmation; homogeneous backdrops get none.</li>
 * </ul>
 * <p>Offline (R5i notes): an Android text shadow gains 0.1-0.6 of WCAG contrast on 0.45-0.85 bodies
 * (thin strokes); not enough, so the protection is a feathered plate, not a halo.</p>
 *
 * <p>Luma is Rec. 709 on sRGB codes, as everywhere in the shade's model. The plate composes in the same
 * code space (src-over in HWUI), so the body under it is exactly {@code L (1 - a)} (black) or
 * {@code L + a (1 - L)} (white).</p>
 */
public final class ShadeSpatialContrast {
    private ShadeSpatialContrast() { }

    /** Quantiles of an area's luma the two inks are judged towards. */
    public static final float LOW_Q = .10f, HIGH_Q = .90f;
    /** How far an ink's basis moves from the area's mean towards its quantile (BodyLift.BRIGHT_PULL). */
    public static final float PULL = BodyLift.BRIGHT_PULL;
    /**
     * Share of the text area an ink's basis is taken at (area-weighted, worst side): R5i's 0.80, the
     * brightest fifth of the stack deciding the common veil for every card.
     */
    public static final float RISK = .80f;
    /**
     * R5j (shadeveilshare's default): the stack's typical area decides the common material; text over
     * brighter (or darker) parts is protected by its own card's plate. Device (R5i, colourful
     * wallpaper): cards drawn at 0.74-0.78 of the panel's luma by a common veil at veilmax that most of
     * the stack did not need. Replay of the R5h generations: same ink in every generation, common veil
     * 0.25 to 0-0.075, plates on 4-6 of 7-9 cards (up to 0.36), every card at the model's threshold.
     */
    public static final float TYPICAL = .50f;
    /** Readings covering less than this (screen px) leave the whole viewport as the basis. */
    public static final float MIN_AREA = 4_000f;
    /** The strongest plate (alpha); beyond it the card is reported short, never re-coloured. */
    public static final float PLATE_MAX = .40f;
    /** Plate alpha steps (no sub-step jitter as a card moves across cells). */
    public static final float PLATE_STEP = 1f / 64f;

    /** One area of the backdrop, as read from one capture. */
    public record Reading(Object key, String label, float area, float mean, float low, float high,
                          float r, float g, float b) {
        public static Reading of(Object key, String label, ToneGrid.Region region) {
            if (region == null) return null;
            return new Reading(key, label, region.area, region.mean, region.quantile(LOW_Q), region.quantile(HIGH_Q),
                    region.r, region.g, region.b);
        }
        /** What the light ink is judged on: the mean pulled towards the bright quantile. */
        public float lightLuma() { return clamp(mean + PULL * Math.max(0f, high - mean)); }
        /** What the dark ink is judged on: the mean pulled towards the dark quantile. */
        public float darkLuma() { return clamp(mean - PULL * Math.max(0f, mean - low)); }
        /** This area alone as a legibility basis. */
        public ShadePerceptualPolicy.Legibility legibility() {
            float dl = lightLuma() - mean, dd = darkLuma() - mean;
            return new ShadePerceptualPolicy.Legibility(clamp(r + dl), clamp(g + dl), clamp(b + dl),
                    clamp(r + dd), clamp(g + dd), clamp(b + dd));
        }
        public String describe() {
            return String.format(Locale.ROOT, "%s area=%.0f mean=%.3f p10=%.3f p90=%.3f lightBasis=%.3f darkBasis=%.3f",
                    label, area, mean, low, high, lightLuma(), darkLuma());
        }
    }

    /**
     * The stack's region {@code region} (left, top, right, bottom on screen) as one reading per cell of
     * {@code grid}; empty without cells or region.
     */
    public static List<Reading> stack(ToneGrid grid, int[] region) {
        List<Reading> out = new ArrayList<>();
        if (grid == null || !grid.spatial() || region == null) return out;
        int[] cells = grid.cellRects(region);
        for (int k = 0; k + 3 < cells.length; k += 4) {
            Reading r = Reading.of(null, "cell", grid.region(new int[] {cells[k], cells[k + 1], cells[k + 2], cells[k + 3]}));
            if (r != null) out.add(r);
        }
        return out;
    }

    /**
     * The legibility basis of a set of areas: each ink's side at the area-weighted {@link #RISK}
     * quantile (light: brightest first; dark: darkest first). Null when the readings cover less than
     * {@link #MIN_AREA} (the caller keeps the whole viewport).
     */
    public static ShadePerceptualPolicy.Legibility aggregate(List<Reading> readings) {
        return aggregate(readings, RISK);
    }

    /** {@link #aggregate(List)} at the area share {@code risk} instead of {@link #RISK}. */
    public static ShadePerceptualPolicy.Legibility aggregate(List<Reading> readings, float risk) {
        List<Reading> valid = new ArrayList<>();
        double total = 0;
        if (readings != null) for (Reading r : readings) if (r != null && Float.isFinite(r.mean) && r.area > 0f) { valid.add(r); total += r.area; }
        if (valid.isEmpty() || total < MIN_AREA) return null;
        Reading light = atRisk(valid, true, risk), dark = atRisk(valid, false, risk);
        ShadePerceptualPolicy.Legibility l = light.legibility(), d = dark.legibility();
        if (risk < RISK) {
            // R5j floor: the area R5i decided on must stay closable by its own plate (<= PLATE_MAX). Light
            // ink: a black plate scales the body, L (1 - P) <= cap, so that area counts as L (1 - P); dark
            // ink: a white plate raises it, L + P (1 - L) >= lift. The basis is the worse of the typical
            // area and that bound; uniform backdrops are unaffected (the typical area is the worse one).
            ShadePerceptualPolicy.Legibility rl = atRisk(valid, true, RISK).legibility(), rd = atRisk(valid, false, RISK).legibility();
            float k = 1f - PLATE_MAX;
            if (rl.lightLuma() * k > l.lightLuma()) l = new ShadePerceptualPolicy.Legibility(
                    rl.lightR() * k, rl.lightG() * k, rl.lightB() * k, l.darkR(), l.darkG(), l.darkB());
            if (1f - k * (1f - rd.darkLuma()) < d.darkLuma()) d = new ShadePerceptualPolicy.Legibility(
                    d.lightR(), d.lightG(), d.lightB(),
                    1f - k * (1f - rd.darkR()), 1f - k * (1f - rd.darkG()), 1f - k * (1f - rd.darkB()));
        }
        return new ShadePerceptualPolicy.Legibility(l.lightR(), l.lightG(), l.lightB(), d.darkR(), d.darkG(), d.darkB());
    }

    /** The reading at the RISK share of the area, ordered from the ink's worst side. */
    static Reading atRisk(List<Reading> readings, boolean light, float risk) {
        List<Reading> sorted = new ArrayList<>(readings);
        sorted.sort((a, b) -> light ? Float.compare(b.lightLuma(), a.lightLuma()) : Float.compare(a.darkLuma(), b.darkLuma()));
        double total = 0;
        for (Reading r : sorted) total += r.area;
        double needed = (1.0 - risk) * total, seen = 0;
        for (Reading r : sorted) {
            seen += r.area;
            if (seen >= needed - 1e-6) return r;
        }
        return sorted.get(sorted.size() - 1);
    }

    /**
     * The plate (alpha, 0 when none) behind text over {@code local} under {@code material}: the
     * smallest alpha, in {@link #PLATE_STEP} steps up to {@link #PLATE_MAX}, that brings the area's
     * body (as {@link ShadePerceptualPolicy#marginUnder} draws it, with the panel dim {@code dimOn} and
     * {@code gain}) to the model's threshold. Black under light ink, white under dark ink ({@link
     * #plateLight}).
     */
    public static float plate(ShadePerceptualPolicy.Sample whole, Reading local, Material material,
                              ShadePerceptualPolicy.Model model, float weight, boolean dimOn, float gain) {
        return alphaFor(margin(whole, local, material, model, weight, dimOn, gain), model, !plateLight(material, model));
    }

    /** The margin (luma, negative short) of {@code material} over {@code local}; NaN when unknown. */
    public static float margin(ShadePerceptualPolicy.Sample whole, Reading local, Material material,
                               ShadePerceptualPolicy.Model model, float weight, boolean dimOn, float gain) {
        if (whole == null || local == null || material == null || model == null || !Float.isFinite(local.mean)) return Float.NaN;
        return ShadePerceptualPolicy.marginUnder(whole.with(local.legibility()), material, model, weight, dimOn, gain);
    }

    /** The alpha that closes {@code margin} (luma, negative short) for light ink ({@code lightInk}) or dark ink. */
    public static float alphaFor(float margin, ShadePerceptualPolicy.Model model, boolean lightInk) {
        if (!Float.isFinite(margin) || margin >= 0f) return 0f;
        float a;
        if (lightInk) {
            // Body above the cap: a black plate scales it, L (1 - a) <= cap.
            float body = model.cap() - margin;
            a = body <= 0f ? 0f : -margin / body;
        } else {
            // Body below the lift: a white plate raises it, L + a (1 - L) >= lift.
            float body = model.lift() + margin;
            a = body >= 1f ? 0f : -margin / (1f - body);
        }
        a = (float) Math.ceil(a / PLATE_STEP - 1e-4) * PLATE_STEP;
        return Math.max(0f, Math.min(PLATE_MAX, a));
    }

    /** The body under a plate of {@code alpha}: black scales it, white raises it. */
    public static float underPlate(float body, float alpha, boolean light) {
        return light ? body + alpha * (1f - body) : body * (1f - alpha);
    }

    /** Whether the plate is white (dark ink) rather than black (light ink). */
    public static boolean plateLight(Material material, ShadePerceptualPolicy.Model model) {
        return model.nativeLightInk() == material.swap;
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
