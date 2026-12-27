package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * Chromatic material resolution for the Quick Settings central grid container.
 *
 * <p>PR #252 suppresses the central grid's SurfaceFlinger Profile 3 region on DZIF to prevent the
 * expansion flash, leaving the central grid's optical bevel, directional wrap, Fresnel lift, and
 * hairline contour entirely on the APK AGSL path ({@code QsCapsuleOptics}). In Display P3 SDR and
 * HDR, the legacy additive {@link LiquidGlassShader#SOURCE} route writes RGB above alpha, which
 * wide-gamut / HDR hardware composition clips or crushes.</p>
 *
 * <p>This resolver reuses {@link MaterialResolver} and the shared premultiplied program
 * ({@link LiquidGlassShader#HDR_EDGE_SOURCE}) for the central grid only:</p>
 * <ul>
 *   <li>sRGB SDR (mode 7 or unknown, HDR ratio &le; 1.01): {@link MaterialResolver#edge(int, boolean)}
 *       mode 0 ({@code SOURCE}, additive) — bit-identical to the approved SDR appearance.</li>
 *   <li>Display P3 SDR (mode 9, HDR ratio &le; 1.01): {@link MaterialResolver#PREMULTIPLIED}
 *       ({@code HDR_EDGE_SOURCE} at exposure 1.0, exact premultiplied composition over {@code under}).</li>
 *   <li>HDR (HDR/SDR ratio &gt; 1.01): {@link MaterialResolver#HDR} ({@code HDR_EDGE_SOURCE} with
 *       linear-light exposure {@link LiquidGlassShader#hdrEdgeGain(float)} and far-side shoulder).</li>
 * </ul>
 *
 * <p>Pure and Android-free so every chromatic state and transition is unit-tested on the JVM.</p>
 */
public final class QsCentralChroma {
    public static final String PROGRAM_SOURCE = "SOURCE";
    public static final String PROGRAM_HDR_EDGE = "HDR_EDGE_SOURCE";

    /** The approved sRGB SDR reference route (mode 0, additive, no under compensation). */
    public static final QsCentralChroma SRGB_DEFAULT = resolve(0, true, -1, 1f, null, 0, true);

    public final int colorMode;
    public final boolean p3Compat;
    public final float displayHdrRatio;
    public final float programGain;
    public final MaterialResolver.Chroma chroma;
    public final MaterialResolver.Edge edge;
    public final float underR, underG, underB;
    public final boolean measuredUnder;

    private QsCentralChroma(int colorMode, boolean p3Compat, float displayHdrRatio,
            float programGain, MaterialResolver.Chroma chroma, MaterialResolver.Edge edge,
            float underR, float underG, float underB, boolean measuredUnder) {
        this.colorMode = colorMode;
        this.p3Compat = p3Compat;
        this.displayHdrRatio = displayHdrRatio;
        this.programGain = programGain;
        this.chroma = chroma;
        this.edge = edge;
        this.underR = underR;
        this.underG = underG;
        this.underB = underB;
        this.measuredUnder = measuredUnder;
    }

    /** Name of the AGSL program executed for this resolved route. */
    public String programName() {
        return edge.program() ? PROGRAM_HDR_EDGE : PROGRAM_SOURCE;
    }

    /**
     * Resolves the central grid's chromatic route.
     *
     * @param selectedMode       diagnostic {@code debug.oulg.edgepremul} mode (0 in production)
     * @param p3CompatEnabled    {@code debug.oulg.p3edgecompat} opt-out gate (true by default)
     * @param activeColorMode    compositor active physical color mode (7 sRGB, 9 Display P3, -1 unknown)
     * @param displayHdrRatio    current display HDR/SDR ratio (&le; 1.01 or non-finite means SDR)
     * @param measuredBackdropRgb optional 3-float measured backdrop sRGB [0..1]; null uses {@link MaterialResolver#DEFAULT_UNDER}
     * @param containerFillArgb  the container's Compose background fill drawn under the optics (0 when clear)
     * @param hdrProgramAvailable false only if {@link LiquidGlassShader#HDR_EDGE_SOURCE} failed to compile
     */
    public static QsCentralChroma resolve(int selectedMode, boolean p3CompatEnabled,
            int activeColorMode, float displayHdrRatio, float[] measuredBackdropRgb,
            int containerFillArgb, boolean hdrProgramAvailable) {
        boolean p3Compat = P3EdgeSelection.eligible(true, p3CompatEnabled, activeColorMode);
        float hdrRatio = Float.isFinite(displayHdrRatio) && displayHdrRatio > 1.01f ? displayHdrRatio : 1f;
        float hdrGain = LiquidGlassShader.hdrEdgeGain(hdrRatio);
        float rawGain = MaterialResolver.programGain(selectedMode, p3Compat, false, hdrGain);
        float programGain = hdrProgramAvailable ? rawGain : 0f;
        MaterialResolver.Edge edge = MaterialResolver.edge(selectedMode, p3Compat, programGain);
        MaterialResolver.Chroma chroma = MaterialResolver.chroma(activeColorMode, hdrRatio);

        float[] base = new float[3];
        boolean measured = measuredBackdropRgb != null && measuredBackdropRgb.length >= 3
                && Float.isFinite(measuredBackdropRgb[0])
                && Float.isFinite(measuredBackdropRgb[1])
                && Float.isFinite(measuredBackdropRgb[2]);
        if (measured) {
            base[0] = clamp01(measuredBackdropRgb[0]);
            base[1] = clamp01(measuredBackdropRgb[1]);
            base[2] = clamp01(measuredBackdropRgb[2]);
        } else {
            base[0] = base[1] = base[2] = MaterialResolver.DEFAULT_UNDER;
        }
        float[] body = new float[3];
        if ((containerFillArgb >>> 24) != 0) {
            BodyLift.body(base, new int[]{containerFillArgb}, body);
        } else {
            body[0] = base[0];
            body[1] = base[1];
            body[2] = base[2];
        }
        float[] under = new float[3];
        MaterialResolver.bodyUnder(edge, base, body, under);
        return new QsCentralChroma(activeColorMode, p3Compat, hdrRatio, programGain, chroma, edge,
                under[0], under[1], under[2], measured);
    }

    /** True when the effective rendering route, exposure, or under-color changed. */
    public boolean sameRenderingAs(QsCentralChroma other) {
        if (other == null) return false;
        return edge == other.edge
                && programGain == other.programGain
                && underR == other.underR
                && underG == other.underG
                && underB == other.underB;
    }

    /** True when the chromatic route or exposure changed (ignoring small backdrop RGB drifts). */
    public boolean sameRouteAs(QsCentralChroma other) {
        if (other == null) return false;
        return chroma == other.chroma
                && edge == other.edge
                && programGain == other.programGain
                && p3Compat == other.p3Compat;
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
