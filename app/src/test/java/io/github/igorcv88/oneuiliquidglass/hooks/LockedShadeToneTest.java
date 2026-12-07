package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import org.junit.Test;

/** The shade's tone routing (LockedShadeTone): round 9, only the unlocked shade measures. */
public class LockedShadeToneTest {
    private static final Integer SHADE = Eligibility.BAR_SHADE, KEYGUARD = Eligibility.BAR_KEYGUARD,
            LOCKED = Eligibility.BAR_SHADE_LOCKED;

    @Test public void onlyTheUnlockedShadeIsAdaptive() {
        assertTrue(LockedShadeTone.adaptiveBar(SHADE));
        assertFalse(LockedShadeTone.adaptiveBar(KEYGUARD));
        assertFalse("the locked shade keeps the lock screen's material", LockedShadeTone.adaptiveBar(LOCKED));
        assertFalse(LockedShadeTone.adaptiveBar(null));
    }

    @Test public void anUnlockUnderAHeldShadeMeasuresTheApp() {
        assertEquals(LockedShadeTone.Restart.UNLOCKED, LockedShadeTone.onBarChange(SHADE, true, true, true));
        // No held session (the native locked shade, or none), collapsed, not adaptive, or still locked.
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(SHADE, true, true, false));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(SHADE, false, true, true));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(SHADE, null, true, true));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(SHADE, true, false, true));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(LOCKED, true, true, true));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(KEYGUARD, true, true, true));
        assertEquals(LockedShadeTone.Restart.NONE, LockedShadeTone.onBarChange(null, true, true, true));
    }

    /**
     * A locked opening measures nothing: no lock wallpaper grid, no capture, no palette, so the
     * cards, the header, Quick Settings and the panel dim keep their own state; the unlocked shade's
     * path (shared live grid, pre-open, held palette, capture) is unchanged. Checked on the source,
     * as QsComposeBoundaryTest does.
     */
    @Test public void aLockedOpeningMeasuresNothing() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
        // No lock wallpaper grid is adopted as the opening's tone. Round 10 reads it once, for the
        // origin reference only (referenceGrid), which never reaches the shade's grid or palette.
        assertEquals(1, src.split("LockWallpaperTone\\.grid\\(", -1).length - 1);
        assertTrue(src.contains("referenceGrid = io.github.igorcv88.oneuiliquidglass.glass.LockWallpaperTone.grid(scene, keyguardHold.session(), now);"));
        for (String sink : new String[] {"adoptGrid(referenceGrid", "offerGrid(referenceGrid", "shadeGrid = referenceGrid",
                "shadeGrid=referenceGrid", "updateShadeGrid(referenceGrid", "headerTone(referenceGrid"})
            assertFalse(sink, src.contains(sink));
        assertFalse(src.contains("lockedOpenings"));
        assertTrue(src.contains("boolean adaptive = t.shadeAdaptive && barState != null && barState == Eligibility.BAR_SHADE;"));
        int begin = src.indexOf("        if (!adaptive) return;\n        ToneGrid current=ShadeTone.live();");
        assertTrue("the opening returns before any measurement unless unlocked", begin > 0);
        // A grid adopted while locked (never expected) still feeds neither the header nor QS.
        assertTrue(src.contains("boolean lockedOpening = Eligibility.locked(barState);"));
        assertTrue(src.contains("if (!lockedOpening) headerTone(grid);"));
        assertTrue(src.contains("if (quickSettings != null && !lockedOpening) quickSettings.shadeBackdrop(whole,"));
        assertTrue(src.contains("if (!lockedOpening) panelDim("));
        // The shared live capture (an app behind the unlocked shade) stays BAR_SHADE only.
        assertTrue(src.contains("|| barState==null||barState!=Eligibility.BAR_SHADE\n                    || BackdropEvents.lastChange()>snapshot.grid.takenAt)return;"));
        // KEYGUARD (and held) cards still reset to native after a shade (LOCK_TONE_RESET kept).
        assertTrue(src.contains("Probe.log(\"LOCK_TONE_RESET\""));
    }
}
