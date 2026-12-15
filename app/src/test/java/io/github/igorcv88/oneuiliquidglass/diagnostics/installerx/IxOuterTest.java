package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class IxOuterTest {
    private static boolean insideCard(float x, float y, float l, float t, float w, float h, float r) {
        if (x < l || y < t || x > l + w || y > t + h) return false;
        float cx = Math.max(l + r, Math.min(x, l + w - r)), cy = Math.max(t + r, Math.min(y, t + h - r));
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    @Test public void neverCoversTheCard() {
        float l = 240, t = 1100, w = 960, h = 1000, r = 70;
        List<float[]> rects = IxOuter.cover(1440, 3120, l, t, w, h, r, IxOuter.SLICES);
        assertTrue(rects.size() <= 4 + 4 * (1 + 2 * IxOuter.SLICES));
        for (float[] q : rects)
            for (float x = q[0] + 0.01f; x < q[2]; x += Math.max(0.5f, (q[2] - q[0]) / 40))
                for (float y = q[1] + 0.01f; y < q[3]; y += Math.max(0.5f, (q[3] - q[1]) / 40))
                    assertFalse(x + "," + y, insideCard(x, y, l, t, w, h, r - 0.01f));
    }

    @Test public void coversTheOutsideUpToASliver() {
        float l = 240, t = 1100, w = 960, h = 1000, r = 70;
        List<float[]> rects = IxOuter.cover(1440, 3120, l, t, w, h, r, IxOuter.SLICES);
        int missed = 0, outside = 0;
        for (float x = 0.5f; x < 1440; x += 3) for (float y = 0.5f; y < 3120; y += 3) {
            if (insideCard(x, y, l, t, w, h, r)) continue;
            outside++;
            boolean hit = false;
            for (float[] q : rects) if (x >= q[0] && x < q[2] && y >= q[1] && y < q[3]) { hit = true; break; }
            if (!hit) {
                missed++;
                // Only a sliver along the arc stays unblurred.
                float cx = Math.max(l + r, Math.min(x, l + w - r)), cy = Math.max(t + r, Math.min(y, t + h - r));
                float d = (float) Math.hypot(x - cx, y - cy) - r;
                assertTrue("gap " + d + " at " + x + "," + y, d < r / (IxOuter.SLICES + 4f));
            }
        }
        assertTrue(missed < outside / 2000);
    }

    @Test public void squareCardIsFourStrips() {
        assertEquals(4, IxOuter.cover(100, 100, 10, 10, 50, 50, 0, 6).size());
    }
}
