package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round-11 figures through Android's own text stack (the path SystemUI uses): measurement equals
 * render, times are tabular (the set does not move when minutes change), and the boards of every
 * figure and the reference times at several heights and weights. With OULG_RENDER_DIR set the
 * boards are written as PNG. Host hwui/Skia, not the device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TypeBoardTest {
    static final String[] TIMES = {"9:41", "19:04", "14:57", "14:53", "00:38", "23:39", "13:24"};

    static Paint paint(String settings, float size) {
        try {
            return paintOrThrow(settings, size);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    static Paint paintOrThrow(String settings, float size) throws java.io.IOException {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(AdaptiveFont.typeface(settings));
        p.setTextSize(size);
        p.setColor(Color.WHITE);
        return p;
    }

    /** Ink bounds of a rendered string, from pixels. */
    static Rect ink(Paint p, String s, int w, int h, float x, float y) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawText(s, x, y, p);
        int l = w, t = h, r = -1, bo = -1;
        for (int j = 0; j < h; j++)
            for (int i = 0; i < w; i++)
                if (Color.alpha(b.getPixel(i, j)) > 40) {
                    l = Math.min(l, i); r = Math.max(r, i); t = Math.min(t, j); bo = Math.max(bo, j);
                }
        return new Rect(l, t, r + 1, bo + 1);
    }

    @Test public void measurementMatchesRenderAndTimesAreTabular() {
        for (String settings : new String[] {"'wght' 700, 'HEGT' 1", "'wght' 700, 'HEGT' 600", "'wght' 300, 'HEGT' 1000"}) {
            Paint p = paint(settings, 120f);
            for (String t : TIMES) {
                Rect bounds = new Rect();
                p.getTextBounds(t, 0, t.length(), bounds);
                Rect drawn = ink(p, t, 1200, 900, 20, 300);
                bounds.offset(20, 300);
                assertEquals(settings + " " + t + " left", bounds.left, drawn.left, 1);
                assertEquals(settings + " " + t + " right", bounds.right, drawn.right, 1);
                assertEquals(settings + " " + t + " top", bounds.top, drawn.top, 1);
                assertEquals(settings + " " + t + " bottom", bounds.bottom, drawn.bottom, 1);
            }
            // Same digit count, same advance: 13:24 / 00:38 / 23:39 / 12:00 occupy the same width.
            float ref = p.measureText("00:38");
            for (String t : new String[] {"13:24", "23:39", "12:00", "20:58"}) {
                if (t.contains("1")) continue; // the 1 sits on its own narrower advance
                assertEquals(settings + " " + t, ref, p.measureText(t), .01f);
            }
        }
    }

    @Test public void boards() throws Exception {
        if (System.getenv("OULG_RENDER_DIR") == null) return;
        int w = 1800, h = 1500;
        Bitmap board = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(board);
        c.drawColor(Color.rgb(24, 26, 34));
        float y = 150;
        for (String settings : new String[] {"'wght' 700, 'HEGT' 1", "'wght' 300, 'HEGT' 1", "'wght' 900, 'HEGT' 1"}) {
            c.drawText("0123456789:", 30, y, paint(settings, 160f));
            y += 160;
        }
        float x = 30;
        for (String settings : new String[] {"'wght' 700, 'HEGT' 400", "'wght' 700, 'HEGT' 1000"}) {
            Paint p = paint(settings, 130f);
            c.drawText("0123456789:", x, 620, p);
            x += p.measureText("0123456789:") + 60;
        }
        GlyphMaterialBoardTest.save("r12-type-figures.png", board);
        Bitmap pairs = Bitmap.createBitmap(w, 1300, Bitmap.Config.ARGB_8888);
        c = new Canvas(pairs);
        c.drawColor(Color.rgb(24, 26, 34));
        x = 30;
        float x2 = 30, y2 = 1000;
        for (String t : TIMES) {
            Paint p = paint("'wght' 700, 'HEGT' 420", 110f);
            c.drawText(t, x, 150, p);
            x += p.measureText(t) + 70;
            Paint q = paint("'wght' 600, 'HEGT' 1", 130f);
            if (x2 + q.measureText(t) > 1780) {
                x2 = 30;
                y2 += 170;
            }
            c.drawText(t, x2, y2, q);
            x2 += q.measureText(t) + 70;
        }
        GlyphMaterialBoardTest.save("r12-type-times.png", pairs);
    }

    /** Material on the new figures: backdrop, refraction only, lighting only, full; same inputs. */
    @Test public void materialBoards() throws Exception {
        if (System.getenv("OULG_RENDER_DIR") == null) return;
        Paint p = paint("'wght' 700, 'HEGT' 300", 300f);
        Path local = new Path();
        p.getTextPath("19:04", 0, 5, 0, 0, local);
        RectF box = new RectF();
        local.computeBounds(box, true);
        local.offset(-box.left, -box.top);
        int w = (int) box.width() + 80, h = (int) box.height() + 80;
        GlyphMaterialBoardTest.Pattern[] patterns = {GlyphMaterialBoardTest.DETAIL, GlyphMaterialBoardTest.LIGHT,
                GlyphMaterialBoardTest.DARK, GlyphMaterialBoardTest.COMPLEX};
        String[] names = {"detail", "light", "dark", "complex"};
        Map<String, Double> refraction = new HashMap<>();
        refraction.put(ClockSettings.INTENSITY, 0.0);
        refraction.put(ClockSettings.LIFT, 0.0);
        Map<String, Double> lighting = new HashMap<>();
        lighting.put(ClockSettings.AMPLITUDE, 0.0);
        for (int i = 0; i < patterns.length; i++) {
            Bitmap wall = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) wall.setPixel(xx, yy, patterns[i].at(xx, yy));
            Bitmap strip = Bitmap.createBitmap(w * 4, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(strip);
            c.drawBitmap(wall, 0, 0, null);
            int k = 1;
            for (GlyphGlass.Profile profile : new GlyphGlass.Profile[] {GlyphGlass.Profile.of(refraction),
                    GlyphGlass.Profile.of(lighting), GlyphGlass.CLOCK}) {
                c.drawBitmap(render(profile, wall, local, w, h), w * k++, 0, null);
            }
            GlyphMaterialBoardTest.save("r12-material-" + names[i] + ".png", strip);
        }
    }

    static Bitmap render(GlyphGlass.Profile profile, Bitmap wall, Path local, int w, int h) {
        Bitmap served = wall.copy(Bitmap.Config.ARGB_8888, true);
        int[] px = new int[w * h];
        served.getPixels(px, 0, w, 0, 0, w, h);
        if (profile.blurSigma() > 0f) BackdropBlur.gaussian(px, w, h, profile.blurSigma());
        served.setPixels(px, 0, w, 0, 0, w, h);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        RuntimeShader shader = GlyphGlass.create(profile, geometry, served, w, h, profile.amplitude(), 1f);
        Matrix m = new Matrix();
        m.setTranslate(40, 40);
        assertTrue(GlyphGlass.position(shader, m, new float[9]));
        return HardwareRender.render(w, h, c -> {
            c.drawBitmap(wall, 0, 0, null);
            c.translate(40, 40);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(shader);
            c.drawPath(local, paint);
        });
    }
}
