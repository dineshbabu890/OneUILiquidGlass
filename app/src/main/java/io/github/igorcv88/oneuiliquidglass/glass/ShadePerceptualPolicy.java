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

    /** Returns a new material only after a sustained deficit against the material in use. */
    public Material offer(Sample next, Material alternative, Model model) {
        if (reference == null || next == null || !next.valid() || next.captured <= seen) return null;
        seen = next.captured;
        boolean lightInk = model.nativeLightInk != current.swap;
        float usage = predictedLuma(next, current, model, bodyWeight);
        float target = lightInk ? model.cap : model.lift;
        float deficit = lightInk ? usage - target : target - usage;
        if (next.near(reference) || deficit <= DEAD_BAND || deficit - baseline <= RELEVANT) {
            pendingSince = -1;
            return null;
        }
        int direction = lightInk ? 1 : -1;
        if (pendingSince < 0 || direction != pendingDirection) {
            pendingSince = next.captured;
            pendingDirection = direction;
            return null;
        }
        if (next.captured - pendingSince < SAMPLE_MS) return null;
        Material repair = repair(next, model, lightInk, target);
        int step = Math.abs((repair.veil >>> 24) - (current.veil >>> 24));
        boolean switchesInk = alternative.swap != current.swap;
        boolean alternativeLightInk = model.nativeLightInk != alternative.swap;
        float alternativeLuma = predictedLuma(next, alternative, model, bodyWeight);
        boolean alternativeLegible = alternativeLightInk
                ? alternativeLuma <= model.cap : alternativeLuma >= model.lift;
        float repairedLuma = predictedLuma(next, repair, model, bodyWeight);
        boolean needsMore = lightInk ? repairedLuma > target + DEAD_BAND : repairedLuma < target - DEAD_BAND;
        Material accepted = (step > SMALL_VEIL_STEP || needsMore) && switchesInk && alternativeLegible
                ? alternative : repair;
        float result = predictedLuma(next, accepted, model, bodyWeight);
        boolean acceptedLightInk = model.nativeLightInk != accepted.swap;
        float remaining = acceptedLightInk ? result - model.cap : model.lift - result;
        if (deficit - remaining <= DEAD_BAND) return null;
        current = accepted;
        reference = next;
        pendingSince = -1;
        baseline = Math.max(0f, remaining);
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
