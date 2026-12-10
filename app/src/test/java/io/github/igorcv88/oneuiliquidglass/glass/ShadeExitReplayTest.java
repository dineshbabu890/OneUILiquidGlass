package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * PR 235 R5e: the closing shade's ghost (EXIT_ADDENDUM, gen 40 light / gen 41 dark), replayed on the
 * composition at one card pixel at matched radii (R5e): the card region shows the panel's blurred
 * texel B with gain 1 - srdim (level 1) or 1 (level 0), the panel shows B with gain 1 - its applied
 * dim. Two compositor models: LINEAR (the region alpha honoured, out = a card + (1 - a) panel) and
 * DEVICE (what the recording shows: the region whole until removed, out = card while present).
 */
public class ShadeExitReplayTest {
    private static final float PANEL_DIM = 0.17f, CARD_DIM = 0.08f;
    /** Row alpha of the gen-40 card dd5a41e (ROW_FRAME): slow partial dismiss, hold, reversal, close. */
    private static final float[] ROWS = { 1f, .9f, .75f, .5f, .5f, .5f, .25f, .1f, .02f, .01f, .004f,
            .1f, .3f, .6f, 1f, 1f, .8f, .5f, .25f, .1f, .05f, .02f, .01f, 0f };

    /** The ghost in 8-bit levels at backdrop luma b: card pixel minus panel pixel as composited. */
    private static float ghost(boolean device, boolean fixed, boolean dimmed, float row, float visible, float b) {
        float panelDim = !dimmed ? 0f : fixed ? ShadeExitDim.panelDim(PANEL_DIM, CARD_DIM, true, visible) : PANEL_DIM;
        float panel = b * (1f - panelDim);
        float card = b * (1f - (dimmed ? CARD_DIM : 0f));
        float a = fixed ? ShadeExitDim.regionFade(row) : row;
        // The R5d material was released ~130 ms after the row reached 0 (a = 2/255 meanwhile).
        boolean present = fixed ? a > 0f : true;
        float out = !present ? panel : device ? card : a * card + (1f - a) * panel;
        return 255f * (out - panel);
    }

    @Test public void atRestThePanelDimIsExactlyTheApprovedOne() {
        assertEquals(PANEL_DIM, ShadeExitDim.panelDim(PANEL_DIM, CARD_DIM, true, 1f), 0f);
        assertEquals(0x2b, DimRamp.alpha(ShadeExitDim.panelDim(PANEL_DIM, CARD_DIM, true, 1f), 1f));
        assertEquals("a NaN visibility is rest", PANEL_DIM, ShadeExitDim.panelDim(PANEL_DIM, CARD_DIM, true, Float.NaN), 0f);
    }

    @Test public void theDarkSceneAndUndimmedCardsAreUnchanged() {
        assertEquals(0f, ShadeExitDim.panelDim(0f, CARD_DIM, true, 0.2f), 0f);
        assertEquals(PANEL_DIM, ShadeExitDim.panelDim(PANEL_DIM, CARD_DIM, false, 0.2f), 0f);
        assertEquals("a card dim at or above the panel's never raises it", 0.1f, ShadeExitDim.panelDim(0.1f, 0.12f, true, 0.2f), 0f);
    }

    @Test public void onTheDeviceTheGhostFallsWithTheRowAndLeavesWithoutAStep() {
        float b = 0.65f; // the light scene's blurred backdrop (gen 40 whole .60, p90 .80)
        float rest = ghost(true, false, true, 1f, 1f, b);
        float before = 0f, peakAtLowRow = 0f, last = Float.NaN, lastRow = 1f;
        float visible = 1f;
        for (float row : ROWS) {
            visible = ShadeExitDim.visible(visible, row);
            float g = ghost(true, true, true, row, visible, b);
            assertTrue("ghost never exceeds the resting card-panel difference", g <= rest + 1e-3f);
            if (row <= 0.1f) peakAtLowRow = Math.max(peakAtLowRow, g);
            // Continuity: a frame's change is the row's own change times the resting difference (no cut).
            if (!Float.isNaN(last)) assertTrue("step " + Math.abs(g - last) + " at row " + row,
                    Math.abs(g - last) <= Math.abs(row - lastRow) * rest + 0.6f);
            last = g; lastRow = row;
            before = Math.max(before, ghost(true, false, true, row, 1f, b));
        }
        assertTrue("R5d on the device: " + before + " levels until the release", before > 14f);
        assertTrue("fixed: at row <= .1 the ghost is <= 1.6 levels: " + peakAtLowRow, peakAtLowRow <= 1.6f);
    }

    @Test public void theFixNeverWorsensTheLinearCompositor() {
        float b = 0.65f, visible = 1f;
        for (float row : ROWS) {
            visible = ShadeExitDim.visible(visible, row);
            float fixed = Math.abs(ghost(false, true, true, row, visible, b));
            float r5d = Math.abs(ghost(false, false, true, row, 1f, b));
            assertTrue("row " + row + ": " + fixed + " > " + r5d, fixed <= r5d + 1e-3f);
        }
    }

    @Test public void theReversalReturnsThePanelToItsRestingDimContinuously() {
        float visible = 1f, last = PANEL_DIM;
        boolean reversed = false;
        for (int i = 0; i < ROWS.length; i++) {
            visible = ShadeExitDim.visible(visible, ROWS[i]);
            float d = ShadeExitDim.panelDim(PANEL_DIM, CARD_DIM, true, visible);
            assertTrue(d >= CARD_DIM - 1e-6f && d <= PANEL_DIM + 1e-6f);
            if (i == 14) { assertEquals("reopened: resting dim", PANEL_DIM, d, 0f); reversed = true; }
            assertTrue("step per frame bounded by the row's own", Math.abs(d - last) <= (PANEL_DIM - CARD_DIM) * 0.41f + 1e-6f);
            last = d;
        }
        assertTrue(reversed);
    }

    @Test public void theLastReleaseKeepsThePanelWhereItWas() {
        float v = ShadeExitDim.visible(1f, 0.03f);
        assertEquals(0.03f, ShadeExitDim.visible(v, Float.NaN), 0f);
    }

    @Test public void aRegionBelowZeroIsExactlyGone() {
        assertEquals(0f, ShadeExitDim.regionFade(0.019f), 0f);
        assertEquals(0f, ShadeExitDim.regionFade(2f / 255f), 0f);
        assertEquals(0.02f, ShadeExitDim.regionFade(0.02f), 0f);
        assertEquals(1f, ShadeExitDim.regionFade(1f), 0f);
    }
}
