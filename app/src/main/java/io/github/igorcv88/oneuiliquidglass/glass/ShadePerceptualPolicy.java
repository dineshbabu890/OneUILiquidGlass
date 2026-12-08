package io.github.igorcv88.oneuiliquidglass.glass;

/** Decision state for one unlocked Shade opening. Sampling and renderer updates are external. */
public final class ShadePerceptualPolicy {
    // The physical replay has 49 of 64 follow-up readings inside this band.
    static final float DEAD_BAND = .01f;
    // The existing idle cadence provides the confirmation interval, independent of touches.
    public static final long SAMPLE_MS = 900;
    /**
     * Stage A2: how much worse than the deficit the material in use was accepted with a sample must be
     * before a repair is considered (luma). The device's dynamic backdrop (generations 14 and 15) crossed
     * the dead band against an initial deficit nobody had validated, while the backdrop was getting
     * darker, which is better for the light ink: mean 0.4586 to 0.4282, contrast 4.92 to 6.26 (veil 0 to
     * 0x15); 0.4613 to 0.4502 (veil 0 to 0x22). Repairs now answer a relevant worsening, not a marginal
     * crossing; an opening whose first material is already short of the target is the initial
     * acquisition's question (stage C), not a revision's.
     */
    static final float RELEVANT = .03f;
    // The previous renderer used 24/255 as its largest direct (unanimated) veil change.
    private static final int SMALL_VEIL_STEP = 24;

    public record Sample(long captured, float mean, float bright, float r, float g, float b) {
        boolean valid() {
            return captured >= 0 && unit(mean) && unit(bright) && unit(r) && unit(g) && unit(b);
        }
        boolean near(Sample other) {
            return close(mean, other.mean) && close(bright, other.bright)
                    && close(r, other.r) && close(g, other.g) && close(b, other.b);
        }
    }

    public record Model(boolean nativeLightInk, int nativeTint, int fill, float cap, float lift,
                        float maxVeil, float bodyGain) {}

    private Sample reference;
    private Material current;
    private long seen = -1;
    private long pendingSince = -1;
    private int pendingDirection;
    private float bodyWeight;
    /** The deficit (>= 0) the material in use was accepted with; a repair must beat it by RELEVANT. */
    private float baseline;

    /** Starts without a model: the accepted deficit is taken as none (any deficit above RELEVANT counts). */
    public void start(Sample sample, Material material) { start(sample, material, null); }

    /** Starts an opening; with a model, the first material's own deficit on its sample is the baseline. */
    public void start(Sample sample, Material material, Model model) {
        reference = sample;
        current = material;
        seen = sample.captured;
        pendingSince = -1;
        pendingSeverity = 0f;
        last = null;
        bodyWeight = BodyLift.adaptiveWeight(sample.mean, sample.bright);
        baseline = model == null || sample == null || !sample.valid() ? 0f : Math.max(0f, deficit(sample, material, model, bodyWeight));
    }

    /** The baseline deficit (for the trace and tests). */
    public float baseline() { return baseline; }

    /** How far the material's predicted body is on the wrong side of its ink's target (luma; <= 0: none). */
    static float deficit(Sample sample, Material material, Model model, float weight) {
        boolean lightInk = model.nativeLightInk != material.swap;
        float usage = predictedLuma(sample, material, model, weight);
        return lightInk ? usage - model.cap : model.lift - usage;
    }

    public long lastSeen() { return seen; }
    public float bodyWeight() { return bodyWeight; }

    /**
     * Final round of PR 233: how much worse than its baseline (luma) the material in use must be for its
     * ink to be taken as lost; at this severity the confirmation shrinks to EXTREME_CONFIRM_MS. On the
     * validated configuration native light ink over the device's light backdrop (0.64) predicts 0.137
     * past shadecap, and dark ink on light glass over its dark one (0.07) 0.239 short of shadelift: both
     * are past EXTREME. A worsening up to PERSISTENT (native ink over 0.57, for one) keeps the SAMPLE_MS
     * confirmation of the earlier rounds; between the two the confirmation shortens linearly.
     */
    static final float PERSISTENT = .05f, EXTREME = .12f;
    /** The confirmation of a worsening at or beyond EXTREME: two consistent samples this far apart. */
    static final long EXTREME_CONFIRM_MS = 300;
    /** A correction that is no longer needed is removed only after this long without need. */
    static final long RELAX_CONFIRM_MS = 2 * SAMPLE_MS;
    /** Shortest sampling interval asked for while a change is pending (the shared preview runs at 8 Hz). */
    static final long MIN_SAMPLE_MS = 100;
    /** Veil alpha (0-255) a correction must exceed what the sample needs by before it is removed. */
    static final int RELAX_VEIL_STEP = 8;

