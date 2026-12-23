package io.github.igorcv88.oneuiliquidglass.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import org.junit.After;
import org.junit.Test;

public final class SurfaceCostTrackerTest {
    @After public void tearDown() {
        SurfaceCostTracker.reset();
    }

    @Test public void tracksPerSurfaceActivationsAveragesMaxAndSkipped() {
        SurfaceCostTracker.reset();
        assertEquals("", SurfaceCostTracker.formatSummary());

        SurfaceCostTracker.record("shade", 200_000L); // 200 us
        SurfaceCostTracker.record("shade", 600_000L); // 600 us
        SurfaceCostTracker.recordSkipped("shade");

        Map<String, SurfaceCostTracker.Sample> snap = SurfaceCostTracker.snapshot();
        SurfaceCostTracker.Sample s = snap.get("shade");
        assertEquals(2L, s.activations);
        assertEquals(1L, s.skipped);
        assertEquals(400L, s.avgUs);
        assertEquals(600L, s.maxUs);

        String text = SurfaceCostTracker.formatSummary();
        assertTrue(text, text.contains("shade: 2 calls · avg 400 us · max 600 us · skipped 1"));
    }
}
