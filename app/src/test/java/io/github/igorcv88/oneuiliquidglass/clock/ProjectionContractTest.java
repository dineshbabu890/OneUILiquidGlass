package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round 14, P0-A: texture, surface and glyph transform must describe the same place. With CLAMP
 * sampling, a glyph projected outside the texture shows the texture's edge colour over its whole
 * body (one small region of the photo spread over the clock); a collapsed transform shows one texel.
 * Synthetic texture with identifiable regions: each quadrant has its own colour.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ProjectionContractTest {
    static final int DW = 1440, DH = 3120, TW = 720, TH = 1560;

    static Matrix at(float x, float y, float scale) {
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate(x, y);
        return m;
    }

    @Test public void aGlyphOnTheTextureIsAdmitted() {
        RectF glyph = new RectF(0, 0, 200, 400);
        GlyphGlass.Projection p = GlyphGlass.project(at(300, 600, 1f), glyph, 0, 0, DW, DH, TW, TH);
        assertTrue(p.describe(), p.ok());
        assertEquals(0f, p.outside(), 1e-4f);
        // Texture is half the surface: the sampled box is half the display box.
        assertEquals(150f, p.texture().left, .5f);
        assertEquals(300f, p.texture().top, .5f);
        assertEquals(100f, p.texture().width(), .5f);
    }

    @Test public void stalePlacementOutsideTheTextureIsRefused() {
        RectF glyph = new RectF(0, 0, 200, 400);
        // A window/root offset applied twice pushes the glyph below the photo: the shader would clamp
        // to the bottom row (the mountains' colour over every digit).
        // Box 3100..3500 on a 3120 display: texture rows 1550..1750 of 1560, 95% clamped.
        GlyphGlass.Projection p = GlyphGlass.project(at(300, 3100, 1f), glyph, 0, 0, DW, DH, TW, TH);
        assertFalse(p.describe(), p.ok());
        assertEquals("outside", p.verdict());
        assertEquals(.95f, p.outside(), .01f);
        // Wrong surface origin (stale offsets) of a full display: the same.
        assertFalse(GlyphGlass.project(at(300, 600, 1f), glyph, -1440, 0, DW, DH, TW, TH).ok());
    }

    @Test public void collapsedTransformIsRefused() {
        RectF glyph = new RectF(0, 0, 200, 400);
        // An animation frame recorded at scale ~0: every sample would read one texel.
        GlyphGlass.Projection p = GlyphGlass.project(at(500, 900, .001f), glyph, 0, 0, DW, DH, TW, TH);
        assertEquals("degenerate", p.verdict());
        assertFalse(GlyphGlass.project(at(500, 900, 1f), glyph, 0, 0, 0, 0, TW, TH).ok());
    }

    @Test public void doubleScaleIsVisibleInTheSampledBox() {
        RectF glyph = new RectF(0, 0, 200, 400);
        GlyphGlass.Projection once = GlyphGlass.project(at(300, 600, 1f), glyph, 0, 0, DW, DH, TW, TH);
        GlyphGlass.Projection twice = GlyphGlass.project(at(300, 600, 2f), glyph, 0, 0, DW, DH, TW, TH);
        assertEquals(2f * once.texture().width(), twice.texture().width(), .5f);
    }

    /**
     * Rendered through the shader: a glyph placed on the top-left quadrant samples the top-left
     * colour; placed on the bottom-right, the bottom-right colour. Not the edge, not one texel.
     */
    @Test public void eachSlotSamplesTheRegionUnderIt() {
        Bitmap texture = Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888);
        int[] quad = {Color.rgb(220, 40, 40), Color.rgb(40, 220, 40), Color.rgb(40, 40, 220), Color.rgb(220, 220, 40)};
        int[] px = new int[TW * TH];
        for (int y = 0; y < TH; y++)
            for (int x = 0; x < TW; x++) px[y * TW + x] = quad[(x < TW / 2 ? 0 : 1) + (y < TH / 2 ? 0 : 2)];
        texture.setPixels(px, 0, TW, 0, 0, TW, TH);
        Path square = new Path();
        square.addRect(0, 0, 120, 120, Path.Direction.CW);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(square);
        float[][] places = {{200, 300}, {1100, 300}, {200, 2600}, {1100, 2600}};
        for (int i = 0; i < places.length; i++) {
            RuntimeShader shader = GlyphGlass.create(GlyphGlass.CLOCK, geometry, texture, DW, DH, 0f, 0f);
            Matrix m = at(places[i][0], places[i][1], 1f);
            assertTrue(GlyphGlass.project(m, new RectF(0, 0, 120, 120), 0, 0, DW, DH, TW, TH).ok());
            assertTrue(GlyphGlass.position(shader, m, 0, 0, new float[9]));
            Bitmap out = HardwareRender.render(160, 160, c -> {
                Paint p = new Paint();
                p.setShader(shader);
                c.drawPath(square, p);
            });
            int centre = out.getPixel(60, 60);
            assertEquals("slot " + i + " red", Color.red(quad[i]), Color.red(centre), 6);
            assertEquals("slot " + i + " green", Color.green(quad[i]), Color.green(centre), 6);
            assertEquals("slot " + i + " blue", Color.blue(quad[i]), Color.blue(centre), 6);
        }
    }
}