    /** One sample's evaluation (SHADE_POLICY_SAMPLE): never per frame, one per offered sample. */
    public record Trace(long captured, float mean, float bright, float referenceMean, float deficit,
                        float baseline, String decision, String reason, String confirm, long pendingMs,
                        long confirmMs, String from, String to) {
        public String describe() {
            return "captured=" + captured + " luma=" + f(mean) + " p90=" + f(bright) + " ref=" + f(referenceMean)
                    + " deficit=" + f(deficit) + " baseline=" + f(baseline) + " decision=" + decision
                    + " reason=" + reason + " confirm=" + confirm + " pendingMs=" + pendingMs
                    + " confirmMs=" + confirmMs + " from=" + from + " to=" + to;
        }
        private static String f(float v) {
            return Float.isFinite(v) ? String.format(java.util.Locale.ROOT, "%.4f", v) : "nan";
        }
    }

    private static final int WORSE_LIGHT = 1, WORSE_DARK = -1, RELAX = 2;
    private float pendingSeverity;
    private Trace last;

    /** The last offered sample's evaluation (null before the first). */
    public Trace lastTrace() { return last; }

    /** Confirmation time for a worsening of {@code severity} beyond the baseline (luma). */
    static long confirmMs(float severity) {
        if (severity <= PERSISTENT) return SAMPLE_MS;
        if (severity >= EXTREME) return EXTREME_CONFIRM_MS;
        float t = (severity - PERSISTENT) / (EXTREME - PERSISTENT);
        return Math.round(SAMPLE_MS + t * (EXTREME_CONFIRM_MS - SAMPLE_MS));
    }

    /**
     * When the next sample should be taken: SAMPLE_MS while nothing is pending, a third of the pending
     * confirmation (at least MIN_SAMPLE_MS) while a change waits for it.
     */
    public long nextSampleMs() {
        if (pendingSince < 0) return SAMPLE_MS;
        long confirm = pendingDirection == RELAX ? RELAX_CONFIRM_MS : confirmMs(pendingSeverity);
        return Math.max(MIN_SAMPLE_MS, Math.min(SAMPLE_MS, confirm / 3));
    }

    /** Whether a change is waiting for confirmation. */
    public boolean pending() { return pendingSince >= 0; }

    /**
     * Returns a new material only after a confirmed change: a worsening against the material in use
     * (confirmed over {@link #confirmMs}, shorter as the deficit grows), or a correction that is no
     * longer needed ({@code alternative}, the opening's own choice for this sample, legible with less
     * correction, confirmed over RELAX_CONFIRM_MS). A contrary sample cancels a pending change.
     */
    public Material offer(Sample next, Material alternative, Model model) {
        return offer(next, alternative, alternative, model);
    }

