package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round 11, residual white region: the native shadow pass painted the solid white body under the
 * glass. With glass lit, that pass keeps its shadow outside the glyph and paints nothing inside it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ShadowOnlyPassTest {
    @Test public void shadowStaysBodyGoes() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setShadowLayer(2f, 6f, 6f, Color.argb(200, 0, 0, 0));
        Path square = new Path();
        square.addRect(20, 20, 60, 60, Path.Direction.CW);
        Bitmap before = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        new Canvas(before).drawPath(square, paint);
        assertEquals("native: solid body", Color.WHITE, before.getPixel(40, 40));

        Bitmap after = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(after);
        Path coverage = GlyphFill.coverage(paint, true, square, null, 0, 0);
        assertSame(square, coverage);
        int depth = canvas.getSaveCount();
        GlyphFill.drawShadowOnly(canvas, coverage, () -> canvas.drawPath(square, paint));
        assertEquals("canvas state restored", depth, canvas.getSaveCount());
        assertEquals("no body inside the glyph", 0, Color.alpha(after.getPixel(40, 40)));
        assertTrue("shadow outside the glyph kept", Color.alpha(after.getPixel(64, 64)) > 60);
        assertEquals(Color.alpha(before.getPixel(64, 64)), Color.alpha(after.getPixel(64, 64)), 2);
    }

    @Test public void textCoverageIsTheTextOutlineAtTheOrigin() {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(80f);
        Path p = GlyphFill.coverage(paint, false, null, "8", 0f, 0f);
        assertNotNull(p);
        android.graphics.RectF b = new android.graphics.RectF();
        p.computeBounds(b, true);
        assertTrue("above the baseline", b.bottom <= 1f && b.top < -40f);
        assertNull(GlyphFill.coverage(paint, false, null, "", 0f, 0f));
        assertNull(GlyphFill.coverage(paint, true, "notAPath", null, 0f, 0f));
    }
}
