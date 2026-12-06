package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Quick Tools uses the approved QS angular wrap even with a separately owned SF blur. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public final class GlassDirectionalWrapTest {
    @Test public void quickToolsSelectsTheLiveEdgeModelWithoutALiveBridge() {
        assertEquals(1f, GlassDrawable.edgeModelUniform(false, true), 0f);
        assertEquals(1f, GlassDrawable.directionalWrapUniform(true), 0f);
    }

    @Test public void existingCallersRetainTheirPreviousModelAndUnwrappedLight() {
        assertEquals(0f, GlassDrawable.edgeModelUniform(false, false), 0f);
        assertEquals(1f, GlassDrawable.edgeModelUniform(true, false), 0f);
        assertEquals(0f, GlassDrawable.directionalWrapUniform(false), 0f);
    }
}
