package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * R18: Adaptativo, the notification stack placed below the subject's head (pure geometry, in
 * the stack's coordinates, which are the display's on the portrait lock screen).
 *
 * <p>The region to keep clear is the head, not the subject's whole box. R17c showed it: the box
 * was [358,1094][1436,3116], which would forbid most of the screen. The head comes from the mask's
 * width profile ({@link #headBottom}): the subject's top down to the neck, the first narrowing
 * after the widest head row. When no neck is found, it is capped at 1.5 head widths.
 */
final class NotificationPlacement {
    /** Gap between the head and the first card (fraction of the display height). */
    static final float MARGIN = .012f;
    /** Never fewer px than this offered to the cards: at least one stays reachable (fraction of height). */
    static final float MIN_ROOM = .08f;

    /** Result: the shift added to Samsung's stack start, and the room offered for the cards (or -1: Samsung's). */
    record Plan(float shift, float room, String why) {}

    /**
     * @param floor     lowest the stack may end: the face-widget plugin's bottom margin when known
     *                  (shortcuts, indication, Now Bar), otherwise Samsung's keyguard bottom padding.
     * @param headTop    top of the region to keep clear, or NaN without a subject.
     * @param headBottom bottom of that region.
     */
    static Plan plan(float stackY, float content, float height, float floor, float headTop, float headBottom) {
        if (!(content > 0) || !(height > 0) || !(floor > stackY)) return new Plan(0, -1, "none");
        float lowest = Math.max(0, floor - (stackY + content));
        if (Float.isNaN(headTop) || Float.isNaN(headBottom) || headBottom <= headTop) {
            return new Plan(lowest, -1, "noSubject");
        }
        float target = headBottom + MARGIN * height;
        if (stackY >= target || headBottom <= stackY) return new Plan(0, -1, "clear");
        float room = Math.max(MIN_ROOM * height, floor - target);
        if (target + content <= floor) return new Plan(target - stackY, room, "belowHead");
        // Does not fit below the head: as low as allowed (least overlap with a head above the stack),
        // and fewer cards next layout (Samsung's own overflow shelf) so it can fit.
        return new Plan(lowest, room, "overflow");
    }

    /**
     * Head bottom from the mask's widths per row (px), sampled every {@code step} px from
     * {@code top}. NaN without rows.
     */
    static float headBottom(int[] widths, float top, float step) {
        if (widths == null || widths.length == 0) return Float.NaN;
        int first = -1;
        for (int i = 0; i < widths.length; i++) if (widths[i] > 0) { first = i; break; }
        if (first < 0) return Float.NaN;
        int widest = first;
        int i = first;
        // Up the head: widths grow to the widest head row.
        while (i + 1 < widths.length && widths[i + 1] >= widths[i] * .97f) {
            i++;
            if (widths[i] > widths[widest]) widest = i;
        }
        float head = widths[widest];
        float cap = top + first * step + 1.5f * head;
        // Down to the neck: the narrowest row before the shoulders widen past the head.
        int neck = -1;
        for (int j = widest + 1; j < widths.length; j++) {
            float y = top + j * step;
            if (y > cap) break;
            if (widths[j] > head * 1.25f) break;
            if (neck < 0 || widths[j] < widths[neck]) neck = j;
        }
        if (neck < 0 || widths[neck] > head * .9f) return Math.min(cap, top + (widths.length - 1) * step);
        return top + neck * step;
    }

    private NotificationPlacement() {}
}
