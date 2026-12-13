package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * PR240 R3: the 21 physical openings of the REPEAT collection (APK bcbbc54; stages REPEAT = TikTok
 * paused, GOV = gov.br mixed then lighter, CONTROLS = the approved white references) replayed.
 *
 * <p>Data (no personal content): per card, the logged main contrast under white (L) and black (D) at
 * the opening's decision and at its last measured sample; the whole-viewport mean luma
 * (SHADE_PALETTE_COMMIT). Approximations, declared: each card's region is rebuilt as two equal
 * samples, the lightest giving L for white (opaque code 1) and the darkest giving D for black
 * (opaque code 0), which reproduces both logged scores exactly under the 90 % coverage quantile; the
 * viewport lattice is uniform at the logged mean (its cells were not logged in that build).
 * {@code applied}: the ink the device drew at the first decision (the previous policy and memory).
 * Expected: white on REPEAT and CONTROLS (the user's reference), black on GOV.</p>
 */
public class ShadeR3ReplayTest {
    static final ShadeInkPolicy.Ink WHITE = new ShadeInkPolicy.Ink(true, 1f, 1f, 1f, .78f, .78f);
    static final ShadeInkPolicy.Ink BLACK = new ShadeInkPolicy.Ink(false, 0f, 1f, 0f, .78f, ShadeInkPolicy.SECONDARY_ALPHA_CAP);

    record Case(boolean applied, String stage, int generation, float wholeLuma, float[][] decision, float[][] rest) {
        boolean expectedLight() { return !"GOV".equals(stage); }
        String name() { return stage + " g" + generation; }
    }

    static final Case[] CASES = {
        new Case(false, "REPEAT", 8, 0.40f, new float[][]{{3.25f, 6.34f}, {2.86f, 4.65f}, {1.71f, 6.27f}, {2.34f, 5.72f}, {1.97f, 4.69f}, {2.93f, 5.45f}, {1.83f, 4.94f}, {2.43f, 5.05f}, {16.46f, 1.27f}}, new float[][]{{3.24f, 5.94f}, {2.09f, 3.25f}, {2.35f, 3.68f}, {1.67f, 8.81f}, {2.24f, 5.75f}, {2.70f, 3.99f}, {2.68f, 4.39f}, {1.77f, 9.14f}, {16.92f, 1.22f}}),
        new Case(false, "REPEAT", 9, 0.40f, new float[][]{{3.25f, 6.34f}, {2.79f, 4.62f}, {1.74f, 5.76f}, {2.35f, 6.28f}, {1.82f, 4.71f}, {3.04f, 5.73f}, {1.84f, 4.96f}, {2.42f, 5.02f}, {16.46f, 1.27f}}, new float[][]{{3.24f, 6.18f}, {2.09f, 3.38f}, {3.28f, 3.87f}, {2.31f, 2.57f}, {4.63f, 1.61f}, {5.92f, 1.45f}, {3.14f, 3.02f}, {1.77f, 9.85f}, {16.74f, 1.23f}}),
        new Case(false, "REPEAT", 10, 0.41f, new float[][]{{3.25f, 6.34f}, {3.26f, 4.60f}, {1.83f, 5.60f}, {2.34f, 6.29f}, {2.00f, 5.62f}, {2.97f, 5.73f}, {1.79f, 5.16f}, {2.44f, 4.81f}, {16.47f, 1.27f}}, new float[][]{{3.24f, 6.27f}, {2.03f, 3.43f}, {2.74f, 3.87f}, {3.21f, 1.81f}, {5.07f, 1.56f}, {7.51f, 1.39f}, {9.84f, 1.45f}, {1.78f, 9.76f}, {16.68f, 1.24f}}),
        new Case(false, "REPEAT", 11, 0.33f, new float[][]{{3.25f, 6.34f}, {3.15f, 4.89f}, {1.65f, 6.27f}, {4.58f, 1.59f}, {4.63f, 1.49f}, {9.83f, 1.51f}, {1.83f, 3.53f}, {2.44f, 5.19f}, {16.19f, 1.29f}}, new float[][]{{3.24f, 6.28f}, {2.08f, 3.43f}, {2.85f, 3.88f}, {2.84f, 3.91f}, {3.48f, 3.08f}, {4.60f, 1.48f}, {4.21f, 1.28f}, {1.77f, 9.89f}, {16.68f, 1.24f}}),
        new Case(false, "REPEAT", 12, 0.33f, new float[][]{{3.25f, 6.33f}, {2.92f, 4.87f}, {1.77f, 6.34f}, {3.64f, 3.60f}, {4.76f, 1.93f}, {5.07f, 1.34f}, {1.76f, 4.94f}, {2.63f, 3.87f}, {16.22f, 1.29f}}, new float[][]{{3.24f, 5.94f}, {2.19f, 3.26f}, {3.02f, 3.68f}, {1.47f, 11.03f}, {2.26f, 5.79f}, {2.89f, 3.96f}, {2.70f, 4.28f}, {1.79f, 7.81f}, {16.93f, 1.22f}}),
        new Case(false, "REPEAT", 13, 0.40f, new float[][]{{3.25f, 6.34f}, {2.60f, 4.46f}, {1.67f, 6.40f}, {2.19f, 6.29f}, {1.74f, 4.32f}, {3.02f, 5.63f}, {1.90f, 4.82f}, {2.40f, 4.73f}, {16.47f, 1.27f}}, new float[][]{{2.46f, 6.39f}, {2.38f, 2.53f}, {2.59f, 4.62f}, {1.56f, 5.58f}, {1.62f, 7.04f}, {2.87f, 5.29f}, {3.13f, 5.02f}, {1.85f, 5.20f}, {2.43f, 6.28f}}),
        new Case(true, "REPEAT", 14, 0.33f, new float[][]{{3.35f, 5.67f}, {3.28f, 4.08f}, {2.14f, 4.67f}, {4.92f, 2.89f}, {1.67f, 2.21f}, {4.55f, 2.03f}, {3.21f, 1.46f}, {2.91f, 3.56f}, {16.24f, 1.29f}}, new float[][]{{3.29f, 5.36f}, {2.40f, 2.92f}, {3.26f, 3.25f}, {1.52f, 8.81f}, {1.43f, 3.54f}, {5.57f, 1.81f}, {6.81f, 1.45f}, {1.97f, 8.56f}, {16.73f, 1.24f}}),
        new Case(true, "GOV", 15, 0.67f, new float[][]{{1.23f, 16.39f}, {1.00f, 19.85f}, {1.00f, 6.46f}, {6.83f, 1.34f}, {5.01f, 1.64f}, {4.97f, 1.28f}, {10.52f, 1.31f}, {1.00f, 21.00f}, {1.00f, 20.14f}}, new float[][]{{1.67f, 7.57f}, {1.00f, 18.82f}, {1.00f, 20.85f}, {2.49f, 1.99f}, {5.51f, 1.57f}, {3.82f, 3.68f}, {6.73f, 1.23f}, {1.33f, 1.45f}, {1.00f, 20.42f}}),
        new Case(true, "GOV", 16, 0.67f, new float[][]{{1.06f, 19.70f}, {1.01f, 7.50f}, {1.00f, 16.65f}, {1.00f, 17.91f}, {6.46f, 2.32f}, {5.85f, 1.97f}, {3.31f, 2.40f}, {12.83f, 1.22f}, {5.86f, 3.40f}}, new float[][]{{1.01f, 17.44f}, {1.00f, 10.90f}, {1.00f, 13.21f}, {1.00f, 20.70f}, {1.00f, 17.71f}, {6.63f, 1.39f}, {5.51f, 2.08f}, {7.36f, 1.68f}, {12.98f, 1.51f}}),
        new Case(true, "GOV", 17, 0.74f, new float[][]{{1.11f, 17.99f}, {1.04f, 18.82f}, {1.00f, 8.81f}, {1.00f, 17.00f}, {1.00f, 20.94f}, {1.00f, 10.79f}, {6.30f, 1.26f}, {7.50f, 1.75f}, {8.71f, 1.87f}}, new float[][]{{1.03f, 16.84f}, {1.03f, 17.69f}, {1.00f, 18.10f}, {1.00f, 7.43f}, {1.00f, 17.00f}, {1.00f, 20.04f}, {1.61f, 10.68f}, {7.07f, 1.26f}, {3.79f, 4.00f}}),
        new Case(false, "GOV", 18, 0.84f, new float[][]{{1.15f, 17.75f}, {1.03f, 19.23f}, {1.05f, 17.48f}, {1.00f, 17.32f}, {1.00f, 13.56f}, {1.00f, 9.27f}, {1.00f, 19.85f}, {1.00f, 17.01f}, {8.76f, 1.70f}}, new float[][]{{1.03f, 17.24f}, {1.06f, 17.45f}, {1.03f, 17.28f}, {1.05f, 17.48f}, {1.00f, 17.62f}, {1.01f, 9.06f}, {1.00f, 16.48f}, {1.00f, 20.81f}, {3.56f, 4.66f}}),
        new Case(false, "GOV", 19, 0.79f, new float[][]{{1.21f, 16.85f}, {1.03f, 18.61f}, {1.00f, 17.85f}, {1.00f, 8.79f}, {1.00f, 17.38f}, {1.00f, 20.61f}, {1.05f, 9.18f}, {7.46f, 1.27f}, {8.56f, 1.70f}}, new float[][]{{1.16f, 18.00f}, {1.03f, 17.33f}, {1.03f, 18.61f}, {1.03f, 18.00f}, {1.00f, 14.33f}, {1.00f, 11.58f}, {1.00f, 20.61f}, {1.00f, 10.59f}, {9.16f, 1.27f}}),
        new Case(true, "CONTROLS", 20, 0.41f, new float[][]{{3.04f, 6.77f}, {2.61f, 5.27f}, {3.31f, 4.80f}, {2.45f, 6.32f}, {2.22f, 6.36f}, {2.63f, 3.76f}, {2.85f, 1.81f}, {5.50f, 2.69f}, {2.59f, 4.65f}}, new float[][]{{3.28f, 4.73f}, {2.83f, 5.55f}, {3.12f, 5.18f}, {2.72f, 5.33f}, {2.36f, 6.31f}, {2.18f, 6.40f}, {2.11f, 3.17f}, {3.27f, 1.81f}, {4.26f, 3.84f}}),
        new Case(true, "CONTROLS", 21, 0.41f, new float[][]{{3.04f, 6.77f}, {2.61f, 5.27f}, {3.31f, 4.80f}, {2.45f, 6.32f}, {2.22f, 6.36f}, {2.63f, 3.76f}, {2.85f, 1.81f}, {5.50f, 2.69f}, {2.59f, 4.65f}}, new float[][]{{2.94f, 6.77f}, {2.86f, 5.27f}, {3.33f, 4.26f}, {2.45f, 6.32f}, {2.18f, 6.40f}, {2.68f, 3.17f}, {3.23f, 1.81f}, {5.50f, 3.15f}}),
        new Case(false, "CONTROLS", 22, 0.42f, new float[][]{{3.34f, 4.65f}, {5.02f, 1.57f}, {2.19f, 2.87f}, {2.07f, 7.77f}, {2.36f, 4.71f}, {1.43f, 4.34f}, {2.24f, 4.44f}, {3.87f, 5.26f}}, new float[][]{{2.95f, 5.05f}, {3.81f, 1.46f}, {1.56f, 3.90f}, {1.78f, 8.75f}, {1.37f, 4.28f}, {1.46f, 4.29f}, {2.17f, 4.30f}, {3.72f, 5.44f}}),
        new Case(false, "CONTROLS", 23, 0.44f, new float[][]{{2.95f, 5.06f}, {4.75f, 1.47f}, {1.81f, 2.71f}, {1.78f, 8.75f}, {2.02f, 4.28f}, {1.20f, 4.33f}, {2.14f, 4.26f}, {3.72f, 5.43f}}, new float[][]{{2.95f, 5.09f}, {3.81f, 1.46f}, {1.55f, 3.90f}, {1.78f, 8.74f}, {1.37f, 4.28f}, {1.46f, 4.29f}, {2.11f, 4.35f}, {3.73f, 5.43f}}),
        new Case(true, "CONTROLS", 24, 0.40f, new float[][]{{3.35f, 5.27f}, {4.79f, 1.43f}, {1.33f, 1.33f}, {2.29f, 2.80f}, {1.95f, 2.12f}, {1.33f, 1.49f}, {2.12f, 3.90f}, {3.86f, 5.14f}}, new float[][]{{3.35f, 5.37f}, {4.14f, 1.39f}, {1.33f, 1.29f}, {2.29f, 2.78f}, {1.60f, 2.55f}, {1.65f, 1.52f}, {2.16f, 3.84f}, {3.86f, 5.14f}}),
        new Case(true, "CONTROLS", 25, 0.42f, new float[][]{{3.03f, 4.46f}, {4.92f, 1.46f}, {2.07f, 3.14f}, {1.99f, 7.48f}, {1.95f, 5.88f}, {1.30f, 1.49f}, {2.15f, 4.20f}, {3.76f, 5.27f}}, new float[][]{{3.07f, 4.52f}, {4.24f, 1.38f}, {1.33f, 2.48f}, {2.00f, 7.48f}, {1.34f, 5.87f}, {1.44f, 2.75f}, {2.21f, 4.13f}, {3.76f, 5.27f}}),
        new Case(true, "CONTROLS", 26, 0.44f, new float[][]{{3.35f, 5.25f}, {4.82f, 1.47f}, {1.75f, 2.65f}, {1.74f, 9.04f}, {2.67f, 4.16f}, {1.22f, 5.67f}, {2.06f, 4.44f}, {3.71f, 5.45f}}, new float[][]{{3.35f, 5.28f}, {3.97f, 1.45f}, {1.44f, 3.71f}, {1.74f, 9.03f}, {1.38f, 4.19f}, {1.47f, 4.23f}, {2.11f, 4.48f}, {3.71f, 5.45f}}),
        new Case(true, "CONTROLS", 27, 0.45f, new float[][]{{4.18f, 4.31f}, {4.68f, 1.48f}, {2.14f, 2.55f}, {1.85f, 9.14f}, {3.17f, 4.67f}, {1.41f, 7.99f}, {1.68f, 4.73f}, {3.64f, 5.49f}}, new float[][]{{4.18f, 4.29f}, {4.10f, 1.48f}, {1.36f, 3.72f}, {1.84f, 9.14f}, {1.33f, 4.66f}, {1.45f, 4.74f}, {1.67f, 4.70f}, {3.64f, 5.49f}}),
        new Case(false, "CONTROLS", 28, 0.46f, new float[][]{{5.53f, 3.77f}, {4.92f, 2.31f}, {1.96f, 2.50f}, {1.81f, 6.92f}, {2.94f, 4.26f}, {1.34f, 9.80f}, {1.43f, 4.68f}, {3.55f, 5.50f}}, new float[][]{{5.56f, 3.64f}, {4.27f, 2.31f}, {1.33f, 3.67f}, {1.80f, 6.93f}, {1.43f, 4.26f}, {1.44f, 8.93f}, {1.43f, 4.63f}, {3.55f, 5.50f}}),
    };

    /** A card whose two samples give exactly the logged white and black scores. */
    static ShadeInkPolicy.Card card(long key, float white, float black) {
        float hi = Math.max(0f, Math.min(1f, 1.05f / white - .05f));
        float lo = Math.max(0f, Math.min(1f, .05f * black - .05f));
        if (lo > hi) { float m = (lo + hi) / 2f; lo = m; hi = m; }
        ShadeInkPolicy.Region r = new ShadeInkPolicy.Region(
                new float[]{RegionalTone.linearToSrgb(lo), RegionalTone.linearToSrgb(hi)}, new float[]{1f, 1f});
        return new ShadeInkPolicy.Card(key, r, new ShadeInkPolicy.Region(null, null), 1f, true);
    }

    static List<ShadeInkPolicy.Card> cards(float[][] ld) {
        List<ShadeInkPolicy.Card> out = new ArrayList<>();
        for (int i = 0; i < ld.length; i++) out.add(card(i + 1, ld[i][0], ld[i][1]));
        return out;
    }

    static ShadeInkPolicy.Scene scene(Case c) {
        return ShadeInkPolicy.Scene.uniform(c.wholeLuma(), ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS);
    }

    @Test public void rebuiltCardsReproduceTheLoggedScores() {
        for (Case c : CASES) {
            List<ShadeInkPolicy.Card> k = cards(c.decision());
            ShadeInkPolicy.Candidate w = ShadeInkPolicy.evaluate(k, WHITE), b = ShadeInkPolicy.evaluate(k, BLACK);
            for (int i = 0; i < k.size(); i++) {
                assertEquals(c.name() + " L" + i, c.decision()[i][0], w.cards().get(i).main(), c.decision()[i][0] * .02f + .02f);
                assertEquals(c.name() + " D" + i, c.decision()[i][1], b.cards().get(i).main(), c.decision()[i][1] * .02f + .02f);
            }
        }
    }

    @Test public void thePreviousPolicyFailedTheReferencesAndTheNewOnePassesThemAll() {
        int previousWrong = 0;
        StringBuilder log = new StringBuilder();
        for (Case c : CASES) {
            if (c.applied() != c.expectedLight()) previousWrong++;
            ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(cards(c.decision()), WHITE, BLACK, true, scene(c));
            log.append(c.name()).append(' ').append(d.reason()).append(' ').append(d.admission().describe()).append('\n');
            assertEquals(c.name() + " " + d.reason() + " " + d.admission().describe(), c.expectedLight(), d.lightInk());
        }
        // REPEAT 8-13, GOV 15-17, CONTROLS 22, 23, 28: 12 of the 21 first decisions were not the reference.
        assertEquals(log.toString(), 12, previousWrong);
    }

    @Test public void restingEvidenceEndorsesTheSameInk() {
        for (Case c : CASES) {
            ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(cards(c.rest()), WHITE, BLACK, true, scene(c));
            if (c.expectedLight()) assertTrue(c.name() + " " + d.reason(), d.lightInk());
            else if (d.lightInk()) {
                // A GOV rest sample that does not admit black must at least keep it holdable (no release).
                assertTrue(c.name() + " " + d.reason(),
                        ShadeInkPolicy.holdable(cards(c.rest()), WHITE, BLACK, scene(c)).admitted());
            }
        }
    }

    @Test public void theControlsAtRestAreKeptWhiteByTheSceneCriterion() {
        // CONTROLS 28 at rest: half of the cards practically invisible in white. The viewport (mean
        // luma 0.46, about L*50) rejects black; over a GOV-like viewport the scene and card criteria
        // would pass and only robustness (its cards at 1.34-1.43:1, within 4 L* of 1.5:1) keeps white.
        Case c28 = null;
        for (Case c : CASES) if (c.generation() == 28) c28 = c;
        List<ShadeInkPolicy.Card> k = cards(c28.rest());
        ShadeInkPolicy.Decision d = ShadeInkPolicy.decide(k, WHITE, BLACK, true, scene(c28));
        assertTrue(d.lightInk());
        assertEquals("native:scene", d.reason());
        ShadeInkPolicy.Scene gov = ShadeInkPolicy.Scene.uniform(.67f, ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS);
        assertTrue(ShadeInkPolicy.admit(k, WHITE, BLACK, gov, ShadeInkPolicy.SCENE_SHARE, ShadeInkPolicy.ADMIT_SHARE).admitted());
        assertTrue(ShadeInkPolicy.decide(k, WHITE, BLACK, true, gov).reason().startsWith("native:notRobust("));
    }
}
