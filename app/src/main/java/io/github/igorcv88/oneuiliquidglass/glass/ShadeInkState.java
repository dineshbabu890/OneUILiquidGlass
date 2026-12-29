package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.List;

/** Global foreground polarity and hysteresis for a single Shade opening. */
public final class ShadeInkState {
    /** Exceptional revision: distinct confirming captures and the capture-time span they must cover. */
    public static final int REVISION_CONFIRM = 3;
    public static final long REVISION_SPAN_MS = 500;
    private int generation = -1;
    private Boolean ink;
    private float secondaryAlpha = Float.NaN;
    private ShadeBackdropBaseline baseline;
    private String planReason = "none";
    private boolean lateAvailable;
    private int revisions;
    private long pendingSince = -1;
    private int pendingCount;
    private boolean pendingLight;
    private long lastCaptured = -1;
    private ShadeInkPolicy.Decision last;
    private ShadeBackdropBaseline.Delta lastDelta;
    private String note = "none";
    /**
     * PR240 R3, positive endorsement from the opening's own measured evidence (the stack still, its
     * real text places): the other ink only when robustly admitted, the native ink only when the
     * other is not even holdable; the last such capture wins. Null: nothing endorsed.
     */
    private Boolean endorsed;
    private boolean nativeLight = true;
    private String fresh = "none", holdNote = "none";
    private long endorsedAt = -1;

    private boolean dimmable, planDimmable;

    /** Whether the panel's dim can make a light text read (ShadeNeedDim); set before each acquire/offer. */
    public void dimmable(boolean v) { dimmable = v; }

    public int generation() { return generation; }
    public Boolean lightInk() { return ink; }
    public float secondaryAlpha() { return secondaryAlpha; }
    public ShadeInkPolicy.Decision last() { return last; }
    public ShadeBackdropBaseline baseline() { return baseline; }
    public ShadeBackdropBaseline.Delta lastDelta() { return lastDelta; }
    public String planReason() { return planReason; }
    public int revisions() { return revisions; }
    public String note() { return note; }
    public boolean switchPending() { return pendingSince >= 0; }
    /** Whether the plan of {@code gen} exists (an opening acquires once; callers never re-acquire it). */
    public boolean planned(int gen) { return generation == gen && ink != null; }

    public void reset() {
        generation = -1; ink = null; secondaryAlpha = Float.NaN; baseline = null; planReason = "none";
        lateAvailable = false; revisions = 0; lastCaptured = -1; last = null; lastDelta = null;
        clearPending(); note = "reset"; endorsed = null; endorsedAt = -1;
        fresh = "none"; holdNote = "none";
    }

    /** The endorsed ink (null: no measured, reliable capture this opening). */
    public Boolean endorsed() { return endorsed; }
    /** Capture time of the endorsing capture (-1: none). */
    public long endorsedAt() { return endorsedAt; }

    private void clearPending() { pendingSince = -1; pendingCount = 0; }

    /** The opening's plan without a scene or memory (the other ink is never admitted without a scene). */
    public ShadeInkPolicy.Decision acquire(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light,
                                           ShadeInkPolicy.Ink dark, boolean nativeLight, long captured,
                                           ShadeBackdropBaseline baseline) {
        return acquire(gen, evidence, light, dark, nativeLight, null, null, captured, baseline);
    }

    /**
     * PR240 R3: the opening's plan. The fresh decision is always made on this opening's evidence and
     * {@code scene} from the native ink ({@link ShadeInkPolicy#decide}); {@code held} (ShadeInkMemory
     * over an equivalent scene, null: none) can only KEEP the other ink when the fresh decision is
     * native and the other ink is still {@link ShadeInkPolicy#holdable}; it never promotes it and a
     * held native ink has no effect.
     */
    public ShadeInkPolicy.Decision acquire(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light,
                                           ShadeInkPolicy.Ink dark, boolean nativeLight, ShadeInkPolicy.Scene scene,
                                           Boolean held, long captured, ShadeBackdropBaseline baseline) {
        reset();
        generation = gen;
        this.nativeLight = nativeLight;
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(evidence, light, dark, nativeLight, scene, dimmable);
        planDimmable = dimmable;
        fresh = d.reason();
        holdNote = "none";
        if (held != null && held != nativeLight && d.lightInk() == nativeLight) {
            ShadeInkPolicy.Admission h = ShadeInkPolicy.holdable(evidence, nativeLight ? light : dark,
                    nativeLight ? dark : light, scene, dimmable);
            holdNote = (h.admitted() ? "held " : "released ") + h.describe();
            if (h.admitted()) {
                ShadeInkPolicy.Candidate c = ShadeInkPolicy.evaluate(evidence == null ? List.of() : evidence, held ? light : dark);
                d = new ShadeInkPolicy.Decision(held, c.secondaryAlpha(), c.cards(), "hold", d.light(), d.dark(), d.admission());
            }
        } else if (held != null) holdNote = held == nativeLight ? "native" : "freshAgrees";
        ink = d.lightInk();
        secondaryAlpha = d.secondaryAlpha();
        this.baseline = baseline;
        planReason = d.reason();
        lateAvailable = "noEvidence".equals(fresh) || "insufficient".equals(fresh);
        lastCaptured = captured;
        last = d;
        note = "acquire:" + d.reason();
        return d;
    }

