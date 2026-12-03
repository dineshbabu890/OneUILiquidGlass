package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Matrix;
import android.graphics.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round 16d: on wake the clock's size animates; every size was a new contour, so each slot went
 * flat and got its field back one by one ("popcorn"). The same figure at another size and place now
 * reuses its field, scaled, at once.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ScaledFieldReuseTest {
    static Path ring(float cx, float cy, float outer, float inner) {
        Path p = new Path();
        p.setFillType(Path.FillType.EVEN_ODD);
        p.addCircle(cx, cy, outer, Path.Direction.CW);
        p.addCircle(cx, cy, inner, Path.Direction.CW);
        return p;
    }

    static Path scaled(Path src, float k, float dx, float dy) {
        Path out = new Path(src);
        Matrix m = new Matrix();
        m.setScale(k, k);
        m.postTranslate(dx, dy);
        out.transform(m);
        return out;
    }

    @Test public void sameFigureAtAnotherSizeSharesItsShape() {
        Path a = ring(100, 100, 80, 40);
        Contour ca = Contour.of(a), cb = Contour.of(scaled(a, 1.1f, 30, -12));
        assertNotEquals("another contour (size, place)", ca, cb);
        assertEquals("same shape", ca.shape(), cb.shape());
        Path other = ring(100, 100, 80, 50); // another stroke: another shape
        assertNotEquals(ca.shape(), Contour.of(other).shape());
    }

    @Test public void scaledFieldGivesTheDistanceAtTheNewSize() {
        Path a = ring(100, 100, 80, 40);
        ClockHooks.GeometryCache cache = new ClockHooks.GeometryCache(64L << 20);
        Contour ca = Contour.of(a);
        GlyphGlass.Geometry ga = GlyphGlass.rasterize(a);
        cache.put(ca, ga);
        float k = 1.1f, dx = 30, dy = -12;
        Path b = scaled(a, k, dx, dy);
        Contour cb = Contour.of(b);
        float[] ratio = new float[1];
        GlyphGlass.Geometry gb = cache.scaled(cb, ratio);
        assertNotNull(gb);
        assertEquals(k, ratio[0], .01f);
        assertEquals("half stroke scales", ga.halfStroke() * k, gb.halfStroke(), .3f);
        // A point 6 px inside the scaled outer edge (on the +x axis): the field reads ~6 px.
        float cx = 100 * k + dx, cy = 100 * k + dy, outer = 80 * k;
        float px = cx + outer - 6f, py = cy;
        int w = gb.distance().getWidth(), h = gb.distance().getHeight();
        int[] pixels = new int[w * h];
        gb.distance().getPixels(pixels, 0, w, 0, 0, w, h);
        int ux = Math.round((px - gb.left()) * gb.scale() - .5f), uy = Math.round((py - gb.top()) * gb.scale() - .5f);
        float depth = ContourDistance.decodeDepth((pixels[uy * w + ux] >> 16) & 255) / gb.scale();
        assertEquals("depth in the new size's pixels", 6f, depth, .8f);
        // Exact hit or different shape: no scaled field.
        assertNull(cache.scaled(ca, ratio));
        assertNull(cache.scaled(Contour.of(ring(100, 100, 80, 50)), ratio));
    }

    /** Real figures at the sizes a wake animation passes through: the shape hash must match. */
    @Test public void fontFiguresKeepTheirShapeAcrossSizes() throws Exception {
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(AdaptiveFont.typeface("'wght' 700, 'HEGT' 300"));
        int hits = 0, total = 0;
        for (char c : "0123456789".toCharArray()) {
            paint.setTextSize(300f);
            Path base = new Path();
            paint.getTextPath(String.valueOf(c), 0, 1, 0, 0, base);
            long shape = Contour.of(base).shape();
            for (float k : new float[] {.8f, .9f, .95f, 1.05f, 1.1f, 1.25f}) {
                total++;
                paint.setTextSize(300f * k);
                Path atSize = new Path();
                paint.getTextPath(String.valueOf(c), 0, 1, 13.7f, -7.3f, atSize);
                if (Contour.of(atSize).shape() == shape) hits++;
            }
        }
        System.out.println("shape hits " + hits + "/" + total);
        assertTrue("shape hits " + hits + "/" + total, hits >= total * .9);
    }
}
