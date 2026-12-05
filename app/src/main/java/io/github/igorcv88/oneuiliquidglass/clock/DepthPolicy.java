package io.github.igorcv88.oneuiliquidglass.clock;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Depth as a collection-wide layout policy, applied per scene (round 13, P0-A).
 *
 * <p>Physical round 13: in a rotating collection only the photo shown when the edit was saved kept
 * Depth; the others showed Samsung's subject-avoiding stretch. Samsung's stretch heights are solved
 * and persisted per scene ({@code fontHeights} of the scene's wallpaper bundle, see
 * {@link StretchExclusion}); the module re-measured only on a Depth toggle, i.e. only the scene on
 * screen then. Every other scene kept the heights measured without the policy (the editor ran on
 * default flags and Samsung's manager skips scenes it already measured). The log showed one solver
 * call for scene {@code a79e9f36} and none for the three other scenes, although each got its own
 * mask.</p>
 *
 * <p>Here the preference (Depth on/off) is separate from the per-scene state: the solver hook
 * records which layout each scene was last measured with ({@link #solved}); when a scene is shown
 * (scene token change, mask publication) whose layout differs from the requested one, Samsung's own
 * manager measures it again ({@link #needsMeasure}). With Depth on, no scene keeps subject avoidance,
 * whether its mask is pending, absent or too large to occlude; with Depth off, a scene measured with
 * Depth gets Samsung's native heights back the first time it is shown. Attempts per scene and
 * layout are bounded (no loop when the manager does not answer). Tokens are
 * {@link WallpaperScene#token} values: "s" + hash of the scene id, the same hash the solver's scene
 * argument gives. Wake-epoch tokens ("w…") carry no scene id and are left to the toggle path.</p>
 */
final class DepthPolicy {
    static final String DEPTH = "depth", SAMSUNG = "samsung";
    static final int MAX_ATTEMPTS = 2;
    private static final int MAX_SCENES = 64;

    /** After the bounded attempts, one more is allowed after this long (manager/owner may be ready). */
    static final long REARM_MS = 15_000L;

    private final Map<String, String> measured = lru();
    private final Map<String, Integer> attempts = lru();
    private final Map<String, Long> exhaustedAt = lru();
    private final Map<String, Integer> rearms = lru();
    static final int MAX_REARMS = 3;

    private static <V> Map<String, V> lru() {
        return new LinkedHashMap<>(16, .75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > MAX_SCENES;
            }
        };
    }

    /** Token of the solver's scene argument (same namespace as {@link WallpaperScene#token}). */
    static String token(Object solverScene) {
        return solverScene == null ? null : "s" + Integer.toHexString(String.valueOf(solverScene).hashCode());
    }

    static String mode(boolean depth) {
        return depth ? DEPTH : SAMSUNG;
    }

    /** Heights the solver confirmed per scene (Depth layout only), for {@link #applied}. */
    private final Map<String, java.util.List<Float>> solvedHeights = lru();

    /** The solver measured this scene with this layout. */
    synchronized void solved(String token, String mode) {
        solved(token, mode, null);
    }

    synchronized void solved(String token, String mode, java.util.List<?> heights) {
        if (token == null) return;
        measured.put(token, mode);
        java.util.List<Float> h = floats(heights);
        if (DEPTH.equals(mode) && h != null) solvedHeights.put(token, h);
        else solvedHeights.remove(token);
        attempts.remove(token + "|" + mode);
        exhaustedAt.remove(token + "|" + mode);
        rearms.remove(token + "|" + mode);
    }

    /** Layout the scene was last measured with by this process, or null. */
    synchronized String measured(String token) {
        return measured.get(token);
    }

    /** Whether the scene must be measured again for the requested layout (counts one attempt). */
    synchronized boolean needsMeasure(String token, boolean depth) {
        return needsMeasure(token, depth, true);
    }

    /**
     * {@code depthUsed}: the owner has ever saved a Depth value. With Depth off, a scene this
     * process has not seen is left to Samsung unless Depth was used (it may carry Depth heights
     * persisted before a SystemUI restart); a module that never used Depth never re-measures.
     */
    synchronized boolean needsMeasure(String token, boolean depth, boolean depthUsed) {
        if (token == null || !token.startsWith("s")) return false;
        String want = mode(depth);
        String had = measured.get(token);
        if (want.equals(had)) return false;
        if (!depth && had == null && !depthUsed) return false;
        return attempt(token + "|" + want, now());
    }

    private boolean attempt(String key, long now) {
        Integer n = attempts.get(key);
        int next = n == null ? 1 : n + 1;
        if (next > MAX_ATTEMPTS) {
            // Exhausted: never for good. One attempt again once REARM_MS has passed.
            Long since = exhaustedAt.get(key);
            if (since == null) {
                exhaustedAt.put(key, now);
                return false;
            }
            if (now - since < REARM_MS) return false;
            int r = rearms.getOrDefault(key, 0);
            if (r >= MAX_REARMS) return false; // until a new owner/plugin or a solved answer
            rearms.put(key, r + 1);
            exhaustedAt.remove(key);
            next = MAX_ATTEMPTS;
        }
        attempts.put(key, next);
        return true;
    }

    /** Result of comparing the clock's applied heights with the scene's confirmed ones. */
    enum Applied { MATCH, MISMATCH, UNKNOWN, OTHER_SCENE }

    /** R20: the scene at the wake spring is still the scene when the heights are compared. */
    static boolean sameScene(String atSpring, String atCheck) {
        return atSpring != null && atSpring.equals(atCheck);
    }

    static final float HEIGHT_TOLERANCE = .03f;

    /**
     * R19 (E2: after a Dressroom save the scene kept "measured=depth" while the clock showed
     * Samsung's own heights; the native manager skipped it as "already processed"). The heights
     * the clock is actually given (ClockFontData.getFontHeights at the wake spring) are compared
     * with the heights the solver confirmed for this scene. A mismatch drops the scene's measured
     * state, so the policy measures it again (bounded attempts). Unknown when either side is
     * missing or not comparable (count, or not height factors).
     */
    synchronized Applied applied(String token, java.util.List<?> heights) {
        java.util.List<Float> want = token == null ? null : solvedHeights.get(token);
        java.util.List<Float> got = floats(heights);
        if (want == null || got == null || got.size() != want.size()) return Applied.UNKNOWN;
        for (float v : got) if (!(v > .5f && v < 4f)) return Applied.UNKNOWN;
        if (!close(got, want)) {
            // R20: another scene's confirmed heights: a scene transition, this scene is not rewritten.
            for (java.util.Map.Entry<String, java.util.List<Float>> e : solvedHeights.entrySet())
                if (!e.getKey().equals(token) && close(got, e.getValue())) return Applied.OTHER_SCENE;
        }
        for (int i = 0; i < got.size(); i++) {
            if (Math.abs(got.get(i) - want.get(i)) > HEIGHT_TOLERANCE) {
                measured.remove(token);
                solvedHeights.remove(token);
                return Applied.MISMATCH;
            }
        }
        return Applied.MATCH;
    }

    private static boolean close(java.util.List<Float> a, java.util.List<Float> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (Math.abs(a.get(i) - b.get(i)) > HEIGHT_TOLERANCE) return false;
        return true;
    }

    private static java.util.List<Float> floats(java.util.List<?> in) {
        if (in == null || in.isEmpty()) return null;
        java.util.List<Float> out = new java.util.ArrayList<>(in.size());
        for (Object o : in) {
            if (!(o instanceof Number n)) return null;
            out.add(n.floatValue());
        }
        return out;
    }

    /** The solver answered without heights: the scene stays unconfirmed (asked again later). */
    synchronized void unconfirmed(String token) {
        if (token != null) measured.remove(token);
    }

    /** A new clock owner or plugin: every scene's attempts start over (layouts stay known). */
    /** A native save can rewrite a scene's stored heights while keeping its scene id (from #223). */
    synchronized void wallpaperSaved() {
        measured.clear();
        solvedHeights.clear();
        ownerChanged();
    }

    synchronized void ownerChanged() {
        attempts.clear();
        exhaustedAt.clear();
        rearms.clear();
    }

    private java.util.function.LongSupplier clock = System::currentTimeMillis;

    void clock(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    private long now() {
        return clock.getAsLong();
    }
}
