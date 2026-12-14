package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/** Geometry in host pixels. Reject pills, tiny controls and full-screen scaffolds. */
final class IxSurface {
    static String role(String kind, int depth, float w, float h, int host, float d, float r, boolean path) {
        if (host <= 0 || d <= 0 || w > host+1 || w < 104*d || h < 48*d
                || (!path && (r <= 0 || 2*r >= Math.min(w,h)-1))) return null;
        if ("sub".equals(kind)) return depth <= 4 && w >= .94f*host ? "menu" : null;
        if ("dialog".equals(kind) && depth <= 5 && w >= .85f*host && h >= 80*d)
            return path ? "sheet" : "dialog";
        if ("activity".equals(kind) && depth >= 8 && w >= .40f*host && h >= 54*d
                && h <= .6f*host && w > 1.5f*h) return "card";
        return null;
    }
}
