package io.github.igorcv88.oneuiliquidglass.clock;

/** Test access to the clock's package-private policy from other packages. */
public final class ClockHooksAccess {
    private ClockHooksAccess() {}
    public static boolean depthFrozen(boolean shade, boolean sameMode, boolean sameMasks) {
        return ShadeOverLock.depthFrozen(shade, sameMode, sameMasks);
    }
}
