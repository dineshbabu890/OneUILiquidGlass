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

    /**
     * The panel's blur radius past which the shade is being pulled over the lock screen. On the
     * idle lock screen the panel is "expanded" too (shadeExpanded true, bar 1, radius 0), so the
     * pull is told by the panel's own blur: R10 collection, 9 -> 28 -> 52 within the first ~70 ms
     * of the pull, ~110 ms before BAR_STATE 2.
     */
    static final int PULL_RADIUS = 4;

    static boolean engagedRadius(int nativeRadius) { return nativeRadius > PULL_RADIUS; }

    /**
     * Round 11: the shade over the lock screen is the unlocked shade's surface: the locked shade
     * (bar 2, expanded) and the pull that leads to it (bar 1 with the panel's blur engaged).
     */
    static boolean lockedOpening(Integer bar, Boolean expanded, boolean lockedTone, boolean panelEngaged) {
        if (!lockedTone || !Boolean.TRUE.equals(expanded) || bar == null) return false;
        if (bar == Eligibility.BAR_SHADE_LOCKED) return true;
        return bar == Eligibility.BAR_KEYGUARD && panelEngaged;
    }

    /**
     * Whether a card stays the lock screen's while the shade is pulled and open over the lock screen: one
     * material from rest to open. Handing it to the shade's changed blur, refraction, body light and edge
     * in one frame, and the app cannot reproduce the compositor's light, which is per pixel (28/12/2026
     * captures: +10 codes over dark water, -6 over a light shirt, a wider lit edge). The region blurs the
     * panel's image again, so the panel's own blur still builds up under the lens.
     *
     * <p>Every decision of the card then reads the lock screen (heldBar, heldRow), so it is drawn exactly
     * as at rest, whoever draws its edge: kgsharedoptics is on by default, and the compositor alone does
     * not own it. The media player keeps its approved look.
     */
    static boolean holdsLock(boolean overLock, boolean pill, boolean mediaRow, boolean lockSurface, boolean lockLens,
                             boolean live, boolean compositorLens) {
        return overLock && !pill && !mediaRow && lockSurface && lockLens && !live && compositorLens;
    }

    /** The bar a card's material is resolved for: the lock screen's while held, else surfaceBar's. */
    static Integer heldBar(boolean held, Integer surfaceBar) {
        return held ? Integer.valueOf(Eligibility.BAR_KEYGUARD) : surfaceBar;
    }

    /** The row's keyguard flag as its material reads it. */
    static Boolean heldRow(boolean held, Boolean rowFlag, boolean shadeSurfaceOverLock) {
        return held ? Boolean.TRUE : rowKeyguard(rowFlag, shadeSurfaceOverLock);
    }

    /** The shade is open over the lock screen with its blur on, not a pull on its way (bar 1). */
    static boolean restsOpen(Integer bar, int nativeRadius) {
        return bar != null && bar == Eligibility.BAR_SHADE_LOCKED && engagedRadius(nativeRadius);
    }

    /** As {@link #lockedOpening(Integer, Boolean, boolean, boolean)} without the pull (bar 2 only). */
    static boolean lockedOpening(Integer bar, Boolean expanded, boolean lockedTone) {
        return lockedOpening(bar, expanded, lockedTone, false);
    }

    /**
     * The bar every material decision of a card is resolved for: the unlocked shade's (BAR_SHADE)
     * while the shade is open over the lock screen, so the card takes the same surface, optics,
     * composition, edge, tone and body light as in the unlocked shade; the bar itself elsewhere.
     */
    static Integer surfaceBar(Integer bar, Boolean expanded, boolean lockedTone, boolean panelEngaged) {
        return lockedOpening(bar, expanded, lockedTone, panelEngaged) ? Integer.valueOf(Eligibility.BAR_SHADE) : bar;
    }

    /** Samsung keeps mOnKeyguard on rows moved into the locked shade: on the shade surface it reads false. */
    static Boolean rowKeyguard(Boolean rowFlag, boolean shadeSurfaceOverLock) {
        return shadeSurfaceOverLock ? Boolean.FALSE : rowFlag;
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

    /**
     * Round 12: the shade over the lock screen reads the whole wallpaper, not the rows under the
     * stack: the material no longer depends on where the cards fall on the photo, and the
     * opening's provisional reading is its final one.
     */
    static boolean wallpaperBasis(boolean lockedOpening) {
        return lockedOpening;
    }

    /**
     * Round 12c: the wallpaper basis reads the photo itself, but the card sits over the panel's
     * blur and its dim, a little darker than the photo; the body weight of a locked opening is
     * raised by this factor (bounded at 1) to meet the unlocked shade (device feedback, 07/12:
     * "um pouco mais escuras, muito pouca a diferença"). The unlocked shade is untouched.
     */
    static final float LOCKED_BODY_GAIN = 1.15f;

    static float bodyWeight(float weight, boolean wallpaperBasis) {
        if (!Float.isFinite(weight)) return 0f;
        return wallpaperBasis ? Math.min(1f, weight * LOCKED_BODY_GAIN) : weight;
    }

    /** Round 12: while the shade is pulled or open over the lock screen the clock keeps its idle Depth. */
    static boolean clockFrozen(Integer bar, boolean panelEngaged) {
        if (bar == null) return false;
        return bar == Eligibility.BAR_SHADE_LOCKED || (bar == Eligibility.BAR_KEYGUARD && panelEngaged);
    }
}
