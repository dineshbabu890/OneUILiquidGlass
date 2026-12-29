package io.github.igorcv88.oneuiliquidglass.hooks;

/** Glass applies to every notification surface (heads-up, shade, lockscreen); state reads only gate safety. */
public final class Eligibility {
    private Eligibility() {}
    public static boolean glass(boolean enabled, boolean attached, boolean hardware) {
        return reason(enabled, attached, hardware) == null;
    }
    /**
     * First condition that keeps native rendering, or null when glass may render. A pressed,
     * focused or hovered row keeps its glass: handing it back to the native background flashed
     * Samsung's dark card on every tap, and a drag on the lockscreen left the row focused (dark)
     * until the next tap, toggling it while the finger moved.
     */
    public static String reason(boolean enabled, boolean attached, boolean hardware) {
        if (!enabled) return "disabled";
        if (!attached) return "detached";
        if (!hardware) return "software";
        return null;
    }
    /** StatusBarState.SHADE: unlocked, the shade over an app or the home screen. */
    public static final int BAR_SHADE = 0;
    /** StatusBarState.KEYGUARD: the lockscreen, shade not pulled down. */
    public static final int BAR_KEYGUARD = 1;
    /** StatusBarState.SHADE_LOCKED: the shade pulled down over the keyguard. */
    public static final int BAR_SHADE_LOCKED = 2;
    /** Color-mode selection is independent of keyguard; the popup watcher remains unlocked-only. */
    public static boolean p3Notification(Integer state, boolean pill) {
        return !pill && state != null
                && (state == BAR_SHADE || state == BAR_KEYGUARD || state == BAR_SHADE_LOCKED);
    }
    /**
     * HDR edge light (PR #226): the shade's cards, unlocked and, since the locked shade's tone
     * work, pulled down over the keyguard. The bare lock screen keeps the compositor's light
     * (profile 1). The display's HDR/SDR ratio decides whether it is drawn at all, so Display P3
     * SDR (ratio 1) keeps the P3 compat route.
     */
    public static boolean hdrEdge(Integer state, boolean pill) {
        return !pill && state != null && (state == BAR_SHADE || state == BAR_SHADE_LOCKED);
    }
    /** R18: how long after the display turns on a lock-screen card's fade is the wake fade-in. */
    public static final long WAKE_FADE_MS = 1200;

    /**
     * Whether a card in motion loses its compositor refraction tag until it settles. A scaled region
     * always does (its size and radius reach the compositor fractional, and the tag matched on some
     * frames only). A fade does, except on the lock screen while it is waking: there the region
     * keeps its geometry, and dropping the tag showed the blurred body before the edge.
     */
    public static boolean untagMotion(boolean scaled, boolean fading, boolean locked, boolean waking) {
        return scaled || (fading && !(locked && waking));
    }

    /**
     * Whether a scaled row gives up its compositor region: a group's child drawn as a sliver under the
     * collapsed group (0.92 x 1.0) and, outside the shade, any other row squeezed on one axis. A row
     * scaled alike on both axes keeps it: the touch feedback (0.99) took the whole lens away, blur,
     * refraction, body light and lit edge, for as long as the finger was down (28/12/2026 captures). So does
     * a group's child off the shade: the card a collapsed group shows on the lock screen is its first child.
     */
    public static boolean suspendScaled(boolean groupChild, Integer surfaceBar, float sx, float sy) {
        if (Math.abs(sx - 1f) <= 0.005f && Math.abs(sy - 1f) <= 0.005f) return false;
        if (surfaceBar != null && surfaceBar == BAR_SHADE) return groupChild;
        return Math.abs(sx - sy) > 0.005f;
    }

    /**
     * The share of its lens a group's child shows while the group opens from the lock screen: 0 as a sliver
     * under the card above, whole once half of it is out. {@code top} and {@code aboveBottom} are in the
     * group's coordinates; {@code clipBottom} is what the group still cuts from it (a region is not cut).
     */
    public static float childExposure(float top, float height, float clipBottom, float aboveBottom) {
        if (!(height > 0f)) return 1f;
        float shown = (height - Math.max(0f, clipBottom) - Math.max(0f, aboveBottom - top)) / height;
        return Math.max(0f, Math.min(1f, (shown - 0.125f) / 0.375f));
    }

    /**
     * Whether a card of the expanded shade takes its blur from the drawable. A heads-up over an app keeps
     * the Samsung path; over the lock screen its card is already on the drawable, and changing path when
     * the pull begins rebuilt the material under the finger.
     */
    public static boolean shadeDrawable(Integer surfaceBar, Boolean expanded, boolean headsUp, boolean overLock) {
        return surfaceBar != null && surfaceBar == BAR_SHADE && Boolean.TRUE.equals(expanded) && (!headsUp || overLock);
    }