    /**
     * As {@link #offer(Sample, Material, Model)}, with {@code opposite}: the material of the other ink
     * for this sample, whatever the opening's style hysteresis (stylelo/stylehi) says. A worsening that
     * a small veil step cannot repair takes the other ink when it is legible: the hysteresis kept
     * native light ink over a 0.61 backdrop and the repair darkened it with a 0x30 black veil (replay of
     * the device's gen 94), the global darkening this round must not bring back.
     */
    public Material offer(Sample next, Material alternative, Material opposite, Model model) {
        if (reference == null || next == null || !next.valid() || next.captured <= seen) {
            if (next != null) last = new Trace(next.captured, next.mean, next.bright,
                    reference == null ? Float.NaN : reference.mean, Float.NaN, baseline, "hold",
                    reference == null ? "notStarted" : !next.valid() ? "invalid" : "stale", "none", -1, -1,
                    current == null ? "none" : current.style(), "none");
            return null;
        }
        seen = next.captured;
        boolean lightInk = model.nativeLightInk != current.swap;
        float usage = predictedLuma(next, current, model, bodyWeight);
        float target = lightInk ? model.cap : model.lift;
        float deficit = lightInk ? usage - target : target - usage;
        String reason = null;
        if (next.near(reference)) reason = "nearReference";
        else if (deficit <= DEAD_BAND) reason = "deadBand";
        else if (deficit - baseline <= RELEVANT) reason = "belowBaseline";
        if (reason != null) return relaxOrHold(next, alternative, model, deficit, reason);
        float severity = deficit - baseline;
        int direction = lightInk ? WORSE_LIGHT : WORSE_DARK;
        if (pendingSince < 0 || direction != pendingDirection) {
            String was = pendingSince < 0 ? "start" : "restart";
            pendingSince = next.captured;
            pendingDirection = direction;
            pendingSeverity = severity;
            return trace(next, deficit, "pending", "worse", was, alternative, null);
        }
        pendingSeverity = Math.min(pendingSeverity, severity);
        long confirm = confirmMs(pendingSeverity);
        if (next.captured - pendingSince < confirm)
            return trace(next, deficit, "pending", "worse", "waiting", alternative, null);
        Material repair = repair(next, model, lightInk, target);
        int step = Math.abs((repair.veil >>> 24) - (current.veil >>> 24));
        Material other = alternative.swap != current.swap ? alternative : opposite;
        boolean switchesInk = other.swap != current.swap;
        boolean otherLightInk = model.nativeLightInk != other.swap;
        float otherLuma = predictedLuma(next, other, model, bodyWeight);
        boolean otherLegible = otherLightInk ? otherLuma <= model.cap : otherLuma >= model.lift;
        float repairedLuma = predictedLuma(next, repair, model, bodyWeight);
        boolean needsMore = lightInk ? repairedLuma > target + DEAD_BAND : repairedLuma < target - DEAD_BAND;
        Material accepted = (step > SMALL_VEIL_STEP || needsMore) && switchesInk && otherLegible
                ? other : repair;
        float result = predictedLuma(next, accepted, model, bodyWeight);
        boolean acceptedLightInk = model.nativeLightInk != accepted.swap;
        float remaining = acceptedLightInk ? result - model.cap : model.lift - result;
        if (deficit - remaining <= DEAD_BAND) {
            pendingSince = -1;
            return trace(next, deficit, "hold", "noGain", "cancelled", alternative, null);
        }
        return accept(next, deficit, accepted, remaining, "worse", alternative);
    }

    /** No worsening: remove a correction the sample no longer needs, after RELAX_CONFIRM_MS. */
    private Material relaxOrHold(Sample next, Material alternative, Model model, float deficit, String reason) {
        boolean sameInk = alternative.swap == current.swap;
        int have = current.veil >>> 24, want = alternative.veil >>> 24;
        boolean sameColour = have == 0 || want == 0 || (current.veil & 0x00ffffff) == (alternative.veil & 0x00ffffff);
        boolean lighter = sameInk && sameColour && have - want > RELAX_VEIL_STEP;
        float altDeficit = Float.NaN;
        if (lighter) {
            boolean altLightInk = model.nativeLightInk != alternative.swap;
            float luma = predictedLuma(next, alternative, model, bodyWeight);
            altDeficit = altLightInk ? luma - model.cap : model.lift - luma;
            lighter = altDeficit <= 0f;
        }
        if (!lighter) {
            String was = pendingSince < 0 ? "none" : "cancelled";
            pendingSince = -1;
            return trace(next, deficit, "hold", reason, was, alternative, null);
        }
        if (pendingSince < 0 || pendingDirection != RELAX) {
            String was = pendingSince < 0 ? "start" : "restart";
            pendingSince = next.captured;
            pendingDirection = RELAX;
            return trace(next, deficit, "pending", "relax", was, alternative, null);
        }
        if (next.captured - pendingSince < RELAX_CONFIRM_MS)
            return trace(next, deficit, "pending", "relax", "waiting", alternative, null);
        return accept(next, deficit, alternative, Math.max(0f, altDeficit), "relax", alternative);
    }

