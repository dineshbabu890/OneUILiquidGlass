package io.github.igorcv88.oneuiliquidglass.glass;

import io.github.igorcv88.oneuiliquidglass.hooks.Eligibility;

/**
 * The single resolution of a notification card's material route (docs/architecture/MATERIAL_RESOLUTION.md).
 *
 * <p>Three independent axes, decided here and nowhere else:</p>
 * <ul>
 *   <li>{@link Surface}: what the card is (heads-up over an app, lock screen card, shade card, pill).
 *       The shade is one surface, locked or not: locking changes only where its backdrop comes from
 *       (the lock wallpaper instead of the app), which the backdrop owners handle.</li>
 *   <li>{@link Chroma}: the display's chromatic environment for this card (sRGB SDR, Display P3 SDR,
 *       HDR with a ratio above 1), from the compositor's active colour mode and the HDR/SDR ratio.</li>
 *   <li>{@link Edge}: how the edge and the body light are written so the result composes like the
 *       approved sRGB route: mode, premultiplied alpha, edge gain, blend, and the composition law of
 *       the body light ({@link Composition}), which decides what the light must compensate.</li>
 * </ul>
 *
 * <p>Pure and allocation-free: renderers ask for the resolved route and execute it; they no longer
 * recompute effective modes, gains or blends on their own.</p>
 */
public final class MaterialResolver {
    private MaterialResolver() {}

    public enum Surface { POPUP, KEYGUARD, SHADE, PILL }

    public enum Chroma { SRGB, P3, HDR }

    /**
     * How the body light reaches the screen. The reference is ADDITIVE (sRGB route, mode 0): RGB above
     * an alpha that does not carry it, so the backdrop is kept and the light added (B + L). The
     * premultiplied routes must cover their light with alpha, which takes the backdrop behind away by
     * the same amount: PLUS (P3 compat modes 2-4) against the backdrop behind the window, SRC_OVER
     * (mode 1 and the shared program) against the whole body under the edge paint (veil and fill included).
     */
    public enum Composition { ADDITIVE, PREMULTIPLIED_PLUS, PREMULTIPLIED_OVER }

    /** The edge route a card draws. Instances are shared constants. */
    public static final class Edge {
        public final int mode;
        public final boolean premulSafe;
        public final float brightness;
        public final boolean plus;
        public final boolean hdr;
        public final Composition composition;

        private final String label;

        private Edge(int mode, boolean premulSafe, float brightness, boolean plus, boolean hdr) {
            this(mode, premulSafe, brightness, plus, hdr, hdr ? "hdr" : "mode" + mode);
        }

        private Edge(int mode, boolean premulSafe, float brightness, boolean plus, boolean hdr, String label) {
            this.label = label;
            this.mode = mode;
            this.premulSafe = premulSafe;
            this.brightness = brightness;
            this.plus = plus;
            this.hdr = hdr;
            this.composition = !premulSafe ? Composition.ADDITIVE
                    : plus ? Composition.PREMULTIPLIED_PLUS : Composition.PREMULTIPLIED_OVER;
        }

        public String blendName() { return plus ? "PLUS" : "SRC_OVER"; }

        /** The shared premultiplied program (PREMULTIPLIED or HDR), not the SOURCE edge. */
        public boolean program() { return mode < 0; }

        @Override public String toString() { return label; }
    }

    /** Edge modes 0-4 (debug.oulg.edgepremul) as the physical calibration fixed them. */
    private static final Edge[] MODES = {
            new Edge(0, false, 1f, false, false),
            new Edge(1, true, 1f, false, false),
            new Edge(2, true, 1f, true, false),
            new Edge(3, true, 1.5f, true, false),
            new Edge(4, true, 1.40f, true, false),
    };
    /** The shared premultiplied program with HDR exposure (hdrEdgeGain above 1). */
    public static final Edge HDR = new Edge(-1, true, 1f, false, true);
    /**
     * The shared premultiplied program at exposure 1: SDR light written so rgb never exceeds
     * alpha, valid in every display colour mode, composed exactly like the additive sRGB route
     * over the colour under it (exactLight). Replaces P3 compat mode 3 (fixed 1.5x, which is
     * this composition for one under colour, 1/3) where the program can draw.
     */
    public static final Edge PREMULTIPLIED = new Edge(-2, true, 1f, false, false, "premultiplied");

