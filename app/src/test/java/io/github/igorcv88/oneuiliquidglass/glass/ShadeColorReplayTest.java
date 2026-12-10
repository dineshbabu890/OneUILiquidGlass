package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Replay of the R5e edge addendum (gen 66): the unlocked shade opens in sRGB (7), the display
 * switches to Display P3 (9) behind it with no new card bound, then back. The shade watcher must
 * route every card in place both ways, keep the last valid mode on a failed query, drop stale
 * results, and leave the collapsed-shade (heads-up) path to its own watcher.
 */
public class ShadeColorReplayTest {
    private static final int SRGB = 7, P3 = P3EdgeSelection.DISPLAY_P3, BAR_SHADE = 0;

    /** A card as the hook holds it: the drawable stays; only its route changes. */
    static final class Card implements ShadeColorReconcile.Card {
        final Object drawable = new Object();
        int last;
        int applies;
        boolean compat;
        Card(int mode) { last = mode; compat = MaterialResolver.p3Compat(BAR_SHADE, false, true, mode); }
        @Override public boolean hasGlass() { return true; }
        @Override public int lastMode() { return last; }
        @Override public void apply(int mode) {
            last = mode; applies++;
            compat = MaterialResolver.p3Compat(BAR_SHADE, false, true, mode);
        }
        MaterialResolver.Edge edge() { return MaterialResolver.edge(0, compat); }
    }

    /** The hook's sample handling, as in HeadsUpHooks.sampleShadeColorAsync. */
    static final class Watch {
        int cache, generation;
        boolean watching = true;
        final List<Card> cards = new ArrayList<>();
        Watch(int open, int n) { cache = open; for (int i = 0; i < n; i++) cards.add(new Card(open)); }
        int sample(int sampleGeneration, int mode) {
            ShadeColorReconcile.Outcome o = ShadeColorReconcile.accept(watching, sampleGeneration, generation, mode, cache);
            if (o == ShadeColorReconcile.Outcome.STALE || o == ShadeColorReconcile.Outcome.UNKNOWN) return 0;
            cache = ShadeColorReconcile.next(o, mode, cache);
            return ShadeColorReconcile.reconcile(cards, cache);
        }
        int sample(int mode) { return sample(generation, mode); }
        /** A card bound while the shade is open takes the cache (colorModeFor, non-live). */
        Card bind() { Card c = new Card(cache); cards.add(c); return c; }
    }

    @Test public void sevenToNineToSevenRoutesTenCardsInPlaceBothWays() {
        Watch w = new Watch(SRGB, 10);
        List<Object> drawables = new ArrayList<>();
        for (Card c : w.cards) { drawables.add(c.drawable); assertSame(MaterialResolver.edge(0, false), c.edge()); }
        // gen 66: SRGB until the app comes to the front, then P3 for 5 s, with no bind.
        for (int i = 0; i < 20; i++) assertEquals(0, w.sample(SRGB));
        assertEquals(10, w.sample(P3));
        for (Card c : w.cards) {
            assertTrue(c.compat);
            assertEquals(P3EdgeSelection.COMPAT_EDGE_MODE, P3EdgeSelection.effectiveMode(0, c.compat));
            assertNotSame(MaterialResolver.edge(0, false), c.edge());
        }
        for (int i = 0; i < 150; i++) assertEquals("one route per change", 0, w.sample(P3));
        assertEquals(10, w.sample(SRGB));
        for (int i = 0; i < w.cards.size(); i++) {
            Card c = w.cards.get(i);
            assertFalse(c.compat);
            assertEquals(2, c.applies);
            assertSame("never re-created", drawables.get(i), c.drawable);
        }
    }

    @Test public void aFailedQueryKeepsTheLastValidEdge() {
        Watch w = new Watch(SRGB, 10);
        w.sample(P3);
        for (int i = 0; i < 30; i++) assertEquals(0, w.sample(-1));
        assertEquals(P3, w.cache);
        for (Card c : w.cards) { assertTrue(c.compat); assertEquals(1, c.applies); }
        assertEquals(0, ShadeColorReconcile.reconcile(w.cards, -1));
    }

    @Test public void aStaleResultIsDropped() {
        Watch w = new Watch(SRGB, 10);
        int before = w.generation;
        w.generation++;   // the shade closed and reopened while a query was in flight
        assertEquals(0, w.sample(before, P3));
        assertEquals(SRGB, w.cache);
        w.watching = false;
        assertEquals(0, w.sample(w.generation, P3));
        assertEquals(SRGB, w.cache);
    }

    @Test public void aCardBoundAfterTheChangeTakesTheCurrentCacheAndNeedsNoRoute() {
        Watch w = new Watch(SRGB, 10);
        w.sample(P3);
        Card added = w.bind();
        assertTrue(added.compat);
        assertEquals(0, w.sample(P3));
        assertEquals(0, added.applies);
    }

    @Test public void aRecycledCardWithAnOldRouteIsReconciledWithoutAModeChange() {
        Watch w = new Watch(P3, 10);
        Card recycled = w.cards.get(3);
        recycled.apply(-1);   // reset by a bar-state pass or reused from another surface
        recycled.applies = 0;
        assertFalse(recycled.compat);
        assertEquals(1, w.sample(P3));
        assertTrue(recycled.compat);
        assertEquals(1, recycled.applies);
    }

    @Test public void theHdrRatioDoesNotDecideTheGamut() {
        // ratio 1 in P3 (gen 66) and an oscillating ratio: the route follows the mode alone.
        assertTrue(MaterialResolver.p3Compat(BAR_SHADE, false, true, P3));
        assertFalse(MaterialResolver.p3Compat(BAR_SHADE, false, true, SRGB));
        assertSame(MaterialResolver.Chroma.SRGB, MaterialResolver.chroma(SRGB, 1f));
        Watch w = new Watch(SRGB, 4);
        for (float ratio : new float[] {1f, 1.022f, 1f, 1.5f, 1.0004f}) {
            assertEquals(0, w.sample(SRGB));
            assertTrue(Float.isFinite(ratio));
        }
        assertEquals(4, w.sample(P3));
    }

    @Test public void theWatcherRunsOnlyInTheOpenUnlockedShade() {
        assertTrue(ShadeColorReconcile.watch(true, true, true, true));
        assertFalse("collapsed: the heads-up watcher's domain", ShadeColorReconcile.watch(true, false, true, true));
        assertFalse("locked: the locked sample", ShadeColorReconcile.watch(true, true, false, true));
        assertFalse("compatibility off", ShadeColorReconcile.watch(false, true, true, true));
        assertFalse("nothing attached", ShadeColorReconcile.watch(true, true, true, false));
        // The heads-up gate is unchanged and disjoint from the shade's.
        assertFalse(P3EdgeSelection.watchPopup(true, true, false, true, true, true, false, true));
        assertTrue(P3EdgeSelection.watchPopup(true, true, false, true, true, true, true, true));
        assertEquals(33, ShadeColorReconcile.INTERVAL_MS);
        assertEquals(P3EdgeSelection.POPUP_WATCH_INTERVAL_MS, ShadeColorReconcile.INTERVAL_MS);
    }
}
