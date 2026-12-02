package io.github.igorcv88.oneuiliquidglass.clock;

/**
 * Adaptativo: the notification stack placed below the subject's head, neck and collar (pure
 * geometry, in the stack's coordinates, which are the display's on the portrait lock screen).
 *
 * <p>R19 (R18 logs + screenshots):
 * <ul>
 *   <li>The obelisk photo gave head=934..1494, which is the chin. The stack started on the chin.</li>
 *   <li>The sea photo gave 710..2309. Hair, beard and shoulders widen monotonically, so the "widest
 *       head row" was the shoulders. That result was only right by overflow.</li>
 * </ul>
 *
 * <p>The protected region is now built from the head's own scale ({@link #region}):
 * <ul>
 *   <li>head width: the widest row while the subject is still no taller than it is wide from its
 *       top (hair and face only, never the shoulders);</li>
 *   <li>chin: the narrowest row between 0.8 and 1.8 head widths below the top, before the shoulders
 *       (width over 1.4 head widths); without a clear narrowing, 1.3 head widths;</li>
 *   <li>collar: half a head height below the chin, or the shoulders' onset if lower, at most 0.7
 *       head heights;</li>
 *   <li>margin: a tenth of the head height (scales with how large the subject is framed), never
 *       under 0.6 % of the screen.</li>
 * </ul>
 */
final class NotificationPlacement {
    /** A head narrower than this (fraction of the screen height) is not a credible estimate. */
    static final float MIN_HEAD = .03f;
    /** Leading rows narrower than this fraction of the subject's widest row are noise (hair strands). */
    static final float NOISE = .15f;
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

    /** Protected region from the mask's widths per row (px), sampled every {@code step} px from {@code top}. */
    static Region region(int[] widths, float top, float step, float height) {
        if (widths == null || widths.length == 0 || !(step > 0)) return NONE;
        int widest = 0;
        for (int w : widths) widest = Math.max(widest, w);
        if (widest <= 0) return NONE;
        // R20 (A3: an 8 px "head" from a thin strand above the subject): noise rows are skipped.
        int first = -1;
        for (int i = 0; i < widths.length; i++) if (widths[i] >= NOISE * widest) { first = i; break; }
        if (first < 0) return NONE;
        float y0 = top + first * step;
        // Head width: rows within one running head width of the top (hair and face, not shoulders).
        float head = 0;
        for (int i = first; i < widths.length; i++) {
            float y = top + i * step - y0;
            if (head > 0 && y > head) break;
            head = Math.max(head, widths[i]);
        }
        if (!(head >= MIN_HEAD * height)) return NONE;
        // Chin: the narrowest row in the neck window, before the shoulders widen.
        int chin = -1, shoulders = -1;
        for (int i = first; i < widths.length; i++) {
            float y = top + i * step - y0;
            if (y < .8f * head) continue;
            if (y > 1.8f * head) break;
            if (widths[i] > 1.4f * head) { shoulders = i; break; }
            if (chin < 0 || widths[i] < widths[chin]) chin = i;
        }
        float chinY = chin >= 0 && widths[chin] < .92f * head ? top + chin * step : y0 + 1.3f * head;
        if (shoulders < 0) {
            for (int i = first; i < widths.length; i++) {
                if (top + i * step > chinY && widths[i] > 1.4f * head) { shoulders = i; break; }
            }
        }
        float headHeight = Math.max(step, chinY - y0);
        float collar = chinY + .5f * headHeight;
        if (shoulders >= 0) collar = Math.max(collar, top + shoulders * step);
        collar = Math.min(collar, chinY + .7f * headHeight);
        float margin = Math.max(MIN_MARGIN * height, .1f * headHeight);
        return new Region(y0, chinY, collar, collar + margin);
    }

    private NotificationPlacement() {}
}
