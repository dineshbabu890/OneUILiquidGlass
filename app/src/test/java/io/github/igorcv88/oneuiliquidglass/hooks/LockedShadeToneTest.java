package io.github.igorcv88.oneuiliquidglass.hooks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Paths;
import io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver;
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

    /** Round 11: the pull over the lock screen (bar 1, panel blur engaged) is already the locked opening. */
    @Test public void thePullIsPartOfTheLockedOpening() {
        assertTrue(LockedShadeTone.lockedOpening(KEYGUARD, true, true, true));
        // The idle lock screen reads expanded too: without the panel's blur it stays the lock screen.
        assertFalse(LockedShadeTone.lockedOpening(KEYGUARD, true, true, false));
        assertFalse(LockedShadeTone.lockedOpening(KEYGUARD, false, true, true));
        assertFalse(LockedShadeTone.lockedOpening(KEYGUARD, true, false, true));
        assertTrue(LockedShadeTone.lockedOpening(LOCKED, true, true, false));
        assertFalse("the unlocked shade is not a locked opening", LockedShadeTone.lockedOpening(SHADE, true, true, true));
        assertEquals(SHADE, LockedShadeTone.surfaceBar(KEYGUARD, true, true, true));
        assertEquals(SHADE, LockedShadeTone.surfaceBar(LOCKED, true, true, false));
        assertEquals(KEYGUARD, LockedShadeTone.surfaceBar(KEYGUARD, true, true, false));
        assertEquals(LOCKED, LockedShadeTone.surfaceBar(LOCKED, true, false, true));
        assertEquals(SHADE, LockedShadeTone.surfaceBar(SHADE, true, true, false));
        assertTrue(LockedShadeTone.engagedRadius(9));
        assertFalse(LockedShadeTone.engagedRadius(LockedShadeTone.PULL_RADIUS));
    }

    /**
     * Round 11: a card in the shade over the lock screen resolves every material decision exactly as
     * the same card in the unlocked shade: surface, lock-screen optics, lens, shared backdrop,
     * backdrop surface, P3 compatibility and HDR ratio, with Samsung's lagging mOnKeyguard flag,
     * heads-up and every colour mode.
     */
    @Test public void theShadeOverTheLockScreenIsTheUnlockedShadesSurface() {
        int[] modes = {-1, 0, 7, io.github.igorcv88.oneuiliquidglass.glass.P3EdgeSelection.DISPLAY_P3};
        float[] ratios = {1f, 1.6f, 3f};
        for (Integer bar : new Integer[] {KEYGUARD, LOCKED}) for (Boolean headsUp : new Boolean[] {false, true, null})
            for (Boolean rowKg : new Boolean[] {true, false, null}) for (boolean p3 : new boolean[] {false, true}) {
                Integer sb = LockedShadeTone.surfaceBar(bar, true, true, true);
                Boolean kg = LockedShadeTone.rowKeyguard(rowKg, true);
                // The unlocked shade's own card: bar 0, expanded, not on keyguard.
                assertEquals(io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.surface(SHADE, false, headsUp, true),
                        io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.surface(sb, false, headsUp, true));
                assertEquals(Eligibility.keyguardOptics(SHADE, headsUp, true), Eligibility.keyguardOptics(sb, headsUp, true));
                assertEquals(Eligibility.lens(SHADE, true, false), Eligibility.lens(sb, true, kg));
                assertEquals(Eligibility.sharedBackdrop(true, false, SHADE), Eligibility.sharedBackdrop(true, kg, sb));
                assertEquals(io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.backdropSurface(SHADE, false, true, false),
                        io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.backdropSurface(sb, false, true, kg));
                for (int mode : modes) assertEquals(io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.p3Compat(SHADE, false, p3, mode),
                        io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.p3Compat(sb, false, p3, mode));
                for (float r : ratios) assertEquals(io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.hdrRatio(SHADE, false, r),
                        io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.hdrRatio(sb, false, r), 0f);
            }
        // The idle lock screen keeps its own material (KEYGUARD, lens, lock-screen optics).
        Integer idle = LockedShadeTone.surfaceBar(KEYGUARD, true, true, false);
        assertEquals(io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.Surface.KEYGUARD,
                io.github.igorcv88.oneuiliquidglass.glass.MaterialResolver.surface(idle, false, false, true));
        assertTrue(Eligibility.keyguardOptics(idle, false, true));
        assertTrue(Eligibility.lens(idle, true, true));
    }

    /** Every per-card decision reads the surface bar; the pull is told by the panel's own blur. */
    @Test public void theCardDecisionsReadTheSurfaceBar() throws Exception {
        String src = new String(Files.readAllBytes(Paths.get(
                "src/main/java/io/github/igorcv88/oneuiliquidglass/hooks/HeadsUpHooks.java")), "UTF-8");
        assertTrue(src.contains("MaterialResolver.surface(cardBar(), pill, isHeadsUp(), shadeExpanded)"));
        assertTrue(src.contains("MaterialResolver.p3Compat(cardBar(), pill, p3Enabled, mode)"));
        assertTrue(src.contains("MaterialResolver.hdrRatio(cardBar(), pill, ratio)"));
        assertTrue(src.contains("MaterialResolver.backdropSurface(cardBar(), pill, shadeExpanded,"));
        assertTrue("one bar for the whole card", src.contains("LockedShadeTone.heldBar(holdsLock(), surfaceBar())"));
        assertTrue(src.contains("Eligibility.keyguardOptics(sb,"));
        assertTrue(src.contains("Eligibility.lens(sb, shadeExpanded, keyguard)"));
        assertTrue(src.contains("setPanelEngaged(LockedShadeTone.engagedRadius(panelOwnRadius));"));
        assertTrue(src.contains("if (t.shadeAdaptive && lockedShadeOpening()) { shadeTone(v); return; }"));
        // The panel's blur info itself is never withheld from SystemUI (R10 broke the clock that way).
        assertFalse(src.contains("p.args[0] = routePanelBlur("));
    }

    @Test public void onlyTheOpenShadeTeachesThePanelsFullRadius() {
        assertTrue(LockedShadeTone.restsOpen(LOCKED, 47));
        assertFalse("a pull held or let go half way", LockedShadeTone.restsOpen(KEYGUARD, 37));
        assertFalse(LockedShadeTone.restsOpen(LOCKED, 0));
        assertFalse(LockedShadeTone.restsOpen(SHADE, 47));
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
        // Round 11: the header and the panel dim follow the unlocked shade.
        assertTrue(src.contains("        headerTone(grid);\n"));
        // On the ink-only route the unlocked panel follows the text's need, never the polarity's swap.
        assertTrue(src.contains("        if (!lockedOpening && inkRoute()) needDim(inkEvidence(grid, new float[2]), \"legibility\".equals(state));"));
        assertFalse(src.contains("if (!lockedOpening) headerTone(grid);"));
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

    @org.junit.Test
    public void lockedBodyGainOnlyOnWallpaperBasisAndBounded() {
        org.junit.Assert.assertEquals(0.5f, LockedShadeTone.bodyWeight(0.5f, false), 0f);
        org.junit.Assert.assertEquals(0.575f, LockedShadeTone.bodyWeight(0.5f, true), 1e-5f);
        org.junit.Assert.assertEquals(1f, LockedShadeTone.bodyWeight(0.95f, true), 0f);
        org.junit.Assert.assertEquals(0f, LockedShadeTone.bodyWeight(Float.NaN, true), 0f);
        org.junit.Assert.assertEquals(0f, LockedShadeTone.bodyWeight(0f, true), 0f);
    }

    /** 28/12/2026: the card keeps one material from the lock screen to the open shade over it. */
    @Test public void lockCardIsHeldThroughThePullAndTheOpenShade() {
        assertTrue(LockedShadeTone.holdsLock(true, false, false, true, true, false, true));
        assertFalse("rest or unlocked", LockedShadeTone.holdsLock(false, false, false, true, true, false, true));
        assertFalse("pill", LockedShadeTone.holdsLock(true, true, false, true, true, false, true));
        assertFalse("media player", LockedShadeTone.holdsLock(true, false, true, true, true, false, true));
        assertFalse("lock screen glass off", LockedShadeTone.holdsLock(true, false, false, false, true, false, true));
        assertFalse("lock screen lens off", LockedShadeTone.holdsLock(true, false, false, true, false, false, true));
        assertFalse("live mode", LockedShadeTone.holdsLock(true, false, false, true, true, true, true));
        assertFalse("no compositor lens", LockedShadeTone.holdsLock(true, false, false, true, true, false, false));
    }

    /** Every resolver gives a held card what the card at rest gets, at both bars and for a stale row flag. */
    @Test public void heldCardResolvesAsTheCardAtRest() {
        Integer rest = Eligibility.BAR_KEYGUARD;
        for (Boolean row : new Boolean[]{true, false, null}) {
            Integer bar = LockedShadeTone.heldBar(true, Eligibility.BAR_SHADE);
            Boolean kg = LockedShadeTone.heldRow(true, row, true);
            for (Boolean hu : new Boolean[]{true, false}) {
                assertEquals(MaterialResolver.surface(rest, false, hu, true), MaterialResolver.surface(bar, false, hu, true));
                assertEquals(MaterialResolver.p3Compat(rest, false, true, 9), MaterialResolver.p3Compat(bar, false, true, 9));
                assertTrue(Eligibility.keyguardOptics(bar, hu, true));
            }
            assertEquals(MaterialResolver.Surface.KEYGUARD, MaterialResolver.backdropSurface(bar, false, true, kg));
            assertTrue(Eligibility.lens(bar, true, kg));
            assertFalse(Eligibility.sharedBackdrop(true, kg, bar));
        }
        assertEquals(Integer.valueOf(Eligibility.BAR_SHADE), LockedShadeTone.heldBar(false, Eligibility.BAR_SHADE));
        assertEquals(Boolean.FALSE, LockedShadeTone.heldRow(false, true, true));
    }
}
