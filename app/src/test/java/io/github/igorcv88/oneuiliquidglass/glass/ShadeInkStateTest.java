package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

/** PR239 WP3: hysteresis, time smoothing and generation hygiene of the ink state. */
public class ShadeInkStateTest {
    static final ShadeInkPolicy.Ink L = ShadeInkPolicyTest.LIGHT, D = ShadeInkPolicyTest.DARK;

    static List<ShadeInkPolicy.Card> govBr(boolean measured) {
        return List.of(ShadeInkPolicyTest.card(1, .65f, measured), ShadeInkPolicyTest.card(2, .72f, measured),
                ShadeInkPolicyTest.card(3, .12f, measured));
    }

    @Test public void acquisitionNeverCorrects() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, govBr(true), L, D, true, 1000);
        assertFalse(s.lightInk());
        assertEquals(1f, s.target(3), 0f);
        assertEquals(1f, s.gain(3, 1000), 0f);
    }

    @Test public void correctionEntersAfterSustainedReliableDemandAndEasesByTime() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, govBr(true), L, D, true, 1000);
        s.offer(7, govBr(true), L, D, true, 1100, true, true);
        assertEquals("not before ENTER_MS", 1f, s.target(3), 0f);
        s.offer(7, govBr(true), L, D, true, 1100 + ShadeInkState.ENTER_MS, true, true);
        float target = s.target(3);
        assertTrue(target > 1f);
        assertEquals(1f, s.target(1), 0f);
        // Easing: starts at the next frame, moves monotonically, reaches the target.
        float g0 = s.gain(3, 5000);
        assertEquals(1f, g0, 0f);
        float g1 = s.gain(3, 5016), g2 = s.gain(3, 5100), g3 = s.gain(3, 7000);
        assertTrue(g1 > 1f && g1 < g2 && g2 <= g3);
        assertEquals(target, g3, 0f);
        assertFalse(s.easing(3));
        // Same elapsed time, any number of callbacks: same result.
        ShadeInkState a = new ShadeInkState(), b = new ShadeInkState();
        for (ShadeInkState x : new ShadeInkState[]{a, b}) {
            x.acquire(1, govBr(true), L, D, true, 0);
            x.offer(1, govBr(true), L, D, true, 10, true, true);
            x.offer(1, govBr(true), L, D, true, 10 + ShadeInkState.ENTER_MS, true, true);
            x.gain(3, 100);
        }
        for (int t = 101; t <= 200; t++) a.gain(3, t);
        assertEquals(a.gain(3, 200), b.gain(3, 200), 1e-4f);
    }

    @Test public void unreliableEvidenceReleasesAndNeverCreates() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, govBr(true), L, D, true, 0);
        s.offer(7, govBr(true), L, D, true, 100, true, true);
        s.offer(7, govBr(true), L, D, true, 500, true, true);
        assertTrue(s.target(3) > 1f);
        s.offer(7, govBr(true), L, D, true, 600, false, true);
        assertEquals(1f, s.target(3), 0f);
        ShadeInkState p = new ShadeInkState();
        p.acquire(7, govBr(false), L, D, true, 0);
        p.offer(7, govBr(false), L, D, true, 100, true, true);
        p.offer(7, govBr(false), L, D, true, 900, true, true);
        assertEquals("projected evidence never corrects", 1f, p.target(3), 0f);
    }

    @Test public void correctionReleasesAfterExitWhenForegroundSufficesAgain() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, govBr(true), L, D, true, 0);
        s.offer(7, govBr(true), L, D, true, 100, true, true);
        s.offer(7, govBr(true), L, D, true, 500, true, true);
        assertTrue(s.target(3) > 1f);
        List<ShadeInkPolicy.Card> fixed = List.of(ShadeInkPolicyTest.card(1, .65f, true),
                ShadeInkPolicyTest.card(2, .72f, true), ShadeInkPolicyTest.card(3, .5f, true));
        s.offer(7, fixed, L, D, true, 600, true, true);
        assertTrue("held during EXIT_MS", s.target(3) > 1f);
        s.offer(7, fixed, L, D, true, 600 + ShadeInkState.EXIT_MS, true, true);
        assertEquals(1f, s.target(3), 0f);
    }

    @Test public void polaritySwitchNeedsSustainedConsistentSamples() {
        List<ShadeInkPolicy.Card> dark = List.of(ShadeInkPolicyTest.card(1, .02f, true));
        List<ShadeInkPolicy.Card> light = List.of(ShadeInkPolicyTest.card(1, .8f, true));
        ShadeInkState s = new ShadeInkState();
        s.acquire(3, dark, L, D, true, 0);
        assertTrue(s.lightInk());
        assertFalse(s.offer(3, light, L, D, true, 100, true, true));
        assertTrue(s.switchPending());
        // A contrary sample cancels.
        assertFalse(s.offer(3, dark, L, D, true, 300, true, true));
        assertFalse(s.switchPending());
        assertFalse(s.offer(3, light, L, D, true, 400, true, true));
        assertFalse(s.offer(3, light, L, D, true, 400 + ShadeInkState.SWITCH_MS - 1, true, true));
        assertTrue(s.offer(3, light, L, D, true, 400 + ShadeInkState.SWITCH_MS, true, true));
        assertFalse(s.lightInk());
    }

    @Test public void generationAndMissingRowsLeakNothing() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(7, govBr(true), L, D, true, 0);
        s.offer(7, govBr(true), L, D, true, 100, true, true);
        s.offer(7, govBr(true), L, D, true, 500, true, true);
        assertNotEquals(1f, s.target(3), 0f);
        // Card 3 recycled / gone: forgotten.
        s.offer(7, List.of(ShadeInkPolicyTest.card(1, .65f, true)), L, D, true, 600, true, true);
        assertEquals(1f, s.target(3), 0f);
        // Offers for another generation are ignored; a new acquisition clears everything.
        assertFalse(s.offer(8, govBr(true), L, D, true, 700, true, true));
        s.acquire(8, govBr(true), L, D, true, 800);
        assertEquals(1f, s.target(3), 0f);
        s.forget(3);
        s.reset();
        assertEquals(null, s.lightInk());
    }

    @Test public void staleSamplesAreIgnored() {
        ShadeInkState s = new ShadeInkState();
        s.acquire(1, govBr(true), L, D, true, 1000);
        assertFalse(s.offer(1, govBr(true), L, D, true, 900, true, true));
        assertEquals("hold:stale", s.note());
    }
}
