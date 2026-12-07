package io.github.igorcv88.oneuiliquidglass.hooks;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Round 9: the locked shade keeps the lock screen's resolved notification material
 * (debug.oulg.lockedshadetone, default 1).
 *
 * <p>Collection OULG_PR231_R8 (generation 15): the card left the lock screen's material on the
 * BAR_STATE 2 event, at its original position (y=1323), and from there the Java route decided the
 * material again on the destination region: lift 0.111 at +6 ms, 0.250 at +343 ms, dark text at
 * +379 ms. Every Java decision of the locked shade (luminance class, veil, text side, lift weight
 * and colour) read the region the card was moving to.</p>
 *
 * <p>The lock screen's material has no such decision. It is SurfaceFlinger profile 1 (blur,
 * refraction and the compiled kclift curve, c -&gt; 1 - (1 - c)^1.35 per pixel), the shared
 * premultiplied edge program with the surface's fixed gain, the lock screen's per-surface
 * parameters (kglinegain, kgdarkalpha/fill, kgglint) and SystemUI's own text. Its response to the
 * backdrop is a fixed optical function, not a choice made on a measurement. Keeping it in the locked
 * shade is therefore resolving the card as KEYGUARD for the whole session: the backdrop content
 * keeps following the card (the compositor reads it per pixel), and nothing is decided again on
 * the destination region, while the card moves, settles or scrolls.</p>
 *
 * <p>The hold covers the locked shade (bar 2), heads-up rows included (on the idle lock screen a
 * heads-up takes this material too), and, after an unlock under the open shade, the handover: the
 * cards keep the compositor's light until the unlocked shade's material is resolved for the
 * opening, then all switch in one frame (one owner per frame, never none or both). A handover that
 * does not resolve in {@link #HANDOVER_MAX_MS} is ended all the same.</p>
 *
 * <p>The session ties the hold to the opening (shade generation) and the lock wallpaper's scene;
 * each card's origin (its notification key, the position it had when the hold began, and whether it
 * was on the lock screen or appeared only in the expanded shade) is recorded per session, so a
 * drawable recreated in the session finds its origin again. Cards that appear only after the
 * expansion take the same resolution: the lock screen's material is the same for every card of a
 * scene.</p>
 */
final class KeyguardMaterialHold {
    /** The longest an unlock handover keeps the compositor's light while the unlocked shade resolves. */
    static final long HANDOVER_MAX_MS = 1200L;
    /** Bound on the origins kept per session (a shade rarely shows more cards). */
    static final int MAX_ORIGINS = 64;

    /**
     * Whether a card resolves its material as the lock screen's now.
     *
     * @param enabled  debug.oulg.lockedshadetone
     * @param handover an unlock under the open shade is waiting for the unlocked material
     */
    static boolean holds(boolean enabled, boolean pill, Integer bar, Boolean expanded, boolean handover) {
        if (!enabled || pill || bar == null) return false;
        if (bar == Eligibility.BAR_SHADE_LOCKED) return true;
        return handover && bar == Eligibility.BAR_SHADE && Boolean.TRUE.equals(expanded);
    }

    /** The bar state a card's material is resolved for: KEYGUARD while held, else the bar's own. */
    static Integer materialBar(Integer bar, boolean holds) {
        return holds ? Integer.valueOf(Eligibility.BAR_KEYGUARD) : bar;
    }

    /** Whether the unlocked shade's material is resolved for this opening (its grid or a held palette). */
    static boolean unlockedReady(int opening, int gridGeneration, int paletteGeneration) {
        return gridGeneration == opening || paletteGeneration == opening;
    }

    /** A card's origin: where it was, for this session and scene, when the hold took it. */
    static final class Origin {
        final String key;
        final int session;
        final String scene;
        final int sourceY;
        /** true: shown on the lock screen when the hold began; false: appeared in the expanded shade. */
        final boolean keyguard;

        /**
         * Round 10: the body colour (r, g, b, 0-1 sRGB) profile 1 presented at the origin, on the lock
         * screen, before the panel moved the card (KeyguardReference.body over the lock wallpaper's
         * colour under the card's rest rectangle); null when it could not be measured there.
         */
        float[] reference;

        Origin(String key, int session, String scene, int sourceY, boolean keyguard) {
            this.key = key; this.session = session; this.scene = scene; this.sourceY = sourceY; this.keyguard = keyguard;
        }
    }

    /**
     * The reference of a card without one of its own (it appeared only in the expanded shade, or
     * was not measured at its origin): the mean of the references measured on the lock screen in
     * this session, or null. The destination never sets it: only origins do.
     */
    float[] sessionReference() {
        float[] sum = new float[3];
        int n = 0;
        for (Origin o : origins.values()) {
            if (o.session != session || o.reference == null || !o.keyguard) continue;
            for (int i = 0; i < 3; i++) sum[i] += o.reference[i];
            n++;
        }
        if (n == 0) return null;
        for (int i = 0; i < 3; i++) sum[i] /= n;
        return sum;
    }

    private int session = -1;
    private String scene;
    private long startedAt;
    private long handoverFrom;
    private final Map<String, Origin> origins = new LinkedHashMap<String, Origin>(16, 0.75f, false) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Origin> eldest) { return size() > MAX_ORIGINS; }
    };

    /** The session (shade opening) held now, or -1. */
    int session() { return session; }
    String scene() { return scene; }
    boolean active() { return session >= 0; }
    long startedAt() { return startedAt; }

    /**
     * Starts the session of an opening; the same opening and scene keep theirs (a bar flicker
     * must not forget the origins). Returns whether a new session started.
     */
    boolean begin(int opening, String sceneToken, long now) {
        if (session == opening && java.util.Objects.equals(scene, sceneToken)) return false;
        session = opening; scene = sceneToken; startedAt = now; handoverFrom = 0;
        origins.clear();
        return true;
    }

    void end() {
        session = -1; scene = null; startedAt = 0; handoverFrom = 0;
        origins.clear();
    }

    /** An unlock under the open shade: the hold continues until {@link #finishHandover}. */
    boolean startHandover(long now) {
        if (!active()) return false;
        handoverFrom = now;
        return true;
    }

    boolean handover(long now) {
        return handoverFrom != 0 && now >= handoverFrom && now - handoverFrom <= HANDOVER_MAX_MS;
    }

    /** Whether a handover was started and its time is up (the caller ends it). */
    boolean handoverExpired(long now) {
        return handoverFrom != 0 && now - handoverFrom > HANDOVER_MAX_MS;
    }

    long handoverFrom() { return handoverFrom; }

    /**
     * The card's origin in this session, recorded on first sight. A drawable recreated in the
     * session finds the same origin (same key); a key seen first in the expanded shade is recorded as
     * such. Returns null outside a session or without a key.
     */
    Origin origin(String key, int y, boolean keyguard) {
        if (!active() || key == null) return null;
        Origin o = origins.get(key);
        if (o != null && o.session == session && java.util.Objects.equals(o.scene, scene)) return o;
        o = new Origin(key, session, scene, y, keyguard);
        origins.put(key, o);
        return o;
    }

    /** The origin already recorded for a key in this session, or null. */
    Origin known(String key) {
        Origin o = key == null ? null : origins.get(key);
        return o != null && o.session == session && java.util.Objects.equals(o.scene, scene) ? o : null;
    }

    int origins() { return origins.size(); }

    /** Short, non-reversible label of a notification key for logs (no package or tag in the log). */
    static String label(String key) {
        return key == null ? "none" : Integer.toHexString(key.hashCode());
    }
}
