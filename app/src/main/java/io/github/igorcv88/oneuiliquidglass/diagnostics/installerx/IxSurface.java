package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/** Only application dialogs. Popups, activity content and embedded sheets keep the app theme. */
final class IxSurface {
    static boolean operation(String owner) {
        return "com.rosan.installer.ui.activity.InstallerActivity".equals(owner)
                || "com.rosan.installer.ui.activity.UninstallerActivity".equals(owner)
                || "com.rosan.installer.ui.activity.SessionConfirmActivity".equals(owner);
    }

    static String role(String kind, int depth, float w, float h, int host, float d, float r, boolean path) {
        if (!"dialog".equals(kind) || host <= 0 || d <= 0 || w > host+1 || w < 104*d
                || (!path && (r <= 0 || 2*r >= Math.min(w,h)-1))) return null;
        if (depth <= 5 && w >= .85f*host && h >= 80*d) return path ? "sheet" : "dialog";
        return null;
    }

    static final int ABOVE = 1, LEFT = 2;

    // A shared edge belongs only to the lower or right-hand action, including RTL layouts.
    static int neighbor(int x, int y, int w, int h, int sx, int sy, int sw, int sh, int gap) {
        if (sw <= 0 || sh <= 0) return 0;
        int dx = x-sx-sw, dy = y-sy-sh;
        if (dx >= 0 && dx <= gap && Math.abs(y-sy) <= 1 && Math.abs(h-sh) <= 1) return LEFT;
        if (dy >= 0 && dy <= gap && Math.abs(x-sx) <= 1 && Math.abs(w-sw) <= 1) return ABOVE;
        return 0;
    }

    static boolean action(float width, float height, float parentWidth, float d) {
        return d > 0 && height >= 40*d && height <= 64*d && width >= 2*height
                && width >= .35f*parentWidth && width < parentWidth;
    }
}
