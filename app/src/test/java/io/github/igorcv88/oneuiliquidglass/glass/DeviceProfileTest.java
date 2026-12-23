package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DeviceProfileTest {
    @Test public void classifiesS25UltraAndFold8Displays() {
        // S25 Ultra portrait: 1440x3120 @ 3.5x (~411x891 dp).
        DeviceProfile s25Portrait = DeviceProfile.fromMetrics(1440, 3120, 3.5f);
        assertEquals(DeviceProfile.DisplayClass.COMPACT, s25Portrait.displayClass);
        assertFalse(s25Portrait.foldableUnfolded);
        assertTrue(s25Portrait.isCenterGridWidth(1344));
        assertFalse(s25Portrait.isCenterGridWidth(660));

        // S25 Ultra landscape: 3120x1440 @ 3.5x (~891x411 dp).
        DeviceProfile s25Landscape = DeviceProfile.fromMetrics(3120, 1440, 3.5f);
        assertEquals(DeviceProfile.DisplayClass.WIDE, s25Landscape.displayClass);
        assertFalse(s25Landscape.foldableUnfolded);

        // Galaxy Z Fold 8 cover screen: ~1080x2520 @ 2.625x (~411x960 dp).
        DeviceProfile foldCover = DeviceProfile.fromMetrics(1080, 2520, 2.625f);
        assertEquals(DeviceProfile.DisplayClass.COMPACT, foldCover.displayClass);
        assertFalse(foldCover.foldableUnfolded);
        assertTrue(foldCover.isCenterGridWidth(996));
        assertFalse(foldCover.isCenterGridWidth(480));

        // Galaxy Z Fold 8 unfolded inner display: ~2184x1968 @ 2.625x (~832x750 dp).
        DeviceProfile foldInner = DeviceProfile.fromMetrics(2184, 1968, 2.625f);
        assertEquals(DeviceProfile.DisplayClass.WIDE, foldInner.displayClass);
        assertTrue(foldInner.foldableUnfolded);
        assertTrue(foldInner.isCenterGridWidth(2040));
        assertFalse(foldInner.isCenterGridWidth(1000));
    }

    @Test public void scalesBaselinePixelsProportionallyToDensity() {
        DeviceProfile baseline = DeviceProfile.fromMetrics(1440, 3120, 3.5f);
        assertEquals(80, baseline.scalePx(80));
        assertEquals(24f, baseline.scalePx(24f), 0.001f);

        DeviceProfile fold = DeviceProfile.fromMetrics(2184, 1968, 2.625f);
        // 80 * (2.625 / 3.5) = 60 px (identical physical size in dp).
        assertEquals(60, fold.scalePx(80));
        assertEquals(18f, fold.scalePx(24f), 0.001f);
        assertEquals(0, fold.scalePx(0));
        assertEquals(0, fold.scalePx(-10));
        assertEquals(0f, fold.scalePx(Float.NaN), 0f);
    }
}
