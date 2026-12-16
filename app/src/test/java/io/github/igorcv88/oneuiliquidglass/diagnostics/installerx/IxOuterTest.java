package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class IxOuterTest {
    private static final float L = 240, T = 1100, W = 960, H = 1000, R = 70;

    private static boolean insideCard(float x, float y, float r) {
        if (x < L || y < T || x > L + W || y > T + H) return false;
        float cx = Math.max(L + r, Math.min(x, L + W - r)), cy = Math.max(T + r, Math.min(y, T + H - r));
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    private static boolean covered(List<float[]> rects, float x, float y) {
        for (float[] q : rects) if (x >= q[0] && x < q[2] && y >= q[1] && y < q[3]) return true;
        return false;
    }

    @Test public void everyPointOutsideTheCardIsCovered() {
        List<float[]> rects = IxOuter.cover(1440, 3120, L, T, W, H, R);
        assertEquals(8, rects.size());
        for (float x = 0.25f; x < 1440; x += 1.5f) for (float y = 0.25f; y < 3120; y += 1.5f)
            if (!insideCard(x, y, R)) assertTrue(x + "," + y, covered(rects, x, y));
    }

    @Test public void reachesIntoTheCardOnlyUnderItsCorners() {
        List<float[]> rects = IxOuter.cover(1440, 3120, L, T, W, H, R);
        for (float x = L + 0.25f; x < L + W; x += 2f) for (float y = T + 0.25f; y < T + H; y += 2f) {
            if (!covered(rects, x, y)) continue;
            boolean corner = (x < L + R || x >= L + W - R) && (y < T + R || y >= T + H - R);
            assertTrue(x + "," + y, corner);
        }
        assertFalse(covered(rects, L + W / 2, T + H / 2));
    }

    @Test public void squareCardIsFourStrips() {
        assertEquals(4, IxOuter.cover(100, 100, 10, 10, 50, 50, 0).size());
    }
}
