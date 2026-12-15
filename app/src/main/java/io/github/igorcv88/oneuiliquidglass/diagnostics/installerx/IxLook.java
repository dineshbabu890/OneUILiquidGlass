package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

/**
 * Aesthetic levers of the InstallerX operation dialog only (never the shared package-installer,
 * QS or compositor constants). Each lever has a debug property so it can be compared on the device
 * and reverted without a rebuild; the property is read once per dialog window.
 *
 * <ul>
 *   <li>{@code debug.oulg.ix.dim}: the window dim the system draws behind the dialog. Empty: 0.40
 *   (the dialog asks for 0.60); a number 0..1 sets it; {@code native} leaves the app's value.</li>
 *   <li>{@code debug.oulg.ix.tint}: alpha (0..255) of the dialog's own surface colour over the body
 *   blur. Empty: 32 (previously 64). Lower lets more of the lit backdrop through; no white is added.</li>
 *   <li>{@code debug.oulg.ix.lens}: compositor refraction of the edge region. Empty or {@code high}:
 *   k = 1.108 where the tag can carry it (corner radius below 128 px); {@code base}: k = 0.65 (the
 *   shared {@code edgeTag}).</li>
 *   <li>{@code debug.oulg.ix.body}: empty or {@code popup}: the body region takes the pop-ups'
 *   compositor material (their tag, profile and blur radius: refraction, Clear Glass lift and edge
 *   light as compiled for the heads-up), with no separate edge region; {@code plain}: the earlier
 *   52 px untagged body plus the profile-3 edge region ({@code ix.lens} applies only there).</li>
 * </ul>
 */
final class IxLook {
    static final String DIM = "debug.oulg.ix.dim", TINT = "debug.oulg.ix.tint", LENS = "debug.oulg.ix.lens",
            BODY = "debug.oulg.ix.body";
    static final float DEFAULT_DIM = 0.40f;
    static final int DEFAULT_TINT = 32, BASE_TINT = 64;
    /** Profile-3 fractions: 0.875 decodes to k = 0.65, 0.9375 to k = 1.108 (refract.h OULG_STRENGTH). */
    static final float BASE_FRACTION = 0.875f, HIGH_FRACTION = 0.9375f;

    /** NaN: keep the app's dim. */
    final float dim;
    final int tint;
    final boolean highLens, popup;

    IxLook(float dim, int tint, boolean highLens) { this(dim, tint, highLens, false); }
    IxLook(float dim, int tint, boolean highLens, boolean popup) {
        this.dim = dim; this.tint = tint; this.highLens = highLens; this.popup = popup;
    }

    static IxLook read() {
        return new IxLook(dim(IxGate.read(DIM)), tint(IxGate.read(TINT)), highLens(IxGate.read(LENS)), popup(IxGate.read(BODY)));
    }

    static boolean popup(String v) { return !"plain".equals(v); }

    static float dim(String v) {
        if (v == null || v.isEmpty()) return DEFAULT_DIM;
        if ("native".equals(v)) return Float.NaN;
        try {
            float f = Float.parseFloat(v);
            return f >= 0f && f <= 1f ? f : DEFAULT_DIM;
        } catch (NumberFormatException e) { return DEFAULT_DIM; }
    }

    static int tint(String v) {
        if (v == null || v.isEmpty()) return DEFAULT_TINT;
        try {
            int i = Integer.parseInt(v);
            return i >= 0 && i <= 255 ? i : DEFAULT_TINT;
        } catch (NumberFormatException e) { return DEFAULT_TINT; }
    }

    static boolean highLens(String v) { return !"base".equals(v); }

    /**
     * The edge region's corner radius: floor(r) - 1 + fraction. The compositor reads it as fp16
     * (radius + 0.5); 0.9375 (+0.5 = .4375) needs the 1/16 step, i.e. a value below 128, so larger
     * radii keep 0.875. -1 where no tag can be read at all (as QuickSettingsGlass.edgeTag).
     */
    static float edgeTag(float radius, boolean high) {
        if (!(radius >= 43f && radius < 256f)) return -1f;
        float base = (float) Math.floor(radius) - 1f;
        return base + (high && base + HIGH_FRACTION + 0.5f < 128f ? HIGH_FRACTION : BASE_FRACTION);
    }

    /** Lens strength the compositor decodes from a profile-3 fraction. */
    static float strength(float fraction) {
        return 0.1f + 1.1f * Math.max(0f, Math.min(1f, (fraction - 0.80f) / 0.15f));
    }

    /** The dim to apply, or NaN when the window keeps its own (no dim, already lower, or native). */
    static float target(float current, boolean dimBehind, float wanted) {
        if (!dimBehind || Float.isNaN(wanted) || !(current > wanted)) return Float.NaN;
        return wanted;
    }

    @Override public String toString() {
        return "dim=" + (Float.isNaN(dim) ? "native" : IxFormat.f(dim)) + " tint=" + tint + " lens=" + (highLens ? "high" : "base")
                + " body=" + (popup ? "popup" : "plain");
    }
}
