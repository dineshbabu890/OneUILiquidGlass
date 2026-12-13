package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/**
 * Shade contrast after #239: the ink evidence reads relative luminance from each cell's mean colour
 * (as a blur over encoded values shows it), not the mean of luma codes, and the backdrop lattice is
 * sampled in fixed screen coordinates.
 */
public class ToneGridLuminanceTest {
    /** 120 x 120 frame at scale 1: left half pure blue, right half mid grey (0x80). */
    static ToneGrid blueAndGrey() {
        return ToneGrid.reduce((y, out) -> {
            for (int x = 0; x < out.length; x++) out[x] = x < 60 ? 0xff0000ff : 0xff808080;
        }, 120, 120, 1, 4, 0, 0, 1f, 3, 1000);
    }

    @Test public void cellColoursGiveLuminanceNotLumaOfCodes() {
        ToneGrid g = blueAndGrey();
        float[] rgb = new float[3 * 32], w = new float[32];
        int n = g.cellColors(new int[]{0, 0, 50, 30}, rgb, w, 0);
        assertTrue(n > 0);
        assertEquals(0f, rgb[0], 1e-3f);
        assertEquals(1f, rgb[2], 1e-3f);
        float luminanceCode = RegionalTone.linearToSrgb(ToneGrid.luminance(rgb[0], rgb[1], rgb[2]));
        float[] luma = new float[32];
        g.cellMeans(new int[]{0, 0, 50, 30}, luma, w, 0);
        assertEquals(.072f, luma[0], .002f);
        assertEquals(.30f, luminanceCode, .02f);
        // Grey: both agree.
        g.cellColors(new int[]{70, 0, 120, 30}, rgb, w, 0);
        assertEquals(128 / 255f, RegionalTone.linearToSrgb(ToneGrid.luminance(rgb[0], rgb[1], rgb[2])), .01f);
    }

    @Test public void meanLuminanceIsAreaWeightedAndNaNOffCapture() {
        ToneGrid g = blueAndGrey();
        float blue = ToneGrid.luminance(0f, 0f, 1f), grey = ToneGrid.luminance(128 / 255f, 128 / 255f, 128 / 255f);
        assertEquals(blue, g.meanLuminance(new int[]{0, 0, 60, 120}), 1e-3f);
        assertEquals((blue + grey) / 2f, g.meanLuminance(new int[]{0, 0, 120, 120}), 2e-3f);
        assertTrue(Float.isNaN(g.meanLuminance(new int[]{500, 500, 600, 600})));
    }

    @Test public void latticeIsFixedInScreenSpace() {
        ToneGrid g = blueAndGrey();
        ShadeBackdropBaseline a = ShadeBackdropBaseline.sample(g, new int[]{0, 0, 120, 120});
        ShadeBackdropBaseline b = ShadeBackdropBaseline.sample(g, new int[]{0, 0, 120, 120});
        ShadeBackdropBaseline.Delta d = a.delta(b);
        assertTrue(d.comparable());
        assertEquals(0f, d.meanAbs(), 1e-4f);
        assertEquals(1000, a.captured);
        // Same frame, another rectangle: never compared (population/geometry is not a delta).
        assertTrue(!a.delta(ShadeBackdropBaseline.sample(g, new int[]{0, 0, 100, 120})).comparable());
    }

    @Test public void evidenceRegionComposesPerChannel() {
        // The identity body over pure blue keeps more luminance than the luma-of-codes path assumed.
        ShadePerceptualPolicy.Model m = new ShadePerceptualPolicy.Model(true, 0, 0x14ffffff, .55f, .45f, .5f, .25f);
        float viaColour = ShadePerceptualPolicy.identityBodyLuminance(0f, 0f, 1f, m, 0f);
        float viaLuma = ShadePerceptualPolicy.identityBody(.0722f, m, 0f);
        assertTrue(viaColour > viaLuma + .1f);
        // Grey: the two paths agree (same material, same domain).
        assertEquals(ShadePerceptualPolicy.identityBody(.5f, m, 0f),
                ShadePerceptualPolicy.identityBodyLuminance(.5f, .5f, .5f, m, 0f), .01f);
        ShadeInkPolicy.Region r = new ShadeInkPolicy.Region(new float[]{viaColour}, null);
        assertTrue(ShadeInkPolicy.score(r, 1f, 1f, 1f) > 0f);
        assertEquals(1, List.of(r).size());
    }
}
