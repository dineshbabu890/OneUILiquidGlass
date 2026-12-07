package io.github.igorcv88.oneuiliquidglass.hooks;

import android.view.View;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.Tuning;
import java.lang.reflect.Method;

/**
 * Round 10: the panel blur under lock screen material (debug.oulg.lockedshadepanel).
 *
 * <p>Collection OULG_PR231_R9, frame by frame: frame 56 (15:01:59.261) still shows the card with
 * the lock screen's material over the sharp wallpaper; frame 57 (59.269), the first frame with the
 * panel blur (SemBlurInfo radius 51 on NotificationShadeWindowView, logged at 59.249), shows the
 * body equal to the panel blur, a faint outline and the text, 27 ms <em>before</em> BAR_STATE 2
 * (59.296), i.e. before round 9's Java route changed anything. BODY_PRESENTED agrees: on an even
 * sea (source p10-p90 0.458-0.482) the body presented 0.449 = source x 0.96, the module's 4 % fill
 * over an unlifted blur; profile 1 would have lifted it to ~0.56. The cards' profile-1 regions are
 * blur regions of the same window as the native panel blur, and the native panel blur covers them
 * (the expanded shade's per-row blur was found invisible under it before, architecture.md,
 * 2026-10-07). Requesting profile 1 was not executing it.</p>
 *
 * <p>While the shade's cards hold the lock screen's material (bar 1 or 2, or an unlock handover),
 * the native panel blur is taken off the view and, with {@link Tuning#PANEL_LAYER}, given to the
 * shade window's own surface as its background blur radius
 * ({@code SurfaceControl.Transaction#setBackgroundBlurRadius}), which RenderEngine draws for the
 * layer before the layer's blur regions; {@link Tuning#PANEL_NONE} drops it;
 * {@link Tuning#PANEL_NATIVE} keeps round 9's behaviour. The unlocked shade (bar 0, no hold)
 * always keeps the native blur.</p>
 */
final class LockedPanelRoute {
    private LockedPanelRoute() {}

    /** The route for the shade window's panel blur now. Pure (tests). */
    static int route(int mode, boolean lockedShadeTone, Integer bar, boolean holdActive) {
        if (!lockedShadeTone || mode == Tuning.PANEL_NATIVE) return Tuning.PANEL_NATIVE;
        boolean locked = bar != null && (bar == Eligibility.BAR_KEYGUARD || bar == Eligibility.BAR_SHADE_LOCKED);
        if (!locked && !holdActive) return Tuning.PANEL_NATIVE;
        return mode == Tuning.PANEL_NONE ? Tuning.PANEL_NONE : Tuning.PANEL_LAYER;
    }

    static String name(int route) {
        return route == Tuning.PANEL_LAYER ? "layer" : route == Tuning.PANEL_NONE ? "none" : "native";
    }

    /** A native request strong enough to be the panel (a pull-down or the bouncer), not a touch ramp. */
    static boolean engaged(int requestedRadius) { return requestedRadius > 4; }

    private static Method setRadius, applyOnDraw;
    private static boolean resolved;
    private static int applied = -1;

    /** The radius last given to the shade window's surface, -1 before the first. */
    static int applied() { return applied; }

    /**
     * Sets the shade window's background blur radius with the view's next frame. Returns false if
     * this firmware has no such path (the caller then logs it; the native blur is kept).
     */
    static boolean apply(View root, int radius) {
        if (root == null) return false;
        if (radius == applied) return true;
        try {
            Object vri = root.getClass().getMethod("getViewRootImpl").invoke(root);
            if (vri == null) return false;
            Object sc = vri.getClass().getMethod("getSurfaceControl").invoke(vri);
            if (!(sc instanceof android.view.SurfaceControl) || !((android.view.SurfaceControl) sc).isValid()) return false;
            if (!resolved) {
                resolved = true;
                setRadius = android.view.SurfaceControl.Transaction.class.getMethod("setBackgroundBlurRadius",
                        android.view.SurfaceControl.class, int.class);
                try { applyOnDraw = vri.getClass().getMethod("applyTransactionOnDraw", android.view.SurfaceControl.Transaction.class); }
                catch (NoSuchMethodException e) { applyOnDraw = null; }
            }
            if (setRadius == null) return false;
            android.view.SurfaceControl.Transaction t = new android.view.SurfaceControl.Transaction();
            setRadius.invoke(t, sc, Math.max(0, radius));
            if (applyOnDraw != null) applyOnDraw.invoke(vri, t); else t.apply();
            applied = Math.max(0, radius);
            root.invalidate();
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Probe.error("LOCKED_PANEL_LAYER_FAILED", e);
            setRadius = null;
            return false;
        }
    }
}
