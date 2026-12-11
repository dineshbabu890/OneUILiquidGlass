package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * PR239 WP3: the temporal state of {@link ShadeInkPolicy} for one Shade opening (one generation).
 * Pure; every time is passed in (capture timestamps for decisions, frame uptime for smoothing).
 *
 * <ul>
 *   <li>The opening's polarity is decided at once ({@link #acquire}), never with a correction:
 *       admission evidence is projected, not measured.</li>
 *   <li>A change of polarity inside the session must be wanted by consistent samples for
 *       {@link #SWITCH_MS} of capture time; a contrary sample restarts it.</li>
 *   <li>A per-card correction enters only after {@link #ENTER_MS} of consistent, reliable demand and is
 *       released after {@link #EXIT_MS} without it; unreliable (missing, stale, secure) evidence
 *       releases it and never creates one.</li>
 *   <li>The applied gain moves towards its target by elapsed real time (time constant
 *       {@link #TAU_MS}, in log space), never by callback count.</li>
 *   <li>Nothing survives the generation: {@link #acquire} and {@link #reset} clear every card; a
 *       card missing from an offer is forgotten (no leak into a recycled row).</li>
 * </ul>
 */
public final class ShadeInkState {
    public static final long SWITCH_MS = 600, ENTER_MS = 300, EXIT_MS = 250, TAU_MS = 160;
    /** |ln g| below which the applied gain snaps onto its target. */
    static final float SNAP = .004f;
    /** Secondary opacity changes smaller than this are not applied (no churn). */
    static final float ALPHA_DEADBAND = .02f;

    private static final class Corr {
        float target = 1f;      // the active target (after enter/exit hysteresis)
        float wanted = 1f;      // the last decision's gain
        long wantedSince = -1;  // capture time demand began
        long idleSince = -1;    // capture time demand stopped
        float applied = 1f;     // smoothed
        long appliedAt = -1;    // uptime of the last smoothing step
    }

    private int generation = -1;
    private Boolean ink;
    private float secondaryAlpha = Float.NaN;
    private long pendingSince = -1;
    private boolean pendingLight;
    private long lastCaptured = -1;
    private ShadeInkPolicy.Decision last;
    private String note = "none";
    private final Map<Long, Corr> cards = new HashMap<>();

    public int generation() { return generation; }
    public Boolean lightInk() { return ink; }
    public float secondaryAlpha() { return secondaryAlpha; }
    public ShadeInkPolicy.Decision last() { return last; }
    /** One word on the last step (trace). */
    public String note() { return note; }
    public boolean switchPending() { return pendingSince >= 0; }

    public void reset() {
        generation = -1; ink = null; secondaryAlpha = Float.NaN; pendingSince = -1; lastCaptured = -1;
        last = null; note = "reset"; cards.clear();
    }

    /** The opening's decision: polarity and secondary opacity at once, identity material only. */
    public ShadeInkPolicy.Decision acquire(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light,
                                           ShadeInkPolicy.Ink dark, boolean nativeLight, long captured) {
        reset();
        generation = gen;
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(evidence, light, dark, null, nativeLight, false);
        ink = d.lightInk();
        secondaryAlpha = d.secondaryAlpha();
        lastCaptured = captured;
        last = d;
        note = "acquire:" + d.reason();
        return d;
    }

    /**
     * A later sample of the same opening. {@code reliable}: fresh, non-secure evidence for this
     * geometry; {@code allowCorrection}: the transport can carry an exceptional gain. Returns true
     * when the polarity changed (the caller re-applies the material); corrections and the secondary
     * opacity are read through {@link #gain} and {@link #secondaryAlpha}.
     */
    public boolean offer(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light, ShadeInkPolicy.Ink dark,
                         boolean nativeLight, long captured, boolean reliable, boolean allowCorrection) {
        if (gen != generation || ink == null) { note = "hold:notStarted"; return false; }
        if (captured < lastCaptured) { note = "hold:stale"; return false; }
        lastCaptured = captured;
        if (!reliable || evidence == null || evidence.isEmpty()) {
            pendingSince = -1;
            for (Corr c : cards.values()) release(c, captured, true);
            note = "hold:unreliable";
            return false;
        }
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(evidence, light, dark, ink, nativeLight, allowCorrection);
        last = d;
        boolean changed = false;
        if (d.lightInk() != ink) {
            if (pendingSince < 0 || pendingLight != d.lightInk()) {
                pendingSince = captured; pendingLight = d.lightInk();
                note = "switch:pending";
            } else if (captured - pendingSince >= SWITCH_MS) {
                ink = d.lightInk();
                pendingSince = -1;
                cards.clear();
                changed = true;
                note = "switch:" + d.reason();
            } else note = "switch:waiting";
        } else {
            if (pendingSince >= 0) note = "switch:cancelled"; else note = "steady:" + d.reason();
            pendingSince = -1;
        }
        // The polarity in use (until a switch is confirmed) owns corrections and the secondary opacity.
        ShadeInkPolicy.Candidate own = ink ? d.light() : d.dark();
        if (!Float.isFinite(secondaryAlpha) || Math.abs(own.secondaryAlpha() - secondaryAlpha) >= ALPHA_DEADBAND)
            secondaryAlpha = own.secondaryAlpha();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (ShadeInkPolicy.CardResult r : own.cards()) {
            seen.add(r.key());
            Corr c = cards.get(r.key());
            if (c == null) { c = new Corr(); cards.put(r.key(), c); }
            if (r.corrected() && !changed) want(c, r.gain(), captured);
            else release(c, captured, false);
        }
        for (Iterator<Map.Entry<Long, Corr>> it = cards.entrySet().iterator(); it.hasNext(); )
            if (!seen.contains(it.next().getKey())) it.remove();
        return changed;
    }

    private static void want(Corr c, float gain, long captured) {
        c.idleSince = -1;
        // A demand in the other direction restarts the wait (never a lift right after a darkening).
        if (c.wantedSince < 0 || (c.wanted - 1f) * (gain - 1f) <= 0f) c.wantedSince = captured;
        c.wanted = gain;
        if (captured - c.wantedSince >= ENTER_MS) retarget(c, gain);
        else if (c.target != 1f && (c.target - 1f) * (gain - 1f) > 0f) retarget(c, gain);
    }

    private static void release(Corr c, long captured, boolean now) {
        c.wantedSince = -1; c.wanted = 1f;
        if (c.target == 1f) { c.idleSince = -1; return; }
        if (c.idleSince < 0) c.idleSince = captured;
        if (now || captured - c.idleSince >= EXIT_MS) { retarget(c, 1f); c.idleSince = -1; }
    }

    /** A new target: the easing starts at the next frame, from what is drawn now. */
    private static void retarget(Corr c, float target) {
        if (c.target == target) return;
        c.target = target;
        c.appliedAt = -1;
    }

    /** The active target of {@code key} (1: identity). */
    public float target(long key) {
        Corr c = cards.get(key);
        return c == null ? 1f : c.target;
    }

    /**
     * The gain to draw {@code key} with at frame time {@code uptime}: eased towards the target
     * by elapsed time. Exactly 1 for an unknown card or once released.
     */
    public float gain(long key, long uptime) {
        Corr c = cards.get(key);
        if (c == null) return 1f;
        if (c.applied == c.target) return c.applied;
        if (c.appliedAt < 0 || uptime <= c.appliedAt) { if (c.appliedAt < 0) c.appliedAt = uptime; return c.applied; }
        long dt = uptime - c.appliedAt;
        c.appliedAt = uptime;
        double from = Math.log(c.applied), to = Math.log(c.target);
        double k = Math.exp(-dt / (double) TAU_MS);
        double next = to + (from - to) * k;
        c.applied = Math.abs(next - to) < SNAP ? c.target : (float) Math.exp(next);
        return c.applied;
    }

    /** Whether {@code key}'s applied gain is still moving (the caller schedules another frame). */
    public boolean easing(long key) {
        Corr c = cards.get(key);
        return c != null && c.applied != c.target;
    }

    /** A row detached, recycled or left the shade: nothing of it survives. */
    public void forget(long key) { cards.remove(key); }
}
