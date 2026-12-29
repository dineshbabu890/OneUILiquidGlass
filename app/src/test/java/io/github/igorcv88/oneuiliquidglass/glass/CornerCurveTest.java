package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;
import org.junit.Test;

public class CornerCurveTest {
    /** Signed distance of the curve's points to the circular region of radius r: above 0, outside it. */
    private static float[] gap(float r, float half, float regionRadius) {
        float e = CornerCurve.extent(r, half), n = CornerCurve.exponent(r, e);
        float min = 0, max = -Float.MAX_VALUE;
        for (int i = 1; i < 200; i++) {
            double t = Math.PI / 2 * i / 200;
            double x = e - e * Math.pow(Math.cos(t), 2 / n), y = e - e * Math.pow(Math.sin(t), 2 / n);
            double d = x < regionRadius && y < regionRadius
                    ? Math.hypot(regionRadius - x, regionRadius - y) - regionRadius : -Math.min(x, y);
            min = Math.min(min, (float) d); max = Math.max(max, (float) d);
        }
        return new float[]{min, max};
    }

    @Test public void startsEarlierThanTheCircleAndStaysUnderTheLine() {
        float e = CornerCurve.extent(86f, 120f);
        assertEquals(86f * CornerCurve.REACH, e, .01f);
        float n = CornerCurve.exponent(86f, e);
        assertTrue("traced on the reference: 2.4-3.4, was " + n, n > 2.4f && n < 3.4f);
        float[] gap = gap(86f, 120f, 86f);
        assertTrue("region past the line: " + gap[0], gap[0] > -1.5f);
        assertTrue("line past the region: " + gap[1], gap[1] < 1.5f);
    }

    @Test public void clipNeverCutsTheCurve() {
        for (float r : new float[]{48f, 86f, 96f, 108f, 119f, 120f})
            assertTrue("r=" + r, gap(r, 120f, r * CornerCurve.CLIP)[1] <= .05f);
    }

    @Test public void withoutRoomItIsTheCircle() {
        assertEquals(108f, CornerCurve.extent(108f, 108f), 0f);
        assertEquals(2f, CornerCurve.exponent(108f, 108f), 0f);
        assertEquals("just above, no jump", 2f, CornerCurve.exponent(108f, 108.5f), .05f);
        assertEquals(0f, CornerCurve.extent(0f, 108f), 0f);
        assertEquals(2f, CornerCurve.exponent(0f, 0f), 0f);
    }
}
