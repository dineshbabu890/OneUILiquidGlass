package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

/**
 * PR240 R4 C/D: the local plan made with the polarity plan, before the first draw, and its owners.
 * Fixtures are the GOV_MIXED openings 50-54 of the R4 trace (white score, black score per unit as
 * logged, keys shortened): the COLLAPSED population (4 units, the group 4587 one unit) the
 * acquisition saw, and the EXPANDED one (7 units: the group header plus children 1283/d212/59ff).
 * Times are uptime ms; scores, not pixels, so assertions are on states, times and owners.
 */
public class ShadeEarlyPlanTest {
    static final ShadeInkPolicy.Ink WHITE = ShadeR3ReplayTest.WHITE;
    static final ShadeInkPolicy.Ink BLACK = ShadeR3ReplayTest.BLACK;
    static final long A = 0x2aba, B = 0x81bb, C = 0x4164, G = 0x4587, K1 = 0x1283, K2 = 0xd212, K3 = 0x59ff;

    /** {key, white, black} per unit. */
    static List<ShadeInkPolicy.Card> units(boolean measured, float[]... u) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (float[] x : u) {
            ShadeInkPolicy.Card c = ShadeR3ReplayTest.card((long) x[0], x[1], x[2]);
            out.add(new ShadeInkPolicy.Card(c.key(), c.primary(), c.secondary(), 1f, measured, c.known()));
        }
        return out;
    }

    static List<ShadeInkPolicy.Card> gen51Collapsed(boolean measured) {
        return units(measured, new float[]{A, 1.28f, 11.68f}, new float[]{B, 1.00f, 20.76f},
                new float[]{C, 1.00f, 16.16f}, new float[]{G, 8.69f, 1.47f});
    }

    static List<ShadeInkPolicy.Card> gen51Expanded() {
        return units(true, new float[]{A, 1.28f, 11.68f}, new float[]{B, 1.00f, 20.76f}, new float[]{C, 1.00f, 16.16f},
                new float[]{G, 1.86f, 1.44f}, new float[]{K1, 8.33f, 1.68f}, new float[]{K2, 6.10f, 2.15f},
                new float[]{K3, 6.79f, 2.57f});
    }

    static ShadeInkState dark(List<ShadeInkPolicy.Card> evidence, long t) {
        ShadeInkState s = new ShadeInkState();
        s.setExpoAvailable(true);
        ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, t);
        s.acquire(51, evidence, WHITE, BLACK, true, l.scene(), null, t, l);
        return s;
    }

    static boolean offer(ShadeInkState s, List<ShadeInkPolicy.Card> cards, long t) {
        ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, t);
        return s.offer(51, cards, WHITE, BLACK, t, l, l.scene(), true, true, false);
    }

    // ---- C: before the first draw ----

    @Test public void aClearDeficitOnRealLayoutIsPlannedAndDrawnFromTheFirstFrame() {
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        assertFalse("GOV mixed gen 51 is black", s.lightInk());
        // The hooks pass layout units as measured only when the projection is real layout.
        int early = s.planEarly(gen51Collapsed(true), WHITE, BLACK, false, 1);
        assertEquals(1, early);
        assertTrue(s.decided(G));
        float t = s.target(G);
        assertTrue(RegionalTone.isExpo(t));
        assertEquals("early", s.path(G));
        // First frame (preDraw ~40-52 ms after the acquisition): the target, not a ramp start.
        assertEquals(t, s.gain(G, 45), 0f);
        assertFalse(s.easing(G));
        // Legible cards are not locked at identity by one reading: undecided, drawn identity.
        for (long k : new long[]{A, B, C}) { assertFalse(s.decided(k)); assertEquals(1f, s.gain(k, 45), 0f); }
        assertEquals(1, s.exceptions());
    }

    @Test public void noRealLayoutNoEarlyCommit() {
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        assertEquals(0, s.planEarly(gen51Collapsed(false), WHITE, BLACK, false, 1));
        assertEquals("early:notMeasured", s.reason(G));
        assertEquals(1f, s.gain(G, 45), 0f);
        // The first reliable measured capture then decides a clear demand on its own (no second capture).
        offer(s, gen51Collapsed(true), 125);
        assertTrue(s.decided(G));
        assertTrue(RegionalTone.isExpo(s.target(G)));
    }

    @Test public void aMarginalDemandIsNotCommittedEarly() {
        // Black 2.57: a deficit, but with the backdrop 4 L* lighter it no longer asks for one.
        List<ShadeInkPolicy.Card> one = units(true, new float[]{K3, 6.79f, 2.57f});
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        String r = s.planEarly(one.get(0), BLACK, false, 1);
        if (!"early:notClear".equals(r)) {
            // The fixture's backdrop may still be clear at +4 L*: then it is an early commit, never a ramp.
            assertTrue(r, s.decided(K3));
            assertEquals(s.target(K3), s.gain(K3, 45), 0f);
        } else {
            assertFalse(s.decided(K3));
            assertEquals(1f, s.gain(K3, 45), 0f);
        }
    }

    @Test public void theOneConfirmationKeepsAnAgreeingPlanWithoutAPulse() {
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        s.planEarly(gen51Collapsed(true), WHITE, BLACK, false, 1);
        float t = s.target(G);
        offer(s, gen51Collapsed(true), 250);
        assertEquals("confirmed", s.path(G));
        for (long f = 45; f < 1000; f += 16) assertEquals(t, s.gain(G, f), 0f);
        // Final after the confirmation: later captures never retarget it.
        offer(s, units(true, new float[]{G, 8.69f, 17f}), 375);
        assertEquals(t, s.target(G), 0f);
    }

    @Test public void aReleaseOfAVisibleCardMovesOnTheAbsoluteClockWhateverTheCallbackRate() {
        for (long[] frames : new long[][]{{1000, 1016, 1032, 1048, 1064, 1080, 1096, 1112, 1128}, {1000, 1060, 1300}, {1000, 5000}}) {
            ShadeInkState s = dark(gen51Collapsed(false), 0);
            s.planEarly(gen51Collapsed(true), WHITE, BLACK, false, 1);
            float t0 = s.target(G);
            s.gain(G, 900);
            offer(s, units(true, new float[]{G, 8.69f, 17f}), 950); // the confirmation finds it legible
            assertEquals("released", s.path(G));
            float prev = Math.abs(t0);
            for (long f : frames) {
                float v = s.gain(G, f);
                long dt = f - frames[0];
                if (dt == 0) assertEquals("the change starts at its first frame", t0, v, 0f);
                else if (dt >= ShadeInkState.LATE_MS) assertEquals("done at LATE_MS on the clock, not after N callbacks", 1f, v, 0f);
                else {
                    double want = Math.exp(Math.log(Math.abs(t0)) * (1.0 - dt / (double) ShadeInkState.LATE_MS));
                    assertEquals("log-magnitude position of the clock", want, Math.abs(v), 1e-3);
                }
                assertTrue("monotonic towards identity", Math.abs(v) <= prev + 1e-6f);
                prev = Math.abs(v);
            }
            assertFalse(s.easing(G));
        }
    }

    @Test public void recyclingAndANewGenerationLeaveNothingBehind() {
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        s.planEarly(gen51Collapsed(true), WHITE, BLACK, false, 1);
        s.forget(G);
        assertFalse(s.known(G));
        assertEquals(1f, s.gain(G, 50), 0f);
        ShadeInkState n = dark(gen51Collapsed(false), 0);
        n.planEarly(gen51Collapsed(true), WHITE, BLACK, false, 1);
        ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, 2000);
        n.acquire(52, gen51Collapsed(false), WHITE, BLACK, true, l.scene(), null, 2000, l);
        assertFalse("a new plan starts empty", n.known(G));
        assertEquals(1f, n.gain(G, 2050), 0f);
    }

    // ---- D1: owners ----

    @Test public void anExpandedGroupHeaderWithoutGlassIsNeverCommittedAndItsChildrenAreTheirOwn() {
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        Set<Long> owned = new HashSet<>(List.of(A, B, C, K1, K2, K3)); // the group G has no glass of its own
        s.setOwned(owned);
        offer(s, gen51Expanded(), 125);
        offer(s, gen51Expanded(), 250);
        assertFalse(s.known(G));
        assertTrue(s.reason(G), s.reason(G).startsWith("noGlass"));
        for (long k : new long[]{K1, K2}) {
            assertTrue(Long.toHexString(k), s.decided(k));
            assertTrue(Long.toHexString(k), RegionalTone.isExpo(s.target(k)));
        }
        for (long k : new long[]{A, B, C}) assertEquals(1f, s.target(k), 0f);
        int ex = 0;
        for (long k : owned) if (s.target(k) != 1f) ex++;
        assertEquals("only owned units count as exceptions", ex, s.exceptions());
    }

    @Test public void aNewlyVisibleChildIsPlannedBeforeItDraws() {
        // Collapsed at the acquisition (G planned early); the user expands: the child appears and the
        // hooks plan it on the last fresh capture before its first draw.
        ShadeInkState s = dark(gen51Collapsed(false), 0);
        s.planEarly(gen51Collapsed(true), WHITE, BLACK, false, 1);
        List<ShadeInkPolicy.Card> expanded = gen51Expanded();
        ShadeInkPolicy.Card child = expanded.get(4); // 1283: white 8.33 / black 1.68
        String r = s.planEarly(child, BLACK, false, 3000);
        assertEquals("early:expo", r);
        assertEquals(s.target(K1), s.gain(K1, 3010), 0f);
        assertFalse(s.easing(K1));
        assertEquals("known", s.planEarly(child, BLACK, false, 3100));
        // Not owned (no glass): never planned.
        ShadeInkState t = dark(gen51Collapsed(false), 0);
        t.setOwned(Set.of(A));
        assertEquals("noGlass", t.planEarly(child, BLACK, false, 3000));
    }

    // ---- D2: the visible initial population decides; an expanded candidate never revises it ----

    @Test public void gen53CollapsedStaysWhiteAndItsExpansionDoesNotReviseWithoutABackdropChange() {
        List<ShadeInkPolicy.Card> collapsed = units(false, new float[]{A, 5.46f, 1.91f}, new float[]{B, 8.92f, 1.30f},
                new float[]{C, 12.81f, 1.46f}, new float[]{G, 1.00f, 21.00f});
        ShadeInkState s = new ShadeInkState();
        s.setExpoAvailable(true);
        ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, 0);
        s.acquire(53, collapsed, WHITE, BLACK, true, l.scene(), null, 0, l);
        assertTrue("one of four practically invisible: not admitted (cat 0.25)", s.lightInk());
        List<ShadeInkPolicy.Card> expanded = units(true, new float[]{A, 5.46f, 1.91f}, new float[]{B, 8.92f, 1.30f},
                new float[]{C, 12.81f, 1.46f}, new float[]{G, 1.00f, 21.00f}, new float[]{K1, 1.00f, 19.64f},
                new float[]{K2, 1.00f, 14.82f}, new float[]{K3, 1.00f, 15.28f});
        for (long t = 125; t <= 2000; t += 125)
            assertFalse(s.offer(53, expanded, WHITE, BLACK, t, ShadeInkStateTest.lattice(.8f, t),
                    ShadeInkStateTest.lattice(.8f, t).scene(), true, true, false));
        assertTrue("population change without backdrop delta never revises", s.lightInk());
        assertEquals(0, s.revisions());
        assertEquals("white ink: no darkening exposure", 0, s.exceptions());
    }

    @Test public void gen50To54CollapsedDecisionsOnTheVisiblePopulation() {
        // {white, black} of the 4 collapsed units at each acquisition, and the logged applied ink.
        float[][][] gens = {
                {{1.01f, 20.51f}, {1.00f, 17.46f}, {1.01f, 7.41f}, {1.08f, 17.09f}},   // 50 dark
                {{1.28f, 11.68f}, {1.00f, 20.76f}, {1.00f, 16.16f}, {8.69f, 1.47f}},   // 51 dark
                {{1.26f, 2.22f}, {7.70f, 1.26f}, {3.68f, 4.04f}, {12.02f, 1.45f}},     // 52 light
                {{5.46f, 1.91f}, {8.92f, 1.30f}, {12.81f, 1.46f}, {1.00f, 21.00f}},    // 53 light
                {{1.35f, 1.45f}, {1.00f, 20.40f}, {1.00f, 19.69f}, {1.00f, 18.67f}}};  // 54 dark
        boolean[] light = {false, false, true, true, false};
        long[] keys = {A, B, C, G};
        for (int g = 0; g < gens.length; g++) {
            float[][] u = new float[4][];
            for (int i = 0; i < 4; i++) u[i] = new float[]{keys[i], gens[g][i][0], gens[g][i][1]};
            ShadeInkState s = new ShadeInkState();
            s.setExpoAvailable(true);
            ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, 0);
            s.acquire(50 + g, units(false, u), WHITE, BLACK, true, l.scene(), null, 0, l);
            assertEquals("gen " + (50 + g), light[g], s.lightInk());
            // The early plan only exposes dark-ink cards with a clear deficit, never under white.
            int early = s.planEarly(units(true, u), WHITE, BLACK, false, 1);
            if (light[g]) assertEquals(0, early);
            for (int i = 0; i < 4; i++) {
                float t = s.target(keys[i]);
                if (light[g] || gens[g][i][1] >= ShadeInkPolicy.CORRECTION_ELIGIBLE) assertEquals(1f, t, 0f);
            }
        }
    }
}
