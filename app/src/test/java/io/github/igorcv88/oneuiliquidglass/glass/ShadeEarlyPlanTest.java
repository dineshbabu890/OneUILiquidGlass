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

    // ---- D2: the visible initial population decides; an expanded candidate never revises it ----

    @Test public void gen53CollapsedStaysWhiteAndItsExpansionDoesNotReviseWithoutABackdropChange() {
        List<ShadeInkPolicy.Card> collapsed = units(false, new float[]{A, 5.46f, 1.91f}, new float[]{B, 8.92f, 1.30f},
                new float[]{C, 12.81f, 1.46f}, new float[]{G, 1.00f, 21.00f});
        ShadeInkState s = new ShadeInkState();
        ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, 0);
        s.acquire(53, collapsed, WHITE, BLACK, true, l.scene(), null, 0, l);
        assertTrue("one of four practically invisible: not admitted (cat 0.25)", s.lightInk());
        List<ShadeInkPolicy.Card> expanded = units(true, new float[]{A, 5.46f, 1.91f}, new float[]{B, 8.92f, 1.30f},
                new float[]{C, 12.81f, 1.46f}, new float[]{G, 1.00f, 21.00f}, new float[]{K1, 1.00f, 19.64f},
                new float[]{K2, 1.00f, 14.82f}, new float[]{K3, 1.00f, 15.28f});
        for (long t = 125; t <= 2000; t += 125)
            assertFalse(s.offer(53, expanded, WHITE, BLACK, t, ShadeInkStateTest.lattice(.8f, t),
                    ShadeInkStateTest.lattice(.8f, t).scene(), true));
        assertTrue("population change without backdrop delta never revises", s.lightInk());
        assertEquals(0, s.revisions());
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
            ShadeBackdropBaseline l = ShadeInkStateTest.lattice(.8f, 0);
            s.acquire(50 + g, units(false, u), WHITE, BLACK, true, l.scene(), null, 0, l);
            assertEquals("gen " + (50 + g), light[g], s.lightInk());
        }
    }
}
