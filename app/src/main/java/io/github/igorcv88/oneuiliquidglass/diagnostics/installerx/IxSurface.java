package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/** Only application dialogs. Popups, activity content and embedded sheets keep the app theme. */
final class IxSurface {
    static String role(String kind, int depth, float w, float h, int host, float d, float r, boolean path) {
        if (!"dialog".equals(kind) || host <= 0 || d <= 0 || w > host+1 || w < 104*d
                || (!path && (r <= 0 || 2*r >= Math.min(w,h)-1))) return null;
        if (depth <= 5 && w >= .85f*host && h >= 80*d) return path ? "sheet" : "dialog";
        return null;
    }

    static boolean action(float width, float height, float parentWidth, float d) {
        return d > 0 && height >= 40*d && height <= 64*d && width >= 2*height
                && width >= .35f*parentWidth && width < parentWidth;
    }
}
