package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Decision state for one unlocked Shade opening. Sampling and renderer updates are external.
 *
 * <p>The same decision rules (dead band, relevance against the accepted deficit, confirmation scaled
 * to the severity, cancellation by a contrary sample, removal of a correction no longer needed) also
 * serve the heads-up ({@link HeadsUpPerceptualPolicy}) with that surface's own {@link Timing}: a
 * heads-up lives for seconds, so the shade's confirmation would often outlast it.</p>
 */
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

    /**
     * A backdrop sample. {@code mean}, {@code bright} and the colour are the whole viewport's: they
     * give the Body brightness weight and its colour, as the cards draw them (one basis per opening).
     * {@code legibility} (PR 235 R5i, null: none) is what each ink is judged on where text actually
     * sits (ShadeSpatialContrast); without it each ink is judged on the whole viewport, as before.
     */
    public record Sample(long captured, float mean, float bright, float r, float g, float b, Legibility legibility) {
        public Sample(long captured, float mean, float bright, float r, float g, float b) {
            this(captured, mean, bright, r, g, b, null);
        }
        boolean valid() {
            return captured >= 0 && unit(mean) && unit(bright) && unit(r) && unit(g) && unit(b)
                    && (legibility == null || legibility.valid());
        }
        boolean near(Sample other) {
            return close(mean, other.mean) && close(bright, other.bright)
                    && close(r, other.r) && close(g, other.g) && close(b, other.b)
                    && (legibility == null ? other.legibility == null : legibility.near(other.legibility));
        }
        /** This sample's whole-viewport reading with {@code l} as its legibility basis. */
        public Sample with(Legibility l) { return new Sample(captured, mean, bright, r, g, b, l); }
    }

    /**
     * PR 235 R5i: the backdrop each ink is judged on, as sRGB colours with the ink's shoulder already
     * applied: the light ink over the bright side of the areas under text (the whole viewport's rule,
     * mean pulled towards the bright quantile), the dark ink over their dark side (mean pulled towards
     * the dark quantile). Device gen 48 judged both inks on the whole viewport (0.457/0.740): the
     * bright strokes across the backdrop's right half made the light ink look short and the dark ink
     * was chosen, while the text sat over 0.30-0.40 and its dark quantile was darker still.
     */
    public record Legibility(float lightR, float lightG, float lightB, float darkR, float darkG, float darkB) {
        boolean valid() {
            return unit(lightR) && unit(lightG) && unit(lightB) && unit(darkR) && unit(darkG) && unit(darkB);
        }
        float lightLuma() { return BodyLift.luma(lightR, lightG, lightB); }
        float darkLuma() { return BodyLift.luma(darkR, darkG, darkB); }
        boolean near(Legibility o) {
            return o != null && close(lightLuma(), o.lightLuma()) && close(darkLuma(), o.darkLuma());
        }
        public String describe() {
            return String.format(java.util.Locale.ROOT, "lightBasis=%.4f darkBasis=%.4f", lightLuma(), darkLuma());
        }
    }

    /**
     * {@code veilDrawn}: whether the material's veil reaches the rendered body. False for the
     * heads-up on the compositor lens routes, which keep the native region tint and use the veil
     * only for the text and edge transition (BackgroundBlurBridge: only the Live route draws it);
     * the body is then predicted from the native tint alone, and only an ink change can repair it.
     */
    public record Model(boolean nativeLightInk, int nativeTint, int fill, float cap, float lift,
                        float maxVeil, float bodyGain, boolean veilDrawn, float bodyNeutralGain, float bodyChromaGain,
                        float displayDim) {
        /**
         * PR 235 R5 (HDR): {@code displayDim} is the factor (linear light, 0-1] the display applies to SDR
         * layers while it shows HDR content, 1 / Display.getHdrSdrRatio(). The backdrop capture is SDR
         * tone-mapped and reads as the app looks without HDR; on the screen the shade's SDR body is drawn
         * that much dimmer than the HDR video around it, which the eye adapts to. 1: no HDR, no change.
         */
        public Model(boolean nativeLightInk, int nativeTint, int fill, float cap, float lift,
                     float maxVeil, float bodyGain, boolean veilDrawn, float bodyNeutralGain, float bodyChromaGain) {
            this(nativeLightInk, nativeTint, fill, cap, lift, maxVeil, bodyGain, veilDrawn, bodyNeutralGain, bodyChromaGain, 1f);
        }
        public Model(boolean nativeLightInk, int nativeTint, int fill, float cap, float lift,
                     float maxVeil, float bodyGain, boolean veilDrawn) {
            this(nativeLightInk, nativeTint, fill, cap, lift, maxVeil, bodyGain, veilDrawn, 1f, 1f);
        }
        public Model(boolean nativeLightInk, int nativeTint, int fill, float cap, float lift,
                     float maxVeil, float bodyGain) {
            this(nativeLightInk, nativeTint, fill, cap, lift, maxVeil, bodyGain, true);
        }
        /**
         * Round R3: the body's lift as the renderer applies it over this backdrop colour (raw sample RGB,
         * before the light-ink shoulder): bodyGain x ShadeChroma.gain. Exactly bodyGain at gains 1.
         */
        float bodyLift(float r, float g, float b) {
            return bodyGain * ShadeChroma.gain(new float[]{r, g, b}, bodyNeutralGain, bodyChromaGain);
        }
    }

    /**
     * The surface's clock. {@code persistentMs}: confirmation of a worsening up to PERSISTENT;
     * {@code extremeMs}: from EXTREME (linear between); {@code relaxMs}: how long a correction must
     * be unneeded before it is removed; {@code minSampleMs}/{@code idleSampleMs}: sampling while a
     * change is pending / while nothing is.
     */
    public record Timing(long persistentMs, long extremeMs, long relaxMs, long minSampleMs, long idleSampleMs) {
        /** Confirmation time for a worsening of {@code severity} beyond the baseline (luma). */
        public long confirm(float severity) {
            if (severity <= PERSISTENT) return persistentMs;
            if (severity >= EXTREME) return extremeMs;
            float t = (severity - PERSISTENT) / (EXTREME - PERSISTENT);
            return Math.round(persistentMs + t * (extremeMs - persistentMs));
        }
    }

    private Timing timing;
    /**
     * Calibration round (stage 1): whether an accepted revision re-weighs Body brightness from its own
     * sample (debug.oulg.shadelightadapt, default on). Off, the weight stays the opening's, the #233
     * behaviour: a shade opened over a dark app (weight 1) kept the whole lift on the light glass it
     * switched to over a light one, and one opened over a light app kept almost none back over a dark
     * one, so the card read as another material after the switch.
     */
    private boolean reweigh = true;

    public ShadePerceptualPolicy() { this(null); }
    /** A policy on {@code timing}'s clock (null: the shade's). */
    public ShadePerceptualPolicy(Timing timing) { this.timing = timing == null ? SHADE : timing; }

    /** See {@link #reweigh}. */
    public void reweighOnRevision(boolean on) { reweigh = on; }

    /**
     * Round R3 (gen 5 of the R2 run): at an intermediate backdrop (mean 0.49, p90 0.55) the ink a revision
     * left is kept by the hysteresis whichever it is: white ink arriving from a dark backdrop sat at its
     * limit (deficit +0.007, inside DEAD_BAND), dark ink arriving from a light one had 0.108 of margin on
     * the same backdrop. With this on, a revised material that is no worse but is near its limit (margin
     * below RELEVANT) gives way to the other ink when that one is legible with at least RELEVANT of margin
     * and PREFER_GAIN more than the current one, sustained over the persistent confirmation. The opening's
     * own choice (the approved acquisition) is never replaced this way; small oscillations around the
     * intermediate region cannot flip back, since the ink taken then has the larger margin.
     *
     * <p>R5d: the opening's choice is protected only on the opening's own backdrop (near its reference).
     * A session opened over a dark backdrop that then moves into the band (white at -0.0065 on gen 28's
     * 0.491/0.547) was never revised, so it stayed short while the same backdrop opened directly takes
     * dark ink at 0.0631: with acquisition and revision on one body model (bodyGain) the preference now
     * applies as soon as the backdrop has left the opening's sample.
     */
    private boolean preferInk;
    public void preferInk(boolean on) { preferInk = on; }
    /** Minimum margin gain (luma) of the other ink over the current one for {@link #preferInk}. */
    static final float PREFER_GAIN = .06f;
    /** Whether the material in use came from a revision (accept) rather than the opening. */
    private boolean revised;
    public Timing timing() { return timing; }
    /**
     * Round R2: replaces the clock (the shade's detection cadence is a property, see
     * HeadsUpHooks.shadeTiming). A change waiting for confirmation keeps its start: confirmations
     * are measured on the captures' timestamps, never on how many samples arrived.
     */
    public void retime(Timing next) { if (next != null) timing = next; }

    /**
     * Round R2 (stage 1, physically rejected round): Body brightness follows the backdrop
     * independently of the text polarity. The PR 235 round re-weighed it only when a revision was
     * accepted, so a hold kept the weight of the last accept: gen 92 held weight 1 over a 0.49/0.53
     * backdrop (target 0.553) and weight 0.035 over the same backdrop after a light accept, two
     * optical histories for one sample. With tracking on (shadelightadapt), a fresh valid sample
     * whose weight or basis differs past OPTICAL_WEIGHT_BAND / OPTICAL_LUMA_BAND for
     * OPTICAL_CONFIRM_MS (on the captures' timestamps, one consistent candidate) becomes the
     * optical state, whatever the polarity decides; a contrary sample (a flash) drops the
     * candidate. Off, the weight changes only with an accepted revision (reweigh) or never (#233).
     */
    private boolean trackOptics;
    public void trackOptics(boolean on) { trackOptics = on; if (!on) opticalSince = opticalOffSince = -1; }
    static final float OPTICAL_WEIGHT_BAND = .05f, OPTICAL_ENDPOINT_BAND = .005f, OPTICAL_LUMA_BAND = .03f;
    static final long OPTICAL_CONFIRM_MS = 300;
    /**
     * The basis is a colour, not only a luma: a saturated orange (luma .54) and a mid grey are the same
     * reading to OPTICAL_LUMA_BAND, so the cards kept the orange light over the grey for the whole
     * opening. Largest per-channel change of the chroma (channel less luma) taken as the same colour.
     */
    static final float OPTICAL_CHROMA_BAND = .06f;
    /** Colourfulness (largest less smallest channel) the backdrop must lose to count as a drained tint. */
    static final float OPTICAL_DRAIN = .20f;
    /**
     * Confirmation (two consistent captures this far apart) right after a task event, or when the drawn
     * tint has drained from the backdrop: there the old light is visibly wrong. A single transient
     * frame still applies nothing.
     */
    static final long OPTICAL_FAST_CONFIRM_MS = 90;
    /** How long after a task event its captures take the fast confirmation (the app transition included). */
    static final long OPTICAL_TASK_MS = 1000;
    /**
     * A backdrop that never repeats itself (video, scrolling) restarted the candidate on every capture
     * and held the first colour for good. Off the drawn basis for this long, the newest capture applies.
     */
    static final long OPTICAL_MAX_WAIT_MS = 900;
    private Sample opticalBasis, opticalCandidate;
    private long opticalSince = -1;
    /** Capture time from which every sample has differed from the drawn basis (-1: none). */
    private long opticalOffSince = -1;
    private long opticalTaskAt = Long.MIN_VALUE / 2;
    private boolean opticalFast;
    /** A task event at {@code at} (uptime): captures taken after it confirm sooner. */
    public void taskChanged(long at) { opticalTaskAt = at; }
    /** Whether the last optical change was confirmed on the fast path (its easing is shorter too). */
    public boolean opticsFast() { return opticalFast; }
    /**
     * The drawn basis no longer has evidence (captures refused since the backdrop changed): forgets it,
     * so that any later capture is a change to confirm, even one equal to the forgotten basis. Returns
     * whether there was one to forget. Does nothing with tracking off (nothing would restore it).
     */
    public boolean releaseOptics() {
        if (!trackOptics || opticalBasis == null) return false;
        opticalBasis = null; opticalCandidate = null; opticalSince = opticalOffSince = -1;
        opticalFast = false;
        opticsNote = "released";
        opticalRevision++;
        return true;
    }
    private int opticalRevision;
    private String opticsNote = "none";
    /** Incremented whenever the optical state (weight and basis) changes outside an accept. */
    public int opticalRevision() { return opticalRevision; }
    /** The sample the current Body brightness was taken from (an accept's, the opening's or a tracked one). */
    public Sample opticalBasis() { return opticalBasis; }
    /** One-word account of the last sample's optical step (trace). */
    public String opticsNote() { return opticsNote; }
    public boolean opticsPending() { return opticalSince >= 0; }

    static boolean weightDiffers(float ideal, float weight) {
        float band = ideal <= 0f || ideal >= 1f ? OPTICAL_ENDPOINT_BAND : OPTICAL_WEIGHT_BAND;
        return Math.abs(ideal - weight) > band;
    }
    private static boolean basisDiffers(Sample a, Sample b) {
        return a == null || Math.abs(a.mean - b.mean) > OPTICAL_LUMA_BAND || Math.abs(a.bright - b.bright) > OPTICAL_LUMA_BAND
                || chromaDistance(a, b) > OPTICAL_CHROMA_BAND;
    }
    private static float chromaDistance(Sample a, Sample b) {
        float la = BodyLift.luma(a.r, a.g, a.b), lb = BodyLift.luma(b.r, b.g, b.b);
        return Math.max(Math.abs((a.r - la) - (b.r - lb)),
                Math.max(Math.abs((a.g - la) - (b.g - lb)), Math.abs((a.b - la) - (b.b - lb))));
    }
    private static float colourfulness(Sample s) {
        return Math.max(s.r, Math.max(s.g, s.b)) - Math.min(s.r, Math.min(s.g, s.b));
    }
    /** Whether {@code first} and {@code next} may confirm on the fast path. */
    private boolean fast(Sample first, Sample next) {
        // Both captures after the event: one requested before it shows the old app.
        if (first.captured >= opticalTaskAt && next.captured - opticalTaskAt <= OPTICAL_TASK_MS) return true;
        return opticalBasis != null && colourfulness(opticalBasis) - colourfulness(next) > OPTICAL_DRAIN;
    }
    /** The optical step for a fresh valid sample; returns whether the optical state changed. */
    private boolean track(Sample next) {
        if (!trackOptics) { opticsNote = "off"; return false; }
        float ideal = BodyLift.adaptiveWeight(next.mean, next.bright);
        if (!weightDiffers(ideal, bodyWeight) && !basisDiffers(opticalBasis, next)) {
            opticsNote = opticalSince >= 0 ? "suppressed:returned" : "steady";
            opticalSince = opticalOffSince = -1; opticalCandidate = null;
            return false;
        }
        if (opticalOffSince < 0) opticalOffSince = next.captured;
        boolean overdue = next.captured - opticalOffSince >= OPTICAL_MAX_WAIT_MS;
        if (!overdue && (opticalSince < 0 || opticalCandidate == null
                || weightDiffers(ideal, BodyLift.adaptiveWeight(opticalCandidate.mean, opticalCandidate.bright))
                || basisDiffers(opticalCandidate, next))) {
            opticsNote = opticalSince < 0 ? "candidate" : "candidate:restart";
            opticalCandidate = next; opticalSince = next.captured;
            return false;
        }
        boolean quick = !overdue && fast(opticalCandidate, next);
        if (!overdue && next.captured - opticalSince < (quick ? OPTICAL_FAST_CONFIRM_MS : OPTICAL_CONFIRM_MS)) { opticsNote = "candidate:waiting"; return false; }
        opticsNote = String.format(java.util.Locale.ROOT, "applied:%.3f>%.3f", bodyWeight, ideal);
        bodyWeight = ideal; opticalBasis = next; opticalFast = quick;
        opticalSince = opticalOffSince = -1; opticalCandidate = null;
        opticalRevision++;
        return true;
    }
    /**
     * The weight a material is judged with on {@code sample}: with tracking, the weight the optics
     * converge to on it whatever the polarity (the look that persists); otherwise the weight drawn.
     */
    private float judgeWeight(Sample sample) {
        return trackOptics ? BodyLift.adaptiveWeight(sample.mean, sample.bright) : bodyWeight;
    }

    private Sample reference;
    private Material current;
    private long seen = -1;
    private long pendingSince = -1;
    private int pendingDirection;
    private float bodyWeight;
    /** The deficit (>= 0) the material in use was accepted with; a repair must beat it by RELEVANT. */
    private float baseline;

    /**
     * PR 235 R5d: the panel dim as the shade draws it. A refracting card's body takes {@code gain}
     * (1 - sf.srdim) while the panel is dimmed; the dim comes on with the swapped palette (adoptGrid)
     * and is not taken off before the shade closes. {@link #acquire} judged the swapped candidate with
     * that gain, while every revision judged both candidates without it: on device gen 28 the same
     * 0.491/0.547 backdrop gave dark ink 0.0631 of margin at the opening and 0.1077 in the revisions
     * that followed. Both now take {@link #bodyGain}: the gain the candidate would be drawn with.
     */
    private float dimGain = 1f;
    private boolean dimOn;
    /** The panel dim now ({@code on}) and the body gain it gives a refracting card (1: none). */
    public void panelDim(boolean on, float gain) {
        dimOn = on;
        dimGain = Float.isFinite(gain) && gain > 0f && gain <= 1f ? gain : 1f;
    }
    public boolean dimOn() { return dimOn; }
    public float dimGain() { return dimGain; }
    /** The body gain of a candidate: the dim applies if it is on now or comes on with the swapped palette. */
    static float bodyGain(Material m, boolean dimOn, float gain) { return dimOn || m.swap ? gain : 1f; }
    /** A candidate's predicted body (luma) as drawn under the current panel dim. */
    private float body(Sample sample, Material m, Model model, float weight) {
        return predictedLuma(sample, m, model, weight) * bodyGain(m, dimOn, dimGain);
    }
    /** {@link #deficit} with the body as drawn under the current panel dim. */
    private float drawnDeficit(Sample sample, Material material, Model model, float weight) {
        boolean lightInk = model.nativeLightInk != material.swap;
        float usage = body(sample, material, model, weight);
        return lightInk ? usage - model.cap : model.lift - usage;
    }

    /** Starts without a model: the accepted deficit is taken as none (any deficit above RELEVANT counts). */
    public void start(Sample sample, Material material) { start(sample, material, null); }

    /** Starts an opening; with a model, the first material's own deficit on its sample is the baseline. */
    public void start(Sample sample, Material material, Model model) {
        reference = sample;
        current = material;
        revised = false;
        seen = sample.captured;
        pendingSince = -1;
        pendingSeverity = 0f;
        last = null;
        bodyWeight = BodyLift.adaptiveWeight(sample.mean, sample.bright);
        opticalBasis = sample; opticalCandidate = null; opticalSince = opticalOffSince = -1; opticalFast = false; opticsNote = "start";
        baseline = model == null || sample == null || !sample.valid() ? 0f : Math.max(0f, drawnDeficit(sample, material, model, bodyWeight));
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
    /** The unlocked shade's clock (PR 233's approved values). */
    public static final Timing SHADE = new Timing(SAMPLE_MS, EXTREME_CONFIRM_MS, RELAX_CONFIRM_MS, MIN_SAMPLE_MS, SAMPLE_MS);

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

    private static final int WORSE_LIGHT = 1, WORSE_DARK = -1, RELAX = 2, PREFER = 3;
    private float pendingSeverity;
    private Trace last;

    /** The last offered sample's evaluation (null before the first). */
    public Trace lastTrace() { return last; }

    /** Confirmation time for a worsening of {@code severity} beyond the baseline (luma). */
    static long confirmMs(float severity) { return SHADE.confirm(severity); }

    /**
     * When the next sample should be taken: SAMPLE_MS while nothing is pending, a third of the pending
     * confirmation (at least MIN_SAMPLE_MS) while a change waits for it.
     */
    public long nextSampleMs() {
        long next = timing.idleSampleMs();
        if (pendingSince >= 0) next = Math.min(next, pendingConfirm() / 3);
        if (opticalSince >= 0) next = Math.min(next, OPTICAL_CONFIRM_MS / 3);
        return next == timing.idleSampleMs() ? next : Math.max(timing.minSampleMs(), next);
    }

    private long pendingConfirm() {
        return pendingDirection == RELAX ? timing.relaxMs() : pendingDirection == PREFER ? timing.persistentMs()
                : timing.confirm(pendingSeverity);
    }

    /**
     * Drops a change waiting for confirmation without deciding anything: its samples no longer
     * describe the same backdrop (the heads-up moved). Returns whether one was pending.
     */
    public boolean cancelPending() {
        boolean was = pendingSince >= 0;
        pendingSince = -1;
        return was;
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
        track(next);
        float judged = judgeWeight(next);
        boolean lightInk = model.nativeLightInk != current.swap;
        float usage = body(next, current, model, judged);
        float target = lightInk ? model.cap : model.lift;
        float deficit = lightInk ? usage - target : target - usage;
        String reason = null;
        if (next.near(reference)) reason = "nearReference";
        else if (deficit <= DEAD_BAND) reason = "deadBand";
        else if (deficit - baseline <= RELEVANT) reason = "belowBaseline";
        if (reason != null) {
            Material other = alternative.swap != current.swap ? alternative : opposite;
            Material preferred = prefer(next, other, model, deficit, judged);
            if (preferred != null || (pendingSince >= 0 && pendingDirection == PREFER && last != null
                    && last.captured() == next.captured)) return preferred;
            return relaxOrHold(next, alternative, model, deficit, reason, judged);
        }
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
        long confirm = timing.confirm(pendingSeverity);
        if (next.captured - pendingSince < confirm)
            return trace(next, deficit, "pending", "worse", "waiting", alternative, null);
        Material repair = repair(next, model, lightInk, target, judged);
        int step = Math.abs((repair.veil >>> 24) - (current.veil >>> 24));
        Material other = alternative.swap != current.swap ? alternative : opposite;
        boolean switchesInk = other.swap != current.swap;
        boolean otherLightInk = model.nativeLightInk != other.swap;
        float otherLuma = body(next, other, model, judged);
        boolean otherLegible = otherLightInk ? otherLuma <= model.cap : otherLuma >= model.lift;
        float repairedLuma = body(next, repair, model, judged);
        boolean needsMore = lightInk ? repairedLuma > target + DEAD_BAND : repairedLuma < target - DEAD_BAND;
        Material accepted = (step > SMALL_VEIL_STEP || needsMore) && switchesInk && otherLegible
                ? other : repair;
        float result = body(next, accepted, model, judged);
        boolean acceptedLightInk = model.nativeLightInk != accepted.swap;
        float remaining = acceptedLightInk ? result - model.cap : model.lift - result;
        if (deficit - remaining <= DEAD_BAND) {
            pendingSince = -1;
            return trace(next, deficit, "hold", "noGain", "cancelled", alternative, null);
        }
        return accept(next, deficit, accepted, remaining, "worse", model);
    }

    /**
     * {@link #preferInk}: the other ink when it is clearly better here. Returns the accepted material, or
     * null with {@link #last} set for this sample when a preference is pending (the caller then returns
     * null), or null with {@link #last} untouched when no preference applies.
     */
    private Material prefer(Sample next, Material other, Model model, float deficit, float judged) {
        if (!preferInk || (!revised && next.near(reference)) || other.swap == current.swap) {
            if (pendingSince >= 0 && pendingDirection == PREFER) pendingSince = -1;
            return null;
        }
        boolean otherLightInk = model.nativeLightInk != other.swap;
        float luma = body(next, other, model, judged);
        float otherMargin = otherLightInk ? model.cap - luma : luma - model.lift;
        float margin = -deficit;
        boolean better = margin < RELEVANT && otherMargin >= RELEVANT && otherMargin - margin >= PREFER_GAIN;
        if (!better) {
            if (pendingSince >= 0 && pendingDirection == PREFER) pendingSince = -1;
            return null;
        }
        if (pendingSince < 0 || pendingDirection != PREFER) {
            String was = pendingSince < 0 ? "start" : "restart";
            pendingSince = next.captured;
            pendingDirection = PREFER;
            trace(next, deficit, "pending", "prefer", was, other, null);
            return null;
        }
        if (next.captured - pendingSince < timing.persistentMs()) {
            trace(next, deficit, "pending", "prefer", "waiting", other, null);
            return null;
        }
        return accept(next, deficit, other, Math.max(0f, -otherMargin), "prefer", model);
    }

    /** No worsening: remove a correction the sample no longer needs, after RELAX_CONFIRM_MS. */
    private Material relaxOrHold(Sample next, Material alternative, Model model, float deficit, String reason, float judged) {
        boolean sameInk = alternative.swap == current.swap;
        int have = current.veil >>> 24, want = alternative.veil >>> 24;
        boolean sameColour = have == 0 || want == 0 || (current.veil & 0x00ffffff) == (alternative.veil & 0x00ffffff);
        boolean lighter = sameInk && sameColour && have - want > RELAX_VEIL_STEP;
        float altDeficit = Float.NaN;
        if (lighter) {
            boolean altLightInk = model.nativeLightInk != alternative.swap;
            float luma = body(next, alternative, model, judged);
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
        if (next.captured - pendingSince < timing.relaxMs())
            return trace(next, deficit, "pending", "relax", "waiting", alternative, null);
        return accept(next, deficit, alternative, Math.max(0f, altDeficit), "relax", model);
    }

    private Material accept(Sample next, float deficit, Material accepted, float remaining, String reason,
                            Model model) {
        String from = current.style() + "/" + Integer.toHexString(current.veil);
        long pendingMs = next.captured - pendingSince;
        long confirm = pendingConfirm();
        current = accepted;
        revised = true;
        reference = next;
        pendingSince = -1;
        baseline = Math.max(0f, remaining);
        if (reweigh) {
            // The accepted material is drawn with the weight an opening over this sample would take,
            // and its accepted deficit is measured with that weight (as start() does).
            bodyWeight = BodyLift.adaptiveWeight(next.mean, next.bright);
            baseline = Math.max(0f, drawnDeficit(next, accepted, model, bodyWeight));
            opticalBasis = next;
        }
        opticalSince = opticalOffSince = -1; opticalCandidate = null;
        last = new Trace(next.captured, next.mean, next.bright, next.mean, deficit, baseline, "accept", reason,
                "confirmed", pendingMs, confirm, from, accepted.style() + "/" + Integer.toHexString(accepted.veil));
        return accepted;
    }

    private Material trace(Sample next, float deficit, String decision, String reason, String confirm,
                           Material alternative, Material accepted) {
        long pendingMs = pendingSince < 0 ? -1 : next.captured - pendingSince;
        long confirmMs = pendingSince < 0 ? -1 : pendingConfirm();
        last = new Trace(next.captured, next.mean, next.bright, reference.mean, deficit, baseline, decision, reason,
                confirm, pendingMs, confirmMs, current.style() + "/" + Integer.toHexString(current.veil),
                alternative == null ? "none" : alternative.style() + "/" + Integer.toHexString(alternative.veil));
        return accepted;
    }

    private Material repair(Sample sample, Model model, boolean lightInk, float target, float weight) {
        // Existing source-over tint semantics. Keep hue where possible and add only enough
        // neutral attenuation to enter the configured legibility envelope.
        float max = Math.max(0f, Math.min(.75f, model.maxVeil));
        float previous = (current.veil >>> 24) / 255f;
        int upper = Math.round(255f * Math.max(0f, (max - previous) / Math.max(.001f, 1f - previous)));
        int low = 0, high = upper;
        while (low < high) {
            int mid = (low + high) >>> 1;
            Material test = neutral(mid, lightInk);
            float luma = body(sample, test, model, weight);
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

    /**
     * PR 235 R5: the opening's choice between the two inks, made on its own sample with the prediction,
     * margin and veil limits the revisions use. Device R5: direct openings over 0.4933/0.5473 (gen 23),
     * 0.5081/0.5649 (gen 27) and 0.4059/0.6400 (gen 15) kept the luma-classified white ink 0.008-0.023
     * past shadecap, while the same backdrop reached through a light history held dark ink with about
     * 0.11 of margin: {@link #initial(Sample, Material, Model)} only trimmed the veil of one proposal.
     *
     * <p>Both candidates are judged with the opening's weight (as {@link #start} draws it) and with
     * {@code swapGain}, the gain the swapped ink's body takes on this device: the panel dim is turned on
     * with the swapped palette, and refracting cards then continue it as 1 - srdim. Rules:
     * <ul>
     * <li>the proposal is legible (margin >= 0): it stays, unless {@link #PREFER_GAIN} applies exactly
     *   as a revision's preference does (margin below RELEVANT, the other at least RELEVANT and
     *   PREFER_GAIN more);</li>
     * <li>the proposal is short: the other ink if it has the larger margin and is legible; otherwise
     *   the proposal with the smallest neutral veil (within maxVeil) that a revision would repair it
     *   with, or, if that is still short, whichever of the two is less short.</li>
     * </ul>
     * No luma threshold is involved and nothing waits for a further sample.
     */
    public static Choice acquire(Sample sample, Material proposed, Material opposite, Model model, float swapGain) {
        Material p = initial(sample, proposed, model);
        if (sample == null || !sample.valid() || opposite == null) return new Choice(p, "single", Float.NaN, Float.NaN, Float.NaN);
        Material o = initial(sample, opposite, model);
        if (o.swap == p.swap) return new Choice(p, "sameInk", Float.NaN, Float.NaN, Float.NaN);
        float w = BodyLift.adaptiveWeight(sample.mean, sample.bright);
        float mp = margin(sample, p, model, w, swapGain), mo = margin(sample, o, model, w, swapGain);
        if (mp >= 0f) {
            boolean prefer = mp < RELEVANT && mo >= RELEVANT && mo - mp >= PREFER_GAIN;
            return new Choice(prefer ? o : p, prefer ? "prefer" : "proposal", mp, mo, w);
        }
        if (mo >= 0f) return new Choice(o, "other", mp, mo, w);
        Material repaired = veiled(sample, p, model, w, swapGain);
        float mr = margin(sample, repaired, model, w, swapGain);
        if (mr >= 0f || mr >= mo) return new Choice(repaired, repaired == p ? "proposal" : "veil", mp, mo, w);
        return new Choice(o, "lessShort", mp, mo, w);
    }

    /** The opening's choice and why (SHADE_ACQUIRE_CHOICE): margins are luma, NaN when not compared. */
    public record Choice(Material material, String reason, float proposalMargin, float otherMargin, float weight) {
        public String describe() {
            return String.format(java.util.Locale.ROOT, "choice=%s reason=%s marginProposal=%.4f marginOther=%.4f weight=%.3f",
                    material.style() + "/" + Integer.toHexString(material.veil), reason, proposalMargin, otherMargin, weight);
        }
    }

    /** Margin (luma, >= 0 legible) of a material on a sample, its swapped ink's body taking {@code swapGain}. */
    static float margin(Sample sample, Material material, Model model, float weight, float swapGain) {
        boolean lightInk = model.nativeLightInk != material.swap;
        // The opening: the panel is not dimmed yet; the swapped palette turns it on (bodyGain, dim off).
        float luma = predictedLuma(sample, material, model, weight) * bodyGain(material, false, swapGain);
        return lightInk ? model.cap - luma : luma - model.lift;
    }

    /** The smallest neutral veil over {@code m} (within maxVeil, as {@link #repair}) that makes it legible. */
    static Material veiled(Sample sample, Material m, Model model, float weight, float swapGain) {
        boolean lightInk = model.nativeLightInk != m.swap;
        float max = Math.max(0f, Math.min(.75f, model.maxVeil));
        float previous = (m.veil >>> 24) / 255f;
        int upper = Math.round(255f * Math.max(0f, (max - previous) / Math.max(.001f, 1f - previous)));
        int low = 0, high = upper;
        while (low < high) {
            int mid = (low + high) >>> 1;
            Material test = new Material(VeilMath.over((mid << 24) | (lightInk ? 0 : 0x00ffffff), m.veil), m.swap, m.light);
            if (margin(sample, test, model, weight, swapGain) >= 0f) high = mid;
            else low = mid + 1;
        }
        return low == 0 ? m : new Material(VeilMath.over((low << 24) | (lightInk ? 0 : 0x00ffffff), m.veil), m.swap, m.light);
    }

    static final float BRIGHT_EDGE_RAMP = .10f;
    /** How much of the edge's bright-backdrop treatment a card takes (0-1). */
    public static float brightEdge(float mean, float cap) {
        // Complete where the mean reaches the light-ink ceiling, whatever its spread: a uniform orange
        // (mean = p90 = .55) has no highlights and clipped the added line all the same.
        if (!Float.isFinite(mean)) return 0f;
        float t = clamp((mean - cap + BRIGHT_EDGE_RAMP) / BRIGHT_EDGE_RAMP);
        return t * t * (3f - 2f * t);
    }

    static float predictedLuma(Sample sample, Material material, Model model, float weight) {
        boolean lightInk = model.nativeLightInk != material.swap;
        float shoulder = lightInk ? BodyLift.effectiveLuma(sample.mean, sample.bright) - sample.mean : 0f;
        float[] rgb = {clamp(sample.r + shoulder), clamp(sample.g + shoulder), clamp(sample.b + shoulder)};
        float[] body = new float[3], illumination = new float[3];
        int blurTint = !model.veilDrawn ? model.nativeTint
                : material.swap ? material.veil : VeilMath.over(material.veil, model.nativeTint);
        int[] layers = {blurTint, model.fill};
        BodyLift.body(rgb, layers, body);
        BodyLift.delta(body, model.bodyLift(sample.r, sample.g, sample.b) * weight, lightInk, model.cap, illumination);
        BodyLift.limitHighlights(illumination, sample.bright);
        Legibility l = sample.legibility;
        if (l != null) {
            // R5i: the card's Body brightness is one light for the whole card, taken from the whole
            // viewport (the basis the cards draw it from); the glass under the text is local.
            float[] local = lightInk ? new float[]{l.lightR, l.lightG, l.lightB} : new float[]{l.darkR, l.darkG, l.darkB};
            BodyLift.body(local, layers, body);
        }
        float luma = BodyLift.luma(clamp(body[0] + illumination[0]), clamp(body[1] + illumination[1]),
                clamp(body[2] + illumination[2]));
        return hdrDimmed(luma, model.displayDim);
    }

    /**
     * PR239 WP3: the identity body (luma code) over a grey backdrop code {@code code}: the native tint
     * and fill and the Body brightness of the native ink (as {@link #predictedLuma} composes the native
     * material, veil 0), whatever text polarity is drawn on it. sRGB-space blending, as the GPU.
     */
    public static float identityBody(float code, Model model, float weight) {
        float c = clamp(code);
        float[] rgb = {c, c, c}, body = new float[3], illumination = new float[3];
        BodyLift.body(rgb, new int[]{model.nativeTint, model.fill}, body);
        if (weight > 0f) BodyLift.delta(body, model.bodyLift(c, c, c) * weight, model.nativeLightInk, model.cap, illumination);
        return BodyLift.luma(clamp(body[0] + illumination[0]), clamp(body[1] + illumination[1]), clamp(body[2] + illumination[2]));
    }

    /**
     * Shade contrast after #239: the identity body over a backdrop COLOUR (encoded sRGB per channel),
     * composed per channel as the GPU composes it (tint and fill over the blur, then the Body brightness
     * term at {@code weight}), returned as the body's relative luminance encoded as an sRGB code, the
     * domain {@link ShadeInkPolicy#contrast} reads. For a grey it equals {@link #identityBody}'s luma.
     */
    public static float identityBodyLuminance(float r, float g, float b, Model model, float weight) {
        float[] rgb = {clamp(r), clamp(g), clamp(b)}, body = new float[3], illumination = new float[3];
        BodyLift.body(rgb, new int[]{model.nativeTint, model.fill}, body);
        if (weight > 0f) BodyLift.delta(body, model.bodyLift(rgb[0], rgb[1], rgb[2]) * weight, model.nativeLightInk, model.cap, illumination);
        float y = ToneGrid.luminance(clamp(body[0] + illumination[0]), clamp(body[1] + illumination[1]), clamp(body[2] + illumination[2]));
        return RegionalTone.linearToSrgb(y);
    }

    /**
     * PR239 WP3: only the optical tracking of a fresh sample (Body brightness weight and basis), for the
     * ink-only route where {@link #offer} no longer decides any material. Returns whether it changed.
     */
    public boolean observe(Sample next) {
        if (reference == null || next == null || !next.valid() || next.captured <= seen) return false;
        seen = next.captured;
        return track(next);
    }

    /** {@link #predictedLuma}, for the surfaces that compose the card body themselves (media, region trace). */
    public static float bodyLuma(Sample sample, Material material, Model model, float weight) {
        return predictedLuma(sample, material, model, weight);
    }

    /**
     * R5i: the margin (luma, >= 0 legible) of {@code material} on {@code sample} with the panel dim
     * {@code dimOn} (a card of an opening whose palette turned the dim on keeps it, whatever its own ink).
     */
    public static float marginUnder(Sample sample, Material material, Model model, float weight, boolean dimOn, float gain) {
        boolean lightInk = model.nativeLightInk != material.swap;
        float luma = predictedLuma(sample, material, model, weight) * bodyGain(material, dimOn, gain);
        return lightInk ? model.cap - luma : luma - model.lift;
    }

    /** A body luma as seen beside HDR content: dimmed by {@code dim} in linear light (gamma 2.2). */
    static float hdrDimmed(float luma, float dim) {
        if (!(dim > 0f) || dim >= 1f) return luma;
        return (float) Math.pow(Math.pow(clamp(luma), 2.2) * dim, 1 / 2.2);
    }

    /** The model's displayDim for a display HDR/SDR ratio: 1 below HDR_MIN_RATIO (no HDR shown). */
    public static float displayDim(float hdrSdrRatio) {
        return Float.isFinite(hdrSdrRatio) && hdrSdrRatio > HDR_MIN_RATIO ? 1f / hdrSdrRatio : 1f;
    }
    /** Below this ratio the display is taken as showing no HDR (rounding of an SDR-only screen). */
    static final float HDR_MIN_RATIO = 1.05f;

    private static boolean unit(float v) { return Float.isFinite(v) && v >= 0f && v <= 1f; }
    private static boolean close(float a, float b) { return Math.abs(a - b) <= DEAD_BAND + 1e-6f; }
    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
