package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * Adaptativo: the notification stack below the region the subject keeps clear (pure geometry, in the
 * stack's coordinates, which are the display's on the portrait lock screen). The region comes from
 * {@link SubjectRegion} (native semantic detections); R19's width-profile head estimate is gone.
 */
final class NotificationPlacement {
    static final float MIN_MARGIN = .006f;

    /** Result: the shift added to Samsung's stack start, and the room offered for the cards (or -1: Samsung's). */
    record Plan(float shift, float room, String why) {}

    /** Protected region: subject top, chin, collar, and the clear bottom (collar + margin). */
    record Region(float top, float chin, float collar, float bottom) {
        boolean valid() {
            return !Float.isNaN(top) && !Float.isNaN(bottom) && bottom > top;
        }
    }

    static final Region NONE = new Region(Float.NaN, Float.NaN, Float.NaN, Float.NaN);

    /**
     * @param floor  lowest the stack may end: the face-widget plugin's bottom margin when known
     *               (shortcuts, indication, Now Bar), otherwise Samsung's keyguard bottom padding.
     * @param top    top of the region to keep clear, or NaN without a subject.
     * @param bottom bottom of that region, margin included: the first card starts here.
     * @param need   R20: the least room the cards are offered: one full card, the overflow shelf and
     *               the native gaps, measured on the stack ({@code NotificationAnchor#need}); NaN
     *               when unknown (Samsung's position and capacity then).
     */
    static Plan plan(float stackY, float content, float height, float floor, float top, float bottom, float need) {
        if (!(content > 0) || !(height > 0) || !(floor > stackY)) return new Plan(0, -1, "none");
        // R20: no region identified with confidence: Samsung's own position below the clock.
        if (Float.isNaN(top) || Float.isNaN(bottom) || bottom <= top) return new Plan(0, -1, "noSubject");
        if (stackY >= bottom) return new Plan(0, -1, "clear");
        if (!(need > 0) || floor - stackY < need) return new Plan(0, -1, "noCapacity");
        if (bottom + content <= floor) return new Plan(bottom - stackY, floor - bottom, "belowHead");
        if (floor - bottom >= need) return new Plan(bottom - stackY, floor - bottom, "overflow");
        // The region leaves less than one card and the shelf: the stack starts just high enough,
        // the least overlap with the region's bottom.
        return new Plan(floor - need - stackY, need, "capacity");
    }

    private NotificationPlacement() {}
}
