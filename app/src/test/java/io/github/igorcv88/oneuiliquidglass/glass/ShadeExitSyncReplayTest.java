package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5g: panel and cards on one exit progress (R5f EXIT trace, gens 15-24).
 *
 * <p>Frame model of the shade window: SystemUI sets the panel's blur (radius, its colour carrying
 * the module's dim) and the rows' alpha; the window's pre-draw then decides each card's region
 * (recorded at its regionFade, withdrawn at exactly 0) and, from R5g, the panel's dim from the same
 * rows. R5f re-applied the panel from a frame callback, i.e. the next frame, with the visibility its
 * cards had reported. Values: paneldim .17 (43/255), srdim .08 (20/255), the departure of gen 19
 * (panel 50 -> 45 -> 24 -> 7 -> 0, rows 1 -> .94 -> .0035 -> 0) and of slower closes and reversals.</p>
 */
public class ShadeExitSyncReplayTest {
    private static final float PANEL = 0.17f, CARD = 0.08f;

    /** The panel's dim alpha at a visibility (the module's exit rule, whole ramp). */
    private static int panelAlpha(float visible) {
        return DimRamp.alpha(ShadeExitDim.panelDim(PANEL, CARD, true, visible), 1f);
    }

    /** One frame: panel radius, rows' alpha. */
    private static final class Frame {
        final int panelPx; final float[] rows;
        Frame(int panelPx, float... rows) { this.panelPx = panelPx; this.rows = rows; }
    }

    /** Per frame: {panel alpha drawn, target alpha for the rows drawn, card radius, panel radius, any card recorded}. */
    private static int[][] run(Frame[] frames, boolean sync, int heldPx) {
        int[][] out = new int[frames.length][];
        float latched = 1f;
        for (int i = 0; i < frames.length; i++) {
            Frame f = frames[i];
            float v = ShadeExitDim.frameVisible(latched, f.rows, f.rows.length);
            // R5f: the panel drawn this frame carries the previous frame's visibility.
            int drawn = sync ? panelAlpha(v) : panelAlpha(latched);
            latched = v;
            int card = sync ? ShadeExitDim.departureRadius(heldPx, f.panelPx) : heldPx;
            boolean recorded = false;
            for (float a : f.rows) recorded |= ShadeExitDim.regionFade(a) > 0f;
            out[i] = new int[] {drawn, panelAlpha(v), card, f.panelPx, recorded ? 1 : 0};
        }
        return out;
    }

    private static Frame[] gen19() {
        return new Frame[] {
            new Frame(50, 1f, 1f, 1f), new Frame(45, .94f, .94f, .94f),
            new Frame(24, .0035f, .0035f, .0035f), new Frame(7, 0f, 0f, 0f), new Frame(0, 0f, 0f, 0f) };
    }

    @Test public void gen19R5fDrewTheRestingPanelUnderWithdrawnCards() {
        int[][] r = run(gen19(), false, 45);
        // Frame 3 of the trace: cards withdrawn (shown .0035), panel 0x2a (42) for visibility .94.
        assertEquals(0, r[2][4]);
        assertEquals(42, r[2][0]);
        assertEquals(20, r[2][1]);
    }

    @Test public void gen19R5gDrawsThePanelForTheRowsOfTheSameFrame() {
        for (int[] f : run(gen19(), true, 45)) assertEquals(f[1], f[0]);
        int[][] r = run(gen19(), true, 45);
        assertEquals(43, r[0][0]);
        assertEquals(20, r[2][0]);
    }

    @Test public void aHeldCardFollowsThePanelRadiusDown() {
        int[][] r = run(gen19(), true, 45);
        assertEquals(45, r[1][2]);
        assertEquals(24, r[2][2]);
        // Never into the 1-9 px crossfade: the matched rule's floor.
        assertEquals(10, r[3][2]);
        // At 0 the panel has no blur and the card's region is withdrawn: the admitted radius is kept.
        assertEquals(45, r[4][2]);
        assertEquals(0, r[4][4]);
        // Never above the radius it was admitted with.
        assertEquals(45, ShadeExitDim.departureRadius(45, 50));
    }

    /** A slower close over an intermediate backdrop, then a reversal (gen 16): rows .76 .49 .28 .12, back to .46. */
    @Test public void slowCloseAndReversalStayInStepAndReturnToRest() {
        Frame[] frames = {
            new Frame(52, 1f, 1f), new Frame(50, .76f, .7f), new Frame(48, .49f, .4f), new Frame(47, .28f, .2f),
            new Frame(46, .12f, .1f), new Frame(45, .28f, .25f), new Frame(49, .46f, .4f), new Frame(50, 1f, 1f) };
        int[][] r = run(frames, true, 50);
        for (int[] f : r) assertEquals(f[1], f[0]);
        assertEquals(43, r[0][0]);
        assertTrue(r[4][0] < r[3][0] && r[3][0] < r[2][0]);
        assertTrue(r[5][0] > r[4][0]);
        assertEquals(43, r[7][0]);
        // Fast close with every card at the panel's radius while it falls, a slower one at matched radii.
        for (int[] f : r) assertTrue(f[2] <= Math.max(f[3], ShadeExitDim.MIN_PX) || f[3] <= 0);
    }

    /** White backdrop, one card swiped sideways (not steering) and one invisible row (NaN, not shown). */
    @Test public void onlySteeringRowsCountAndNoneLeavesTheLastValue() {
        assertEquals(.3f, ShadeExitDim.frameVisible(1f, new float[] {.3f, Float.NaN, .1f}, 3), 1e-6f);
        assertEquals(.3f, ShadeExitDim.frameVisible(.3f, new float[] {Float.NaN, Float.NaN}, 2), 1e-6f);
        assertEquals(.3f, ShadeExitDim.frameVisible(.3f, new float[] {.9f}, 0), 1e-6f);
        // Rows are read per frame: a frame with lower rows than the previous is not held at the old max.
        assertEquals(.05f, ShadeExitDim.frameVisible(.9f, new float[] {.05f, .01f}, 2), 1e-6f);
    }

    @Test public void restAndOpeningAreUnchanged() {
        assertEquals(43, panelAlpha(1f));
        assertEquals(20, panelAlpha(0f));
        assertEquals(PANEL, ShadeExitDim.panelDim(PANEL, CARD, true, 1f), 0f);
    }
}
