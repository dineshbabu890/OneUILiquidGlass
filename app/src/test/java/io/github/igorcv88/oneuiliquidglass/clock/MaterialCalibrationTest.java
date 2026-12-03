package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import io.github.igorcv88.oneuiliquidglass.config.ClockSettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Effective refraction of the shipped material on the shipped figures, measured through the shader
 * (host hwui/Skia, not the device GPU): the backdrop encodes its own coordinates, transmission terms
 * are neutral, so every output pixel says where it sampled. The displacement the eye sees is
 * min(amplitude, FOLD_LIMIT x bevel): with the round-11 condensed figures a 0.30 bevel ratio left
 * the fold guard binding (about 60% of the set amplitude at clock sizes); the default is chosen so
 * the set amplitude is what appears.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MaterialCalibrationTest {
    static final int W = 600, H = 700;

    static Bitmap coordinates() {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++)
                px[y * W + x] = Color.rgb(x & 255, (x >> 8) * 64 + (y >> 8) * 8, y & 255);
        b.setPixels(px, 0, W, 0, 0, W, H);
        return b;
    }

    static float[] decode(int c) {
        int g = Color.green(c);
        return new float[] {Color.red(c) + 256 * Math.round(g / 64f) * 1f, Color.blue(c) + 256 * ((g % 64) / 8)};
    }

    /** Neutral transmission: only the displacement remains. */
    static GlyphGlass.Profile neutral(double amplitude, Double bevelRatio) {
        Map<String, Double> v = new HashMap<>();
        v.put(ClockSettings.AMPLITUDE, amplitude);
        v.put(ClockSettings.DISPERSION, 0.0);
        v.put(ClockSettings.BLUR_SIGMA, 0.0);
        v.put(ClockSettings.LIFT, 0.0);
        v.put(ClockSettings.SATURATION, 1.0);
        v.put(ClockSettings.SHADE, 0.0);
        v.put(ClockSettings.INTENSITY, 0.0);
        if (bevelRatio != null) v.put(ClockSettings.BEVEL_RATIO, bevelRatio);
        return GlyphGlass.Profile.of(v);
    }

    /** {p50 half-stroke px, p99 measured displacement px} for one figure at one text size. */
    static float[] measure(GlyphGlass.Profile profile, String text, float size) {
        return measure(profile, text, size, GlyphMaterialBoardTest.font());
    }

    static float[] measure(GlyphGlass.Profile profile, String text, float size, android.graphics.Typeface face) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(face);
        paint.setTextSize(size);
        Path local = new Path();
        paint.getTextPath(text, 0, text.length(), 0, 0, local);
        RectF box = new RectF();
        local.computeBounds(box, true);
        local.offset(-box.left, -box.top);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        Bitmap backdrop = coordinates();
        RuntimeShader shader = GlyphGlass.create(profile, geometry, backdrop, W, H, profile.amplitude(), 0f);
        float ox = 40, oy = 30;
        Matrix toScreen = new Matrix();
        toScreen.setTranslate(ox, oy);
        assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
        Bitmap shown = HardwareRender.render(W, H, c -> {
            c.translate(ox, oy);
            Paint p = new Paint();
            p.setShader(shader);
            c.drawPath(local, p);
        });
        // Interior only: pixels whose 3x3 neighbourhood is fully inside the glyph.
        Bitmap mask = HardwareRender.render(W, H, c -> {
            c.translate(ox, oy);
            Paint p = new Paint();
            p.setColor(Color.WHITE);
            c.drawPath(local, p);
        });
        List<Float> shifts = new ArrayList<>();
        List<Float> widths = new ArrayList<>();
        for (int y = 1; y < H - 1; y++) {
            int run = 0;
            for (int x = 1; x < W - 1; x++) {
                boolean in = Color.alpha(mask.getPixel(x, y)) == 255;
                if (in) run++;
                else if (run > 0) {
                    widths.add(run / 2f);
                    run = 0;
                }
                if (!in || Color.alpha(mask.getPixel(x - 1, y)) < 255 || Color.alpha(mask.getPixel(x + 1, y)) < 255
                        || Color.alpha(mask.getPixel(x, y - 1)) < 255 || Color.alpha(mask.getPixel(x, y + 1)) < 255) continue;
                float[] at = decode(shown.getPixel(x, y));
                float dx = at[0] - x, dy = at[1] - y;
                float d = (float) Math.hypot(dx, dy);
                if (d < 40f) shifts.add(d);
            }
        }
        shifts.sort(null);
        widths.sort(null);
        float p99 = shifts.get(Math.min(shifts.size() - 1, (int) (shifts.size() * .99)));
        float half = widths.get(widths.size() / 2);
        return new float[] {half, p99};
    }

    @Test public void theSetAmplitudeIsWhatAppearsOnTheClockFigures() {
        GlyphGlass.Profile shipped = neutral(ClockSettings.param(ClockSettings.AMPLITUDE).def(), null);
        StringBuilder report = new StringBuilder("size half bevel limit measured\n");
        for (float size : new float[] {300f, 500f}) {
            float[] m = measure(shipped, "0", size);
            float bevel = GlyphGlass.effectiveBevel(m[0], shipped.bevelRatio(), shipped.bevelMin(), shipped.bevelMax(),
                    shipped.amplitude());
            float limit = GlyphGlass.amplitude(shipped.amplitude(), bevel);
            report.append(size).append(' ').append(m[0]).append(' ').append(bevel).append(' ').append(limit)
                    .append(' ').append(m[1]).append('\n');
            // The measurement keeps pixels whose 3x3 neighbourhood is inside the glyph, so its
            // outermost samples sit ~1.5 px deep. Round 15d/16: the lens profile falls quadratically
            // from the edge and the bevel is narrow, so the model is taken at that depth (the peak
            // itself is on the edge pixel, which the measurement excludes).
            float atMeasuredDepth = GlyphGlass.shift(1.5f, bevel, shipped.amplitude());
            assertTrue("measured " + m[1] + " vs model " + atMeasuredDepth + " (peak " + limit + ")\n" + report,
                    m[1] > atMeasuredDepth * .75f && m[1] < limit + 1.2f);
            if (size >= 500f) {
                assertTrue("fold guard keeps >= 80% of the set amplitude at clock size\n" + report,
                        limit >= shipped.amplitude() * .8f);
            }
        }
        // Round-10 default (0.30) on the same figure: the guard cut the set amplitude.
        float[] old = measure(neutral(5.0, .30), "0", 500f);
        float oldBevel = Math.max(1.2f, Math.min(12f, old[0] * .30f));
        assertTrue("0.30 binds: " + GlyphGlass.amplitude(5f, oldBevel), GlyphGlass.amplitude(5f, oldBevel) < 4.2f);
        System.out.println(report);
    }

    /**
     * The basic Refraction control at 0 / 100 / 200 %: what the screen shows, measured, for the
     * default (700) and bold (900) weights. Monotone, zero at 0 %, and the fold cap reported.
     */
    @Test public void basicRefractionControlMovesTheImage() throws Exception {
        StringBuilder report = new StringBuilder("weight pct amplitude measured\n");
        for (int weight : new int[] {700, 900}) {
            android.graphics.Typeface face = AdaptiveFont.typeface("'wght' " + weight + ", 'HEGT' 300");
            float previous = -1;
            for (int pct : new int[] {0, 100, 200}) {
                double amp = Double.parseDouble(ClockSettings.fromPercent(ClockSettings.AMPLITUDE, pct));
                float[] m = measure(neutral(amp, null), "0", 500f, face);
                report.append(weight).append(' ').append(pct).append(' ').append(amp).append(' ').append(m[1]).append('\n');
                if (pct == 0) assertTrue(report.toString(), m[1] < .8f);
                else assertTrue("monotone\n" + report, m[1] > previous + .5f);
                previous = m[1];
            }
        }
        System.out.println(report);
    }

    /** Zero amplitude: transmission is the backdrop itself (no displacement anywhere). */
    @Test public void zeroAmplitudeTransmitsInPlace() {
        float[] m = measure(neutral(0.0, null), "8", 400f);
        assertTrue("p99 " + m[1], m[1] < .8f);
    }
}
