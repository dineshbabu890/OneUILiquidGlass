package io.github.igorcv88.oneuiliquidglass.clock;

import android.view.Display;
import android.view.View;

/**
 * Admission of a digit slot, with one reason per cause (the device log used to fold all of them into
 * "ownerOrVisibility").
 *
 * <p>Alpha is deliberately not a cause. Gestures, notifications and the bottom shortcuts animate the
 * clock's alpha (or an ancestor's) on the RenderNode; the recorded glass is multiplied by that alpha
 * exactly like the native paint, so there is no double transparency, and rejecting it re-recorded the
 * slot with the solid native material until the next text change.</p>
 */
final class ClockGate {
    static String view(View view) {
        if (!view.isAttachedToWindow()) return "detached";
        if (!view.isShown()) return "visibility";
        Display display = view.getDisplay();
        if (display == null) return "noDisplay";
        if (display.getDisplayId() != Display.DEFAULT_DISPLAY) return "displayId";
        int state = display.getState();
        // Round 12: the AOD (DOZE, DOZE_SUSPEND) is a phase, not a rejection; off/unknown stay native.
        if (state != Display.STATE_ON && state != Display.STATE_DOZE && state != Display.STATE_DOZE_SUSPEND) {
            return "displayState";
        }
        return null;
    }

    static final String AWAKE = "awake", TRANSITION = "transition", AOD = "aod";

    /**
     * Lifecycle phase of the visible clock (round 12). Samsung collapses the lock clock into the AOD
     * clock when the screen turns off and expands it on wake (the same owner, {@code dozing} and
     * {@code dozeAmount}); round 11 rejected both, so the glass vanished during the animation and in
     * the AOD. Awake: refraction. Transition: refraction while a texture of the current scene is
     * valid, else the discreet material. AOD: the discreet material (no wallpaper pixels are
     * claimed); never the solid fill because of a transient state.
     */
    static String phase(boolean dozing, float dozeAmount, int displayState) {
        if (displayState == Display.STATE_DOZE || displayState == Display.STATE_DOZE_SUSPEND) return AOD;
        if (dozing && dozeAmount >= 1f) return AOD;
        if (dozing || dozeAmount > 0f) return TRANSITION;
        return AWAKE;
    }

    /** Owner widget state; {@code category} is the enum name of the widget category, or null. */
    static String owner(boolean dozing, float dozeAmount, boolean mediaExpanded, String category) {
        if (mediaExpanded) return "mediaExpanded";
        if ("LOCK_SCREEN".equals(category)) return null;
        // An AOD-category clock is admitted only while dozing (its own AOD phase).
        if ("AOD".equals(category) && (dozing || dozeAmount > 0f)) return null;
        return "category";
    }

    /** Reasons that end by themselves; the slot is re-recorded a few times so glass comes back. */
    static boolean transientReason(String reason) {
        return switch (reason) {
            case "visibility", "displayState", "dozeAmount", "mediaExpanded", "keyguard" -> true;
            default -> false;
        };
    }

    // Only for a LOCK_SCREEN owner on STATE_ON. The widget's doze flags can lag
    // the interactive display. Keep material and font-height admission separate.
    static boolean alignDuringWake(String phase, boolean wakeWindow, boolean interactive) {
        return (TRANSITION.equals(phase) && wakeWindow)
                || (interactive && (AOD.equals(phase) || TRANSITION.equals(phase)));
    }

    private ClockGate() {}
}