    /**
     * The backdrop the compensation assumes when none is measured: 1/3, the under colour for
     * which the physically calibrated P3 gain (1.5x under PLUS) is exact, 1 / (1 - 1/3).
     */
    public static final float DEFAULT_UNDER = 1f / 3f;

    /**
     * The shared program's exposure for a card, or 0 when it takes the SOURCE edge.
     * <ul>
     *   <li>HDR: the display's gain (hdrGain, from hdrEdgeGain; above 1).</li>
     *   <li>Display P3 SDR: 1, on every surface (a mode 0 edge would be clipped at alpha there).</li>
     *   <li>The lock screen: 1 in every colour mode. Its colour mode follows the lock wallpaper
     *       and SurfaceFlinger switches it (7 to 9) only after the display turns on, so a route
     *       chosen by the sampled mode drew one version and then another on wake. This one is
     *       valid in both modes and needs no sample.</li>
     *   <li>The sRGB shade and pop-ups: 0, the approved additive route (mode 0).</li>
     * </ul>
     * Explicit diagnostic edge modes (edgepremul 1-4) keep their SOURCE route outside HDR.
     */
    public static float programGain(int selectedMode, boolean p3Compatibility, boolean keyguard, float hdrGain) {
        if (hdrGain > 1f) return hdrGain;
        if (selectedMode != 0) return 0f;
        return p3Compatibility || keyguard ? 1f : 0f;
    }

    /** The route for a program exposure the drawable actually draws (0: SOURCE). */
    public static Edge edge(int selectedMode, boolean p3Compatibility, float programGain) {
        if (programGain > 1f) return HDR;
        if (programGain > 0f) return PREMULTIPLIED;
        return edge(selectedMode, p3Compatibility);
    }

    /** The SDR edge route: the selected mode, upgraded to the P3 compat mode only from 0 in P3. */
    public static Edge edge(int selectedMode, boolean p3Compatibility) {
        int mode = P3EdgeSelection.effectiveMode(selectedMode, p3Compatibility);
        return mode >= 0 && mode < MODES.length ? MODES[mode] : MODES[0];
    }

    /**
     * The card's surface. The status bar state decides, as for the optics profile
     * ({@link Eligibility#keyguardOptics(Integer, Boolean, Boolean)}): the expanded locked shade is
     * SHADE although Samsung keeps its rows on keyguard, and SHADE_OPEN fires on the idle keyguard
     * (shadeExpanded true at bar 1), so bar 1 is always KEYGUARD.
     */
    public static Surface surface(Integer barState, boolean pill, Boolean headsUp, Boolean shadeExpanded) {
        if (pill) return Surface.PILL;
        if (barState == null) return Surface.POPUP;
        if (barState == Eligibility.BAR_KEYGUARD) return Surface.KEYGUARD;
        boolean expanded = Boolean.TRUE.equals(shadeExpanded);
        if (barState == Eligibility.BAR_SHADE_LOCKED)
            return expanded || Boolean.TRUE.equals(headsUp) ? Surface.SHADE : Surface.KEYGUARD;
        return expanded ? Surface.SHADE : Surface.POPUP;
    }

    /**
     * The card's backdrop surface, which selects its per-surface parameters (surface.* flags,
     * line gain, glint, body brightness, tone): the shade's shared blur (SHADE) when the row sits in
     * the expanded shade, else a lens card, POPUP over an app (bar 0) or KEYGUARD otherwise; the
     * pill always takes the lock screen's configuration (PILL, config "keyguard").
     *
     * <p>It reads the row's own keyguard flag, and so differs from {@link #surface} (the optics
     * profile, by bar state) only where Samsung's flags lag the bar: a collapsed heads-up row at
     * bar 2 (KEYGUARD here, SHADE for the optics) and an unknown bar state (KEYGUARD here, POPUP
     * there). MaterialResolverTest pins both cases; every other input agrees.</p>
     */
    public static Surface backdropSurface(Integer barState, boolean pill, Boolean shadeExpanded, Boolean rowKeyguard) {
        if (pill) return Surface.PILL;
        if (!Eligibility.lens(barState, shadeExpanded, rowKeyguard)) return Surface.SHADE;
        return barState != null && barState == Eligibility.BAR_SHADE ? Surface.POPUP : Surface.KEYGUARD;
    }

