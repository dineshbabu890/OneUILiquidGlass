package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.RectF;
import android.graphics.Region;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Samsung's capture-image subject projected through the preview's drawable bounds. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EditorNativeSubjectTest {
    @Test public void aZoomedAndPannedPreviewMovesAndScalesTheSubject() {
        // Grid 100x200 (capture image 1000x2000); subject at grid (40..60, 100..150).
        Region grid = new Region(40, 100, 60, 150);
        // Drawable drawn 2x the display width, panned left by 540 and up by 100.
        RectF drawn = new RectF(-540, -100, 1620, 4220);
        Region out = EditorNativeSubject.project(grid, 100, 200, drawn, 0, 0, 1080, 2340);
        float s = 2160 / 100f;
        assertTrue(out.contains(Math.round(-540 + 50 * s), Math.round(-100 + 105 * s)));
        assertFalse(out.contains(Math.round(-540 + 20 * s), Math.round(-100 + 105 * s)));
    }

    @Test public void clippedToTheDisplay() {
        Region grid = new Region(0, 0, 100, 200);
        Region out = EditorNativeSubject.project(grid, 100, 200, new RectF(-100, -100, 1200, 2500), 0, 0, 1080, 2340);
        assertEquals(new android.graphics.Rect(0, 0, 1080, 2340), out.getBounds());
    }

    @Test public void theViewsScreenOriginIsApplied() {
        Region grid = new Region(0, 0, 10, 10);
        Region out = EditorNativeSubject.project(grid, 100, 100, new RectF(0, 0, 100, 100), 30, 40, 1080, 2340);
        assertEquals(new android.graphics.Rect(30, 40, 40, 50), out.getBounds());
    }

    @Test public void anotherAspectIsNotProjected() {
        assertTrue(EditorNativeSubject.aspectMatches(new RectF(0, 0, 1080, 2160), 1000, 2000));
        assertFalse("rotated or different image", EditorNativeSubject.aspectMatches(new RectF(0, 0, 2160, 1080), 1000, 2000));
    }
}