    private Material accept(Sample next, float deficit, Material accepted, float remaining, String reason,
                            Material alternative) {
        String from = current.style() + "/" + Integer.toHexString(current.veil);
        long pendingMs = next.captured - pendingSince;
        long confirm = pendingDirection == RELAX ? RELAX_CONFIRM_MS : confirmMs(pendingSeverity);
        current = accepted;
        reference = next;
        pendingSince = -1;
        baseline = Math.max(0f, remaining);
        last = new Trace(next.captured, next.mean, next.bright, next.mean, deficit, baseline, "accept", reason,
                "confirmed", pendingMs, confirm, from, accepted.style() + "/" + Integer.toHexString(accepted.veil));
        return accepted;
    }

    private Material trace(Sample next, float deficit, String decision, String reason, String confirm,
                           Material alternative, Material accepted) {
        long pendingMs = pendingSince < 0 ? -1 : next.captured - pendingSince;
        long confirmMs = pendingSince < 0 ? -1 : pendingDirection == RELAX ? RELAX_CONFIRM_MS : confirmMs(pendingSeverity);
        last = new Trace(next.captured, next.mean, next.bright, reference.mean, deficit, baseline, decision, reason,
                confirm, pendingMs, confirmMs, current.style() + "/" + Integer.toHexString(current.veil),
                alternative == null ? "none" : alternative.style() + "/" + Integer.toHexString(alternative.veil));
        return accepted;
    }

    private Material repair(Sample sample, Model model, boolean lightInk, float target) {
        // Existing source-over tint semantics. Keep hue where possible and add only enough
        // neutral attenuation to enter the configured legibility envelope.
        float max = Math.max(0f, Math.min(.75f, model.maxVeil));
        float previous = (current.veil >>> 24) / 255f;
        int upper = Math.round(255f * Math.max(0f, (max - previous) / Math.max(.001f, 1f - previous)));
        int low = 0, high = upper;
        while (low < high) {
            int mid = (low + high) >>> 1;
            Material test = neutral(mid, lightInk);
            float luma = predictedLuma(sample, test, model, bodyWeight);
            if (lightInk ? luma <= target : luma >= target) high = mid;
            else low = mid + 1;
        }
        return neutral(low, lightInk);
    }

    private Material neutral(int alpha, boolean lightInk) {
        int veil = VeilMath.over((alpha << 24) | (lightInk ? 0 : 0x00ffffff), current.veil);
        return new Material(veil, current.swap, current.light);
    }

    public static Material initial(Sample sample, Material proposed, Model model) {
        if (!proposed.swap || !proposed.light || !model.nativeLightInk) return proposed;
        int lo = 0, hi = proposed.veil >>> 24;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            Material candidate = new Material((mid << 24) | (proposed.veil & 0x00ffffff), true, true);
            if (predictedLuma(sample, candidate, model, 0f) >= model.lift) hi = mid;
            else lo = mid + 1;
        }
        return new Material((lo << 24) | (proposed.veil & 0x00ffffff), true, true);
    }

    public static float brightEdge(float mean, float bright, float cap) {
        // The two reported light openings already approach the configured light-ink ceiling.
        // Begin when the mean reaches that ceiling, then ramp over the observed highlight spread.
        float width = BodyLift.HOLD;
        float t = clamp((mean - cap + .01f) / width);
        float highlights = clamp((bright - cap) / width);
        return t * t * (3f - 2f * t) * highlights;
    }

    static float predictedLuma(Sample sample, Material material, Model model, float weight) {
        boolean lightInk = model.nativeLightInk != material.swap;
        float shoulder = lightInk ? BodyLift.effectiveLuma(sample.mean, sample.bright) - sample.mean : 0f;
        float[] rgb = {clamp(sample.r + shoulder), clamp(sample.g + shoulder), clamp(sample.b + shoulder)};
        float[] body = new float[3], illumination = new float[3];
        int blurTint = material.swap ? material.veil : VeilMath.over(material.veil, model.nativeTint);
        BodyLift.body(rgb, new int[]{blurTint, model.fill}, body);
        BodyLift.delta(body, model.bodyGain * weight, lightInk, model.cap, illumination);
        BodyLift.limitHighlights(illumination, sample.bright);
        return BodyLift.luma(clamp(body[0] + illumination[0]), clamp(body[1] + illumination[1]),
                clamp(body[2] + illumination[2]));
    }

    private static boolean unit(float v) { return Float.isFinite(v) && v >= 0f && v <= 1f; }
    private static boolean close(float a, float b) { return Math.abs(a - b) <= DEAD_BAND + 1e-6f; }
    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