    public static boolean locked(Integer state) {
        return state != null && (state == BAR_KEYGUARD || state == BAR_SHADE_LOCKED);
    }
    /** Retain only an inactive, reusable compositor region during a genuine sleep transition. */
    public static boolean parkWake(boolean locked, boolean enabled, boolean attached,
                                   boolean sameWindow, boolean reusable, boolean leaving,
                                   boolean sleeping, boolean alreadyParked) {
        return locked && enabled && attached && sameWindow && reusable && !leaving
                && (sleeping || alreadyParked);
    }
    /**
     * Whether a Samsung-blur card carries the compositor lens (and its lighter blur). Cards in the
     * expanded shade stay diffuse. On the lockscreen the status bar state decides, not the row: a
     * partial pull-down marks rows off the keyguard and leaves them so after the shade springs back,
     * which turned lockscreen cards into heavily blurred (dark) shade cards until the next tap.
     */
    public static boolean lens(Integer barState, Boolean shadeExpanded, Boolean keyguard) {
        if (barState != null && barState == BAR_KEYGUARD) return true;
        return !sharedBackdrop(shadeExpanded, keyguard, barState);
    }
    /**
     * Whether a lens card takes the lockscreen optics profile, by the status bar state like
     * {@link #lens}. On the idle lockscreen every card does, a heads-up included: a notification
     * arriving there is still in its heads-up state while it enters the stack, and taking the
     * heads-up material for that time made it arrive as one material and switch to the lockscreen
     * one when the state ended. In the shade over the lockscreen a heads-up keeps the established
     * material, as it does over apps (bar state 0: never this profile).
     */
    public static boolean keyguardOptics(Integer barState, Boolean headsUp) {
        if (barState == null) return false;
        if (barState == BAR_KEYGUARD) return true;
        return barState == BAR_SHADE_LOCKED && !Boolean.TRUE.equals(headsUp);
    }
    /** The expanded locked shade uses shade optics, even when the row remains on keyguard. */
    public static boolean keyguardOptics(Integer barState, Boolean headsUp, Boolean shadeExpanded) {
        if (barState != null && barState == BAR_SHADE_LOCKED && Boolean.TRUE.equals(shadeExpanded))
            return false;
        return keyguardOptics(barState, headsUp);
    }
    /**
     * The opt-in KG experiment reuses Now Bar's Java edge shader on tagged KG notification rows.
     * Other rows, including the expanded locked shade, retain the original edge owner.
     */
    public static boolean compositorOwnsEdge(boolean tagged, boolean sfOpticsConfirmed,
                                             boolean keyguardProfile, boolean lens, boolean kgSharedOptics) {
        return tagged && sfOpticsConfirmed && !(keyguardProfile && lens && kgSharedOptics);
    }
    /** Diagnostic label only; unknown firmware state does not block rendering. */
    public static String surface(Boolean headsUp, Boolean keyguard, Boolean shadeExpanded) {
        if (Boolean.TRUE.equals(headsUp)) return "headsup";
        if (Boolean.TRUE.equals(keyguard)) return "lockscreen";
        if (Boolean.TRUE.equals(shadeExpanded)) return "shade";
        return "unknown";
    }
    /**
     * Rows in the expanded shade sit on the shade's own scrim and blur, heads-up rows included: a
     * notification arriving while the shade is open is a heads-up row (unpinned) drawn in the shade.
     * Keyguard rows have the wallpaper behind; unknown keyguard state keeps a real backdrop.
     */
    public static boolean sharedBackdrop(Boolean shadeExpanded, Boolean keyguard) {
        return Boolean.TRUE.equals(shadeExpanded) && Boolean.FALSE.equals(keyguard);
    }
    /** Samsung may retain mOnKeyguard=true after a row moves into the locked shade. */
    public static boolean sharedBackdrop(Boolean shadeExpanded, Boolean keyguard, Integer barState) {
        return Boolean.TRUE.equals(shadeExpanded)
                && ((barState != null && barState == BAR_SHADE_LOCKED)
                    || Boolean.FALSE.equals(keyguard));
    }
    /**
     * Rows with an app or the wallpaper directly behind the shade window, which a capture that
     * excludes that window shows: lockscreen rows, and heads-up rows while the shade is not open.
     */
    public static boolean captureSurface(Boolean headsUp, Boolean keyguard, Boolean shadeExpanded) {
        if (sharedBackdrop(shadeExpanded, keyguard)) return false;
        if (Boolean.TRUE.equals(keyguard)) return true;
        return Boolean.TRUE.equals(headsUp) && !Boolean.TRUE.equals(shadeExpanded);
    }
    /**
     * Whether a card's text may carry the module's tone (veil and halo) this frame: only while glass
     * is drawn for it, the module is enabled, the card is eligible and its material has not failed.
     * Anything else is the native background, whose text keeps SystemUI's own look.
     */
    public static boolean textTone(boolean enabled, boolean hasGlass, boolean glassFailed, boolean eligible) {
        return enabled && hasGlass && !glassFailed && eligible;
    }
    /**
     * Whether a pre-open capture may stand for the backdrop of a shade opening: it was taken for the
     * gesture that is the current one (no touch went down since), that gesture is still down or
     * lifted at most liftMs ago (a fling), and the capture is at most maxAgeMs old. A tap at the top
     * followed by an app switch and a launcher pull-down, or a cancelled pull followed by a new one,
     * gets a fresh capture.
     */
    public static boolean preOpenValid(long gridGesture, long currentGesture, boolean lifted, long liftedAgo, long ageMs, long liftMs, long maxAgeMs) {
        return gridGesture == currentGesture && (!lifted || liftedAgo <= liftMs) && ageMs >= 0 && ageMs <= maxAgeMs;
    }
}
