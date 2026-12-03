package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RuntimeShader;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round 15: exact vector distance near the contour vs the anti-aliased transform. Field accuracy
 * against an analytic circle, and A/B boards (bevel on and off) written to OULG_RENDER_DIR.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class VectorDistanceBoardTest {
    @After public void restore() {
        VectorDistance.enabled = true;
    }

    /** Max |field - analytic distance| near the edge of a circle of radius 40 (raster px). */
    static float circleError(boolean exact) {
        VectorDistance.enabled = exact;
        Path circle = new Path();
        circle.addCircle(50, 50, 40, Path.Direction.CW);
        GlyphGlass.Geometry g = GlyphGlass.rasterize(circle);
        int w = g.distance().getWidth(), h = g.distance().getHeight();
        int[] px = new int[w * h];
        g.distance().getPixels(px, 0, w, 0, 0, w, h);
        float worst = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float lx = g.left() + (x + .5f) / g.scale(), ly = g.top() + (y + .5f) / g.scale();
                float analytic = (40f - (float) Math.hypot(lx - 50, ly - 50)) * g.scale();
                if (analytic < .5f || analytic > 6f) continue; // the rim and the outer bevel
                float field = ContourDistance.decodeDepth((px[y * w + x] >> 16) & 255);
                worst = Math.max(worst, Math.abs(field - analytic));
            }
        }
        return worst;
    }

    @Test public void exactDistanceNearTheContour() {
        float edt = circleError(false), exact = circleError(true);
        System.out.printf("field error within 6 px of the edge: transform %.3f px, vector %.3f px%n", edt, exact);
        // 8-bit sqrt encoding resolves ~0.04 px at the edge, ~0.1 px at 6 px.
        assertTrue("vector field error " + exact, exact < .12f);
        assertTrue("better than the transform: " + exact + " vs " + edt, exact < edt);
    }

    static Bitmap render(GlyphGlass.Profile profile, Bitmap wall, Path local, float ox, float oy) {
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        RuntimeShader shader = GlyphGlass.create(profile, geometry, wall, wall.getWidth(), wall.getHeight(),
                profile.amplitude(), profile.intensity());
        Matrix m = new Matrix();
        m.setTranslate(ox, oy);
        assertTrue(GlyphGlass.position(shader, m, new float[9]));
        return HardwareRender.render(wall.getWidth(), wall.getHeight(), c -> {
            c.drawBitmap(wall, 0, 0, null);
            c.translate(ox, oy);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            c.drawPath(local, p);
        });
    }

    @Test public void boards() throws Exception {
        Path digits = GlyphMaterialBoardTest.digits("58", 300);
        GlyphGlass.Profile bevelOn = GlyphGlass.CLOCK;
        GlyphGlass.Profile bevelOff = GlyphGlass.Profile.of(java.util.Map.of("clock.bevel.ratio", .05,
                "clock.bevel.min", .5, "clock.body.shade", .5));
        Bitmap[] walls = {GlyphMaterialBoardTest.served(GlyphMaterialBoardTest.COMPLEX, 6f),
                GlyphMaterialBoardTest.served(GlyphMaterialBoardTest.LIGHT, 6f)};
        int tw = 300, th = 300;
        Bitmap board = Bitmap.createBitmap(tw * 4, th * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(board);
        int col = 0;
        for (GlyphGlass.Profile profile : new GlyphGlass.Profile[] {bevelOn, bevelOff}) {
            for (boolean exact : new boolean[] {false, true}) {
                VectorDistance.enabled = exact;
                for (int row = 0; row < 2; row++) {
                    Bitmap out = render(profile, walls[row], digits, 40, 40);
                    canvas.drawBitmap(GlyphMaterialBoardTest.zoom(out, 40, 40, tw / 2, th / 2), col * tw, row * th, null);
                }
                col++;
            }
        }
        GlyphMaterialBoardTest.save("r15-vector-distance-ab.png", board);
    }

    /** Thick stroke (half 35 px) as on the owner's clock: the bevel reaches the encoded range. */
    @Test public void thickStrokeBoard() throws Exception {
        Path ring = new Path();
        ring.setFillType(Path.FillType.EVEN_ODD);
        ring.addCircle(150, 150, 140, Path.Direction.CW);
        ring.addCircle(150, 150, 70, Path.Direction.CW);
        Bitmap[] walls = {GlyphMaterialBoardTest.served(GlyphMaterialBoardTest.COMPLEX, 6f),
                GlyphMaterialBoardTest.served(GlyphMaterialBoardTest.LIGHT, 6f)};
        Bitmap board = Bitmap.createBitmap(640 * 2, 640, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(board);
        for (int row = 0; row < 2; row++) {
            for (int k = 0; k < 2; k++) {
                VectorDistance.enabled = k == 1;
                Bitmap out = render(GlyphGlass.CLOCK, walls[row], ring, 10, 10);
                canvas.drawBitmap(Bitmap.createBitmap(out, 0, 0, 640, 320), k * 640, row * 320, null);
            }
        }
        GlyphMaterialBoardTest.save("r15-thick-ab.png", board);
    }

    /** Raster cost of a tall figure at the maximum raster size, transform vs transform + vector. */
    @Test public void rasterCost() throws Exception {
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(AdaptiveFont.typeface("'wght' 700, 'HEGT' 700"));
        paint.setTextSize(420);
        Path eight = new Path();
        paint.getTextPath("8", 0, 1, 0, 0, eight);
        long[] ms = new long[2];
        for (int k = 0; k < 2; k++) {
            VectorDistance.enabled = k == 1;
            GlyphGlass.rasterize(eight); // warm-up
            long t0 = System.nanoTime();
            for (int i = 0; i < 5; i++) assertNotNull(GlyphGlass.rasterize(eight));
            ms[k] = (System.nanoTime() - t0) / 5_000_000L;
        }
        System.out.printf("raster ms per tall glyph (host JVM): transform %d, with vector %d%n", ms[0], ms[1]);
        assertTrue("bounded extra cost", ms[1] < ms[0] * 3 + 60);
    }

    /** A Samsung-like "0": rounded ring, 70 px stroke (half 35), as in the owner's photo. */
    static Path thickZero() {
        Path zero = new Path();
        zero.setFillType(Path.FillType.EVEN_ODD);
        zero.addRoundRect(new android.graphics.RectF(0, 0, 230, 380), 115, 115, Path.Direction.CW);
        zero.addRoundRect(new android.graphics.RectF(70, 70, 160, 310), 45, 45, Path.Direction.CW);
        return zero;
    }

    /** Round 15d: cross-section of a thick "0" (owner's photo), current profile, 1:1 and 3x. */
    @Test public void zeroProfileBoard() throws Exception {
        Path zero = thickZero();
        Bitmap[] walls = {GlyphMaterialBoardTest.served(GlyphMaterialBoardTest.LIGHT, 6f),
                GlyphMaterialBoardTest.served(GlyphMaterialBoardTest.COMPLEX, 6f)};
        Bitmap board = Bitmap.createBitmap(640 * 2, 420, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(board);
        for (int k = 0; k < 2; k++) canvas.drawBitmap(render(GlyphGlass.CLOCK, walls[k], zero, 20, 20), k * 640, 0, null);
        GlyphMaterialBoardTest.save("r15d-zero.png", board);
    }

    /**
     * Round 16b: overlapping contours (a 4's bar crossing its stem) must not leave edges inside the
     * fill. A cross made of two separate rectangles: the field at the crossing's centre is the
     * distance to the union's boundary, not ~0 from the buried edges.
     */
    @Test public void overlappingContoursLeaveNoInnerEdges() {
        Path cross = new Path();
        cross.addRect(0, 40, 120, 80, Path.Direction.CW);   // bar
        cross.addRect(40, 0, 80, 120, Path.Direction.CW);   // stem, same winding: union
        GlyphGlass.Geometry g = GlyphGlass.rasterize(cross);
        int w = g.distance().getWidth(), h = g.distance().getHeight();
        int[] px = new int[w * h];
        g.distance().getPixels(px, 0, w, 0, 0, w, h);
        // Points on the buried edges (x = 40 and y = 40 inside the crossing), 10 px from any real edge.
        float[][] probes = {{40, 60}, {80, 60}, {60, 40}, {60, 80}, {60, 60}};
        for (float[] q : probes) {
            int x = Math.round((q[0] - g.left()) * g.scale() - .5f), y = Math.round((q[1] - g.top()) * g.scale() - .5f);
            float depth = ContourDistance.decodeDepth((px[y * w + x] >> 16) & 255) / g.scale();
            assertTrue("no edge buried at " + q[0] + "," + q[1] + ": depth " + depth, depth > 15f);
        }
    }
}
