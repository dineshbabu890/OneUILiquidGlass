package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Round 12 (collection OULG_PR231_R12_20261207_191344): every wake of a rotating collection came up
 * with Samsung's heights 2.375 for both scenes, whose confirmed Depth heights are 2.068; the module
 * re-measured after the first draw (clock 1249x1115 then 1249x999, Depth sky then objectCapture).
 */
public class WakeCorrectionR12Test {
    private static final List<Float> SOLVED = List.of(2.0679927f, 2.0679927f, 2.0679927f, 2.0679927f, 2.0679927f);
    private static final List<Float> SAMSUNG = List.of(2.3754048f, 2.3754048f, 2.3754048f, 2.3754048f, 2.3754048f);
    private static final WakeGeometry.Key KEY = new WakeGeometry.Key("scd08b64e", "layout", "1440x3120/0/560", "font");

    @Test public void narrowClockHeightIsNotReplayedAfterWidening() {
        String scene = "scd08b64e";
        var narrow = new WakeGeometry.Key(scene, "layout", "1440x3120/0/560/width=725", "font");
        var wide = new WakeGeometry.Key(scene, "layout", "1440x3120/0/560/width=1249", "font");
        List<Float> tall = java.util.Collections.nCopies(5, 3.7579908f);
        WakeGeometry.rememberSaved(scene, "layout", tall);
        WakeGeometry.choose(narrow, scene, false, tall, false);
        assertEquals(tall, WakeGeometry.awakeCorrection(narrow, scene, SAMSUNG));
        assertNull(WakeGeometry.awakeCorrection(wide, scene, SAMSUNG));
        assertNull(WakeGeometry.choose(wide, scene, false, SAMSUNG, true));
    }

    @Before @After public void clear() { WakeGeometry.clear(); }

    @Test public void aCorroboratedSceneGetsItsHeightsBeforeTheFirstDraw() {
        WakeGeometry.rememberSaved("scd08b64e", "layout", SOLVED);
        assertNull("not yet seen on screen", WakeGeometry.awakeCorrection(KEY, "scd08b64e", SAMSUNG));
        WakeGeometry.choose(KEY, "scd08b64e", false, SOLVED, false);
        assertEquals(SOLVED, WakeGeometry.awakeCorrection(KEY, "scd08b64e", SAMSUNG));
        assertNull("already right", WakeGeometry.awakeCorrection(KEY, "scd08b64e", SOLVED));
    }

    @Test public void neverAnotherScenesOrAnotherLayoutsHeights() {
        WakeGeometry.rememberSaved("scd08b64e", "layout", SOLVED);
        WakeGeometry.choose(KEY, "scd08b64e", false, SOLVED, false);
        assertNull(WakeGeometry.awakeCorrection(KEY, "s9c13355f", SAMSUNG));
        WakeGeometry.Key other = new WakeGeometry.Key("scd08b64e", "otherLayout", "1440x3120/0/560", "font");
        assertNull(WakeGeometry.awakeCorrection(other, "scd08b64e", SAMSUNG));
        WakeGeometry.Key font = new WakeGeometry.Key("scd08b64e", "layout", "1440x3120/0/560", "otherFont");
        assertNull("a font not corroborated", WakeGeometry.awakeCorrection(font, "scd08b64e", SAMSUNG));
    }

    @Test public void theCorrectedFrameIsSkippedAndTheCorrectionIsBounded() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/clock/ClockHooks.java")));
        assertTrue(src.contains("if (!editorProcess && alignVisualOwners()) return false;"));
        String wake = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/clock/WakeGeometry.java")));
        assertTrue(wake.contains("now - lastCorrectionAt < CORRECTION_RETRY_MS) return false;"));
    }
}
