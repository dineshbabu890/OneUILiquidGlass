package io.github.igorcv88.oneuiliquidglass.glass;

/**
 * PR 235 R5e: the closing shade's luminous ghost (EXIT_ADDENDUM, device archive of 10/12, gen 40).
 *
 * <p>Evidence. The requested region alpha followed the rows (ROW_FRAME drawableA 128, 64, 26, 6, 2 at row
 * alpha .50, .25, .10, .02, .00), yet in the recording the cards' regions did not fade: inside a card,
 * with no text, the luma stayed at ~155 and the Laplacian at ~1.0 (blurred, not the sharp app) from
 * row alpha ~.3 down to ~0, and dropped by 27-40 levels in one frame when the material was released
 * (05.27). The rewritten program multiplies the premultiplied sample by the paint alpha
 * ({@code vec4(oulg_sample(...).xyz, 1.0) * outputColor_S0.w}), so the shader composes linearly; what
 * reaches it is not the requested alpha. The device therefore shows the region whole until it is
 * removed, as the round of 16/10 had inferred ("a partly transparent region turns whiter, not
 * fainter"). Why (RenderEngine or the region dispatch) is not known from here; the alpha is not a
 * channel to rely on in the unlocked shade.
 *
 * <p>What is honoured continuously is the panel's own colour (the R5 dim ramp). The ghost is the cards'
 * optical difference from the panel: at matched radii (R5e, structure operator) that is the dim
 * difference, panel 1 - paneldim against the card's 1 - srdim. While the cards leave a closing shade,
 * the panel's dim moves from its own value toward the cards' level with the cards' visibility (the
 * rows' alpha): at rest (visibility 1) it is exactly the approved one; when the rows are gone the card
 * regions equal the panel, so their removal shows nothing. A region whose row is below {@link #ZERO}
 * is removed then (alpha exactly 0), not when the material is released later.
 */
public final class ShadeExitDim {
    private ShadeExitDim() {}

    /** Below this shown alpha a closing card's region is removed (its row's content is not visible). */
    public static final float ZERO = 0.02f;

    /**
     * The panel's dim while the shade's cards are at {@code visible}: its own dim at 1, the cards' dim
     * level at 0 (only when the cards carry it and it is lower), linear in between.
     */
    public static float panelDim(float panelDim, float cardDim, boolean cardsDimmed, float visible) {
        if (!cardsDimmed || cardDim >= panelDim || !(visible < 1f)) return panelDim;
        float v = Math.max(0f, visible);
        return cardDim + (panelDim - cardDim) * v;
    }

    /**
     * The cards' visibility for this frame: the highest row alpha among the shade's region-carrying
     * cards, or the last value when none reported one (the last card released while the shade closes
     * keeps the panel where it was, it does not return to the resting dim).
     */
    public static float visible(float last, float observedMax) {
        if (Float.isNaN(observedMax)) return last;
        return Math.max(0f, Math.min(1f, observedMax));
    }

    /**
     * R5g: the visibility of the frame being drawn, from the row alpha of every card that steers the
     * exit (NaN: that card does not), all read in the same pre-draw; {@link #visible} of their max.
     */
    public static float frameVisible(float last, float[] rows, int n) {
        float max = Float.NaN;
        for (int i = 0; i < n; i++) {
            float a = rows[i];
            if (!Float.isNaN(a)) max = Float.isNaN(max) ? a : Math.max(max, a);
        }
        return visible(last, max);
    }

    /**
     * R5g: a held card's region radius while the panel's blur departs: the panel's applied radius,
     * never above the radius the card was admitted with, and never inside RenderEngine's 1-9 px
     * crossfade (the floor of the matched rule, SemBlurBridge.radiiState); the admitted radius when the
     * panel has none.
     */
    public static int departureRadius(int held, int panel) { return panel > 0 ? Math.min(held, Math.max(MIN_PX, panel)) : held; }
    /** The smallest region radius a refracting card takes (below it RenderEngine crossfades in the sharp backdrop). */
    public static final int MIN_PX = 10;

    /** A closing card's region alpha: exactly 0 once its row is below {@link #ZERO}. */
    public static float regionFade(float fade) { return fade < ZERO ? 0f : fade; }
}