    /** The surface.* configuration key of a backdrop surface. */
    public static String configKey(Surface s) {
        switch (s) {
            case POPUP: return "headsup";
            case SHADE: return "shade";
            default: return "keyguard";
        }
    }

    /** Whether the card's Java edge may take the P3 compat route (every notification card). */
    public static boolean p3Surface(Integer barState, boolean pill) {
        return Eligibility.p3Notification(barState, pill);
    }

    /** Whether the card's Java edge may take the HDR program (the shade, locked or not, and pop-ups). */
    public static boolean hdrSurface(Integer barState, boolean pill) {
        return Eligibility.hdrEdge(barState, pill);
    }

    /** The P3 compat decision from the sampled compositor colour mode. */
    public static boolean p3Compat(Integer barState, boolean pill, boolean p3Enabled, int colorMode) {
        return P3EdgeSelection.eligible(p3Surface(barState, pill), p3Enabled, colorMode);
    }

    /** The HDR/SDR ratio this card's HDR program is given: 1 (off) outside its surfaces. */
    public static float hdrRatio(Integer barState, boolean pill, float displayRatio) {
        return hdrSurface(barState, pill) && Float.isFinite(displayRatio) && displayRatio > 1.01f
                ? displayRatio : 1f;
    }

    /** The chromatic environment, for logs and the validation matrix. */
    public static Chroma chroma(int colorMode, float hdrRatio) {
        if (Float.isFinite(hdrRatio) && hdrRatio > 1.01f) return Chroma.HDR;
        return colorMode == P3EdgeSelection.DISPLAY_P3 ? Chroma.P3 : Chroma.SRGB;
    }

    /**
     * What the body light must compensate on this route, per channel, into {@code out}: nothing on
     * the additive reference; the backdrop behind the window under PLUS; the whole body (backdrop
     * after veil and fill) under premultiplied SRC_OVER. Values are clamped to [0, 0.95] in the shaders.
     */
    public static void bodyUnder(Edge edge, float[] backdrop, float[] body, float[] out) {
        float[] src = edge.composition == Composition.PREMULTIPLIED_PLUS ? backdrop
                : edge.composition == Composition.PREMULTIPLIED_OVER ? body : null;
        for (int i = 0; i < 3; i++) out[i] = src == null || !Float.isFinite(src[i]) ? 0f : src[i];
    }

    /**
     * The light and alpha a premultiplied route writes so the screen gains exactly the additive light
     * {@code light} over an under colour {@code under}, given the alpha {@code a} the route had without
     * it. Mirrors the shaders (SOURCE premultiplied branch, HDR_EDGE_SOURCE) for the tests.
     *
     * <p>Composition: screen = rgb + U (1 - A) (U the under colour as each law sees it). The reference
     * adds L at alpha a. With rgb = E + L', alpha A = max(a, max(E + L')), the screen gains L when
     * L' = L + U (A - a); A is the fixed point of max over channels of the lines E + L + U (A - a),
     * each of slope U &lt; 1, which is the largest of their own fixed points (E + L - U a) / (1 - U).</p>
     *
     * @param edgeRgb the route's own RGB under the alpha a (0 for the HDR program, whose diffusion and
     *                edge are outside the body cover)
     * @return the alpha; {@code outLight} gets L'
     */
    public static float exactLight(float[] light, float[] under, float[] edgeRgb, float a, float[] outLight) {
        float max = Math.max(light[0], Math.max(light[1], light[2]));
        float alpha = a;
        if (max > 0f) {
            for (int i = 0; i < 3; i++) {
                float u = Math.min(0.95f, Math.max(0f, under[i]));
                alpha = Math.max(alpha, (edgeRgb[i] + light[i] - u * a) / (1f - u));
            }
        }
        // Alpha 1 already takes the whole under colour away: more would add light the edge never had.
        alpha = Math.min(alpha, 1f);
        for (int i = 0; i < 3; i++) {
            float u = Math.min(0.95f, Math.max(0f, under[i]));
            outLight[i] = max > 0f ? light[i] + u * (alpha - a) : light[i];
        }
        return alpha;
    }
}
