package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Shade contrast after #239: the plan of ONE Shade opening (one generation) and its application.
 * Pure; every time is passed in (capture timestamps for decisions, frame uptime for easing).
 *
 * <p>Three separate things:</p>
 * <ol>
 *   <li><b>Evidence</b> (the caller's): cards, inks, a backdrop lattice ({@link ShadeBackdropBaseline}),
 *       reliability. Samples observe; they never publish a decision by default.</li>
 *   <li><b>The plan</b>, fixed by {@link #acquire} before the first draw: polarity, secondary opacity
 *       and the backdrop baseline. It changes only through
 *       <ul>
 *         <li>an <b>exceptional revision</b>: the raw backdrop changed extremely against the baseline
 *             ({@link ShadeBackdropBaseline.Delta#extreme}) and the fresh decision on it (native, or the
 *             other ink {@link ShadeInkPolicy#admission admitted}) differs from the applied ink, on
 *             {@link #REVISION_CONFIRM} distinct, fresh, reliable captures spanning
 *             {@link #REVISION_SPAN_MS}, all wanting the same ink; any other sample cancels it. A
 *             changed score, population, geometry, alpha or sample rank without a backdrop delta can
 *             never revise. The baseline then becomes the revising capture;</li>
 *         <li>one <b>late acquisition</b>, only when the opening had no usable evidence
 *             ({@code noEvidence}/{@code insufficient}) and the first reliable sample admits the other
 *             ink.</li>
 *       </ul></li>
 *   <li><b>Application</b> (PR240 R4): per-card corrections (tm:4 whole-card exposure slots, or the
 *       tm:2 gain on an older compositor), decided ONCE per plan for each unit that has an optical owner
 *       ({@link #setOwned}; a unit without one is logged noGlass, never committed):
 *       <ul>
 *         <li><b>early</b> ({@link #planEarly}): at the acquisition, on the same capture, before the
 *             first draw (and for a unit that first appears later, before its first draw): a clear
 *             deficit (still one with the backdrop {@link ShadeInkPolicy#ROBUST_LSTAR} L* lighter) on
 *             measured or real-layout places commits and is drawn from the first frame; exactly one
 *             confirmation follows (agree: kept; legible: released; else adjusted once);</li>
 *         <li>otherwise on reliable measured captures: a clear demand on one capture, a marginal one on
 *             two agreeing captures, identity on two legible readings (never one), identity
 *             ("unstable") after {@link #MARGINAL_TRIES} captures without either;</li>
 *         <li>a change of a card already visible moves over {@link #LATE_MS} on the absolute frame
 *             clock (log magnitude), whatever the callback rate.</li>
 *       </ul>
 *       Never retargeted afterwards (no monitoring loop), never started while a revision is pending,
 *       released when the card is forgotten, and cleared with the plan.</li>
 * </ol>
 */
public final class ShadeInkState {
    /** Exceptional revision: distinct confirming captures and the capture-time span they must cover. */
    public static final int REVISION_CONFIRM = 3;
    public static final long REVISION_SPAN_MS = 500;
    /** Two demands of one card agree when their gains differ by at most this in |ln g|. */
    public static final float AGREE = .10f;
    /**
     * PR240 R4: a correction that changes while its card is already visible (an early plan adjusted
     * by its one confirmation, a card committed after its first draw, a release) moves to its target in
     * this time, interpolated on the absolute frame clock (log magnitude), whatever the callback rate:
     * a late frame lands where the clock says, it never replays the steps it missed.
     */
    public static final long LATE_MS = 120;
    /** |ln g| below which the applied gain snaps onto its target. */
    static final float SNAP = .004f;

    /**
     * PR240 R4: whether the compositor decodes the whole-card exposure (sf.clear tm:4). Only then are
     * corrections tm:4 slots (-gain, {@link RegionalTone#expoGain}); otherwise the tm:2 gain.
     */
    private boolean expoAvailable;

    public void setExpoAvailable(boolean available) { expoAvailable = available; }

    public boolean expoAvailable() { return expoAvailable; }

    /**
     * PR240 R5: whether the compositor also decodes the exposure reduction (sf.clear tm:5). Only then
     * may a light-ink card take one (-1/g), and only on a severe, robust compromise.
     */
    private boolean dimAvailable;

    public void setDimAvailable(boolean available) { dimAvailable = available; }

    public boolean dimAvailable() { return dimAvailable; }

    private float correction(ShadeInkPolicy.Card card, ShadeInkPolicy.Ink applied, boolean allowDarken) {
        return ShadeInkPolicy.correction(card, applied, secondaryAlpha, allowDarken, expoAvailable, expoAvailable && dimAvailable);
    }

    private String reason(ShadeInkPolicy.Card card, ShadeInkPolicy.Ink applied, boolean allowDarken) {
        return ShadeInkPolicy.correctionReason(card, applied, secondaryAlpha, allowDarken, expoAvailable, expoAvailable && dimAvailable);
    }

    /**
     * Two demands agree: both lifts within {@link #AGREE} in |ln g|, or both exposures of the same
     * direction at most one slot apart. A lift and an exposure, or a lift and a reduction, never agree.
     */
    static boolean agree(float a, float b) {
        if (a == 1f || b == 1f) return false;
        boolean ea = RegionalTone.isExpo(a), eb = RegionalTone.isExpo(b);
        if (ea != eb) return false;
        if (ea && RegionalTone.isDim(a) != RegionalTone.isDim(b)) return false;
        if (ea) return Math.abs(RegionalTone.expoSlot(a) - RegionalTone.expoSlot(b)) <= 1;
        return (a - 1f) * (b - 1f) > 0f && Math.abs(Math.log(a / b)) <= AGREE;
    }

    /** The more conservative of two agreeing demands: the smaller lift or exposure. */
    static float conservative(float a, float b) {
        return Math.abs(Math.log(Math.abs(a))) < Math.abs(Math.log(Math.abs(b))) ? a : b;
    }

    private static final class Corr {
        boolean committed;
        /** Planned before the card's first draw (acquisition or new owner): one confirmation left. */
        boolean early;
        float wanted = 1f;
        float target = 1f;
        float applied = 1f;
        /** The applied value when the current change started, and its frame time (-1: not started). */
        float from = 1f;
        long changeAt = -1;
        /** The change is applied at once (planned before the first draw), not interpolated. */
        boolean instant;
        /** Why a card committed at identity (its policy reason, or disagree). */
        String why;
        /** How the target was reached (early, confirmed, adjusted, released, single, second, unstable). */
        String path = "-";
        /** Distinct reliable captures that evaluated the card before it was decided (R4: bounded). */
        int tries;
        /** Of those, the ones that found it legible (identity needs two). */
        int legible;
    }

    /**
     * PR240 R4: captures an undecided card may take. A disagreement no longer locks identity for the
     * rest of the plan (R4 trace: two children committed "disagree" on their second capture and stayed
     * identity while their deficit held), and one legible reading does not either: identity needs two
     * legible readings, a marginal demand two agreeing ones. After this many captures without either
     * the card commits identity ("unstable").
     */
    public static final int MARGINAL_TRIES = 3;

    /**
     * PR240 R4: the unit keys that have an optical owner (a glass drawable of their own, or one that
     * inherits from them). Null: every key (tests, or owners not resolved). A unit without one is
     * logged noGlass and never planned: it is neither committed nor counted as an exception.
     */
    private java.util.Set<Long> owned;

    public void setOwned(java.util.Set<Long> owned) { this.owned = owned; }

    private boolean owned(long key) { return owned == null || owned.contains(key); }

    private void mark(List<ShadeInkPolicy.Card> evidence, String why) {
        reasons.clear();
        if (evidence != null) for (ShadeInkPolicy.Card c : evidence) reasons.put(c.key(), why);
    }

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
    private final Map<Long, Corr> cards = new HashMap<>();
    /**
     * PR240 R3, positive endorsement from the opening's own measured evidence (the stack still, its
     * real text places): the other ink only when robustly admitted, the native ink only when the
     * other is not even holdable; the last such capture wins. Null: nothing endorsed.
     */
    private Boolean endorsed;
    private boolean nativeLight = true;
    private String fresh = "none", holdNote = "none";
    private long endorsedAt = -1;
    /** Why each card of the last offer has (or has not) a correction; see {@link #reason}. */
    private final Map<Long, String> reasons = new HashMap<>();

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
        clearPending(); note = "reset"; cards.clear(); reasons.clear(); endorsed = null; endorsedAt = -1;
        fresh = "none"; holdNote = "none";
    }

    /** The endorsed ink (null: no measured, reliable capture this opening). */
    public Boolean endorsed() { return endorsed; }
    /** Capture time of the endorsing capture (-1: none). */
    public long endorsedAt() { return endorsedAt; }

    /**
     * Why {@code key} has its current correction (SHADE_INK_* logs): the policy's reason
     * ({@link ShadeInkPolicy#correctionReason}), or transport (no correction may be carried),
     * revisionPending, unreliable, waitingSecond (one capture so far), disagree (the second capture
     * did not confirm), committed (decided once for this plan); "-" when the last offer did not see it.
     */
    public String reason(long key) {
        String r = reasons.get(key);
        return r == null ? "-" : r;
    }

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
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(evidence, light, dark, nativeLight, scene);
        fresh = d.reason();
        holdNote = "none";
        if (held != null && held != nativeLight && d.lightInk() == nativeLight) {
            ShadeInkPolicy.Admission h = ShadeInkPolicy.holdable(evidence, nativeLight ? light : dark,
                    nativeLight ? dark : light, scene);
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

    /** {@link #offer(int, List, ShadeInkPolicy.Ink, ShadeInkPolicy.Ink, long, ShadeBackdropBaseline, ShadeInkPolicy.Scene, boolean, boolean, boolean)} without a scene. */
    public boolean offer(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light, ShadeInkPolicy.Ink dark,
                         long captured, ShadeBackdropBaseline sample, boolean reliable, boolean allowCorrection,
                         boolean allowDarken) {
        return offer(gen, evidence, light, dark, captured, sample, null, reliable, allowCorrection, allowDarken);
    }

    /**
     * A later capture of the same opening. {@code sample}: the same lattice as the baseline on this
     * capture. {@code reliable}: fresh, non-secure, spatial evidence. {@code allowCorrection}: the
     * policy flag and a transport that can carry a gain. Returns true only when the polarity changed
     * (the caller re-applies the foreground; the material stays identity).
     */
    public boolean offer(int gen, List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light, ShadeInkPolicy.Ink dark,
                         long captured, ShadeBackdropBaseline sample, ShadeInkPolicy.Scene scene, boolean reliable,
                         boolean allowCorrection, boolean allowDarken) {
        if (gen != generation || ink == null) { note = "hold:notStarted"; return false; }
        if (captured <= lastCaptured) { note = captured == lastCaptured ? "hold:duplicate" : "hold:stale"; return false; }
        lastCaptured = captured;
        if (!reliable || evidence == null || evidence.isEmpty()) {
            clearPending();
            note = "hold:unreliable";
            mark(evidence, "unreliable");
            return false;
        }
        ShadeBackdropBaseline.Delta delta = baseline == null ? null : baseline.delta(sample);
        lastDelta = delta;
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(evidence, light, dark, nativeLight, scene);
        last = d;
        // Late acquisition stays available until the evidence clears the coverage floor: a capture
        // still short of it must not spend the one late decision of the opening.
        if (lateAvailable && !"noEvidence".equals(d.reason()) && !"insufficient".equals(d.reason())) {
            lateAvailable = false;
            if (d.lightInk() != ink) {
                ink = d.lightInk(); secondaryAlpha = d.secondaryAlpha(); baseline = sample; planReason = "late:" + d.reason();
                revisions++; cards.clear(); clearPending();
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
            else if (!ShadeInkPolicy.holdable(evidence, nativeLight ? light : dark, nativeLight ? dark : light, scene).admitted()) {
                endorsed = nativeLight; endorsedAt = captured;
            }
        }
        if (wantsOther && delta != null && delta.extreme()) {
            if (pendingSince < 0 || pendingLight != d.lightInk()) {
                pendingSince = captured; pendingCount = 1; pendingLight = d.lightInk();
                note = "revision:pending";
            } else if (++pendingCount >= REVISION_CONFIRM && captured - pendingSince >= REVISION_SPAN_MS) {
                ink = d.lightInk(); secondaryAlpha = d.secondaryAlpha(); baseline = sample;
                planReason = "revision:" + d.reason();
                revisions++; cards.clear(); clearPending();
                note = planReason;
                return true;
            } else note = "revision:confirming";
            mark(evidence, "revisionPending");
            return false; // no correction is planned while a revision is pending
        }
        note = pendingSince >= 0 ? "revision:cancelled"
                : wantsOther ? "steady:noBackdropChange" : delta != null && delta.extreme() ? "steady:extremeKept" : "steady";
        clearPending();
        if (allowCorrection) planCorrections(evidence, ink ? light : dark, allowDarken);
        else mark(evidence, "transport");
        return false;
    }

    /**
     * PR240 R4: whether the demand of {@code card} is clear: it still asks for a correction with its
     * backdrop {@link ShadeInkPolicy#ROBUST_LSTAR} lighter (a transient or marginal reading never
     * commits a change on one capture).
     */
    private boolean clear(ShadeInkPolicy.Card card, ShadeInkPolicy.Ink applied, boolean allowDarken) {
        List<ShadeInkPolicy.Card> lighter = ShadeInkPolicy.perturbed(List.of(card), applied.light() ? -ShadeInkPolicy.ROBUST_LSTAR
                : ShadeInkPolicy.ROBUST_LSTAR);
        return correction(lighter.get(0), applied, allowDarken) != 1f;
    }

    /**
     * PR240 R4: plans {@code card} before its first draw (the acquisition, or a row that becomes
     * visible later: an expanded group's child). Only a clear demand on a card whose text places come
     * from a real layout ({@code measured}) commits, applied at once; anything else stays undecided
     * (identity drawn, decided by the next reliable capture). An early commit keeps exactly one
     * confirmation. Returns the reason.
     */
    public String planEarly(ShadeInkPolicy.Card card, ShadeInkPolicy.Ink applied, boolean allowDarken, long now) {
        if (card == null || cards.containsKey(card.key())) return "known";
        if (!owned(card.key())) return "noGlass";
        String why = reason(card, applied, allowDarken);
        if (!card.measured() || !card.known()) return "early:" + why;
        float g = correction(card, applied, allowDarken);
        if (g == 1f) return "early:" + why; // legible: undecided, never locked at identity on one reading
        if (!clear(card, applied, allowDarken)) return "early:notClear";
        Corr c = new Corr();
        c.committed = true; c.early = true; c.target = g; c.applied = g; c.from = g; c.instant = true;
        c.changeAt = now; c.path = "early";
        cards.put(card.key(), c);
        reasons.put(card.key(), "early:" + why);
        return "early:" + why;
    }

    /**
     * PR240 R4: the acquisition's local plan, right after {@link #acquire} and before the first draw, on
     * the same capture: {@link #planEarly} for every card of its evidence under the planned ink. The
     * caller passes cards as measured only when their text places come from SystemUI's real layout
     * (not a generic band); the rest stays undecided. Returns the number of early commits.
     */
    public int planEarly(List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink light, ShadeInkPolicy.Ink dark,
                         boolean allowDarken, long now) {
        reasons.clear();
        if (evidence == null || ink == null) return 0;
        int n = 0;
        for (ShadeInkPolicy.Card card : evidence) {
            String r = planEarly(card, ink ? light : dark, allowDarken, now);
            reasons.put(card.key(), r);
            Corr c = cards.get(card.key());
            if (c != null && c.early) n++;
        }
        return n;
    }

    /** One decision per card per plan (plus one confirmation of an early plan); see the class comment. */
    private void planCorrections(List<ShadeInkPolicy.Card> evidence, ShadeInkPolicy.Ink applied, boolean allowDarken) {
        ShadeInkPolicy.Decision a = ShadeInkPolicy.applied(evidence, applied, secondaryAlpha);
        a = ShadeInkPolicy.withCorrections(a, evidence, applied, allowDarken, expoAvailable, expoAvailable && dimAvailable);
        reasons.clear();
        for (int i = 0; i < evidence.size() && i < a.cards().size(); i++) {
            ShadeInkPolicy.Card card = evidence.get(i);
            String why = reason(card, applied, allowDarken);
            if (!card.measured() || !card.known()) { reasons.put(card.key(), why); continue; }
            if (!owned(card.key())) { reasons.put(card.key(), "noGlass:" + why); continue; }
            float g = a.cards().get(i).gain();
            Corr c = cards.get(card.key());
            if (c != null && c.committed && c.early) {
                // The one early confirmation: kept when it agrees (no pulse), released only on a card
                // this capture finds legible, adjusted once otherwise; then final.
                c.early = false;
                if (g == c.target || agree(g, c.target)) { c.path = "confirmed"; reasons.put(card.key(), "confirmed"); }
                else if (g == 1f) { c.why = why; c.path = "released"; retarget(c, 1f); reasons.put(card.key(), "released:" + why); }
                else { c.path = "adjusted"; retarget(c, g); reasons.put(card.key(), "adjusted"); }
                continue;
            }
            if (c != null && c.committed) {
                reasons.put(card.key(), c.target != 1f ? (RegionalTone.isDim(c.target) ? "committed:dim" : RegionalTone.isExpo(c.target) ? "committed:expo" : "committed:gain")
                        : "committed:" + (c.why == null ? why : c.why));
                continue;
            }
            if (c == null) { c = new Corr(); cards.put(card.key(), c); }
            c.tries++;
            if (g != 1f && clear(card, applied, allowDarken)) {
                // A clear demand on reliable measured evidence commits on this capture.
                c.committed = true; c.path = c.tries == 1 ? "single" : "clear"; retarget(c, g);
                reasons.put(card.key(), RegionalTone.isDim(g) ? "dim" : RegionalTone.isExpo(g) ? "expo" : "gain");
            } else if (g != 1f && c.wanted != 1f && agree(g, c.wanted)) {
                // Two distinct captures of a marginal demand agree: the more conservative one.
                float t = conservative(g, c.wanted);
                c.committed = true; c.path = "second"; retarget(c, t);
                reasons.put(card.key(), RegionalTone.isDim(t) ? "dim" : RegionalTone.isExpo(t) ? "expo" : "gain");
            } else if (g == 1f && c.legible++ >= 1) {
                // Identity is committed on two legible readings, never on one (a transient reading).
                c.committed = true; c.path = "legible"; c.why = why; reasons.put(card.key(), why);
            } else if (c.tries >= MARGINAL_TRIES) {
                c.committed = true; c.path = "unstable"; c.why = "unstable"; reasons.put(card.key(), "unstable");
            } else {
                if (g != 1f) c.wanted = g;
                reasons.put(card.key(), g == 1f ? "pending:" + why : c.tries == 1 ? "waitingSecond" : "retry" + c.tries);
            }
        }
    }

    private static void retarget(Corr c, float target) {
        if (c.target == target) return;
        c.target = target;
        c.changeAt = -1;
        c.instant = false;
    }

    /** How {@code key}'s target was reached (early, confirmed, adjusted, released, single, second; "-"). */
    public String path(long key) {
        Corr c = cards.get(key);
        return c == null ? "-" : c.path;
    }

    /** The committed target of {@code key} (1: identity or undecided). */
    public float target(long key) {
        Corr c = cards.get(key);
        return c == null ? 1f : c.target;
    }

    /** Whether any capture or early plan of this plan has evaluated {@code key}. */
    public boolean known(long key) { return cards.containsKey(key); }

    /** Whether {@code key}'s correction is decided for this plan. */
    public boolean decided(long key) {
        Corr c = cards.get(key);
        return c != null && c.committed;
    }

    /** Number of cards with a committed correction other than identity (exceptions of the plan). */
    public int exceptions() {
        int n = 0;
        for (Map.Entry<Long, Corr> e : cards.entrySet()) if (e.getValue().committed && e.getValue().target != 1f && owned(e.getKey())) n++;
        return n;
    }

    /**
     * The value to draw {@code key} with at frame time {@code uptime} (a tm:2 gain, a tm:4 -gain, or
     * exactly 1 for an unknown or identity card). A plan made before the card's first draw is its value
     * from that draw on; a change of a visible card moves over {@link #LATE_MS} on the frame clock.
     */
    public float gain(long key, long uptime) {
        Corr c = cards.get(key);
        if (c == null) return 1f;
        if (c.applied == c.target) return c.applied;
        if (c.instant) { c.applied = c.target; return c.applied; }
        if (c.changeAt < 0 || uptime < c.changeAt) { c.changeAt = uptime; c.from = c.applied; return c.applied; }
        double f = Math.min(1.0, (uptime - c.changeAt) / (double) LATE_MS);
        boolean expo = RegionalTone.isExpo(c.target) || RegionalTone.isExpo(c.from);
        double a = Math.log(Math.abs(c.from)), b = Math.log(Math.abs(c.target));
        double m = a + (b - a) * f;
        if (f >= 1.0 || Math.abs(m - b) < SNAP) { c.applied = c.target; return c.applied; }
        float v = (float) Math.exp(m);
        c.applied = Math.abs(v - 1f) < 1e-4f ? 1f : expo ? -v : v;
        return c.applied;
    }

    /** Whether {@code key}'s applied gain is still moving (the caller schedules another frame). */
    public boolean easing(long key) {
        Corr c = cards.get(key);
        return c != null && c.applied != c.target;
    }

    /** A row detached, recycled, changed owner or left the shade: nothing of it survives. */
    public void forget(long key) { cards.remove(key); }
}
