package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Bundle;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Depth effect over a synthetic ObjectCapture mask: a 1440x3120 display whose subject is a "person"
 * (head disc + shoulders) under the clock, at the producer's half resolution.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DepthMaskTest {
    static final int W = 1440, H = 3120, MW = 720, MH = 1560;

    /** Producer reply for a head (disc) + body subject, in mask pixels. */
    static Bundle reply(int displayW, int displayH) {
        Bitmap cut = Bitmap.createBitmap(MW, MH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(cut);
        Paint p = new Paint();
        p.setColor(Color.WHITE);
        c.drawCircle(360, 450, 100, p);           // head: display (520..920, 700..1100)
        c.drawRect(150, 550, 570, MH, p);         // body
        byte[] mask = SubjectMask.fromCutout(cut, new Rect(0, 0, MW, MH), MW, MH);
        Bundle b = new Bundle();
        b.putInt("width", MW);
        b.putInt("height", MH);
        b.putInt("displayWidth", displayW);
        b.putInt("displayHeight", displayH);
        b.putByteArray("mask", SubjectMask.deflate(mask));
        b.putString("route", "objectCapture+manager:cropped");
        return b;
    }

    static DepthSource.Mask mask() {
        return DepthSource.decode(reply(W, H), "id", "scene", W, H);
    }

    @Test public void producerMaskDecodesToTheSubjectInDisplayPixels() {
        DepthSource.Mask mask = mask();
        assertNotNull(mask);
        assertTrue("head", mask.subject().contains(720, 900));
        assertTrue("body", mask.subject().contains(720, 2000));
        assertFalse("sky beside the head", mask.subject().contains(300, 900));
        assertFalse("above", mask.subject().contains(720, 500));
        // Not the old "complement of background_region" (whole display minus margins).
        assertTrue(mask.bounds().width() < W);
        assertEquals("other display size: rejected", null, DepthSource.decode(reply(W, H), "id", "s", 1442, H));
        Bundle broken = reply(W, H);
        broken.putByteArray("mask", new byte[] {1, 2, 3});
        assertNull("corrupt payload", DepthSource.decode(broken, "id", "s", W, H));
        assertNull("producer error", DepthSource.decode(DepthProducer.error("noSubject"), "id", "s", W, H));
    }

    @Test public void deflateRoundTripAndCutoutPlacement() {
        Bitmap cut = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        cut.eraseColor(Color.argb(200, 0, 0, 0));
        byte[] mask = SubjectMask.fromCutout(cut, new Rect(5, 5, 15, 15), 20, 20);
        assertEquals(0, mask[0]);
        assertEquals(200, mask[6 * 20 + 6] & 0xff);
        byte[] packed = SubjectMask.deflate(mask);
        assertArrayEquals(mask, SubjectMask.inflate(packed, 400));
        assertNull("wrong length", SubjectMask.inflate(packed, 399));
        assertEquals(.25f, SubjectMask.coverage(mask), .01f);
    }

    @Test public void staleResultsAndFailuresAreHandled() {
        assertTrue(DepthSource.publishable("a", "a"));
        assertFalse("a result for the previous wallpaper is dropped", DepthSource.publishable("a", "b"));
        String same = DepthSource.identity("mgr:5:5:t0", "scene", W, H, 0);
        String otherScene = DepthSource.identity("mgr:5:5:t0", "scene2", W, H, 0);
        String otherWallpaper = DepthSource.identity("mgr:6:5:t0", "scene", W, H, 0);
        assertNotEquals("same size, other scene: other identity", same, otherScene);
        assertNotEquals(same, otherWallpaper);
        // Transient failure: retried with backoff, bounded; a new identity is always allowed.
        assertFalse(DepthSource.retryAllowed(same, same, 1, 1000, 1000 + DepthSource.RETRY_MS - 1));
        assertTrue(DepthSource.retryAllowed(same, same, 1, 1000, 1000 + DepthSource.RETRY_MS));
        assertFalse("exhausted: paused", DepthSource.retryAllowed(same, same, DepthSource.MAX_FAILURES, 0, DepthSource.EXHAUSTED_RETRY_MS - 1));
        assertTrue("exhausted: retried later, never abandoned", DepthSource.retryAllowed(same, same, DepthSource.MAX_FAILURES, 0, DepthSource.EXHAUSTED_RETRY_MS));
        assertTrue(DepthSource.retryAllowed(otherWallpaper, same, DepthSource.MAX_FAILURES, 0, 0));
    }

    /** Content identity: photo + projection. A set wallpaper is new content even with the same ids. */
    @Test public void aSetWallpaperIsNewContentButTheSameContentKeepsItsMask() {
        String before = DepthSource.identity("mgr:5:5:t0", "scene", W, H, 0);
        assertEquals("deterministic: nothing optical in it", before, DepthSource.identity("mgr:5:5:t0", "scene", W, H, 0));
        assertNotEquals("another projection", before, DepthSource.identity("mgr:5:5:t0", "scene", W, H, 1));
        DepthSource.contentChanged();
        assertNotEquals(before, DepthSource.identity("mgr:5:5:t0", "scene", W, H, 0));
    }

    @Test public void solverRelaxationIsBoundedAndOnlyForTheStretchConsumer() {
        Region background = new Region(0, 0, W, 600);   // coarse native placement region
        background.op(0, 0, W, H, Region.Op.INTERSECT);
        Region nativeBounds = new Region(0, 0, W, H);
        Region bg = new Region(nativeBounds);
        bg.op(new Rect(100, 650, 1340, H), Region.Op.DIFFERENCE);   // native obstacle block
        Region relaxed = DepthSource.relax(bg, mask().subject(), DepthMask.OVERLAP);
        assertEquals(new Rect(0, 0, W, H), relaxed.getBounds());
        assertTrue("non-subject area opened", relaxed.contains(250, 1500));
        Rect subject = mask().bounds();
        int band = subject.top + Math.round(subject.height() * DepthMask.OVERLAP);
        assertTrue("top of the subject opened", relaxed.contains(720, subject.top + 20));
        assertFalse("below the band the subject stays an obstacle", relaxed.contains(720, band + 20));
        assertEquals("no mask: native", bg, DepthSource.relax(bg, null, DepthMask.OVERLAP));
        StackTraceElement k49 = new StackTraceElement("aod.k49", "c", null, 1);
        StackTraceElement other = new StackTraceElement("aod.t68", "a", null, 1);
        assertTrue(DepthSource.stretchConsumer(new StackTraceElement[] {other, k49}));
        assertFalse("expand-offset and other callers get the native region",
                DepthSource.stretchConsumer(new StackTraceElement[] {other}));
    }

    @Test public void legibilityUsesTheGlyphAreaNotTheSlotBox() {
        Region subject = mask().subject();
        // A "1": thin stem; its slot box half over the head, but the stem itself clear of it.
        Path stem = new Path();
        stem.addRect(430, 700, 470, 1000, Path.Direction.CW);
        Rect slot = new Rect(400, 700, 720, 1000);
        assertTrue("box says hidden", DepthMask.hiddenFraction(subject, slot) > .2f);
        assertEquals("the glyph itself is clear", 0f, DepthMask.glyphHiddenFraction(subject, stem), .01f);
        Path covered = new Path();
        covered.addRect(650, 800, 790, 1000, Path.Direction.CW);
        assertTrue(DepthMask.glyphHiddenFraction(subject, covered) > DepthMask.MAX_HIDDEN);
    }

    /**
     * Whole-clock legibility: the per-glyph rule (round 10) drew one digit whole while its
     * neighbours were cut. The decision is on the summed painted area of all of the owner's slots.
     */
    @Test public void legibilityIsDecidedForTheWholeClock() {
        Region subject = mask().subject();
        Path covered = new Path();
        covered.addRect(650, 800, 790, 1000, Path.Direction.CW);   // mostly over the head
        Path clear = new Path();
        clear.addRect(100, 800, 400, 1000, Path.Direction.CW);     // beside it
        long[] a = DepthMask.glyphAreas(subject, covered), b = DepthMask.glyphAreas(subject, clear);
        assertTrue("alone, the covered digit would be drawn whole",
                !DepthMask.groupOccludes(a[0], a[1]));
        assertEquals(0, b[0]);
        assertTrue("together the clock stays legible: every slot occluded",
                DepthMask.groupOccludes(a[0] + b[0], a[1] + b[1]));
        Path all = new Path();
        all.addRect(560, 720, 880, 1080, Path.Direction.CW);
        long[] c = DepthMask.glyphAreas(subject, all);
        assertFalse("a clock mostly behind the subject is drawn whole, all slots together",
                DepthMask.groupOccludes(a[0] + c[0], a[1] + c[1]));
        assertTrue("no painted area: nothing to protect", DepthMask.groupOccludes(0, 0));
    }

    /** Depth on: the stretch solver measures without any subject obstacle (no Samsung avoidance). */
    @Test public void depthLayoutRemovesSubjectAvoidance() {
        Region bg = new Region(0, 0, W, H);
        bg.op(mask().subject(), Region.Op.DIFFERENCE);
        Region layout = DepthSource.depthLayout(bg);
        assertEquals(new Rect(0, 0, W, H), layout.getBounds());
        assertTrue("the subject is no obstacle", layout.contains(720, 900));
        assertTrue(layout.isRect());
        assertTrue("caller's region untouched", !bg.contains(720, 900));
    }

    /** A slot moved by an ancestor animation: the clip still lands on the same display pixels. */
    @Test public void maskFollowsTheSlotTransformAcrossTranslationAndScale() {
        Path subject = mask().path();
        for (float[] t : new float[][] {{300, 600, 1f}, {300, 640, 1f}, {280, 610, .92f}}) {
            Matrix toDisplay = new Matrix();
            toDisplay.setScale(t[2], t[2]);
            toDisplay.postTranslate(t[0], t[1]);
            Path local = DepthMask.local(subject, toDisplay);
            Region clip = new Region();
            clip.setPath(local, new Region(-2000, -2000, 4000, 4000));
            float[] p = {720, 900};
            Matrix inverse = new Matrix();
            assertTrue(toDisplay.invert(inverse));
            inverse.mapPoints(p);
            assertTrue(clip.contains(Math.round(p[0]), Math.round(p[1])));
            float[] q = {150, 650};
            inverse.mapPoints(q);
            assertFalse(clip.contains(Math.round(q[0]), Math.round(q[1])));
        }
        Matrix singular = new Matrix();
        singular.setScale(0f, 0f);
        assertNull(DepthMask.local(subject, singular));
    }

    /** Partial occlusion: fill and shadow both clipped on the subject only (glass shares the pass). */
    @Test public void clipHidesEveryPassOnTheSubjectOnly() {
        Matrix toDisplay = new Matrix();
        toDisplay.setTranslate(420, 700);
        Path local = DepthMask.local(mask().path(), toDisplay);
        Bitmap slot = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(slot);
        int save = canvas.save();
        canvas.clipOutPath(local);
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(Color.argb(120, 0, 0, 0));
        canvas.drawRect(4, 4, 300, 200, shadow);
        Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        body.setColor(Color.WHITE);
        canvas.drawRect(0, 0, 296, 196, body);
        canvas.restoreToCount(save);
        assertEquals("beside the head: drawn", Color.WHITE, slot.getPixel(20, 20));
        assertEquals("over the head (display 710,890): nothing of the glyph", 0, Color.alpha(slot.getPixel(290, 190)));
        assertEquals("shadow too (display 718,898)", 0, Color.alpha(slot.getPixel(298, 198)));
    }

    @Test public void blurPathLosesTheSubject() {
        Matrix toDisplay = new Matrix();
        toDisplay.setTranslate(420, 700);
        Path local = DepthMask.local(mask().path(), toDisplay);
        Path blur = new Path();
        blur.addRect(0, 0, 300, 200, Path.Direction.CW);
        Path out = new Path(blur);
        assertTrue(out.op(local, Path.Op.DIFFERENCE));
        Region r = new Region();
        r.setPath(out, new Region(0, 0, 300, 200));
        assertTrue(r.contains(20, 20));
        assertFalse("head centre (720,900) -> local (300,200) edge; (290,190) is inside the head", r.contains(290, 190));
        Region original = new Region();
        original.setPath(blur, new Region(0, 0, 300, 200));
        assertTrue("native path object untouched", original.contains(290, 190));
    }

    @Test public void landscapeCutHasAntialiasedCoverageAndErasesAllPasses() {
        Path ground = new Path();
        ground.moveTo(0, 18.25f);
        ground.lineTo(64, 30.75f);
        ground.lineTo(64, 64);
        ground.lineTo(0, 64);
        ground.close();
        Bitmap out = HardwareRender.render(64, 64, c -> {
            DepthMask.Cut cut = DepthMask.beginCut(c, ground, true);
            Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadow.setColor(Color.GRAY);
            c.drawRect(1, 1, 63, 63, shadow);
            Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
            body.setColor(Color.WHITE);
            c.drawRect(2, 2, 62, 62, body);
            DepthMask.endCut(c, cut, true);
        });
        assertEquals(255, Color.alpha(out.getPixel(20, 5)));
        assertEquals(0, Color.alpha(out.getPixel(20, 50)));
        assertEquals(0, Color.alpha(out.getPixel(1, 50)));
        int partial = 0;
        for (int y = 15; y < 35; y++) for (int x = 4; x < 60; x++) {
            int alpha = Color.alpha(out.getPixel(x, y));
            if (alpha > 0 && alpha < 255) partial++;
        }
        assertTrue("subpixel edge has partial coverage: " + partial, partial > 10);
    }
    @Test public void landscapeMatteUsesPhotoCoverageInDisplaySpace() {
        int width = 64, height = 64, ridge = 24;
        int[] photo = new int[width * height];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++)
            photo[y * width + x] = y < ridge ? Color.WHITE : y == ridge ? 0xffbcbcbc : Color.BLACK;
        float[] border = new float[width];
        java.util.Arrays.fill(border, ridge);
        byte[] strip = SkyCoverage.estimate(photo, width, height, border);
        LandscapeMatte matte = LandscapeMatte.create(border, strip, width, height, width, height);
        assertNotNull(matte);
        Matrix localToDisplay = new Matrix();
        localToDisplay.setTranslate(0, 8);
        Path fallback = new Path();
        fallback.addRect(0, ridge - 8, width, height, Path.Direction.CW);
        Bitmap out = HardwareRender.render(width, height - 8, c -> {
            DepthMask.Cut cut = DepthMask.beginCut(c, fallback, true, matte, localToDisplay);
            Paint body = new Paint();
            body.setColor(Color.WHITE);
            c.drawRect(8, 0, width - 8, height, body);
            DepthMask.endCut(c, cut, true);
        });
        int contact = out.getPixel(32, ridge - 9);
        assertEquals(255, Color.alpha(contact));
        assertTrue("contact shade is visible on the glass", Color.red(contact) < 240);
        assertEquals("clock outside the contact band is unchanged", Color.WHITE, out.getPixel(32, 4));
        assertEquals("contact shade cannot paint outside the clock", 0, Color.alpha(out.getPixel(2, ridge - 9)));
        assertEquals(128, Color.alpha(out.getPixel(32, ridge - 8)), 3);
        assertEquals(0, Color.alpha(out.getPixel(32, ridge - 7)));
        assertEquals(0, Color.alpha(out.getPixel(32, height - 9)));
    }
    @Test public void matteRetainsPhotographicTransitionBeyondTheOldFourRowBand() {
        int width = 48, height = 64, ridge = 32;
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            float light = Math.max(0f, Math.min(1f, (42f - y) / 20f));
            int encoded = Math.round(255f * (float) Math.pow(light, 1f / 2.2f));
            java.util.Arrays.fill(pixels, y * width, (y + 1) * width, Color.rgb(encoded, encoded, encoded));
        }
        float[] border = new float[width];
        java.util.Arrays.fill(border, ridge);
        byte[] alpha = SkyCoverage.estimate(pixels, width, height, border);
        int start = SkyCoverage.firstRow(ridge);
        int upper = alpha[24 * SkyCoverage.ROWS + ridge - 6 - start] & 255;
        int lower = alpha[24 * SkyCoverage.ROWS + ridge + 6 - start] & 255;
        assertTrue("partially covered above the ridge", upper > 10 && upper < 100);
        assertTrue("partially covered below the ridge", lower > 155 && lower < 245);
    }

    @Test public void r30ContactChangesRgbNotCoverageAndCUsesTheSameMatte() {
        int width = 64, height = 64, ridge = 24;
        int[] photo = new int[width * height];
        for (int y = 0; y < height; y++)
            java.util.Arrays.fill(photo, y * width, (y + 1) * width,
                    y < ridge ? Color.WHITE : y == ridge ? 0xffbcbcbc : Color.BLACK);
        float[] border = new float[width];
        java.util.Arrays.fill(border, ridge);
        LandscapeMatte matte = LandscapeMatte.create(border,
                SkyCoverage.estimate(photo, width, height, border), width, height, width, height);
        assertNotNull(matte);
        Path ground = new Path();
        ground.addRect(0, ridge, width, height, Path.Direction.CW);
        Bitmap[] result = new Bitmap[LandscapeExperiment.values().length];
        for (LandscapeExperiment mode : LandscapeExperiment.values()) {
            result[mode.code] = HardwareRender.render(width, height, c -> {
                DepthMask.Cut cut = DepthMask.beginCut(c, ground, true, matte, new Matrix(), mode);
                assertEquals(mode, cut.experiment());
                assertEquals(mode.nativeClip(), cut.erase() == null);
                Paint p = new Paint();
                p.setColor(Color.WHITE);
                c.drawRect(8, 0, 56, height, p);
                DepthMask.endCut(c, cut, true);
            });
        }
        Bitmap b = result[0], a = result[1], c = result[2], d = result[3];
        assertTrue(Color.red(b.getPixel(32, ridge - 1)) < Color.red(a.getPixel(32, ridge - 1)));
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            assertEquals(Color.alpha(a.getPixel(x, y)), Color.alpha(b.getPixel(x, y)));
            assertEquals(a.getPixel(x, y), c.getPixel(x, y));
        }
        assertEquals(Color.WHITE, a.getPixel(32, 4));
        assertEquals(Color.WHITE, d.getPixel(32, 4));
        assertEquals(0, Color.alpha(d.getPixel(32, ridge + 2)));
        assertEquals(0, Color.alpha(a.getPixel(32, ridge + 2)));
        assertEquals(128, Color.alpha(a.getPixel(32, ridge)), 3);
        assertEquals(0, Color.alpha(d.getPixel(32, ridge)));
        assertEquals(LandscapeExperiment.B_REFERENCE, LandscapeExperiment.parse(null));
        assertEquals(LandscapeExperiment.B_REFERENCE, LandscapeExperiment.parse("invalid"));
        assertEquals(LandscapeExperiment.A_MATTE, LandscapeExperiment.parse("1"));
        assertTrue(LandscapeExperiment.C_UNCUT_BLUR_PATH.uncutBlur());
    }
    @Test public void refinedMatteRejectsAnIsolatedSpikeAndRetainsADefocusedSlope() {
        int w = 32, h = 40;
        byte[] alpha = new byte[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float edge = 14f + x * .25f;
            if (x == 15) edge -= 9f;
            alpha[y * w + x] = (byte) Math.round(Math.max(0f, Math.min(1f, (y - edge + 3f) / 6f)) * 255f);
        }
        alpha[11 * w + 12] = (byte) 160;
        var model = LandscapeCoverage.refine(alpha, w, h, w);
        assertEquals(18f, model.edge()[15], 1f);
        assertEquals("slope remains aligned", 20.5f, model.edge()[24], 1f);
        assertTrue("partial photographic coverage retained", (model.alpha()[16 * w + 15] & 255) > 0);
        for (int x = 0; x < w; x++) for (int y = 1; y < h; y++)
            assertTrue((model.alpha()[y * w + x] & 255) >= (model.alpha()[(y - 1) * w + x] & 255));
    }

    @Test public void foregroundColourReachesOnlyVisibleGlassNearTheMatte() {
        for (int foreground : new int[]{Color.RED, Color.GREEN}) {
            float[] ridge = new float[64];
            int[] photo = new int[64 * 64], colors = new int[64];
            java.util.Arrays.fill(ridge, 30f);
            java.util.Arrays.fill(photo, Color.BLUE);
            java.util.Arrays.fill(photo, 30 * 64, photo.length, foreground);
            java.util.Arrays.fill(colors, foreground);
            var matte = LandscapeMatte.create(ridge, SkyCoverage.estimate(photo, 64, 64, ridge),
                    64, 64, 64, 64, colors);
            Path path = new Path();
            path.addRect(0, 30, 64, 64, Path.Direction.CW);
            Bitmap frame = HardwareRender.render(64, 64, canvas -> {
                var cut = DepthMask.beginCut(canvas, path, true, matte, new Matrix(), LandscapeExperiment.F_FOREGROUND);
                Paint glass = new Paint();
                glass.setColor(Color.GRAY);
                canvas.drawRect(16, 0, 48, 64, glass);
                DepthMask.endCut(canvas, cut, true);
            });
            int near = frame.getPixel(32, 27);
            assertTrue(foreground == Color.RED ? Color.red(near) > Color.green(near) : Color.green(near) > Color.red(near));
            assertEquals(Color.GRAY, frame.getPixel(32, 6));
            assertEquals(0, Color.alpha(frame.getPixel(6, 27)));
            assertEquals(0, Color.alpha(frame.getPixel(32, 43)));
        }
    }
}
