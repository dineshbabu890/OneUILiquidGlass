package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import android.graphics.PointF;
import android.view.Surface;
import org.junit.Test;

public class WaterWaveFieldTest {

    @Test public void impulsePropagatesAsBoundedSymmetricWave() {
        WaterWaveField field = new WaterWaveField();
        field.resetForTest(1080, 2400);
        assertTrue(field.visibleRows == WaterWaveField.LONG_CELLS);
        assertTrue((field.visibleCols & 1) == 1);
        assertEquals(field.visibleCols * 2 - 1, field.fineCols);
        assertEquals(field.visibleRows * 2 - 1, field.fineRows);

        field.impulse(540f, 1200f);
        field.advance(0.016f, 1f);
        float earlyMax = field.maxAbsHeight();
        assertTrue("expected wave motion after impulse", earlyMax > 1f);
        assertTrue("height must remain clamped", earlyMax <= 100f);

        // Advance several frames and confirm energy travels outward and stays finite.
        for (int i = 0; i < 20; i++) field.advance(0.016f, 1f);
        field.upsample();
        assertEquals(field.fineCols * field.fineRows, field.fine.length);
        float peakFine = 0f;
        for (float v : field.fine) {
            assertFalse(Float.isNaN(v));
            assertFalse(Float.isInfinite(v));
            peakFine = Math.max(peakFine, Math.abs(v));
        }
        assertTrue("upsampled field should contain live wave amplitude", peakFine > 0.001f);
        assertTrue("upsampled field should stay normalized", peakFine <= 1.2f);
    }

    @Test public void dropProfileFormsCrestAndOuterTroughThenZero() {
        assertEquals(1f, WaterWaveField.dropProfile(0f), 1e-5f);
        assertEquals(0f, WaterWaveField.dropProfile(1f), 1e-5f);
        assertTrue(WaterWaveField.dropProfile(1.425f) < -0.1f);
        assertEquals(0f, WaterWaveField.dropProfile(2.0f), 1e-6f);
    }

    @Test public void fold8SidePowerFallbackFollowsRotation() {
        float[] portrait = RippleHooks.sidePowerFallbackCoords(1080, 2520, Surface.ROTATION_0);
        assertEquals(1080f, portrait[0], 1e-3f);
        assertEquals(2520f * 0.44f, portrait[1], 1e-3f);

        float[] rot90 = RippleHooks.sidePowerFallbackCoords(2520, 1080, Surface.ROTATION_90);
        assertEquals(0f, rot90[1], 1e-3f);
        assertEquals(2520f * 0.44f, rot90[0], 1e-3f);

        float[] rot270 = RippleHooks.sidePowerFallbackCoords(2520, 1080, Surface.ROTATION_270);
        assertEquals(1080f, rot270[1], 1e-3f);
        assertEquals(2520f * 0.56f, rot270[0], 1e-3f);
    }
}
