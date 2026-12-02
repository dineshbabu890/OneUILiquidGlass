package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** R20: the landscape Depth probe's result outlives a logcat clear (repeated in the producer status). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class VexFwkDepthTest {
    @Test public void theLatestProbeResultIsInTheProducerStatus() {
        VexFwkDepth.report("probe service=7 permission=signature|privileged held=false bind=securityException");
        assertTrue(DepthSource.status().contains("landscapeDepth{probe service=7 permission=signature|privileged"
                + " held=false bind=securityException}"));
    }
}
