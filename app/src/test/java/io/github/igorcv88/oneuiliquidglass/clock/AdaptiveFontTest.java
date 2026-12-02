package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** The shipped OULG Adaptive Clock font against the Samsung 804/805 stretch contract. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AdaptiveFontTest {
    private static final float SIZE = 200f;

    @Test public void carriesTheSamsungAxesAndLicence() throws Exception {
        assertEquals("wght,HEGT", FontProbe.fvarAxes(AdaptiveFont.bytes()));
        // Original outlines (round 11): no third-party font licence travels with the file.
        assertNull(AdaptiveFont.class.getClassLoader().getResource("oulg/clock/OFL-Inter.txt"));
    }

    @Test public void hegtGrowsEveryDigitDownwardByTheOneStretchAmount() throws Exception {
        for (char digit : "0123456789".toCharArray()) {
            Rect low = bounds(digit, "'wght' 700, 'HEGT' 1");
            Rect mid = bounds(digit, "'wght' 700, 'HEGT' 500");
            Rect high = bounds(digit, "'wght' 700, 'HEGT' 1000");
            String d = String.valueOf(digit);
            assertEquals(d + " top fixed", low.top, high.top, 2);
            assertTrue(d + " grows below the baseline", high.bottom > low.bottom + SIZE);
            float growth = high.height() - low.height();
            assertEquals(d + " growth 2.189 em", 2.189f * SIZE, growth, .03f * SIZE);
            assertEquals(d + " linear axis", low.height() + growth * 499f / 999f, mid.height(), .02f * SIZE);
            assertEquals(d + " width unchanged", low.width(), high.width(), 2);
        }
        Rect zero = bounds('0', "'wght' 700, 'HEGT' 1");
        assertEquals("0.80 em digits at HEGT 1", .80f * SIZE, zero.height(), .03f * SIZE);
    }

    @Test public void everyFigureIsCentredInItsAdvanceAndTheOneHasNoFoot() throws Exception {
        // Round-4 font: hmtx lsb 0 for every glyph put the ink at the left of each slot.
        for (char c : "0123456789:".toCharArray()) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(AdaptiveFont.typeface("'wght' 700, 'HEGT' 1"));
            paint.setTextSize(SIZE);
            Rect r = new Rect();
            paint.getTextBounds(String.valueOf(c), 0, 1, r);
            float advance = paint.measureText(String.valueOf(c));
            assertEquals(c + " left vs right side bearing", r.left, advance - r.right, 2.5f);
        }
        // iOS-style 1: no base serif, so the bottom row of ink is just the stem.
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(AdaptiveFont.typeface("'wght' 700, 'HEGT' 1"));
        paint.setTextSize(SIZE);
        Rect r = new Rect();
        paint.getTextBounds("1", 0, 1, r);
        Bitmap b = Bitmap.createBitmap(r.width() + 4, r.height() + 4, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawText("1", 2 - r.left, 2 - r.top, paint);
        int bottom = 0;
        for (int x = 0; x < b.getWidth(); x++) if (Color.alpha(b.getPixel(x, b.getHeight() - 4)) > 127) bottom++;
        assertTrue("base width " + bottom + " vs glyph " + r.width(), bottom < r.width() * .45f);
    }

    @Test public void colonStaysCentredOnTheDigits() throws Exception {
        for (String settings : new String[] {"'HEGT' 1", "'HEGT' 420", "'HEGT' 1000"}) {
            Rect digit = bounds('8', settings), colon = bounds(':', settings);
            assertEquals(settings, digit.exactCenterY(), colon.exactCenterY(), .03f * SIZE);
        }
    }

    @Test public void stretchingKeepsStrokeWeight() throws Exception {
        // Horizontal ink run across the '1' stem at half height: the stem is not thinned or thickened.
        assertEquals(stem("'HEGT' 1"), stem("'HEGT' 1000"), 2);
        assertTrue("weight axis is live", stem("'wght' 900") > stem("'wght' 300") + 4);
    }

    @Test public void probeAttestsTheAdaptiveFontAndRejectsAnyOther() throws Exception {
        Paint paint = new Paint();
        paint.setTypeface(AdaptiveFont.typeface("'wght' 700, 'HEGT' 300"));
        FontProbe.Fingerprint rendered = FontProbe.rendered(paint, "12");
        assertNull(FontProbe.effectiveRejection(rendered, AdaptiveFont.fingerprint()));
        assertTrue(rendered.applied(), rendered.applied().contains("HEGT:300"));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        assertEquals("fontIdentity", FontProbe.effectiveRejection(FontProbe.rendered(paint, "12"),
                AdaptiveFont.fingerprint()));
        assertSame("cached per variation string", AdaptiveFont.typeface("'HEGT' 7"), AdaptiveFont.typeface("'HEGT' 7"));
    }

    private static Rect bounds(char c, String settings) throws Exception {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(AdaptiveFont.typeface(settings));
        paint.setTextSize(SIZE);
        Rect r = new Rect();
        paint.getTextBounds(String.valueOf(c), 0, 1, r);
        return r;
    }

    private static int stem(String settings) throws Exception {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(AdaptiveFont.typeface(settings));
        paint.setTextSize(SIZE);
        Rect r = new Rect();
        paint.getTextBounds("1", 0, 1, r);
        Bitmap b = Bitmap.createBitmap(r.width() + 20, r.height() + 20, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawText("1", 10 - r.left, 10 - r.top, paint);
        int y = 10 + r.height() / 2, best = 0, run = 0;
        for (int x = 0; x < b.getWidth(); x++) {
            run = Color.alpha(b.getPixel(x, y)) > 127 ? run + 1 : 0;
            best = Math.max(best, run);
        }
        return best;
    }
}
