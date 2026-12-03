package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LumaAuditTest {
    @Test public void statsAreAggregatesOfCells() {
        float[] cells = new float[100];
        for (int i = 0; i < cells.length; i++) cells[i] = i / 99f;
        LumaAudit.Stats s = LumaAudit.stats(cells);
        assertEquals(.5f, s.mean(), 1e-4);
        assertEquals(.1f, s.p10(), .011);
        assertEquals(.9f, s.p90(), .011);
        assertNull(LumaAudit.stats(new float[0]));
    }

    @Test public void ratioIsShownOverOriginal() {
        LumaAudit.Stats shown = new LumaAudit.Stats(.4f, 0, 0, 0), original = new LumaAudit.Stats(.5f, 0, 0, 0);
        assertEquals(.8f, LumaAudit.ratio(shown, original), 1e-6);
        assertTrue(Float.isNaN(LumaAudit.ratio(shown, null)));
    }

    @Test public void oncePerScene() {
        assertTrue(LumaAudit.due("sAudit1", "wA"));
        assertFalse(LumaAudit.due("sAudit1", "wA"));
        assertTrue(LumaAudit.due("sAudit2", "wA"));
    }

    /** R19: L3 (a static photo has no scene token) never logged. Static wallpapers audit once per wallpaper. */
    @Test public void aStaticWallpaperIsAuditedOncePerWallpaper() {
        assertTrue(LumaAudit.due(null, "wStatic1"));
        assertFalse(LumaAudit.due(null, "wStatic1"));
        assertTrue(LumaAudit.due(null, "wStatic2"));
        assertFalse(LumaAudit.due(null, null));
    }

    /** R21: R20 had no audit line at all. A run that cannot complete says why, and the status keeps it. */
    @Test public void anAuditThatCannotRunSaysWhy() {
        LumaAudit.skipped("original:!noEngine", "wSkip");
        assertEquals("skipped reason=original:!noEngine", LumaAudit.last());
    }

    @Test public void theAuditLineCarriesTheShaderGains() {
        GlyphGlass.Profile p = GlyphGlass.Profile.of(java.util.Map.of());
        String g = LumaAudit.gains(p);
        assertTrue(g, g.contains("rimKey=") && g.contains("inner=") && g.contains("relief=") && g.contains("intensity="));
    }
}
