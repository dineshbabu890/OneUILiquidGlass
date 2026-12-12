package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import io.github.igorcv88.oneuiliquidglass.glass.ShadePanelState;
import org.junit.Test;

/**
 * Round R4, fade continuity (pure arithmetic and the panel's departure). Device archive
 * OULG_PR235_SHADE_R3_OPTICS_20261209_150103, FIELD 15:01:36.959-.995: rows at accumulated alpha .95
 * then .61 kept drawableA=255 (shadefadecut .5), and at .983 nine refracting regions dropped together to
 * the panel (reason=panel, regionPx 0) while the panel's blur fell 51 -> 40 -> 21 -> 6 under cap 34.
 */
public final class ShadeRegionFadeR4Test {
    private static final float[] FIELD_ALPHA = {1f, .95f, .61f, .45f, .30f, .12f, 0f};

    /** Legacy cut: the region stays whole at .95 and .61, then vanishes in one step. */
    @Test public void theCutHoldsTheRegionWholeThenDropsIt() {
        assertEquals(1f, CardExit.regionFade(.95f, .5f, false, 1f), 0f);
        assertEquals(1f, CardExit.regionFade(.61f, .5f, false, 1f), 0f);
        assertEquals(0f, CardExit.regionFade(.45f, .5f, false, 1f), 0f);
        // Continuous mode with the departure ignored stays exactly the legacy path.
        for (float a : FIELD_ALPHA) assertEquals(CardExit.drawableFade(a, .5f), CardExit.regionFade(a, .5f, false, .3f), 0f);
    }

    /** R4: the region follows the shown alpha; no step anywhere, never above the content. */
    @Test public void continuousFollowsTheShownAlphaWithoutAStep() {
        float prev = 2f;
        for (float a : FIELD_ALPHA) {
            float f = CardExit.regionFade(a, .5f, true, 1f);
            assertEquals(a, f, 1e-6f);
            assertTrue(f <= prev);
            prev = f;
        }
        for (float a = 1f; a >= 0f; a -= .01f) {
            float d = CardExit.regionFade(a, .5f, true, 1f) - CardExit.regionFade(a - .01f, .5f, true, 1f);
            assertTrue("no step at " + a, d <= .0101f);
        }
    }

    /** The exit's alpha enters once, through shown: never multiplied again by the region. */
    @Test public void theContentAlphaIsNotAppliedTwice() {
        float ancestors = .8f, exit = .5f;
        float shown = CardExit.shown(ancestors, true, exit);
        assertEquals(.4f, CardExit.regionFade(shown, .5f, true, 1f), 1e-6f);
        // A card that is not leaving ignores the exit.
        assertEquals(.8f, CardExit.regionFade(CardExit.shown(ancestors, false, exit), .5f, true, 1f), 1e-6f);
    }

    @Test public void theDepartureScalesAndIsBounded() {
        assertEquals(.61f * 21f / 34f, CardExit.regionFade(.61f, .5f, true, 21f / 34f), 1e-6f);
        assertEquals(0f, CardExit.regionFade(.9f, .5f, true, 0f), 0f);
        assertEquals(0f, CardExit.regionFade(.9f, .5f, true, Float.NaN), 0f);
        assertEquals(1f, CardExit.regionFade(1.3f, .5f, true, 2f), 0f);
        assertEquals(0f, CardExit.regionFade(-.2f, .5f, true, 1f), 0f);
    }

    /** The FIELD panel sequence: settled at 34 (cap 34), then 21, 6, 0. */
    @Test public void thePanelDepartsFromItsSettleAndEndsAtZero() {
        ShadePanelState p = new ShadePanelState();
        int g0 = p.generation();
        p.update(25, 34, 0f, true, 0);
        assertFalse(p.settled());
        assertFalse("the opening is not a departure", p.departing());
        assertEquals(0f, p.departure(), 0f);
        p.update(34, 34, 0f, true, 13);
        assertTrue(p.settled());
        assertEquals(1f, p.departure(), 0f);
        int g1 = p.generation();
        assertTrue(g1 > g0);
        // .983: 21 (< 0.9 x 34, changed just now).
        assertTrue("the departure's start rebuilds", p.update(21, 34, 0f, true, 50));
        assertFalse(p.settled());
        assertTrue(p.departing());
        assertEquals(21f / 34f, p.departure(), 1e-6f);
        int g2 = p.generation();
        // .995: 6. Progress only: no rebuild.
        assertFalse(p.update(6, 34, 0f, false, 61));
        assertEquals(g2, p.generation());
        assertEquals(6f / 34f, p.departure(), 1e-6f);
        // 0: the departure ends (rebuild, the held cards drop at alpha 0).
        assertTrue(p.update(0, 34, 0f, false, 70));
        assertFalse(p.departing());
        assertEquals(0f, p.departure(), 0f);
    }

    /** A reversal before the panel settles again keeps departing (continuously), then settles normally. */
    @Test public void aReversalReturnsToTheSettle() {
        ShadePanelState p = new ShadePanelState();
        p.update(34, 34, 0f, true, 0);
        p.update(20, 34, 0f, true, 10);
        assertEquals(20f / 34f, p.departure(), 1e-6f);
        p.update(28, 34, 0f, true, 20);
        assertTrue(p.departing());
        assertEquals(28f / 34f, p.departure(), 1e-6f);
        assertTrue(p.update(33, 34, 0f, true, 30));
        assertTrue(p.settled());
        assertFalse(p.departing());
        assertEquals(1f, p.departure(), 0f);
    }

    /** A panel held still below its share settles there (A2's STABLE_MS) and a later fall departs from that radius. */
    @Test public void aLowSettleIsTheNewOrigin() {
        ShadePanelState p = new ShadePanelState();
        p.update(20, 34, 0f, true, 0);
        assertFalse(p.departing());
        p.poll(ShadePanelState.STABLE_MS);
        assertTrue(p.settled());
        p.update(10, 34, 0f, true, ShadePanelState.STABLE_MS + 5);
        assertEquals(.5f, p.departure(), 1e-6f);
        assertTrue(p.reset());
        assertFalse(p.departing());
    }
}
