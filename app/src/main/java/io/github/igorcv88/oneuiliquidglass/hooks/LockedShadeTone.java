package io.github.igorcv88.oneuiliquidglass.hooks;

/**
 * Which bar states give the expanded shade the measured (adaptive) tone, and what an unlock under
 * the open shade starts.
 *
 * <p>Round 9: only the unlocked shade measures. The shade expanded over the lock screen keeps the
 * lock screen's resolved material ({@link KeyguardMaterialHold}, debug.oulg.lockedshadetone 1) or,
 * with 0, SystemUI's native locked shade; neither measures the wallpaper behind the cards. The
 * adaptive locked tone of rounds 5 to 8 decided the material again on the region each card moved
 * to, and was rejected on the device (R8, generations 14 and 15).</p>
 */
final class LockedShadeTone {
    private LockedShadeTone() {}

    /** The bar's expanded shade takes the measured tone: the unlocked shade only. */
    static boolean adaptiveBar(Integer bar) {
        return bar != null && bar == Eligibility.BAR_SHADE;
    }

    /** What a bar change under an open shade asks for. */
    enum Restart { NONE, UNLOCKED }

    /**
     * A shade held on the lock screen's material and unlocked while open measures the app behind
     * it (a new unlocked opening); the hold hands its cards over when that material is resolved.
     */
    static Restart onBarChange(Integer bar, Boolean expanded, boolean adaptive, boolean lockedSession) {
        if (!adaptive || !Boolean.TRUE.equals(expanded) || !lockedSession) return Restart.NONE;
        return bar != null && bar == Eligibility.BAR_SHADE ? Restart.UNLOCKED : Restart.NONE;
    }
}
