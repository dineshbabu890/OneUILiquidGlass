package io.github.igorcv88.oneuiliquidglass.glass;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import java.util.Random;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** With real bitmaps: rows converted apart are the rows of a whole getPixels, in sRGB and in P3. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GridReducerBitmapTest {
    private static final int W = 180, H = 390;

    @Test public void aChangedStripGivesTheWholeImagesGrid() {
        for (ColorSpace.Named space : new ColorSpace.Named[] {ColorSpace.Named.SRGB, ColorSpace.Named.DISPLAY_P3}) {
            Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888, false, ColorSpace.get(space));
            Random r = new Random(3);
            int[] px = new int[W * H];
            for (int i = 0; i < px.length; i++) px[i] = 0xff000000 | r.nextInt(1 << 24);
            b.setPixels(px, 0, W, 0, 0, W, H);
            GridReducer reducer = new GridReducer();
            same(b, reducer);
            same(b, reducer);
            for (int y : new int[] {0, 77, 200, H - 1}) {
                b.setPixel(r.nextInt(W), y, 0xff000000 | r.nextInt(1 << 24));
                b.setPixel(r.nextInt(W), Math.min(H - 1, y + 9), 0xff000000 | r.nextInt(1 << 24));
                same(b, reducer);
            }
        }
    }

    /** Whole and in strips, the conversion itself is the same. */
    @Test public void conversionDoesNotDependOnTheStrip() {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888, false, ColorSpace.get(ColorSpace.Named.DISPLAY_P3));
        Random r = new Random(4);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) b.setPixel(x, y, 0xff000000 | r.nextInt(1 << 24));
        int[] whole = new int[W * H], strips = new int[W * H];
        b.getPixels(whole, 0, W, 0, 0, W, H);
        for (int y = 0; y < H; y += 13) GridReducer.of(b).colours(strips, y, Math.min(13, H - y));
        assertArrayEquals(whole, strips);
    }

    private static void same(Bitmap b, GridReducer reducer) {
        ToneGrid whole = ToneGrid.reduce((y, row) -> b.getPixels(row, 0, W, 0, y, W, 1), W, H, 1, 32, 0, 0, .125f, 40f, 1, 9);
        ToneGrid kept = reducer.reduce(GridReducer.of(b), W, H, 32, 0, 0, .125f, 40f, 1, 9);
        assertArrayEquals(whole.mean, kept.mean, 0f);
        assertArrayEquals(whole.p90, kept.p90, 0f);
        assertArrayEquals(whole.rgb, kept.rgb, 0f);
        assertArrayEquals(whole.cells.luma, kept.cells.luma, 0f);
        assertArrayEquals(whole.cells.rgb, kept.cells.rgb, 0f);
        assertArrayEquals(whole.cells.hist, kept.cells.hist);
    }
}
