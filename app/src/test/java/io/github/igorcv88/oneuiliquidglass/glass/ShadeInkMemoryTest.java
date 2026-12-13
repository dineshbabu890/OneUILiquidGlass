package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Random;

import org.junit.Test;

/** PR240: the ink is held between openings only over a proven-equivalent scene and population. */
public class ShadeInkMemoryTest {
    static final int[] VIEW = {0, 120, 1440, 3120};

    static ShadeBackdropBaseline scene(float y, float noiseLstar, long seed) {
        float[] v = new float[ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS];
        Random r = new Random(seed);
        for (int i = 0; i < v.length; i++) {
            float l = ShadeBackdropBaseline.lstar(y) + (noiseLstar == 0f ? 0f : (r.nextFloat() * 2f - 1f) * noiseLstar);
            v[i] = ShadeInkPolicy.fromLstar(l);
        }
        return ShadeBackdropBaseline.of(VIEW, v, seed);
    }

    static ShadeInkMemory memory(boolean light, int units, long at) {
        return new ShadeInkMemory(scene(.3f, 0f, 1), units, light, "cfg", true, at);
    }

    @Test public void usedOnlyWhenEveryConditionHolds() {
        ShadeInkMemory m = memory(true, 7, 0);
        assertTrue(ShadeInkMemory.match(m, scene(.3f, 3f, 2), 7, "cfg", true, 30_000).use());
        assertEquals("none", ShadeInkMemory.match(null, scene(.3f, 0f, 2), 7, "cfg", true, 1).why());
        assertEquals("native", ShadeInkMemory.match(m, scene(.3f, 0f, 2), 7, "cfg", false, 1).why());
        assertEquals("config", ShadeInkMemory.match(m, scene(.3f, 0f, 2), 7, "other", true, 1).why());
        assertEquals("age", ShadeInkMemory.match(m, scene(.3f, 0f, 2), 7, "cfg", true, ShadeInkMemory.MAX_AGE_MS + 1).why());
        assertTrue(ShadeInkMemory.match(m, scene(.3f, 0f, 2), 10, "cfg", true, 1).why().startsWith("population"));
        // Another scene (a cut to a bright page): not equivalent.
        assertTrue(ShadeInkMemory.match(m, scene(.8f, 0f, 2), 7, "cfg", true, 1).why().startsWith("backdrop"));
        // A different viewport (rotation, another display size): not comparable.
        ShadeBackdropBaseline rotated = ShadeBackdropBaseline.of(new int[]{0, 0, 3120, 1440}, new float[24], 3);
        assertFalse(ShadeInkMemory.match(m, rotated, 7, "cfg", true, 1).use());
    }

    @Test public void populationSlackIsOneCardOrTwentyPercent() {
        ShadeInkMemory m = memory(true, 7, 0);
        assertTrue(ShadeInkMemory.match(m, scene(.3f, 0f, 2), 9, "cfg", true, 1).use());
        assertTrue(ShadeInkMemory.match(m, scene(.3f, 0f, 2), 5, "cfg", true, 1).use());
        assertFalse(ShadeInkMemory.match(m, scene(.3f, 0f, 2), 10, "cfg", true, 1).use());
        ShadeInkMemory small = memory(true, 2, 0);
        assertTrue(ShadeInkMemory.match(small, scene(.3f, 0f, 2), 3, "cfg", true, 1).use());
        assertFalse(ShadeInkMemory.match(small, scene(.3f, 0f, 2), 4, "cfg", true, 1).use());
    }

    @Test public void equivalenceToleratesAVideoFrameButNotAPartialScroll() {
        ShadeBackdropBaseline a = scene(.3f, 0f, 1);
        assertTrue(a.delta(scene(.3f, 4f, 9)).equivalent());
        // Half the lattice moved by 20 L*: another section of the page.
        float[] v = new float[24];
        for (int i = 0; i < 24; i++) v[i] = i < 12 ? ShadeInkPolicy.fromLstar(ShadeBackdropBaseline.lstar(.3f) + 20f) : .3f;
        assertFalse(a.delta(ShadeBackdropBaseline.of(VIEW, v, 5)).equivalent());
        // Unknown cells do not make a scene equivalent.
        float[] nan = new float[24];
        Arrays.fill(nan, Float.NaN);
        assertFalse(a.delta(ShadeBackdropBaseline.of(VIEW, nan, 6)).equivalent());
    }
}
