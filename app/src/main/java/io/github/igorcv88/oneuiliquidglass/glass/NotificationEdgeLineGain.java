package io.github.igorcv88.oneuiliquidglass.glass;

/** Picks the outer hairline light gain for notification cards, never for pills or other live surfaces. */
public final class NotificationEdgeLineGain {
    private NotificationEdgeLineGain() {}

    public static float select(boolean notification, boolean popup, boolean lockscreen,
                               float popupGain, float lockscreenGain, float shadeGain) {
        if (!notification) return 1f;
        return popup ? popupGain : lockscreen ? lockscreenGain : shadeGain;
    }

    /** The outer line's basal light for the same surface; 0 (none) for pills and other surfaces. */
    public static float selectBase(boolean notification, boolean popup, boolean lockscreen,
                                   float popupBase, float lockscreenBase, float shadeBase) {
        if (!notification) return 0f;
        return popup ? popupBase : lockscreen ? lockscreenBase : shadeBase;
    }

    /**
     * The Java edge's diffusion gain: only shade notification cards that the compositor does not
     * tag (profile 2 carries its own, backdrop-driven diffusion); 0 everywhere else.
     */
    public static float selectDiffusion(boolean notification, boolean popup, boolean lockscreen,
                                        boolean compositorShade, float shadeDiffuse) {
        if (!notification || popup || lockscreen || compositorShade) return 0f;
        return shadeDiffuse;
    }

    /**
     * Whether the compositor owns this shade card's edge diffusion: profile 2 as the tone map
     * (sfrefract + shadetone 1, its own diffusion), or, optics 29, a card the unlocked-shade refraction
     * tagged while the compositor draws its rim (sf.clear rm:1). Per card: a card the refraction did
     * not admit (or a library without the rim) keeps the module's diffusion, so the edge is never
     * lit twice and never left unlit.
     */
    public static boolean compositorShadeLight(boolean sfRefract, boolean shadeTone, boolean rimCompiled,
                                               boolean cardRefracting) {
        return (sfRefract && shadeTone) || (rimCompiled && cardRefracting);
    }

    /**
     * Body brightness (BodyLift): shade notification cards only, locked or unlocked, and only once
     * this opening's backdrop was measured (shadetone 3, and lockedshadetone over the lock screen);
     * 0 everywhere else, and on shade routes that measure nothing (shadetone 0, 1, 2).
     */
    public static float selectBodyLift(boolean notification, boolean popup, boolean lockscreen,
                                       boolean measured, float lift) {
        if (!notification || popup || lockscreen || !measured || !(lift > 0f)) return 0f;
        return Math.min(lift, BodyLift.MAX);
    }
}
