package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** MATERIAL_BASIS evaluates the shade's existing rules; these pin the generation-13 disagreement. */
public class MaterialBasisTest {
    private static final float CAP = .55f, LIFT = .45f, LO = .48f, HI = .62f;

    @Test public void wholeAndCardBasesClassifyGenerationThirteenOppositely() {
        // Device log R6, card a2ffc80, generation 13: whole capture 0.46 / 0.59, card rows 0.677 / 0.763.
        String whole = MaterialBasis.describe("whole", .46f, .59f, new float[] {.469f, .461f, .445f}, true, CAP, LIFT, LO, HI, null, new int[0]);
        String card = MaterialBasis.describe("view", .677f, .763f, new float[] {.68f, .67f, .66f}, true, CAP, LIFT, LO, HI, null, new int[0]);
        // Whole: dark backdrop on the light-text side, no veil (0.46 < shadecap), native look.
        assertTrue(whole, whole.contains("class:dark,swap:false,veilNeed:0.000"));
        // Card: light backdrop, the style change of textswap (light glass, dark text) would apply.
        assertTrue(card, card.contains("class:light,swap:true,veilNeed:0.188"));
        assertTrue(card, card.contains("weight:0.013"));
        // No room under shadecap above a 0.55 body for light text: the lift cannot add anything.
        assertTrue(card, card.contains("capRoom:0.000"));
    }

    @Test public void whiteTextContrastOverBrightBody() {
        float[] grey = {.65f, .65f, .65f};
        assertEquals(2.44, MaterialBasis.contrast(grey, true), 0.01);
        assertEquals(21.0, MaterialBasis.contrast(new float[] {0f, 0f, 0f}, true), 1e-6);
        assertEquals(21.0, MaterialBasis.contrast(new float[] {1f, 1f, 1f}, false), 1e-6);
    }

    @Test public void unknownBasisIsReportedNotGuessed() {
        assertEquals(" drawn=none", MaterialBasis.describe("drawn", -1f, .5f, new float[3], true, CAP, LIFT, LO, HI, null, new int[0]));
        assertEquals(" drawn=none", MaterialBasis.describe("drawn", .5f, .5f, null, true, CAP, LIFT, LO, HI, null, new int[0]));
    }
}
