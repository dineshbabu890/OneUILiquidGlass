package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * R18: one clock publishes its refraction all at once.
 *
 * <p>R17c R1 log: after a scene change each numeral got a new contour, and each one's exact field
 * landed on its own (flatMs 81–182 ms). The edge and refraction appeared slot by slot over a blurred
 * body. Here a slot whose field is ready keeps the same transmission-only material as its flat
 * siblings in the same clock, until they are ready, then every slot switches on the same frame.
 *
 * <p>Bounded: once the oldest flat sibling has waited {@link #LIMIT_MS}, the ready slots stop waiting,
 * so a failed or slow raster never holds the whole clock. The approved static-photo path is
 * unaffected: there every field is cached and no sibling is flat.
 */
final class ClockCoherence {
    static final long LIMIT_MS = 500;

    /** Whether a slot whose field is ready holds back its refraction. */
    static boolean hold(boolean selfFlat, int flatSiblings, long oldestFlatMs) {
        return !selfFlat && flatSiblings > 0 && oldestFlatMs >= 0 && oldestFlatMs < LIMIT_MS;
    }

    /** How long until a hold expires on its own. */
    static long remaining(long oldestFlatMs) {
        return Math.max(0, LIMIT_MS - oldestFlatMs);
    }

    private ClockCoherence() {}
}
