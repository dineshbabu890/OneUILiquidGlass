package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RuntimeShader;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Composition through hwui: geometry -> RuntimeShader -> Paint -> pixels, over synthetic wallpapers.
 * Host Skia, not the device GPU.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GlyphGlassRenderTest {
    private static final int W = 200, H = 140;
    private static final float CX = 100, CY = 70, OUTER = 46, INNER = 14;

    @Test public void transmitsTheWallpaperUnderEachSideAndKeepsTheCounterOpen() {
        Bitmap split = wallpaper((x, y) -> x < W / 2 ? Color.rgb(220, 30, 30) : Color.rgb(30, 60, 220));
        Bitmap out = glass(split, 0f, GlyphGlass.REFRACTION_GAIN, 1f);
        int left = out.getPixel((int) (CX - 30), (int) CY), right = out.getPixel((int) (CX + 30), (int) CY);
        assertTrue("left stroke shows the red half: " + hex(left), Color.red(left) > Color.blue(left) + 80);
        assertTrue("right stroke shows the blue half: " + hex(right), Color.blue(right) > Color.red(right) + 80);
        assertEquals("counter stays open", 0, Color.alpha(out.getPixel((int) CX, (int) CY)));
        assertEquals("exterior untouched", 0, Color.alpha(out.getPixel(5, 5)));
    }

    @Test public void glassOnDiffersFromTheNativePaletteAndCarriesWallpaperDetail() {
        Bitmap stripes = wallpaper((x, y) -> (x / 8) % 2 == 0 ? Color.rgb(240, 240, 240) : Color.rgb(20, 20, 20));
        Bitmap off = HardwareRender.render(W, H, c -> {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.RED);
            c.drawPath(ring(0), p);
        });
        Bitmap on = glass(stripes, 0f, GlyphGlass.REFRACTION_GAIN, 1f);
        int row = (int) (CY - 30), min = 255, max = 0, changed = 0;
        for (int x = (int) (CX - 20); x <= CX + 20; x++) {
            int c = on.getPixel(x, row);
            if (Color.alpha(c) < 255) continue;
            min = Math.min(min, Color.green(c));
            max = Math.max(max, Color.green(c));
            if (c != off.getPixel(x, row)) changed++;
        }
        assertTrue("stripes visible through the body: " + min + ".." + max, max - min > 90);
        assertTrue(changed > 30);
    }

    @Test public void refractionBendsTheBevelAndLeavesTheFlatBody() {
        Bitmap stripes = wallpaper((x, y) -> (x / 3) % 2 == 0 ? Color.rgb(250, 250, 250) : Color.rgb(10, 10, 10));
        Bitmap flat = glass(stripes, 0f, 0f, 0f);
        Bitmap lens = glass(stripes, 0f, GlyphGlass.REFRACTION_GAIN, 0f);
        GlyphGlass.Geometry g = GlyphGlass.rasterize(ring(0));
        float bevel = g.bevel();
        // Round 15 default: a rounded bevel over 0.95 of the half width (was 0.62).
        assertEquals("bevel from the 32 px stroke (default ratio x half width), flat body left",
                GlyphGlass.BEVEL_RATIO * g.halfStroke(), bevel, .5f);
        assertTrue("bevel narrower than the half stroke: a flat body remains " + bevel, bevel < g.halfStroke());
        // The shader widens the bevel when the set amplitude needs it (round 12), up to 95% of the
        // half stroke: the flat body is what lies beyond that effective bevel.
        bevel = GlyphGlass.effectiveBevel(g.halfStroke(), GlyphGlass.BEVEL_RATIO, GlyphGlass.BEVEL_MIN, GlyphGlass.BEVEL_MAX,
                GlyphGlass.REFRACTION_GAIN);
        int edge = 0, body = 0;
        for (int y = (int) (CY - OUTER); y <= CY + OUTER; y++) {
            for (int x = (int) (CX - OUTER); x <= CX + OUTER; x++) {
                double r = Math.hypot(x + .5 - CX, y + .5 - CY);
                double depth = Math.min(OUTER - r, r - INNER);
                if (depth < 1.5) continue;
                boolean differs = Math.abs(Color.green(lens.getPixel(x, y)) - Color.green(flat.getPixel(x, y))) > 24;
                if (depth > 1.5 && depth < bevel * .7) edge += differs ? 1 : 0;
                if (depth > bevel + 2) body += differs ? 1 : 0;
            }
        }
        assertTrue("bevel pixels moved: " + edge, edge > 150);
        assertEquals("flat body unchanged", 0, body);
    }

    @Test public void screenMappingFollowsTheGlyphPosition() {
        Bitmap split = wallpaper((x, y) -> x < 117 ? Color.rgb(220, 30, 30) : Color.rgb(30, 60, 220));
        // The same local point lands left of the split, then right of it after a 34 px move.
        Bitmap before = glass(split, 0f, 0f, 0f);
        Bitmap after = glass(split, 34f, 0f, 0f);
        int px = (int) (CX + 2), py = (int) (CY - 30);
        assertTrue(Color.red(before.getPixel(px, py)) > 150);
        assertTrue(Color.blue(after.getPixel(px + 34, py)) > 150);
    }

    @Test public void androidCompilesTheShaderWithBothInputs() {
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(ring(0));
        assertNotNull(geometry);
        Bitmap wallpaper = wallpaper((x, y) -> Color.GRAY);
        RuntimeShader shader = GlyphGlass.create(geometry, wallpaper, W, H);
        assertTrue(GlyphGlass.position(shader, new Matrix(), new float[9]));
        Matrix perspective = new Matrix();
        perspective.setValues(new float[] {1, 0, 0, 0, 1, 0, .001f, 0, 1});
        assertFalse(GlyphGlass.position(shader, perspective, new float[9]));
    }

    /**
     * glyph-local -> display -> wallpaper surface -> texture, pixel by pixel. The surface is 2 px wider
     * than the display (the DZIF 1442 vs 1440 case) and placed at -1 by a 0.5 offset; red encodes the
     * surface column, green the row. Lighting and refraction off: the output is the sampled texel.
     */
    @Test public void projectionMapsCornersCentreAndGlyphInteriorToTheRightSurfaceTexels() {
        int sw = W + 2, sh = H;
        Bitmap surface = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) surface.setPixel(x, y, Color.rgb(x, y, 40));
        int[] origin = LockBackdropSource.surfaceOrigin(sw, sh, W, H, new float[] {.5f, .5f});
        assertArrayEquals(new int[] {-1, 0}, origin);
        float[][] probes = {{3, 3}, {W - 15, 3}, {3, H - 15}, {W - 15, H - 15}, {W / 2f - 6, H / 2f - 6}};
        for (float[] at : probes) {
            Path square = new Path();
            square.addRect(0, 0, 12, 12, Path.Direction.CW);
            GlyphGlass.Geometry g = GlyphGlass.rasterize(square);
            RuntimeShader shader = GlyphGlass.create(g, surface, sw, sh, 0f, 0f);
            Matrix toScreen = new Matrix();
            toScreen.setTranslate(at[0], at[1]);
            assertTrue(GlyphGlass.position(shader, toScreen, origin[0], origin[1], new float[9]));
            Bitmap out = HardwareRender.render(W, H, c -> {
                c.translate(at[0], at[1]);
                Paint p = new Paint();
                p.setShader(shader);
                c.drawPath(square, p);
            });
            for (int dy = 2; dy < 12; dy += 4) {
                for (int dx = 2; dx < 12; dx += 4) {
                    int x = (int) at[0] + dx, y = (int) at[1] + dy;
                    int c = out.getPixel(x, y);
                    assertEquals("surface column at display " + x + "," + y, x - origin[0], Color.red(c), 1);
                    assertEquals("surface row at display " + x + "," + y, y - origin[1], Color.green(c), 1);
                }
            }
        }
    }

    @Test public void halfResolutionTextureKeepsTheSameMapping() {
        int sw = W + 2, sh = H;
        Bitmap texture = Bitmap.createBitmap(sw / 2, sh / 2, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < sh / 2; y++) for (int x = 0; x < sw / 2; x++) texture.setPixel(x, y, Color.rgb(2 * x, 2 * y, 40));
        Path square = new Path();
        square.addRect(0, 0, 20, 20, Path.Direction.CW);
        RuntimeShader shader = GlyphGlass.create(GlyphGlass.rasterize(square), texture, sw, sh, 0f, 0f);
        Matrix toScreen = new Matrix();
        toScreen.setTranslate(150, 90);
        assertTrue(GlyphGlass.position(shader, toScreen, -1, 0, new float[9]));
        Bitmap out = HardwareRender.render(W, H, c -> {
            c.translate(150, 90);
            Paint p = new Paint();
            p.setShader(shader);
            c.drawPath(square, p);
        });
        int c = out.getPixel(160, 100);
        assertEquals(161, Color.red(c), 2);
        assertEquals(100, Color.green(c), 2);
    }

    interface Pattern { int at(int x, int y); }

    private static Bitmap wallpaper(Pattern p) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) b.setPixel(x, y, p.at(x, y));
        return b;
    }

    /** The ring is drawn in local space centred at the origin, translated to (CX + dx, CY). */
    private static Bitmap glass(Bitmap wallpaper, float dx, float gain, float lit) {
        Path local = ring(-1);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        RuntimeShader shader = GlyphGlass.create(geometry, wallpaper, W, H, gain, lit);
        Matrix toScreen = new Matrix();
        toScreen.setTranslate(CX + dx, CY);
        assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
        return HardwareRender.render(W, H, c -> {
            c.translate(CX + dx, CY);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            c.drawPath(local, p);
        });
    }

    /** centre 0: screen-space ring; centre -1: local ring at the origin. */
    private static Path ring(int centre) {
        float cx = centre == 0 ? CX : 0, cy = centre == 0 ? CY : 0;
        Path path = new Path();
        path.setFillType(Path.FillType.EVEN_ODD);
        path.addCircle(cx, cy, OUTER, Path.Direction.CW);
        path.addCircle(cx, cy, INNER, Path.Direction.CW);
        return path;
    }

    private static String hex(int c) { return Integer.toHexString(c); }
}
