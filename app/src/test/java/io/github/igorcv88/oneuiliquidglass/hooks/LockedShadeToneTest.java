package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;

/** The locked shade's tone routing (LockedShadeTone) and what a locked opening may touch. */
public class LockedShadeToneTest {
    private static final Integer SHADE = Eligibility.BAR_SHADE, KEYGUARD = Eligibility.BAR_KEYGUARD,
            LOCKED = Eligibility.BAR_SHADE_LOCKED;

    @Test public void unlockedShadeAlwaysAdaptiveLockScreenNever() {
        for (boolean on : new boolean[] {false, true}) {
            assertTrue(LockedShadeTone.adaptiveBar(SHADE, on));
            assertFalse(LockedShadeTone.adaptiveBar(KEYGUARD, on));
            assertFalse(LockedShadeTone.adaptiveBar(null, on));
        }
        assertTrue(LockedShadeTone.adaptiveBar(LOCKED, true));
        assertFalse("0 restores the native locked shade", LockedShadeTone.adaptiveBar(LOCKED, false));
    }

    @Test public void lockedOpeningNeedsTheExpandedLockedShade() {
        assertTrue(LockedShadeTone.lockedOpening(LOCKED, true, true));
        assertFalse(LockedShadeTone.lockedOpening(LOCKED, false, true));
        assertFalse(LockedShadeTone.lockedOpening(LOCKED, null, true));
        assertFalse(LockedShadeTone.lockedOpening(LOCKED, true, false));
        assertFalse("keyguard cards keep the lens optics", LockedShadeTone.lockedOpening(KEYGUARD, true, true));
        assertFalse(LockedShadeTone.lockedOpening(SHADE, true, true));
    }

    @Test public void barChangesUnderAnOpenShade() {
        // Pull started on KEYGUARD (no locked opening yet), bar turns SHADE_LOCKED: start it.
        assertEquals(LockedShadeTone.Restart.LOCKED, LockedShadeTone.onBarChange(LOCKED, true, true, true, false));
        // Already started for this opening: nothing.
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(LOCKED, true, true, true, true));
        // Unlocked under the open shade: measure the app.
        assertEquals(LockedShadeTone.Restart.UNLOCKED, LockedShadeTone.onBarChange(SHADE, true, true, true, true));
        // Collapsed, not adaptive, or switched off: nothing.
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(LOCKED, false, true, true, false));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(LOCKED, true, true, false, false));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(LOCKED, true, false, true, false));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(KEYGUARD, true, true, true, false));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(SHADE, true, true, true, false));
    }

    /**
     * A locked opening measures the wallpaper: it must not become the held palette of the next
     * unlocked opening, recolour the header (clock/date) or Quick Settings, or dim the panel; it
     * must not reuse an unlocked capture. Checked on the source, as QsComposeBoundaryTest does.
     */
    @Test public void lockedOpeningFeedsOnlyTheCards() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
        assertTrue(src.contains("if (!lockedOpening) lastShadePalette = shadePalette;"));
        assertTrue(src.contains("if (quickSettings != null && !lockedOpening) quickSettings.shadeBackdrop(whole,"));
        assertTrue(src.contains("if (quickSettings != null && lockedOpenings != shadeOpens) quickSettings.shadeBackdrop(whole,"));
        assertTrue(src.contains("if (!lockedOpening) headerTone(grid);"));
        assertTrue(src.contains("if (!lockedOpening) panelDim("));
        // Locked: the opening is marked locked before anything is adopted, takes the clock's
        // measurement of the wallpaper shown now (scene-checked), then its own capture, and returns
        // before the unlocked live grid is read.
        int locked = src.indexOf("        if (locked) {\n            lockedOpenings = generation;");
        assertTrue(locked > 0);
        int wallpaper = src.indexOf("LockWallpaperTone.grid(scene, generation, now)", locked);
        int prefetch = src.indexOf("prefetchShade(controller, generation);\n            if (Probe.trace) schedulePresentedProbe(generation);\n            return;\n        }", locked);
        int live = src.indexOf("ToneGrid current=ShadeTone.live();", locked);
        assertTrue(wallpaper > locked && prefetch > wallpaper && live > prefetch);
        // The shared live capture (an app behind the unlocked shade) stays BAR_SHADE only.
        assertTrue(src.contains("|| barState==null||barState!=Eligibility.BAR_SHADE\n                    || BackdropEvents.lastChange()>snapshot.grid.takenAt)return;"));
        // KEYGUARD cards still reset to native after a shade (LOCK_TONE_RESET branch kept).
        assertTrue(src.contains("Probe.log(\"LOCK_TONE_RESET\""));
    }
}