    /** The opening's fresh decision reason (before any hold): admit, native:&lt;why&gt;, noEvidence... */
    public String freshReason() { return fresh; }
    /** What the memory did at the acquisition: none, native, freshAgrees, held .../released .... */
    public String holdNote() { return holdNote; }

    /** A later capture can revise global polarity only on reliable evidence. */
    public boolean offer(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light, ShadeInkPolicy.Ink dark,
                         long captured, ShadeBackdropBaseline sample, ShadeInkPolicy.Scene scene, boolean reliable) {
        if (gen != generation || ink == null) { note = "hold:notStarted"; return false; }
        if (captured <= lastCaptured) { note = captured == lastCaptured ? "hold:duplicate" : "hold:stale"; return false; }
        lastCaptured = captured;
        if (!reliable || evidence == null || evidence.isEmpty()) {
            clearPending();
            note = "hold:unreliable";
            return false;
        }
        ShadeBackdropBaseline.Delta delta = baseline == null ? null : baseline.delta(sample);
        lastDelta = delta;
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(evidence, light, dark, nativeLight, scene, dimmable);
        last = d;
        // Late acquisition stays available until the evidence clears the coverage floor: a capture
        // still short of it must not spend the one late decision of the opening.
        if (lateAvailable && !"noEvidence".equals(d.reason()) && !"insufficient".equals(d.reason())) {
            lateAvailable = false;
            if (d.lightInk() != ink) {
                planDimmable = dimmable; ink = d.lightInk(); secondaryAlpha = d.secondaryAlpha(); baseline = sample; planReason = "late:" + d.reason();
                revisions++; clearPending();
                note = "late:" + d.reason();
                return true;
            }
        }
        boolean wantsOther = d.lightInk() != ink;
        boolean measured = false;
        for (ShadeInkPolicy.Card c : evidence) if (c.measured() && c.known()) { measured = true; break; }
        if (measured && pendingSince < 0 && !"insufficient".equals(d.reason()) && !"noEvidence".equals(d.reason())) {
            // Positive endorsement only: the other ink when it is robustly admitted on this measured
            // capture; the native ink when the other is not even holdable. In between (not admitted,
            // still holdable) nothing is endorsed and a remembered ink only ages: keeping the applied
            // ink, or failing to prove a change, is not evidence that it is right.
            if (d.lightInk() != nativeLight) { endorsed = d.lightInk(); endorsedAt = captured; }
            else if (!ShadeInkPolicy.holdable(evidence, nativeLight ? light : dark, nativeLight ? dark : light, scene, dimmable).admitted()) {
                endorsed = nativeLight; endorsedAt = captured;
            }
        }
        // A rescue needs no extreme change behind the shade: the applied ink does not read and the
        // other does; it is confirmed like any revision, and before the panel is darkened.
        // The way back is the same: rows scrolled over a dark part of a still backdrop leave a black
        // text that no longer reads and is no longer holdable.
        // A light text that counted on the dim loses it when HDR content appears: decided again.
        boolean unread = wantsOther && ink == nativeLight && planDimmable && !dimmable || wantsOther && ("rescue".equals(d.reason()) || ink != nativeLight
                && (dimmable && nativeLight ? !ShadeInkPolicy.readsOnAll(evidence, dark, ShadeInkPolicy.HOLD_READ_SLACK)
                        : ShadeInkPolicy.unreadable(evidence, ink ? light : dark))
                && !ShadeInkPolicy.holdable(evidence, nativeLight ? light : dark, nativeLight ? dark : light, scene, dimmable).admitted());
        if (unread || wantsOther && delta != null && delta.extreme()) {
            if (pendingSince < 0 || pendingLight != d.lightInk()) {
                pendingSince = captured; pendingCount = 1; pendingLight = d.lightInk();
                note = "revision:pending";
            } else if (++pendingCount >= REVISION_CONFIRM && captured - pendingSince >= REVISION_SPAN_MS) {
                planDimmable = dimmable; ink = d.lightInk(); secondaryAlpha = d.secondaryAlpha(); baseline = sample;
                planReason = "revision:" + d.reason();
                revisions++; clearPending();
                note = planReason;
                return true;
            } else note = "revision:confirming";
            return false;
        }
        note = pendingSince >= 0 ? "revision:cancelled"
                : wantsOther ? "steady:noBackdropChange" : delta != null && delta.extreme() ? "steady:extremeKept" : "steady";
        clearPending();
        return false;
    }
}