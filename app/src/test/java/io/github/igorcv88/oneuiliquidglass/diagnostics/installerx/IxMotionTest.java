package io.github.igorcv88.oneuiliquidglass.diagnostics.installerx;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class IxMotionTest {
    @Test public void onlyAShortenedScaleIsRaised() {
        assertEquals(1f, IxMotion.scale(0.33f), 0f);
        assertEquals(1f, IxMotion.scale(0.5f), 0f);
        assertEquals(1f, IxMotion.scale(1f), 0f);
        assertEquals(1.5f, IxMotion.scale(1.5f), 0f);
    }

    @Test public void animationsTurnedOffStayOff() { assertEquals(0f, IxMotion.scale(0f), 0f); }
}
