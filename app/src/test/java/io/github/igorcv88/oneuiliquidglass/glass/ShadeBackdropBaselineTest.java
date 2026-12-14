package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Random;

import org.junit.Test;

/**
 * Shade contrast after #239: the backdrop delta that gates an in-session revision, in CIE L*. The
 * replay matrix covers changes that must NOT count (noise, scroll, partial, slow drift, sample rank,
 * other rectangle) and changes that must (a real light/dark swap of the app behind the shade).
 */
public class ShadeBackdropBaselineTest {
    static final int N = ShadeBackdropBaseline.COLS * ShadeBackdropBaseline.ROWS;
    static final int[] RECT = {0, 400, 1440, 2400};

    static ShadeBackdropBaseline of(float[] y) { return ShadeBackdropBaseline.of(RECT, y, 0); }
    static float[] fill(float y) { float[] v = new float[N]; Arrays.fill(v, y); return v; }

    @Test public void lstarAnchors() {
        assertEquals(0f, ShadeBackdropBaseline.lstar(0f), 1e-3f);
        assertEquals(100f, ShadeBackdropBaseline.lstar(1f), 1e-3f);
        assertEquals(50f, ShadeBackdropBaseline.lstar(.1842f), .05f);
    }

    @Test public void identicalAndNoisyBackdropsAreNotExtreme() {
        assertFalse(of(fill(.2f)).delta(of(fill(.2f))).extreme());
        Random rnd = new Random(1);
        float[] a = fill(.2f), b = new float[N];
        for (int i = 0; i < N; i++) b[i] = Math.max(0f, .2f + (rnd.nextFloat() - .5f) * .1f);
        assertFalse(of(a).delta(of(b)).extreme());
    }

    @Test public void scrollOfAMixedPageIsNotExtreme() {
        // Alternating text lines and white, shifted by one row: many cells change, but in both directions.
        float[] a = new float[N], b = new float[N];
        for (int i = 0; i < N; i++) {
            int r = i / ShadeBackdropBaseline.COLS;
            a[i] = r % 2 == 0 ? .9f : .05f;
            b[i] = r % 2 == 1 ? .9f : .05f;
        }
        ShadeBackdropBaseline.Delta d = of(a).delta(of(b));
        assertTrue(d.changedShare() > .9f);
        assertFalse("no net direction: not a light/dark swap", d.extreme());
    }

    @Test public void partialChangeAndSlowDriftAreNotExtreme() {
        float[] a = fill(.1f), b = fill(.1f);
        for (int i = 0; i < N / 3; i++) b[i] = .9f;  // a third of the lattice (an image scrolled in)
        assertFalse(of(a).delta(of(b)).extreme());
        // Drift of 15 L* everywhere.
        assertFalse(of(fill(.1842f)).delta(of(fill(.33f))).extreme());
    }

    @Test public void realSwapIsExtremeInBothDirections() {
        assertTrue(of(fill(.03f)).delta(of(fill(.8f))).extreme());
        assertTrue(of(fill(.8f)).delta(of(fill(.03f))).extreme());
        ShadeBackdropBaseline.Delta d = of(fill(.03f)).delta(of(fill(.8f)));
        assertTrue(d.meanSigned() > 0f);
    }

    @Test public void incomparableWhenTheRectangleOrCellsDiffer() {
        ShadeBackdropBaseline a = of(fill(.03f));
        ShadeBackdropBaseline other = ShadeBackdropBaseline.of(new int[]{0, 0, 1440, 2000}, fill(.8f), 1);
        assertFalse(a.delta(other).comparable());
        assertFalse(a.delta(other).extreme());
        float[] sparse = new float[N];
        Arrays.fill(sparse, Float.NaN);
        sparse[0] = .8f; sparse[1] = .8f;
        assertFalse("too few comparable cells (secure/missing capture)", a.delta(of(sparse)).extreme());
        assertFalse(a.delta(null).comparable());
    }
}
