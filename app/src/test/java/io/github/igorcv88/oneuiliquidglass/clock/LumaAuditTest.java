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

    /** R22: engines name the same wallpaper with different prefixes; the ids and the scene pair them. */
    @Test public void engineIdentitiesPairByWallpaperIdsAndScene() {
        assertEquals("12:7|s1", LumaAudit.key("cap:12:7:s1", "s1"));
        assertEquals("12:7|s1", LumaAudit.key("mgr:12:7:t0:s1", "s1"));
        assertEquals("12:7|s1", LumaAudit.key("lock:12:7", "s1"));
        assertNull(LumaAudit.key("cap:unknown", "s1"));
    }

    /**
     * R22: on FallbackBackdrop (no replay) the original came from nowhere (ratio=NaN). The Depth
     * producer's original pairs with what is shown, in either order, for one wallpaper and scene.
     */
    @Test public void theDepthOriginalPairsWithWhatIsShown() {
        float[] shown = new float[] {.2f, .4f, .6f}, original = new float[] {.4f, .8f, 1f};
        LumaAudit.original("sP", "mgr:31:31:t0:sP", "depth:native", original);
        LumaAudit.shown("sP", "cap:31:31:sP", "capture:belowSystemUi", shown);
        String line = LumaAudit.last();
        assertTrue(line, line.startsWith("pair key=31:31|sP"));
        assertTrue(line, line.contains("ratio=0.545"));
        assertTrue(line, line.contains("route=depth:native") && line.contains("stored="));
    }

    @Test public void anotherWallpapersOriginalIsNeverCompared() {
        LumaAudit.skipped("reset", "wX");
        LumaAudit.original("sQ", "mgr:40:40:t0:sQ", "depth:native", new float[] {.5f});
        LumaAudit.shown("sQ", "cap:41:41:sQ", "capture:belowSystemUi", new float[] {.5f});
        assertEquals("skipped reason=reset", LumaAudit.last());
    }
}
