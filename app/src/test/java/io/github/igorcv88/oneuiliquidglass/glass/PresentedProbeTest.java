package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** BODY_PRESENTED statistics: sRGB-encoded Rec.709 luma, as ShadeTone's samples. */
public class PresentedProbeTest {
    private static int grey(int v) { return 0xff000000 | v << 16 | v << 8 | v; }

    @Test public void statsOfAUniformRectangle() {
        int[] px = new int[100];
        java.util.Arrays.fill(px, grey(161));
        PresentedProbe.Stats s = PresentedProbe.stats(px, 1);
        assertNull(s.error());
        assertEquals(161 / 255f, s.mean(), 1e-5f);
        assertEquals(161 / 255f, s.p50(), 1e-5f);
        assertEquals(100, s.samples());
    }

    @Test public void medianIgnoresLightTextStrokes() {
        int[] px = new int[100];
        for (int i = 0; i < px.length; i++) px[i] = i < 15 ? grey(255) : grey(102);
        PresentedProbe.Stats s = PresentedProbe.stats(px, 1);
        assertEquals(102 / 255f, s.p50(), 1e-5f);
        assertEquals(102 / 255f, s.p10(), 1e-5f);
        assertEquals((15 * 255 + 85 * 102) / 255f / 100f, s.mean(), 1e-5f);
    }

    @Test public void usesRec709Weights() {
        PresentedProbe.Stats s = PresentedProbe.stats(new int[] {0xff00ff00}, 1);
        assertEquals(0.7152f, s.mean(), 1e-5f);
    }

    @Test public void emptyIsAnError() {
        assertNotNull(PresentedProbe.stats(new int[0], 1).error());
        assertNotNull(PresentedProbe.stats(null, 1).error());
    }

    @Test public void stepSubsamples() {
        int[] px = {grey(0), grey(255), grey(0), grey(255)};
        assertEquals(2, PresentedProbe.stats(px, 2).samples());
        assertEquals(0f, PresentedProbe.stats(px, 2).mean(), 0f);
    }
}
