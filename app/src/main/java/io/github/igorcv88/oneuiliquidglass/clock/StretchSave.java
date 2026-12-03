package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Rect;

/**
 * R21: what Samsung's stretch manager saves, and the solver's result placed so it is accepted.
 *
 * <p>Confirmed in the AOD decompile:
 * <ul>
 *   <li>{@code aod.ws3} (runStretchMeasureProcess) saves the solver's {@code rt0.k} only when it
 *       lies inside the movable area {@code KeyguardClockPositionManager.J.e} (the rule below),
 *       otherwise "skip invalid stretch save";</li>
 *   <li>{@code aod.ut0.a} places that rect from the measured clock's top (Samsung's movable top)
 *       growing down, and saves {@code rt0.h = (movable.bottom - clock.bottom) / movable.height}
 *       as the bottom margin ratio the position item anchors the clock with.</li>
 * </ul>
 * R20 grew the clock by the freed height in Samsung's frame (L4: 306..1323), so the save was
 * refused and the 50 % heights stayed. Now the movable area itself starts at the freed top
 * ({@link LockLayout#area}), and the solved rect is placed there: one geometry for the solver, the
 * validation, the saved bundle and the drawing.
 */
final class StretchSave {
    record Placed(Rect clock, float bottomRatio) {}

    /** aod.ws3: rect7 == null || rect7 inside rect6 (each edge). */
    static boolean accepted(Rect clock, Rect movable) {
        return clock == null || (clock.left >= movable.left && clock.top >= movable.top && clock.right <= movable.right
                && clock.bottom <= movable.bottom);
    }

    /**
     * The solver's rect (Samsung's frame: top at Samsung's movable top) moved up by the freed
     * height, and ut0's bottom ratio recomputed against the movable area the manager checks.
     */
    static Placed place(Rect solved, Rect movable, int freed) {
        Rect clock = new Rect(solved);
        if (freed > 0) clock.offset(0, -freed);
        float gap = Math.max(0, movable.bottom - clock.bottom);
        float ratio = movable.height() > 0 ? Math.min(1f, gap / movable.height()) : 0f;
        return new Placed(clock, ratio);
    }

    private StretchSave() {}
}
