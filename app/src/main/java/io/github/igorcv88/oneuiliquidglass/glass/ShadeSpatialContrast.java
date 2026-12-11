package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PR 235 R5h: where the unlocked shade's text sits, and what each ink is judged on there.
 *
 * <p>Device R5g, SoundCloud (gens 48 and 49): the whole viewport read 0.457 with a 0.740 p90. The
 * opening judged both inks on that one sample: the light ink with the whole viewport's bright shoulder
 * (bright strokes across the right half of the backdrop) at -0.080, the dark ink at +0.022, and every
 * card took black text. The bands the cards covered read 0.30-0.47 (MATERIAL_BASIS), the text column
 * at their left darker still: the decision was made on areas no text was over.</p>
 *
 * <p>Rules (pure; the hooks measure areas and geometry):
 * <ul>
 * <li>a {@link Reading} is one card's text and icons (its admitted area under them, in the capture's
 *   two-dimensional cells), with the dark and bright quantiles of that area;</li>
 * <li>the light ink is judged on the bright side of an area (mean pulled half-way to its 90th
 *   percentile, the whole viewport's rule, BodyLift.effectiveLuma), the dark ink on its dark side
 *   (mean pulled half-way to its 10th percentile);</li>
 * <li>the common palette is chosen on {@link #aggregate}: for each ink the area-weighted {@link #RISK}
 *   quantile of the readings' risk, so one card's corner cannot choose for the stack, while an ink that
 *   fails under a fifth of the text area or more is judged on that part;</li>
 * <li>a card whose own area is still short under the common palette takes the other ink there (or the
 *   smallest neutral veil, if the other ink is short too), see {@link Local}.</li>
 * </ul>
 * Luma here is Rec. 709 on sRGB codes, as everywhere in the shade's model (BodyLift.luma): a proxy,
 * not relative luminance. WCAG contrast is reported by the tests as a check, not promised per pixel.</p>
 */
public final class ShadeSpatialContrast {
    private ShadeSpatialContrast() { }

    /** Quantiles of an area's luma the two inks are judged towards. */
    public static final float LOW_Q = .10f, HIGH_Q = .90f;
    /** How far an ink's basis moves from the area's mean towards its quantile (BodyLift.BRIGHT_PULL). */
    public static final float PULL = BodyLift.BRIGHT_PULL;
    /** Share of the text area an ink's basis is taken at (area-weighted, worst side). */
    public static final float RISK = .80f;
    /** An area smaller than this (screen px) does not take part in the common palette. */
    public static final float MIN_AREA = 4_000f;

    /** One card's area under its text and icons, as read from one capture. */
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
        boolean relevant() { return area >= MIN_AREA && Float.isFinite(mean); }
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
     * The legibility basis of the stack: each ink's side at the area-weighted {@link #RISK} quantile of
     * the relevant readings (light: brightest first; dark: darkest first). Null when no reading is
     * relevant (the caller keeps the whole viewport).
     */
    public static ShadePerceptualPolicy.Legibility aggregate(List<Reading> readings) {
        List<Reading> relevant = new ArrayList<>();
        if (readings != null) for (Reading r : readings) if (r != null && r.relevant()) relevant.add(r);
        if (relevant.isEmpty()) return null;
        Reading light = atRisk(relevant, true), dark = atRisk(relevant, false);
        ShadePerceptualPolicy.Legibility l = light.legibility(), d = dark.legibility();
        return new ShadePerceptualPolicy.Legibility(l.lightR(), l.lightG(), l.lightB(), d.darkR(), d.darkG(), d.darkB());
    }

    /** The reading at the RISK share of the area, ordered from the ink's worst side. */
    static Reading atRisk(List<Reading> relevant, boolean light) {
        List<Reading> sorted = new ArrayList<>(relevant);
        // Worst first: the brightest basis for the light ink, the darkest for the dark ink.
        sorted.sort((a, b) -> light ? Float.compare(b.lightLuma(), a.lightLuma()) : Float.compare(a.darkLuma(), b.darkLuma()));
        double total = 0;
        for (Reading r : sorted) total += r.area;
        // The worst part covering (1 - RISK) of the area decides: with RISK 0.8, a fifth.
        double needed = (1.0 - RISK) * total, seen = 0;
        for (Reading r : sorted) {
            seen += r.area;
            if (seen >= needed - 1e-6) return r;
        }
        return sorted.get(sorted.size() - 1);
    }

    /**
     * Per-card departures from the common palette, with their own clock: a card short under the common
     * palette by more than DEAD_BAND takes the other ink when that one is legible there (otherwise the
     * smallest neutral veil over the common material, within maxVeil, or the other ink if that is less
     * short). In an opening the departure is immediate (decided before the first draw); in a session it
     * is confirmed over the surface's Timing on the captures' timestamps, a contrary sample cancels it,
     * and it is removed once the common palette has RELEVANT of margin there for relaxMs. A card without
     * a reading (moving, not laid out) keeps what it has.
     */
    public static final class Local {
        private static final class Entry {
            Material material;
            long pendingSince = -1;
            Material pending;
            long relaxSince = -1;
        }
        private final Map<Object, Entry> entries = new IdentityHashMap<>();
        private final List<String> trace = new ArrayList<>();

        /** Forgets every departure (a new opening). */
        public void reset() { entries.clear(); trace.clear(); }

        /** One line per reading evaluated by the last {@link #decide} (SHADE_SPATIAL_REGION). */
        public List<String> trace() { return Collections.unmodifiableList(trace); }

        /** The departures in force (card key to material). */
        public Map<Object, Material> overrides() {
            Map<Object, Material> out = new IdentityHashMap<>();
            for (Map.Entry<Object, Entry> e : entries.entrySet()) if (e.getValue().material != null) out.put(e.getKey(), e.getValue().material);
            return out;
        }

        /**
         * Evaluates the readings of one capture against {@code common} (drawn with the panel dim it
         * turns on). {@code otherInk}: the other ink's material for a reading. Returns whether the
         * departures in force changed.
         */
        public boolean decide(List<Reading> readings, ShadePerceptualPolicy.Sample whole, Material common,
                              ShadePerceptualPolicy.Model model, float weight, float gain,
                              java.util.function.BiFunction<Reading, Material, Material> otherInk,
                              boolean opening, ShadePerceptualPolicy.Timing timing) {
            trace.clear();
            if (opening) entries.clear();
            boolean changed = false;
            if (readings == null || whole == null || common == null) return false;
            boolean dimOn = common.swap;
            for (Reading reading : readings) {
                if (reading == null || !reading.relevant()) continue;
                ShadePerceptualPolicy.Sample s = whole.with(reading.legibility());
                float mc = ShadePerceptualPolicy.marginUnder(s, common, model, weight, dimOn, gain);
                Material candidate = null;
                float mCand = Float.NaN;
                if (mc < -ShadePerceptualPolicy.DEAD_BAND) {
                    Material other = otherInk.apply(reading, common);
                    float mo = other == null || other.swap == common.swap ? Float.NEGATIVE_INFINITY
                            : ShadePerceptualPolicy.marginUnder(s, other, model, weight, dimOn, gain);
                    if (mo >= 0f) { candidate = other; mCand = mo; }
                    else {
                        Material veiled = veiled(s, common, model, weight, dimOn, gain);
                        float mv = ShadePerceptualPolicy.marginUnder(s, veiled, model, weight, dimOn, gain);
                        if (veiled != common && (mv >= 0f || mv >= mo)) { candidate = veiled; mCand = mv; }
                        else if (mo > mc) { candidate = other; mCand = mo; }
                    }
                    if (candidate != null && mCand - mc <= ShadePerceptualPolicy.DEAD_BAND) candidate = null;
                }
                Entry e = entries.get(reading.key);
                String step;
                long at = whole.captured();
                if (e != null && e.material != null) {
                    float mHeld = ShadePerceptualPolicy.marginUnder(s, e.material, model, weight, dimOn, gain);
                    if (mc >= ShadePerceptualPolicy.RELEVANT || mHeld < mc) {
                        // The common palette is comfortable here again (or the departure no longer helps).
                        if (e.relaxSince < 0) { e.relaxSince = at; step = "relax:start"; }
                        else if (at - e.relaxSince >= timing.relaxMs()) { e.material = null; e.relaxSince = -1; changed = true; step = "relax:removed"; }
                        else step = "relax:waiting";
                    } else {
                        e.relaxSince = -1;
                        if (candidate != null && !same(candidate, e.material) && mCand - mHeld > ShadePerceptualPolicy.RELEVANT) {
                            e.material = candidate; changed = true; step = "held:replaced";
                        } else step = "held";
                    }
                    e.pendingSince = -1; e.pending = null;
                } else if (candidate == null) {
                    if (e != null) { e.pendingSince = -1; e.pending = null; }
                    step = mc < -ShadePerceptualPolicy.DEAD_BAND ? "short:noRepair" : "common";
                } else if (opening) {
                    e = entries.computeIfAbsent(reading.key, k -> new Entry());
                    e.material = candidate; changed = true; step = "opening";
                } else {
                    e = entries.computeIfAbsent(reading.key, k -> new Entry());
                    if (e.pendingSince < 0 || e.pending == null || e.pending.swap != candidate.swap) {
                        e.pendingSince = at; e.pending = candidate; step = "pending:start";
                    } else if (at - e.pendingSince >= timing.confirm(-mc)) {
                        e.material = candidate; e.pendingSince = -1; e.pending = null; changed = true; step = "confirmed";
                    } else step = "pending:waiting";
                }
                Material shown = e == null || e.material == null ? common : e.material;
                trace.add(reading.describe() + String.format(Locale.ROOT, " marginCommon=%.4f candidate=%s marginCandidate=%.4f step=%s material=%s/%s",
                        mc, candidate == null ? "none" : candidate.style() + "/" + Integer.toHexString(candidate.veil), mCand, step,
                        shown.style(), Integer.toHexString(shown.veil)));
            }
            return changed;
        }
    }

    /** The smallest neutral veil over {@code m} (within maxVeil) legible on {@code s} under the panel dim. */
    static Material veiled(ShadePerceptualPolicy.Sample s, Material m, ShadePerceptualPolicy.Model model,
                           float weight, boolean dimOn, float gain) {
        boolean lightInk = model.nativeLightInk() != m.swap;
        float max = Math.max(0f, Math.min(.75f, model.maxVeil()));
        float previous = (m.veil >>> 24) / 255f;
        int upper = Math.round(255f * Math.max(0f, (max - previous) / Math.max(.001f, 1f - previous)));
        int low = 0, high = upper;
        while (low < high) {
            int mid = (low + high) >>> 1;
            Material test = new Material(VeilMath.over((mid << 24) | (lightInk ? 0 : 0x00ffffff), m.veil), m.swap, m.light);
            if (ShadePerceptualPolicy.marginUnder(s, test, model, weight, dimOn, gain) >= 0f) high = mid;
            else low = mid + 1;
        }
        return low == 0 ? m : new Material(VeilMath.over((low << 24) | (lightInk ? 0 : 0x00ffffff), m.veil), m.swap, m.light);
    }

    static boolean same(Material a, Material b) {
        return a == b || (a != null && b != null && a.veil == b.veil && a.swap == b.swap && a.light == b.light);
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
