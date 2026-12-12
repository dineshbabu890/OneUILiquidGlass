package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * What a refracting unlocked-shade card must match of the shade panel around it (stage A2): how far the
 * panel's own blur has come, and whether the module dims it.
 *
 * <p>A card that does not refract has no blur region of its own (semradius 0): the panel's blur and dim
 * show through it, so it always matches the panel. A refracting card replaces that with its own region
 * (shaderefractradius) and the compositor's disc, an approximation of the panel's full radius
 * (panelblurcap). While the panel's blur ramps (about 80 ms opening 1 to 40 px, the whole collapse 40 to
 * 0) the two differ, and the cards stood out sharp-against-blurred or blurred-against-sharp. The card is
 * therefore admitted only once the panel's blur is settled; before that its fallback is the panel itself,
 * which is equivalent filtering by construction.
 *
 * <p>The dim: the panel's applied colour is 0x14000000 (paneldim 0.08) only while the module dims it
 * (luminance-gated, PANEL_DIM), 0 otherwise. The refracting card's body takes 1 - srdim only in the
 * first case (profile 2's strength channel, optics 27), never on panels that are not dimmed.
 *
 * <p>Optics 28 (native path, debug.oulg.sf.srfilter 0): a refracting card's region takes the panel's own
 * settled radius ({@link #regionRadius}). Panel and cards are blur regions of the same layer
 * (VRI-NotificationShade, A2's dumpsys), so with equal radii RenderEngine can draw both from one blurred
 * image, and the card at zero displacement is the panel's pixel.
 *
 * <p>Pure state with an injected clock; HeadsUpHooks feeds it from every blur SystemUI sets on the
 * shade window and polls it once the radius stops moving.
 */
public final class ShadePanelState {
    /** Share of the full radius from which the panel's blur counts as settled. */
    public static final float SETTLED_SHARE = 0.9f;
    /** A radius unchanged this long counts as settled even below the share (a firmware under the cap). */
    public static final long STABLE_MS = 120;

    /** The one shade panel of SystemUI's process. */
    public static final ShadePanelState SHADE = new ShadePanelState();

    private int applied = -1, cap = -1, settledRadius = -1;
    /**
     * Round R4: the radius the panel was last settled at while its blur now falls (a close, a pull up, a
     * reversal before it settles again); -1 when the panel is settled, never settled, or reached 0.
     */
    private int departFrom = -1;
    private long changedAt;
    private boolean expanded, dimmed, settled;
    private float dimAlpha;
    /** Bumped whenever settled or dimmed changes: a bridge compares it with the one it last built for. */
    private volatile int generation;

    /**
     * One panel blur as applied. appliedRadius: the radius sent (after panelblurcap); cap: panelblurcap
     * (-1 follows the firmware); dimAlpha: the module's dim in the applied colour (0 when not dimmed);
     * expanded: whether the shade is the expanded unlocked shade. Returns whether settled or dimmed changed.
     */
    public synchronized boolean update(int appliedRadius, int cap, float dimAlpha, boolean expanded, long now) {
        if (appliedRadius != applied) { applied = appliedRadius; changedAt = now; }
        this.cap = cap;
        this.expanded = expanded;
        this.dimAlpha = dimAlpha > 0f ? dimAlpha : 0f;
        return refresh(now);
    }

    /** Re-evaluates the settle at a later time (the radius stopped moving). Returns whether anything changed. */
    public synchronized boolean poll(long now) { return refresh(now); }

    /** The shade closed: nothing to match until the next panel blur. */
    public synchronized boolean reset() {
        applied = -1; changedAt = 0; expanded = false; dimAlpha = 0f; settledRadius = -1;
        boolean changed = settled || dimmed || departFrom > 0;
        departFrom = -1;
        settled = false; dimmed = false;
        if (changed) generation++;
        return changed;
    }

    private boolean refresh(long now) {
        boolean s = expanded && settled(applied, cap, now - changedAt);
        boolean d = expanded && dimAlpha > 0f;
        // Optics 28: a card on the native path takes the panel's own radius (regionRadius), so a settled
        // panel whose radius still moves (0.9 cap up to the cap) rebuilds the cards that follow it.
        int r = s ? applied : -1;
        // R4: a settled panel that unsettles with blur left departs from its settled radius; the departure
        // ends at 0 or when the panel settles again. Its start and end rebuild the cards like a settle.
        int from = s || applied <= 0 ? -1 : settled ? settledRadius : departFrom;
        boolean changed = s != settled || d != dimmed || r != settledRadius || (from > 0) != (departFrom > 0);
        settled = s; dimmed = d; settledRadius = r; departFrom = from;
        if (changed) generation++;
        return changed;
    }

    /**
     * Whether a panel blur of radius applied counts as settled: some blur, and either at least
     * SETTLED_SHARE of the cap or unchanged for STABLE_MS (the firmware's own radius below the cap).
     */
    static boolean settled(int applied, int cap, long unchangedMs) {
        if (applied <= 0) return false;
        if (cap > 0 && applied >= SETTLED_SHARE * cap) return true;
        return unchangedMs >= STABLE_MS;
    }

    public synchronized boolean settled() { return settled; }
    public synchronized boolean dimmed() { return dimmed; }
    public synchronized float dimAlpha() { return dimmed ? dimAlpha : 0f; }
    public synchronized int appliedRadius() { return applied; }
    public synchronized int cap() { return cap; }
    /** The panel's radius while settled (the one a native-path card must equal to share its blur), else -1. */
    public synchronized int regionRadius() { return settled ? settledRadius : -1; }
    /** R4: whether the panel's blur is falling from a settled radius (see {@link #departure()}). */
    public synchronized boolean departing() { return departFrom > 0; }
    /**
     * R4: how much of the settled panel blur is left while it departs: applied / the radius it was
     * settled at, in [0, 1]; 1 while settled, 0 with no blur or no departure from a settle. A refracting
     * card that was admitted keeps its region through the departure at this share of its alpha, so its
     * contribution falls with the panel's own blur instead of leaving in one frame.
     */
    public synchronized float departure() {
        if (settled) return 1f;
        if (departFrom <= 0 || applied <= 0) return 0f;
        return Math.min(1f, applied / (float) departFrom);
    }
    /** Whether a poll may still change the settle: blur on and not yet settled. */
    public synchronized boolean pending() { return expanded && !settled && applied > 0; }
    public int generation() { return generation; }

    /** For the route log. */
    public synchronized String describe() {
        return "panelRadius=" + applied + " panelCap=" + cap + " panelSettled=" + settled + " panelDim=" + (dimmed ? dimAlpha : 0f)
                + " departFrom=" + departFrom;
    }
}
