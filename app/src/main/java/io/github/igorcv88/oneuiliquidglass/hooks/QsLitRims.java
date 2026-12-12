package io.github.igorcv88.oneuiliquidglass.hooks;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Which glass containers may draw the attenuated outline: only a box whose own background node
 * drew the AGSL optics. A box is its BoxWithOutline restart scope (stable across recompositions,
 * and the scope both its border and its background are built in), so the border element, built
 * before any draw, reads the state its previous background draw left. Until a draw of this box
 * succeeds the outline stays at full strength; a failed draw hands the full outline back and is
 * not retried in the same panel session (no full/attenuated oscillation per frame). A new
 * session (the panel opening again) gives a failed box one more chance. Weak keys: a disposed
 * box leaves no entry.
 */
final class QsLitRims {
    private static final int MAX_RECOVERIES_PER_SESSION = 6;
    private final Map<Object, State> boxes = new WeakHashMap<>();

    private static final class State {
        boolean lit;
        long blockedSession = Long.MIN_VALUE;
        long transientSession = Long.MIN_VALUE;
        int recoveries;
        int consecutiveTransient;
    }

    /** Whether this box's outline may be attenuated (its optics drew). */
    synchronized boolean lit(Object box) {
        State s = box == null ? null : boxes.get(box);
        return s != null && s.lit;
    }

    /**
     * A draw of this box's optics in panel session {@code session}. Returns true when the box's
     * outline changes (full to attenuated, or back), i.e. when it must recompose.
     */
    synchronized boolean report(Object box, boolean drawn, long session) {
        return report(box, drawn, session, false);
    }

    /**
     * Separates transient zero-corner geometry frames (e.g. closing Wi-Fi/Bluetooth submenus)
     * from hardware/shader failures: a single isolated transient frame on an already-lit box
     * avoids flashing the full Compose outline and forcing two waves of recomposition; two
     * consecutive invalid frames still fail closed and restore the full outline without
     * permanently blocking same-session recovery (bounded per session to prevent oscillation).
     */
    synchronized boolean report(Object box, boolean drawn, long session, boolean transientGeometry) {
        if (box == null) return false;
        State s = boxes.get(box);
        if (s == null) {
            s = new State();
            boxes.put(box, s);
        }
        if (drawn) {
            s.consecutiveTransient = 0;
            if (s.lit || s.blockedSession == session) return false;
            if (s.transientSession == session) {
                if (s.recoveries >= MAX_RECOVERIES_PER_SESSION) return false;
                s.recoveries++;
            }
            s.lit = true;
            return true;
        }
        if (transientGeometry) {
            if (s.transientSession != session) {
                s.transientSession = session;
                s.recoveries = 0;
            }
            s.consecutiveTransient++;
            if (s.lit && s.consecutiveTransient == 1) return false;
            boolean wasLit = s.lit;
            s.lit = false;
            return wasLit;
        }
        s.consecutiveTransient = 0;
        boolean wasLit = s.lit;
        s.lit = false;
        s.blockedSession = session;
        return wasLit;
    }

    /** The optics stopped for the process: every outline is full again. */
    synchronized void clear() { boxes.clear(); }

    synchronized int litCount() {
        int n = 0;
        for (State s : boxes.values()) if (s.lit) n++;
        return n;
    }
}
