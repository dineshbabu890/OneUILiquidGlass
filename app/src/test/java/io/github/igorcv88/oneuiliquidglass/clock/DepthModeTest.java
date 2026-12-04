package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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

    @Test public void manualLandscapeReportsUnavailableInsteadOfUsingThePerson() {
        assertSame(PERSON, DepthSource.select(BOTH, DepthSource.MODE_SUBJECT, 0, 0, 0));
        assertSame(GROUND, DepthSource.select(BOTH, DepthSource.MODE_LANDSCAPE, 0, 0, 0));
        assertSame(GROUND, DepthSource.select(new DepthSource.Choices(null, GROUND), DepthSource.MODE_SUBJECT, 0, 0, 0));
        assertNull(DepthSource.select(new DepthSource.Choices(PERSON, null), DepthSource.MODE_LANDSCAPE, 0, 0, 0));
    }

    @Test public void automaticSelectsTheMeaningfulAndLegibleLayer() {
        assertSame(GROUND, DepthSource.select(BOTH, DepthSource.MODE_AUTO, 0, 30, 100));
        assertSame(PERSON, DepthSource.select(BOTH, DepthSource.MODE_AUTO, 10, 30, 100));
        assertNull("foreground exceeds legibility: do not switch to the background",
                DepthSource.select(BOTH, DepthSource.MODE_AUTO, 60, 30, 100));
        assertNull(DepthSource.select(BOTH, DepthSource.MODE_AUTO, 0, 80, 100));
        assertNull(DepthSource.select(BOTH, DepthSource.MODE_AUTO, 0, 1, 100));
    }

    @Test public void automaticUsesThePaintedAreaInsteadOfTheClockBox() {
        android.graphics.Path outline = new android.graphics.Path();
        // This slot's rectangular bounds intersect both layers, but the painted pixels miss the person.
        outline.addRect(60, 190, 80, 290, android.graphics.Path.Direction.CW);
        outline.addRect(300, 230, 320, 330, android.graphics.Path.Direction.CW);
        long[] areas = new long[3];
        DepthMask.addCoverage(outline, PERSON, GROUND, areas);
        assertEquals(0, areas[0]);
        assertEquals(2400, areas[1]);
        assertEquals(4000, areas[2]);
        assertNull(DepthSource.select(BOTH, DepthSource.MODE_AUTO, areas[0], areas[1], areas[2]));
        outline.addRect(60, 150, 80, 190, android.graphics.Path.Direction.CW);
        areas = new long[3];
        DepthMask.addCoverage(outline, PERSON, GROUND, areas);
        assertSame(GROUND, DepthSource.select(BOTH, DepthSource.MODE_AUTO, areas[0], areas[1], areas[2]));
    }

    @Test public void negativeSkyResultBelongsToExactlyOneProjectionAndContentRevision() {
        DepthSource.Frame negative = new DepthSource.Frame("id", "s", W, H, 0, 7,
                new DepthSource.Choices(PERSON, null), "live:next", "noSky", "ready");
        assertTrue(negative.matches("s", W, H, 0, 7));
        assertTrue(!negative.matches("anotherScene", W, H, 0, 7));
        assertTrue(!negative.matches("s", W, H, 1, 7));
        assertTrue(!negative.matches("s", W, H, 0, 8));
        assertTrue(!negative.retry());
        assertSame(PERSON, DepthSource.select(negative.choices(), DepthSource.MODE_SUBJECT, 20, 0, 100));
        assertNull(DepthSource.select(negative.choices(), DepthSource.MODE_LANDSCAPE, 20, 0, 100));
    }

    @Test public void aTransientSubjectFailureKeepsLandscapeAvailableWhileItRetries() {
        DepthSource.Frame partial = new DepthSource.Frame("id", "s", W, H, 0, 7,
                new DepthSource.Choices(null, GROUND), "native", "ready", "error");
        assertTrue(partial.retry());
        assertSame(GROUND, DepthSource.select(partial.choices(), DepthSource.MODE_LANDSCAPE, 0, 20, 100));
    }

    /** The landscape clip is the subpixel polyline, not the mask's pixel staircase. */
    @Test public void theLandscapeMaskIsASmoothPathThroughTheBorder() {
        float[] border = new float[200];
        for (int x = 0; x < border.length; x++) border[x] = 120.3f + x * .25f;
        Bundle reply = new Bundle();
        reply.putFloatArray("skyBorder", border);
        reply.putInt("skyWidth", 200);
        reply.putInt("skyHeight", 400);
        DepthSource.Mask m = DepthSource.decodeLandscape(reply, "id", "s", W, H);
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

        b.putByteArray("mask", new byte[] {1});
        DepthSource.Choices landscapeOnly = DepthSource.choices(b, "id", "s", W, H);
        assertNotNull(landscapeOnly);
        assertNull(landscapeOnly.subject());
        assertNotNull(landscapeOnly.landscape());

        b.putByteArray("mask", SubjectMask.deflate(subject));
        border[0] = Float.NaN;
        b.putFloatArray("skyBorder", border);
        DepthSource.Choices subjectOnly = DepthSource.choices(b, "id", "s", W, H);
        assertNotNull(subjectOnly);
        assertNotNull(subjectOnly.subject());
        assertNull(subjectOnly.landscape());
    }

    @Test public void negativeSkyIsRecheckedWithoutExpiringTheSubjectOrPositiveSky() {
        DepthSource.Frame provisional = new DepthSource.Frame("id", "s", W, H, 0, 7,
                new DepthSource.Choices(PERSON, null), "live:next", "noSky", "ready", 1000L, "producer");
        assertTrue(!DepthSource.negativeDue(provisional, 2999L, false));
        assertTrue(DepthSource.negativeDue(provisional, 3000L, false));
        DepthSource.Frame confirmed = new DepthSource.Frame("id", "s", W, H, 0, 7,
                provisional.choices(), "live:next", "noSky", "ready", 3000L, "shown");
        assertTrue(!DepthSource.negativeDue(confirmed, 5000L, false));
        assertTrue(DepthSource.negativeDue(confirmed, 5000L, true));
        assertTrue(DepthSource.negativeDue(confirmed, 183000L, false));
        assertSame(PERSON, confirmed.choices().subject());
        DepthSource.Frame positive = new DepthSource.Frame("id", "s", W, H, 0, 7,
                BOTH, "native", "ready", "ready", 0L, "producer");
        assertTrue(!DepthSource.negativeDue(positive, Long.MAX_VALUE, true));
    }

    @Test public void independentFullResolutionLandscapeAndHalfResolutionSubjectDecode() {
        Bundle b = new Bundle();
        int w = W / 2, h = H / 2;
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("displayWidth", W);
        b.putInt("displayHeight", H);
        byte[] subject = new byte[w * h];
        for (int y = 150; y < h; y++) for (int x = 60; x < 140; x++) subject[y * w + x] = (byte) 255;
        b.putByteArray("mask", SubjectMask.deflate(subject));
        b.putString("route", "objectCapture+native");
        b.putInt("skyWidth", W);
        b.putInt("skyHeight", H);
        float[] border = new float[W];
        java.util.Arrays.fill(border, 250.25f);
        b.putFloatArray("skyBorder", border);
        b.putString("skyRoute", "sky+native");
        DepthSource.Choices c = DepthSource.choices(b, "id", "s", W, H);
        assertNotNull(c);
        assertNotNull(c.subject());
        assertNotNull(c.landscape());
        assertTrue(c.landscape().subject().contains(200, 252));
        assertTrue(!c.landscape().subject().contains(200, 248));
    }

    @Test public void savedModeValuesMatchTheThreeUiChoices() {
        assertEquals(DepthSource.MODE_AUTO, DepthSource.parseMode(null));
        assertEquals(DepthSource.MODE_AUTO, DepthSource.parseMode("0"));
        assertEquals(DepthSource.MODE_SUBJECT, DepthSource.parseMode("1"));
        assertEquals(DepthSource.MODE_LANDSCAPE, DepthSource.parseMode("2"));
        assertEquals(DepthSource.MODE_AUTO, DepthSource.parseMode("garbage"));
    }

    @Test public void lateSkyCannotDisplaceMeaningfulForeground() {
        assertSame(PERSON, DepthSource.select(new DepthSource.Choices(PERSON, null),
                DepthSource.MODE_AUTO, 20, 0, 100));
        assertSame(PERSON, DepthSource.select(BOTH, DepthSource.MODE_AUTO, 20, 40, 100));
        assertNull(DepthSource.select(BOTH, DepthSource.MODE_AUTO, 80, 20, 100));
        assertSame(GROUND, DepthSource.select(BOTH, DepthSource.MODE_LANDSCAPE, 20, 40, 100));
    }

    @Test public void rotatingNegativeSubjectGetsAnIndependentPairedRecheck() {
        DepthSource.Frame early = new DepthSource.Frame("id", "s", W, H, 0, 7,
                new DepthSource.Choices(null, GROUND), "capture", "ready", "noSubject",
                1000, "shown", 1000, "producer", null);
        assertTrue(!DepthSource.subjectDue(early, true, 2999));
        assertTrue(DepthSource.subjectDue(early, true, 3000));
        assertTrue(!DepthSource.subjectDue(early, false, 3000));
        DepthSource.Frame confirmed = new DepthSource.Frame("id", "s", W, H, 0, 7,
                early.choices(), "capture", "ready", "noSubject",
                3000, "producer", 3000, "paired", null);
        assertTrue(!DepthSource.subjectDue(confirmed, true, 5000));
        assertTrue(DepthSource.subjectDue(confirmed, true, 183000));
        DepthSource.Frame person = new DepthSource.Frame("id", "s", W, H, 0, 7,
                BOTH, "capture", "ready", "ready");
        assertTrue(!DepthSource.subjectDue(person, true, Long.MAX_VALUE));
    }

    @Test public void captureCompatibilityAndLateSubjectProtection() {
        float[] a = new float[24 * 52], b = new float[24 * 52];
        java.util.Arrays.fill(a, 50f);
        java.util.Arrays.fill(b, 51f);
        assertTrue(DepthSource.compatibleCapture(a, b));
        java.util.Arrays.fill(b, 150f);
        assertTrue(!DepthSource.compatibleCapture(a, b));
        assertTrue(!DepthSource.compatibleCapture(a, null));
        assertTrue(NotificationAnchor.needsHead("s", "s", null, PERSON));
        assertTrue(!NotificationAnchor.needsHead("s", "s", PERSON, PERSON));
        assertTrue(NotificationAnchor.needsHead("s", "other", PERSON, null));
        assertTrue(!NotificationAnchor.needsHead("s", "s", null, null));
    }

    @Test public void autoWaitsForProvisionalForegroundButAcceptsConfirmedLandscape() {
        float[] probe = new float[24 * 52];
        DepthSource.Frame first = new DepthSource.Frame("id", "s", W, H, 0, 7,
                new DepthSource.Choices(null, GROUND), "capture:scene", "ready", "noSubject",
                1000, "producer", 1000, "producer", probe);
        assertTrue(DepthSource.pendingForeground(first));
        DepthSource.Frame checked = new DepthSource.Frame("id", "s", W, H, 0, 7,
                first.choices(), "capture:scene", "ready", "noSubject",
                3000, "producer", 3000, "paired", probe);
        assertTrue(!DepthSource.pendingForeground(checked));
        DepthSource.Frame staticPhoto = new DepthSource.Frame("id", "s", W, H, 0, 7,
                first.choices(), "native", "ready", "noSubject");
        assertTrue(!DepthSource.pendingForeground(staticPhoto));
    }
}
