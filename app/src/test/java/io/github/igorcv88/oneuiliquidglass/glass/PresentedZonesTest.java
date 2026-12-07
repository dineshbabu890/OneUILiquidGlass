package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Round 10: BODY_ZONES separates the light inside the card's outline (body, rim band) from the light
 * outside it. R9's rejection (a diffuse light that seemed to come from outside the card, an opaque
 * border) is told apart from the approved material on synthetic captures.
 */
public class PresentedZonesTest {
    private static final int W = 200, H = 120;
    private static final float L = 20, T = 20, R = 180, B = 100, RAD = 24, BAND = 8;

    private static int grey(int v) { return 0xff000000 | v << 16 | v << 8 | v; }

    /** A card: body, a rim band of the given width just inside the outline, and the outside. */
    private static int[] card(int body, int rim, int rimWidth, int outside, int halo) {
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            float d = PresentedProbe.signedDistance(x + .5f, y + .5f, L, T, R, B, RAD);
            int v = d > 0 ? (d < BAND ? halo : outside) : d > -rimWidth ? rim : body;
            px[y * W + x] = grey(v);
        }
        return px;
    }

    @Test public void signedDistanceOfARoundedCard() {
        assertTrue(PresentedProbe.signedDistance(100, 60, L, T, R, B, RAD) < -30);
        assertEquals(0f, PresentedProbe.signedDistance(L, 60, L, T, R, B, RAD), 1e-4f);
        assertEquals(5f, PresentedProbe.signedDistance(R + 5, 60, L, T, R, B, RAD), 1e-4f);
        // The corner is round: the bounding box's corner lies outside the outline.
        assertTrue(PresentedProbe.signedDistance(L + .5f, T + .5f, L, T, R, B, RAD) > 5f);
    }

    /** The approved material: a bright rim inside the outline, the backdrop outside untouched. */
    @Test public void anInnerRimStaysInside() {
        PresentedProbe.Zones z = PresentedProbe.zones(card(150, 235, 6, 90, 90), W, H, L, T, R, B, RAD, BAND);
        assertEquals(150 / 255f, z.body().p50(), 1e-4f);
        assertTrue("the rim band carries the edge light", z.rim().p90() > 0.9f);
        assertEquals("nothing spills outside", 90 / 255f, z.outside().p90(), 1e-4f);
    }

    /** R9: the light sits outside the outline and the rim inside is dark (an opaque border). */
    @Test public void exteriorLightAndAnOpaqueBorderAreSeen() {
        PresentedProbe.Zones z = PresentedProbe.zones(card(115, 60, 6, 90, 200), W, H, L, T, R, B, RAD, BAND);
        assertTrue(z.outside().p50() > z.rim().p50());
        assertTrue(z.rim().p50() < z.body().p50());
    }

    @Test public void zonesDoNotOverlapAndCoverTheirAreas() {
        PresentedProbe.Zones z = PresentedProbe.zones(card(100, 100, 6, 100, 100), W, H, L, T, R, B, RAD, BAND);
        int body = Math.round((R - L) * .7f) * Math.round((B - T) * .7f);
        assertEquals(body, z.body().samples(), body * 0.05f);
        assertTrue(z.rim().samples() > 0 && z.outside().samples() > 0);
        assertTrue(z.body().samples() + z.rim().samples() + z.outside().samples() <= W * H);
    }

    @Test public void emptyCapturesFail() {
        assertTrue(PresentedProbe.zones(null, W, H, L, T, R, B, RAD, BAND).body().error() != null);
    }
}
