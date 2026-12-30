package io.github.igorcv88.oneuiliquidglass.hooks;

import io.github.igorcv88.oneuiliquidglass.glass.QsCentralChroma;

/**
 * When one Quick Settings container is asked to draw again for its colour route.
 *
 * <p>The colour watch compares every bound container with the current route 30 times a second. A
 * bound container that is not on screen (another page of the pager, tiles behind a detail) never
 * draws, so it never matches. Asking on every sample then redrew all the visible containers for as
 * long as the panel stayed open (since #257). One request is enough: Compose keeps the layer
 * dirty and {@code optics()} resolves the route again when it does draw. A few spaced repeats
 * remain for a draw that ran but could not run the shader.</p>
 *
 * <p>Android-free; guarded by the owner's lock.</p>
 */
final class ChromaRedraw {
    static final int MAX_REQUESTS = 5;
    static final long FIRST_RETRY_MS = 100L;

    private QsCentralChroma asked;
    private int requests;
    private long nextAt;

    /** The panel opened again: the next stale comparison asks at once. */
    void reset() { asked = null; requests = 0; nextAt = 0L; }

    /** True when the container has to be invalidated now to show {@code next}. */
    boolean due(QsCentralChroma next, QsCentralChroma drawn, long now) {
        if (same(next, drawn)) { reset(); return false; }
        if (!same(next, asked)) {
            asked = next;
            requests = 1;
            nextAt = now + FIRST_RETRY_MS;
            return true;
        }
        if (requests >= MAX_REQUESTS || now < nextAt) return false;
        nextAt = now + (FIRST_RETRY_MS << requests);
        requests++;
        return true;
    }

    private static boolean same(QsCentralChroma next, QsCentralChroma other) {
        return other != null && next.sameRenderingAs(other) && next.sameRouteAs(other);
    }
}
