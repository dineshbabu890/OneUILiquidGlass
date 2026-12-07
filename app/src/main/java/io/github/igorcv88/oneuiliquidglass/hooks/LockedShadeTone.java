package io.github.igorcv88.oneuiliquidglass.hooks;

/**
 * Which bar states give the expanded shade the measured (adaptive) tone. The unlocked shade always
 * has it; the shade expanded over the lock screen has it with debug.oulg.lockedshadetone (default
 * on). The lock screen itself (KEYGUARD) never does: its cards keep the lens optics and native tone.
 */
final class LockedShadeTone {
    private LockedShadeTone() {}

    /** The bar's expanded shade takes the measured tone. */
    static boolean adaptiveBar(Integer bar, boolean lockedTone) {
        if (bar == null) return false;
        if (bar == Eligibility.BAR_SHADE) return true;
        return lockedTone && bar == Eligibility.BAR_SHADE_LOCKED;
    }

    /** An opening over the lock screen: measured from its own capture, feeding only the cards. */
    static boolean lockedOpening(Integer bar, Boolean expanded, boolean lockedTone) {
        return lockedTone && Boolean.TRUE.equals(expanded) && bar != null && bar == Eligibility.BAR_SHADE_LOCKED;
    }

    /** What a bar change under an open shade asks for. */
    enum Restart { NONE, LOCKED, UNLOCKED }

    /**
     * An opening that began while the bar still read KEYGUARD becomes a locked opening when the bar
     * turns SHADE_LOCKED; a locked opening unlocked under the open shade measures the app instead.
     */
    static Restart onBarChange(Integer bar, Boolean expanded, boolean lockedTone, boolean adaptive,
                               boolean lockedOpeningActive) {
        if (!adaptive || !Boolean.TRUE.equals(expanded)) return Restart.NONE;
        if (lockedOpening(bar, expanded, lockedTone) && !lockedOpeningActive) return Restart.LOCKED;
        if (bar != null && bar == Eligibility.BAR_SHADE && lockedOpeningActive) return Restart.UNLOCKED;
        return Restart.NONE;
    }
}
