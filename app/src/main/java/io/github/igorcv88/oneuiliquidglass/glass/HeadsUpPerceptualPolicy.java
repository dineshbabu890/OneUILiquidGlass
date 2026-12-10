package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Calibration round, stage 2: the heads-up's contrast revisions on the shade's perceptual rules
 * (debug.oulg.hupolicy, default off). Pure; one instance per heads-up row, reset on each arrival.
 *
 * <p>Before it, a heads-up that already had its look changed side through {@link ToneGate}: a
 * reading of the other class (stylelo/stylehi) confirmed by a second one 100 ms later, and a
 * reading far from the classifiers' midpoint (|luma - 0.55| >= 0.2) at once, from one sample. A
 * single bright frame of a scrolling feed was therefore enough to swap the ink, and a mid-tone drift
 * across the hysteresis swapped it although the ink in use was still legible.</p>
 *
 * <p>Here the look the heads-up arrived with stays until the ink in use is predicted illegible on
 * {@link ShadePerceptualPolicy}'s model (dead band, RELEVANT against the deficit it was accepted
 * with, confirmation shorter as the deficit grows, cancelled by a contrary sample, a correction
 * removed once unneeded), on {@link #TIMING}: a heads-up shows for a few seconds, so the shade's
 * 900 ms persistent confirmation would often outlast it.</p>
 *
 * <p>Geometry is kept apart from contrast. While the heads-up enters (fades in, slides), the
 * existing acquisition decides its first look ({@link #acquired}); the policy starts only from the
 * first sample taken while it is still and opaque, with the acquisition's sample as its reference,
 * so a look acquired mid-slide that is wrong for the settled backdrop is still repaired. A sample
 * taken while the heads-up moves (a drag, a re-layout) decides nothing and drops a pending change:
 * its region is not the one the pending samples described.</p>
 */
public final class HeadsUpPerceptualPolicy {
    /**
     * Persistent worsening 450 ms, extreme 150 ms (three samples at the active 50 ms cadence, so one
     * transient frame never confirms), relax 900 ms, sampling 50 ms while pending and the existing
     * 250 ms idle cadence otherwise.
     */
    public static final ShadePerceptualPolicy.Timing TIMING =
            new ShadePerceptualPolicy.Timing(450, 150, 900, 50, 250);

    private final ShadePerceptualPolicy policy = new ShadePerceptualPolicy(TIMING);
    private ShadePerceptualPolicy.Sample acquiredSample;
    private Material acquiredMaterial;
    private boolean started;
    private String lastHold;

    public HeadsUpPerceptualPolicy() { policy.reweighOnRevision(false); }

    /** A new arrival: the next look is acquired afresh. */
    public void reset() {
        acquiredSample = null;
        acquiredMaterial = null;
        started = false;
        lastHold = null;
    }

    /**
     * The look the acquisition applied and the sample it was chosen with (first sample, or a gate
     * commit while entering). Ignored once the policy has started: revisions are its own.
     */
    public void acquired(ShadePerceptualPolicy.Sample sample, Material material) {
        if (started || sample == null || material == null || !sample.valid()) return;
        acquiredSample = sample;
        acquiredMaterial = material;
    }

    /** Whether the policy owns this arrival's revisions (a still sample has been offered). */
    public boolean started() { return started; }

    /** Whether an acquisition exists for the policy to start from. */
    public boolean acquired() { return acquiredSample != null; }

    public boolean pending() { return started && policy.pending(); }

    public long nextSampleMs() { return started ? policy.nextSampleMs() : TIMING.idleSampleMs(); }

    /**
     * One sample. {@code settled}: the heads-up was opaque and had not moved since the previous
     * sample. Returns a new material only after a confirmed change.
     */
    public Material offer(ShadePerceptualPolicy.Sample sample, boolean settled, Material alternative,
                          Material opposite, ShadePerceptualPolicy.Model model) {
        lastHold = null;
        if (acquiredSample == null || sample == null || model == null || alternative == null) {
            lastHold = "notAcquired";
            return null;
        }
        if (!settled) {
            lastHold = started && policy.cancelPending() ? "motion-cancelled" : "motion";
            return null;
        }
        if (!started) {
            policy.start(acquiredSample, acquiredMaterial, model);
            started = true;
        }
        return policy.offer(sample, alternative, opposite == null ? alternative : opposite, model);
    }

    /** The last offer's trace: "hold reason=motion…" for a geometric sample, else the policy's. */
    public String describe() {
        if (lastHold != null) return "decision=hold reason=" + lastHold;
        ShadePerceptualPolicy.Trace t = policy.lastTrace();
        return t == null ? "decision=none" : t.describe();
    }

    /** The policy's baseline deficit (luma), for the trace and tests. */
    public float baseline() { return policy.baseline(); }
}
