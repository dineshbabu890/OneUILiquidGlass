package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * The body brightness of a card while the shade is pulled or open over the lock screen: the lock
 * screen's own.
 *
 * <p>The compositor's lock-screen material lights the card's body (sfhook/refract.h: the flattening
 * toward kglevel, or Clear Glass' veil and kclift). The shade's surface has none of it, and its own
 * Body brightness (shadebodylift) is weaker and fades over a bright backdrop: captures of 28/12 read the
 * body 12 levels above the wallpaper on the lock screen and about 1 below in the shade over it, the
 * step falling in one frame of the pull. Over the lock screen the shade's cards take the lock screen's
 * light instead (owner's request, 28/12); the unlocked shade keeps its own.
 */
public final class LockedPullBody {
    private static final LockedPullBody NONE = new LockedPullBody(false, 0f, 0f, 0f, 0f, 0f);

    private final boolean on;
    private final float pull, level, knee, dim, lift;

    private LockedPullBody(boolean on, float pull, float level, float knee, float dim, float lift) {
        this.on = on; this.pull = pull; this.level = level; this.knee = knee; this.dim = dim; this.lift = lift;
    }

    /** No compositor lens compiled: the lock screen's cards carry no light to keep. */
    static LockedPullBody none() { return NONE; }

    /** The established material (oulg_material): a capped share of the distance to the level. */
    static LockedPullBody base(float flat, float cap, float level, float tone, float dim) {
        return new LockedPullBody(true, flat * Math.min(1f, cap), level, tone, dim, 0f);
    }

    /** Clear Glass (oulg_material_clear): the veil toward the level, then the lift. */
    static LockedPullBody clear(float veil, float level, float knee, float dim, float lift) {
        return new LockedPullBody(true, veil, level, knee, dim, lift);
    }

    /** The share left {@code sinceMs} after the card stopped being over the lock screen (an unlock under the open shade). */
    static float fade(long sinceMs, float durationMs) {
        return sinceMs < 0 || !(durationMs > 0f) ? 0f : Math.max(0f, 1f - sinceMs / durationMs);
    }

    /**
     * Moves the shade's own body light toward the lock screen's, by weight.
     *
     * @param backdrop what is behind the card
     * @param layers   the colours a lock-screen card draws over the lit backdrop, bottom first
     * @param body     the backdrop under the shade card's own colours, what the light is added to
     */
    void blend(float[] backdrop, int[] layers, float[] body, float weight, float[] light) {
        if (!on || !(weight > 0f)) return;
        for (int i = 0; i < 3; i++) if (!Float.isFinite(backdrop[i]) || !Float.isFinite(body[i])) return;
        float y = BodyLift.luma(backdrop[0], backdrop[1], backdrop[2]);
        float s = Math.min(1f, Math.max(0f, (y - 0.65f) / 0.35f));
        float gain = 1f - knee * s * s * (3f - 2f * s);
        float seen = y * gain, add = pull * (level - seen);
        // Lifting adds light, darkening is a gain, as in the shader.
        float scale = add < 0f ? (seen + add) / Math.max(seen, 1e-3f) : 1f;
        float[] lock = new float[3];
        for (int i = 0; i < 3; i++) {
            float c = (backdrop[i] * gain * scale + Math.max(0f, add)) * (1f - dim);
            lock[i] = lift > 0f ? BodyLift.lift(c, lift) : Math.min(1f, c);
        }
        BodyLift.body(lock, layers, lock);
        // The edge program only adds light: a lock material darker than the shade's body gives none.
        for (int i = 0; i < 3; i++) light[i] += (Math.max(0f, lock[i] - body[i]) - light[i]) * Math.min(1f, weight);
    }
}
