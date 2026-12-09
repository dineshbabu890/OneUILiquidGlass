package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Before;
import org.junit.Test;

public class DepthCommitR13Test {
    @Before public void reset() { DepthCommit.clearForTest(); }

    @Test public void restRequiresSameGeometryForSettleTime() {
        assertFalse(DepthCommit.settled("a", "a", 1000, 1000 + DepthCommit.SETTLE_MS - 1));
        assertTrue(DepthCommit.settled("a", "a", 1000, 1000 + DepthCommit.SETTLE_MS));
        assertFalse(DepthCommit.settled("b", "a", 1000, 5000));
        assertFalse(DepthCommit.settled(null, null, 0, 5000));
    }

    /** Capture R12c, obelisk: "sky" while the clock grows, "objectCapture" at rest. */
    @Test public void wakeAnimationNeverOverridesTheSceneAtRest() {
        String obelisk = "scd08b64e|0|8e33ae8c";
        assertEquals(DepthCommit.Kind.LANDSCAPE, DepthCommit.resolve(obelisk, DepthCommit.Kind.LANDSCAPE, false));
        assertNull(DepthCommit.committed(obelisk));
        assertEquals(DepthCommit.Kind.SUBJECT, DepthCommit.resolve(obelisk, DepthCommit.Kind.SUBJECT, true));
        // Next wake: the growing clock measures "sky" again; the committed subject is drawn.
        assertEquals(DepthCommit.Kind.SUBJECT, DepthCommit.resolve(obelisk, DepthCommit.Kind.LANDSCAPE, false));
        assertEquals(DepthCommit.Kind.SUBJECT, DepthCommit.resolve(obelisk, DepthCommit.Kind.SUBJECT, true));
    }

    /** Capture R12c, mountains: "none" (in front) while growing, then "sky" at rest. */
    @Test public void mountainsStayBehindOnLaterWakes() {
        String bay = "s9c13355f|0|6d8c542e";
        DepthCommit.resolve(bay, DepthCommit.Kind.LANDSCAPE, true);
        assertEquals(DepthCommit.Kind.LANDSCAPE, DepthCommit.resolve(bay, DepthCommit.Kind.NONE, false));
        // A slide after the shade closes (objectCapture measured in motion) keeps sky.
        assertEquals(DepthCommit.Kind.LANDSCAPE, DepthCommit.resolve(bay, DepthCommit.Kind.SUBJECT, false));
    }

    @Test public void restMeasurementReplacesCommitmentAndScenesAreSeparate() {
        DepthCommit.resolve("a|0|1", DepthCommit.Kind.LANDSCAPE, true);
        assertEquals(DepthCommit.Kind.NONE, DepthCommit.resolve("a|0|1", DepthCommit.Kind.NONE, true));
        assertEquals(DepthCommit.Kind.SUBJECT, DepthCommit.resolve("b|0|2", DepthCommit.Kind.SUBJECT, false));
        assertEquals(DepthCommit.Kind.NONE, DepthCommit.committed("a|0|1"));
    }

    @Test public void pendingNeverCommitsAndKeepsCommitment() {
        assertNull(DepthCommit.resolve("a|0|1", null, true));
        assertNull(DepthCommit.committed("a|0|1"));
        DepthCommit.resolve("a|0|1", DepthCommit.Kind.SUBJECT, true);
        assertEquals(DepthCommit.Kind.SUBJECT, DepthCommit.resolve("a|0|1", null, true));
    }

    @Test public void editorHasNoCommitment() {
        assertEquals(DepthCommit.Kind.NONE, DepthCommit.resolve(null, DepthCommit.Kind.NONE, false));
    }

    @Test public void ownerClipRechecksOnceAtRest() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/clock/ClockHooks.java")));
        assertTrue(src.contains("(last.settled() || !settled)) return last.clip();"));
        assertTrue(src.contains("DepthCommit.SETTLE_MS + 16L"));
        assertTrue(src.contains("DepthCommit.resolve(sceneKey, measuredKind, settled)"));
        // R13b: a wake starting on the frame the previous sleep ended on is not "at rest".
        assertTrue(src.contains("rest.epoch() != phaseEpoch"));
        assertTrue(src.contains("phaseEpoch++;"));
        assertEquals(400L, DepthCommit.SETTLE_MS);
    }
}
