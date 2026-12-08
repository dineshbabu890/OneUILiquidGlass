package io.github.igorcv88.oneuiliquidglass.clock;

import java.util.HashMap;
import java.util.Map;

/**
 * Round 13: the automatic Depth choice of a scene is decided on the clock at rest.
 *
 * <p>The choice is a measurement of how much of the clock each mask hides. During the wake
 * animation the clock grows from its AOD size (the R12c capture: bounds 486 px high for 200 ms,
 * then 867 px), and after the shade closes it slides back: measured on those frames, the
 * mountains scene chose "none" (clock in front) before "sky", and the obelisk scene "sky" (behind
 * the trees) before "objectCapture". The decision committed for a scene is therefore replaced only
 * by a measurement on geometry that has not changed for {@link #SETTLE_MS}; frames in motion use
 * the committed decision. A scene without one yet uses what it measures.
 */
final class DepthCommit {
    enum Kind { NONE, SUBJECT, LANDSCAPE }

    static final long SETTLE_MS = 200L;

    private static final Map<String, Kind> COMMITTED = new HashMap<>();

    private DepthCommit() {}

    /** True when {@code geometry} is the one first seen at {@code since} and has held for SETTLE_MS. */
    static boolean settled(String geometry, String restingGeometry, long since, long now) {
        return geometry != null && geometry.equals(restingGeometry) && now - since >= SETTLE_MS;
    }

    /**
     * The decision to draw: the measured one when the clock is at rest (which becomes the scene's
     * commitment) or when the scene has none; the committed one while the clock moves. A pending
     * measurement ({@code measured == null}) never commits and keeps a commitment.
     */
    static synchronized Kind resolve(String sceneKey, Kind measured, boolean settled) {
        if (sceneKey == null) return measured;
        Kind committed = COMMITTED.get(sceneKey);
        if (measured == null) return committed;
        if (settled || committed == null) {
            if (settled) COMMITTED.put(sceneKey, measured);
            return measured;
        }
        return committed;
    }

    static synchronized Kind committed(String sceneKey) {
        return sceneKey == null ? null : COMMITTED.get(sceneKey);
    }

    static synchronized void clearForTest() {
        COMMITTED.clear();
    }
}
