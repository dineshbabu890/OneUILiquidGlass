package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;

/**
 * Round 12 (PR 231, collection OULG_PR231_R12_20261207_182635):
 * - the clock's Depth decision switched at every pull over the lock screen (objectCapture, none,
 *   sky within 100 ms on the same wallpaper), measured on the moving clock;
 * - the shade over the lock screen read its material from the rows under the stack: a card's lift
 *   was relit once it settled (whole capture, then the stack's rows) and depended on where the
 *   stack fell on the photo.
 */
public class LockStabilityR12Test {
    private static final String ROOT = "src/main/java/io/github/igorcv88/oneuiliquidglass/";

    @Test public void theClockKeepsItsIdleDepthWhileTheShadeIsOverTheLockScreen() {
        assertFalse("idle lock screen", LockedShadeTone.clockFrozen(Eligibility.BAR_KEYGUARD, false));
        assertTrue("pull", LockedShadeTone.clockFrozen(Eligibility.BAR_KEYGUARD, true));
        assertTrue("open", LockedShadeTone.clockFrozen(Eligibility.BAR_SHADE_LOCKED, false));
        assertFalse("unlocked", LockedShadeTone.clockFrozen(Eligibility.BAR_SHADE, true));
        assertFalse(LockedShadeTone.clockFrozen(null, true));
        assertTrue(io.github.igorcv88.oneuiliquidglass.clock.ClockHooksAccess.depthFrozen(true, true, true));
        assertFalse("a new wallpaper's masks are measured",
                io.github.igorcv88.oneuiliquidglass.clock.ClockHooksAccess.depthFrozen(true, true, false));
        assertFalse(io.github.igorcv88.oneuiliquidglass.clock.ClockHooksAccess.depthFrozen(false, true, true));
    }

    @Test public void theLockedShadeReadsTheWholeWallpaper() throws Exception {
        assertTrue(LockedShadeTone.wallpaperBasis(true));
        assertFalse("the unlocked shade keeps its stack basis", LockedShadeTone.wallpaperBasis(false));
        String src = new String(Files.readAllBytes(Paths.get(ROOT + "hooks/HeadsUpHooks.java")));
        int basis = src.indexOf("if (LockedShadeTone.wallpaperBasis(lockedShadeOpening())) {");
        assertTrue(basis > 0);
        String block = src.substring(basis, src.indexOf("} else {", basis));
        assertTrue(block.contains("luma = grid.whole();"));
        assertTrue(block.contains("measureBody(grid, luma, 0, 0);"));
        assertFalse(block.contains("stackRows("));
        assertTrue("the pull reaches the clock synchronously",
                src.replaceAll("\\s+", " ").contains("ClockHooks.onShadeOverLock(LockedShadeTone.clockFrozen(barState, panelEngaged)); main.post(this::panelEngagedChanged);"));
        assertTrue(src.contains("setPanelEngaged(false);"));
        assertTrue(src.contains("setPanelEngaged(LockedShadeTone.engagedRadius(panelOwnRadius));"));
    }
}
