package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Rect;
import android.graphics.Region;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** R22: subject, landscape and automatic Depth masks, kept side by side for one photo. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
public class DepthModeTest {
    private static final int W = 400, H = 800;

    private static DepthSource.Mask mask(Rect r, String route) {
        Region region = new Region(r);
        return new DepthSource.Mask("id", "s", region, region.getBoundaryPath(), r, W, H, route);
    }

    private DepthSource.Mask PERSON, GROUND;
    private DepthSource.Choices BOTH;

    @org.junit.Before public void masks() {
        PERSON = mask(new Rect(120, 300, 280, 800), "objectCapture+n");
        GROUND = mask(new Rect(0, 250, 400, 800), "sky+n");
        BOTH = new DepthSource.Choices(PERSON, GROUND);
    }

    @Test public void manualModesPickTheirMaskAndFallBackOnlyWhenItIsMissing() {
        assertSame(PERSON, DepthSource.select(BOTH, DepthSource.MODE_SUBJECT, new Rect()));
        assertSame("landscape, people included", GROUND, DepthSource.select(BOTH, DepthSource.MODE_LANDSCAPE, new Rect()));
        assertSame(GROUND, DepthSource.select(new DepthSource.Choices(null, GROUND), DepthSource.MODE_SUBJECT, null));
        assertSame(PERSON, DepthSource.select(new DepthSource.Choices(PERSON, null), DepthSource.MODE_LANDSCAPE, null));
    }

    @Test public void automaticPicksTheMaskTheClockCrossesWhileStayingLegible() {
        // Clock above the person's head, its lower part over the mountains: landscape.
        assertSame(GROUND, DepthSource.select(BOTH, DepthSource.MODE_AUTO, new Rect(40, 100, 360, 290)));
        // Clock over the head and the ridge: the subject first.
        assertSame(PERSON, DepthSource.select(BOTH, DepthSource.MODE_AUTO, new Rect(40, 200, 360, 360)));
        // Clock unknown: the subject (Samsung's own behaviour).
        assertSame(PERSON, DepthSource.select(BOTH, DepthSource.MODE_AUTO, new Rect()));
    }

    /** The landscape clip is the subpixel polyline, not the mask's pixel staircase. */
    @Test public void theLandscapeMaskIsASmoothPathThroughTheBorder() {
        float[] border = new float[200];
        for (int x = 0; x < border.length; x++) border[x] = 120.3f + x * .25f;
        DepthSource.Mask m = DepthSource.landscape(border, 200, 400, "id", "s", W, H, "sky+n");
        assertNotNull(m);
        assertTrue("ground below the ridge", m.subject().contains(200, 600));
        assertTrue("sky above it", !m.subject().contains(200, 200));
        // Display x=201 -> mask column 100 -> 120.3+25 = 145.3 mask rows = 290.6 display rows.
        assertTrue(!m.subject().contains(201, 288));
        assertTrue(m.subject().contains(201, 293));
    }

    /** One reply carries both masks; decoding keeps both, so a mode change never segments again. */
    @Test public void oneReplyGivesBothMasks() {
        int w = 200, h = 400;
        byte[] subject = new byte[w * h];
        for (int y = 150; y < h; y++) for (int x = 60; x < 140; x++) subject[y * w + x] = (byte) 255;
        float[] border = new float[w];
        java.util.Arrays.fill(border, 125f);
        Bundle b = new Bundle();
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("displayWidth", W);
        b.putInt("displayHeight", H);
        b.putByteArray("mask", SubjectMask.deflate(subject));
        b.putString("route", "objectCapture+native");
        b.putFloatArray("skyBorder", border);
        b.putString("skyRoute", "sky+native");
        DepthSource.Choices c = DepthSource.choices(b, "id", "s", W, H);
        assertNotNull(c);
        assertEquals("objectCapture+native", c.subject().route());
        assertEquals("sky+native", c.landscape().route());
        assertEquals(250, c.landscape().bounds().top);
    }
}
