package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * PR240 R5 C: the value one shade glass draws when the unit it draws for changes (a collapsed group's
 * child, which inherited the group's correction, becomes its own unit on expansion; a child collapses
 * back into its group). R4 switched the key and drew the new key's plan at once: an undecided new key
 * read as identity, so a card lit x9.85 as a group went to x1 and ramped back to the same x9.85 once
 * its own plan landed (trace gen21: 1264 -> 1375 ms), and a card whose plan differed restarted from
 * slot 0 (gen23).
 *
 * <p>Here the glass keeps the value it last drew (the inherited effective value, never a speculative
 * one: only what was really drawn) until the new key's plan is decided, bounded by {@link #HOLD_MS};
 * then it moves from that value to the plan over {@link ShadeInkState#LATE_MS} on the frame clock.
 * The same target (same slot and direction) is taken at once: no reset, no ramp. A plan of identity
 * releases the held value; so does the bound, so a wrong value never persists. A glass that drew
 * identity has nothing to hold. One instance per glass; the plan stays in {@link ShadeInkState}.
 */
public final class ShadeInkHandoff {
    /** The longest a held value waits for the new unit's plan (then it eases to the plan, identity). */
    public static final long HOLD_MS = 1500;

    private long key;
    private float shown = 1f;
    private float from = 1f;
    private long holdStart = -1, since = -1;
    private boolean holding;
    private String note = "-";

    /**
     * The value to draw at {@code now}. {@code key}: the unit this glass draws for; {@code decided}:
     * whether that unit's plan is decided; {@code target}: its committed target; {@code planned}: the
     * plan's own value now ({@link ShadeInkState#gain}, which eases its own changes).
     */
    public float draw(long key, boolean decided, float target, float planned, long now) {
        if (key != this.key) {
            boolean had = this.key != 0;
            this.key = key;
            since = -1;
            if (had && shown != 1f) {
                from = shown; holding = true; holdStart = now; note = "held";
            } else { holding = false; note = had ? "switched" : "first"; }
        }
        if (holding) {
            if (!decided && now - holdStart < HOLD_MS) { shown = from; return shown; }
            holding = false;
            if (same(from, target)) { note = "sameTarget"; shown = planned; return shown; }
            note = decided ? (target == 1f ? "released" : "transferred") : "holdExpired";
            since = now;
        }
        if (since >= 0) {
            float goal = decided ? target : 1f;
            double f = Math.min(1.0, (now - since) / (double) ShadeInkState.LATE_MS);
            if (f >= 1.0) since = -1;
            else { shown = interp(from, goal, f); return shown; }
        }
        shown = planned;
        return shown;
    }

    /** The glass stopped drawing a correction (closed, unmounted, recycled, ineligible): nothing is held. */
    public void reset() {
        key = 0; shown = 1f; from = 1f; holding = false; since = -1; holdStart = -1; note = "-";
    }

    public long key() { return key; }

    public float shown() { return shown; }

    /** Whether the glass still holds or eases a value (the caller schedules another frame). */
    public boolean busy() { return holding || since >= 0; }

    /** Whether the glass is moving from a held value to the plan (a frame-by-frame change). */
    public boolean easing() { return since >= 0; }

    /** The last handoff: first, switched (nothing held), held, sameTarget, transferred, released, holdExpired. */
    public String note() { return note; }

    /** Same slot and direction (an exposure), or equal (a tm:2 gain / identity). */
    static boolean same(float a, float b) {
        if (a == b) return true;
        if (RegionalTone.isExpo(a) && RegionalTone.isExpo(b))
            return RegionalTone.isDim(a) == RegionalTone.isDim(b) && RegionalTone.expoSlot(a) == RegionalTone.expoSlot(b);
        return false;
    }

    /** Log-magnitude interpolation; an exposure stays negative, |g| = 1 is identity. */
    static float interp(float a, float b, double f) {
        boolean expo = RegionalTone.isExpo(a) || RegionalTone.isExpo(b);
        double la = Math.log(Math.abs(a)), lb = Math.log(Math.abs(b));
        float v = (float) Math.exp(la + (lb - la) * f);
        return Math.abs(v - 1f) < 1e-4f ? 1f : expo ? -v : v;
    }
}
