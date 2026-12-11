package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Easing of Body brightness's measured inputs (backdrop colour, effective lift, the band's p90).
 * The layers drawn over the blur are not eased here: GlassDrawable reads them every draw.
 *
 * <ul>
 *   <li>preparation: a card not drawn in the last 100 ms takes a change at once;</li>
 *   <li>first appearance: the first measured value of an opening is taken at once while the
 *       opening runs (the card's native fade carries it); after it, it rises from no lift over
 *       LATER_MS (a capture that lands late on a settled surface);</li>
 *   <li>a measurement replaced during the opening eases over OPENING_MS, on a settled surface
 *       (video, scrolling, a new resample) over LATER_MS.</li>
 * </ul>
 * Pure (no Android); the owner passes the time.
 */
public final class BodyRamp {
    public static final float OPENING_MS = 120f, LATER_MS = 360f;
    private static final int R = 0, G = 1, B = 2, LIFT = 3, BRIGHT = 4;
    private final float[] from = new float[5], to = new float[5], next = new float[5];
    private boolean known;
    private long at, setAt;
    private float ms;

    /**
     * New inputs. Returns the ramp's duration in ms (0: at once), or -1 when nothing changed.
     * {@code backdrop} is copied.
     */
    public float set(boolean isKnown, float[] backdrop, float lift, float bright, boolean visible, boolean opening, long now) {
        if (!isKnown) {
            if (!known) return -1f;
            known = false; ms = 0f; at = setAt = now;
            return 0f;
        }
        next[R] = backdrop[0]; next[G] = backdrop[1]; next[B] = backdrop[2]; next[LIFT] = lift; next[BRIGHT] = bright;
        if (known && same(next, to)) return -1f;
        boolean first = !known;
        float dur = !visible ? 0f : first ? (opening ? 0f : LATER_MS) : (opening ? OPENING_MS : LATER_MS);
        if (dur <= 0f) System.arraycopy(next, 0, from, 0, 5);
        else if (first) { System.arraycopy(next, 0, from, 0, 5); from[LIFT] = 0f; }
        else for (int i = 0; i < 5; i++) from[i] = value(i, now);
        // A p90 that appears or disappears is not eased (NaN has no midpoint).
        if (Float.isNaN(from[BRIGHT]) != Float.isNaN(next[BRIGHT])) from[BRIGHT] = next[BRIGHT];
        System.arraycopy(next, 0, to, 0, 5);
        known = true; ms = dur; at = setAt = now;
        return dur;
    }

    private static boolean same(float[] a, float[] b) {
        for (int i = 0; i < 5; i++) if (Float.compare(a[i], b[i]) != 0) return false;
        return true;
    }

    private float progress(long now) {
        if (ms <= 0f) return 1f;
        float t = (now - at) / ms;
        return t <= 0f ? 0f : t >= 1f ? 1f : t;
    }

    private float value(int i, long now) {
        float p = progress(now);
        return p >= 1f ? to[i] : from[i] + (to[i] - from[i]) * p;
    }

    /**
     * Round R2: why the owner's card is not on screen (null: it is). The drawable used to infer
     * visibility from its last draw (within 100 ms): a settled card in the open shade is not redrawn
     * while nothing about it changes, so every revision after the opening took effect at once (gen
     * 92: 96 BODY_LIFT prepare/0, no later-ease). The owner knows its view's real state.
     */
    public static String hiddenReason(boolean hasView, boolean attached, boolean windowVisible, boolean shown,
                                      float effectiveAlpha, boolean onScreen) {
        if (!hasView) return "noView";
        if (!attached) return "detached";
        if (!windowVisible) return "window";
        if (!shown) return "notShown";
        if (!(effectiveAlpha > .01f)) return "alpha";
        if (!onScreen) return "clipped";
        return null;
    }
    /** The ramp's visibility: the owner's when it reports one, else the drawable's last draw within 100 ms. */
    public static boolean visible(Boolean owner, long drawnAt, long now) {
        return owner != null ? owner : drawnAt != 0 && now - drawnAt < 100;
    }

    public boolean known() { return known; }
    /**
     * Whether new inputs count as known: a measured backdrop with some lift, or with none once the ramp
     * already holds a lift (stage A2). A lift that falls to 0 on a measured card then eases down over
     * OPENING_MS / LATER_MS like any other change, instead of disappearing in one frame; an unmeasured
     * card (native) still drops at once.
     */
    public static boolean known(boolean measured, float lift, boolean rampKnown) {
        return measured && Float.isFinite(lift) && (lift > 0f || rampKnown);
    }
    /** Whether the inputs are still moving: the owner must draw again. */
    public boolean easing(long now) { return known && progress(now) < 1f; }
    public float lift(long now) { return known ? value(LIFT, now) : 0f; }
    public float bright(long now) { return value(BRIGHT, now); }
    public void backdrop(long now, float[] out) { out[0] = value(R, now); out[1] = value(G, now); out[2] = value(B, now); }
    /** Uptime of the last change. */
    public long setAt() { return setAt; }
}
