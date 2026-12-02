package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round-12 controlled comparison (host hwui/Skia, not the device GPU): same figures, same
 * backdrops, the shipped shader; one row per profile, one column per backdrop. Written only with
 * OULG_RENDER_DIR. Solid typography is compared separately (TypeBoardTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MaterialBoardR12Test {
    /** Soft bokeh-like photograph stand-in (large blurred blobs, warm/cool), like the round-11 wallpaper. */
    static final GlyphMaterialBoardTest.Pattern BOKEH = (x, y) -> {
        double v = 0;
        int[][] blobs = {{80, 60, 90}, {300, 40, 70}, {520, 120, 110}, {200, 260, 120}, {460, 330, 80}};
        int[][] colors = {{240, 160, 90}, {90, 150, 230}, {250, 230, 200}, {200, 90, 60}, {120, 200, 160}};
        double r = 40, g = 38, b = 42;
        for (int i = 0; i < blobs.length; i++) {
            double d = Math.hypot(x - blobs[i][0], y - blobs[i][1]) / blobs[i][2];
            double w = Math.exp(-d * d);
            r += colors[i][0] * w * .8; g += colors[i][1] * w * .8; b += colors[i][2] * w * .8;
        }
        return Color.rgb(GlyphMaterialBoardTest.clamp((int) r), GlyphMaterialBoardTest.clamp((int) g),
                GlyphMaterialBoardTest.clamp((int) b));
    };

    static Map<String, Map<String, Double>> candidates() {
        Map<String, Map<String, Double>> c = new LinkedHashMap<>();
        Map<String, Double> r11 = new LinkedHashMap<>();
        r11.put(ClockSettings.SHEEN, 0.0);
        r11.put(ClockSettings.LIFT, .06);
        r11.put(ClockSettings.SATURATION, 1.04);
        r11.put(ClockSettings.BLUR_SIGMA, 2.2);
        r11.put(ClockSettings.RIM_KEY, .30);
        r11.put(ClockSettings.RIM_BACK, .16);
        r11.put(ClockSettings.FRESNEL, .045);
        r11.put(ClockSettings.AMPLITUDE, 5.0);
        r11.put(ClockSettings.BEVEL_RATIO, .48);
        r11.put(ClockSettings.SHADE, .03);
        c.put("r11", r11);
        Map<String, Double> b = new LinkedHashMap<>();
        b.put(ClockSettings.SHEEN, .10);
        b.put(ClockSettings.LIFT, .12);
        b.put(ClockSettings.SATURATION, 1.14);
        b.put(ClockSettings.BLUR_SIGMA, 3.5);
        b.put(ClockSettings.RIM_KEY, .45);
        b.put(ClockSettings.RIM_BACK, .22);
        b.put(ClockSettings.FRESNEL, .07);
        b.put(ClockSettings.AMPLITUDE, 6.0);
        b.put(ClockSettings.BEVEL_RATIO, .55);
        b.put(ClockSettings.SHADE, .04);
        c.put("b", b);
        Map<String, Double> cc = new LinkedHashMap<>(b);
        cc.put(ClockSettings.SHEEN, .16);
        cc.put(ClockSettings.LIFT, .18);
        cc.put(ClockSettings.SATURATION, 1.2);
        cc.put(ClockSettings.BLUR_SIGMA, 5.0);
        cc.put(ClockSettings.RIM_KEY, .55);
        cc.put(ClockSettings.RIM_BACK, .28);
        cc.put(ClockSettings.FRESNEL, .09);
        cc.put(ClockSettings.AMPLITUDE, 7.0);
        cc.put(ClockSettings.BEVEL_RATIO, .60);
        cc.put(ClockSettings.SHADE, .05);
        c.put("c", cc);
        Map<String, Double> d = new LinkedHashMap<>(cc);
        d.put(ClockSettings.SHEEN, .22);
        d.put(ClockSettings.LIFT, .22);
        d.put(ClockSettings.SATURATION, 1.25);
        d.put(ClockSettings.RIM_KEY, .65);
        d.put(ClockSettings.RIM_BACK, .32);
        d.put(ClockSettings.FRESNEL, .10);
        d.put(ClockSettings.AMPLITUDE, 8.0);
        d.put(ClockSettings.BEVEL_RATIO, .62);
        d.put(ClockSettings.INNER, .32);
        d.put(ClockSettings.ADAPT, .40);
        c.put("d", d);
        return c;
    }

    @Test public void comparison() throws Exception {
        if (System.getenv("OULG_RENDER_DIR") == null) return;
        Paint p = TypeBoardTest.paint("'wght' 900, 'HEGT' 300", 260f);
        Path local = new Path();
        p.getTextPath("14:57", 0, 5, 0, 0, local);
        RectF box = new RectF();
        local.computeBounds(box, true);
        local.offset(-box.left, -box.top);
        int w = (int) box.width() + 80, h = (int) box.height() + 80;
        GlyphMaterialBoardTest.Pattern[] patterns = {BOKEH, GlyphMaterialBoardTest.DETAIL, GlyphMaterialBoardTest.LIGHT,
                GlyphMaterialBoardTest.DARK};
        Map<String, Map<String, Double>> profiles = candidates();
        Bitmap board = Bitmap.createBitmap(w * patterns.length, h * profiles.size(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(board);
        int row = 0;
        for (Map<String, Double> values : profiles.values()) {
            for (int i = 0; i < patterns.length; i++) {
                Bitmap wall = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) wall.setPixel(xx, yy, patterns[i].at(xx, yy));
                c.drawBitmap(TypeBoardTest.render(GlyphGlass.Profile.of(values), wall, local, w, h), w * i, h * row, null);
            }
            row++;
        }
        GlyphMaterialBoardTest.save("r12-material-profiles.png", board);
    }
}
