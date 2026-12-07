package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * Round 12: the shade pulled or open over the lock screen. The clock slides and fades with it; its
 * Depth decision is the idle one meanwhile (measured on the moving outlines it switched between
 * subject, landscape and none at every pull). A new wallpaper's masks are still measured.
 */
final class ShadeOverLock {
    private ShadeOverLock() {}

    static volatile boolean on;

    static boolean depthFrozen(boolean shadeOverLock, boolean sameMode, boolean sameMasks) {
        return shadeOverLock && sameMode && sameMasks;
    }
}
