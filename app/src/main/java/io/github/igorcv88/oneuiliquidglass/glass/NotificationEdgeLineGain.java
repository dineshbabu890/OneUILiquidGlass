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
}
