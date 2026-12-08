package io.github.igorcv88.oneuiliquidglass.glass;

import java.util.Locale;

/**
 * Diagnostic only (MATERIAL_BASIS, trace): what the shade's material decisions would be on one
 * spatial basis of the same capture. Today a shade card mixes three: the text/veil/style decision
 * reads the whole capture ({@code ToneGrid.whole}), the lift's colour the whole capture's colour,
 * and the lift's weight the view's rows ({@code getHeight}, which can exceed the rows the
 * background actually draws). This evaluates the same rules on each basis so a log shows where
 * they disagree; it changes nothing that is drawn.
 */
public final class MaterialBasis {
    private MaterialBasis() {}

    /** sRGB-encoded channel to linear light. */
    static double linear(double c) {
        c = Math.max(0, Math.min(1, c));
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** WCAG relative luminance of an sRGB colour (0-1 per channel). */
    public static double luminance(float[] rgb) {
        return 0.2126 * linear(rgb[0]) + 0.7152 * linear(rgb[1]) + 0.0722 * linear(rgb[2]);
    }

    /** WCAG contrast of white (lightText) or black text over a body of {@code rgb}. */
    public static double contrast(float[] rgb, boolean lightText) {
        double l = luminance(rgb);
        return lightText ? 1.05 / (l + 0.05) : (l + 0.05) / 0.05;
    }

    /**
     * One basis: {@code mean}/{@code p90} luma and {@code rgb} of the rows, evaluated with the
     * shade's rules (VeilMath.classify / need with shadecap, BodyLift.adaptiveWeight and the
     * light-text room under shadecap). {@code layers} are the card's veil and fill (bottom first),
     * as BodyLift.body composes them. Returns one log fragment, prefixed by {@code name}.
     */
    public static String describe(String name, float mean, float p90, float[] rgb, boolean lightText,
                                  float cap, float lift, float styleLo, float styleHi, Boolean scene, int[] layers) {
        if (!Float.isFinite(mean) || mean < 0f || rgb == null) return " " + name + "=none";
        boolean light = VeilMath.classify(mean, scene, styleLo, styleHi);
        float need = VeilMath.need(mean, lightText, cap, lift);
        float weight = BodyLift.adaptiveWeight(mean, p90);
        float[] body = new float[3];
        BodyLift.body(rgb, layers, body);
        float bodyLuma = BodyLift.luma(body[0], body[1], body[2]);
        float room = lightText ? Math.max(cap, bodyLuma) - bodyLuma : Float.NaN;
        boolean swap = light == lightText; // the style change of VeilMath.material (textswap)
        return String.format(Locale.ROOT,
                " %s=mean:%.3f,p90:%.3f,rgb:%.3f/%.3f/%.3f,class:%s,swap:%b,veilNeed:%.3f,weight:%.3f,body:%.3f,capRoom:%.3f,contrastNative:%.2f",
                name, mean, p90, rgb[0], rgb[1], rgb[2], light ? "light" : "dark", swap, need, weight,
                bodyLuma, room, contrast(body, lightText));
    }
}
