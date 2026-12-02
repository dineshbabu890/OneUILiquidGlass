package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Typeface;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Isolated material renders (host Skia through hwui) and the rim continuity measure. With
 * OULG_RENDER_DIR set, the boards are written as PNG for the before/after comparison.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GlyphMaterialBoardTest {
    private static final int W = 640, H = 420;

    interface Pattern { int at(int x, int y); }

    static Bitmap wallpaper(Pattern p) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) px[y * W + x] = p.at(x, y);
        b.setPixels(px, 0, W, 0, 0, W, H);
        return b;
    }

    static final Pattern UNIFORM = (x, y) -> Color.rgb(118, 122, 128);
    static final Pattern DETAIL = (x, y) -> ((x / 6 + y / 6) % 2 == 0) ? Color.rgb(235, 235, 235)
            : ((x / 18) % 2 == 0 ? Color.rgb(20, 60, 160) : Color.rgb(200, 50, 30));
    static final Pattern LIGHT = (x, y) -> Color.rgb(226 - y / 20, 230 - y / 24, 236);
    static final Pattern DARK = (x, y) -> Color.rgb(14 + x / 40, 18, 34 + y / 30);
    static final Pattern COMPLEX = (x, y) -> {
        double v = Math.sin(x * .045) * Math.cos(y * .031) + .5 * Math.sin((x + y) * .11);
        int r = (int) (128 + 90 * Math.sin(v * 2.1)), g = (int) (128 + 80 * Math.sin(v * 1.3 + 1)),
                b = (int) (128 + 100 * Math.cos(v * 1.7));
        return Color.rgb(clamp(r), clamp(g), clamp(b));
    };

    static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

    static Typeface font() {
        File file = new File("src/main/resources/oulg/clock/oulg_adaptive_clock.ttf");
        return file.exists() ? new Typeface.Builder(file).build() : Typeface.DEFAULT_BOLD;
    }

    static Path digits(String text, float size) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(font());
        paint.setTextSize(size);
        Path path = new Path();
        paint.getTextPath(text, 0, text.length(), 0, 0, path);
        RectF box = new RectF();
        path.computeBounds(box, true);
        path.offset(-box.left, -box.top);
        return path;
    }

    /** Draw {@code local} as glass with its local origin at (ox, oy) scaled by s. */
    static Bitmap glass(Bitmap wallpaper, Path local, float ox, float oy, float s, float gain, float lit) {
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        RuntimeShader shader = GlyphGlass.create(geometry, wallpaper, W, H, gain, lit);
        Matrix toScreen = new Matrix();
        toScreen.setScale(s, s);
        toScreen.postTranslate(ox, oy);
        assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
        return HardwareRender.render(W, H, c -> {
            c.drawBitmap(wallpaper, 0, 0, null);
            c.translate(ox, oy);
            c.scale(s, s);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            c.drawPath(local, p);
        });
    }

    static void save(String name, Bitmap bitmap) throws Exception {
        String dir = System.getenv("OULG_RENDER_DIR");
        if (dir == null) return;
        new File(dir).mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    /** 2x nearest-neighbour crop, so rim facets are visible in the board. */
    static Bitmap zoom(Bitmap source, int x, int y, int w, int h) {
        Bitmap crop = Bitmap.createBitmap(source, x, y, w, h);
        return Bitmap.createScaledBitmap(crop, w * 2, h * 2, false);
    }

    /** Wallpaper as the producer serves it: blurred with the profile's sigma (surface pixels). */
    static Bitmap served(Pattern p, float sigma) {
        Bitmap b = wallpaper(p);
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        if (sigma > 0f) BackdropBlur.gaussian(px, W, H, sigma);
        b.setPixels(px, 0, W, 0, 0, W, H);
        return b;
    }

    static Bitmap glass(GlyphGlass.Profile profile, Pattern p, Path local, float ox, float oy) {
        Bitmap backdrop = served(p, profile.blurSigma());
        Bitmap shown = wallpaper(p);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        RuntimeShader shader = GlyphGlass.create(profile, geometry, backdrop, W, H, profile.amplitude(), 1f);
        Matrix toScreen = new Matrix();
        toScreen.setTranslate(ox, oy);
        assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
        return HardwareRender.render(W, H, c -> {
            c.drawBitmap(shown, 0, 0, null);
            c.translate(ox, oy);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(shader);
            c.drawPath(local, paint);
        });
    }

    /** Variant boards: A (flatter), B (shipped CLOCK), C (stronger), same inputs. */
    @Test public void profileVariants() throws Exception {
        Path digits = digits("19:04", 260);
        Pattern swirl = (x, y) -> {
            double v = Math.sin(x * .02 + Math.sin(y * .013) * 2.2) + .6 * Math.cos(y * .017 - x * .006);
            int r = (int) (110 + 100 * Math.sin(v * 1.6 + 2.2)), g = (int) (90 + 70 * Math.sin(v * 1.1 + .4)),
                    b = (int) (170 + 80 * Math.cos(v * 1.3));
            return Color.rgb(clamp(r), clamp(g), clamp(b));
        };
        for (GlyphGlass.Profile profile : new GlyphGlass.Profile[] {GlyphGlass.VARIANT_A, GlyphGlass.CLOCK,
                GlyphGlass.VARIANT_C}) {
            save("variant-" + profile.name() + "-swirl.png", glass(profile, swirl, digits, 40, 70));
            save("variant-" + profile.name() + "-light.png", glass(profile, LIGHT, digits, 40, 70));
            save("variant-" + profile.name() + "-dark.png", glass(profile, DARK, digits, 40, 70));
            save("variant-" + profile.name() + "-detail.png", glass(profile, DETAIL, digits, 40, 70));
        }
    }

    @Test public void boards() throws Exception {
        Path eight = digits("08", 330);
        Bitmap lighting = glass(wallpaper(UNIFORM), eight, 60, 40, 1f, 0f, 1f);
        save("lighting-uniform.png", lighting);
        save("lighting-uniform-zoom.png", zoom(lighting, 60, 30, 260, 200));
        save("refraction-detail.png", glass(wallpaper(DETAIL), eight, 60, 40, 1f, GlyphGlass.REFRACTION_GAIN, 0f));
        save("full-light.png", glass(wallpaper(LIGHT), eight, 60, 40, 1f, GlyphGlass.REFRACTION_GAIN, 1f));
        save("full-dark.png", glass(wallpaper(DARK), eight, 60, 40, 1f, GlyphGlass.REFRACTION_GAIN, 1f));
        save("full-complex.png", glass(wallpaper(COMPLEX), eight, 60, 40, 1f, GlyphGlass.REFRACTION_GAIN, 1f));
        // Translation (sub-pixel and whole) and expansion: the contour must not shimmer.
        Path one = digits("2", 250);
        Bitmap board = Bitmap.createBitmap(W * 2, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(board);
        float[][] steps = {{40, 60, 1f}, {40.5f, 60.5f, 1f}, {47.3f, 63.8f, 1f}, {40, 60, 1.15f}};
        for (int i = 0; i < steps.length; i++) {
            Bitmap frame = glass(wallpaper(COMPLEX), one, steps[i][0], steps[i][1], steps[i][2],
                    GlyphGlass.REFRACTION_GAIN, 1f);
            c.drawBitmap(Bitmap.createBitmap(frame, 0, 0, 320, H), i * 320, 0, null);
        }
        save("motion-translate-expand.png", board);
    }

    /**
     * Rim continuity on an analytic ring over a uniform backdrop, lighting only: the luminance along
     * a circle just inside the outer contour must vary smoothly with the angle (no facets).
     */
    @Test public void rimLuminanceIsContinuousAlongTheContour() {
        // Optics are in display pixels: supersample 4x by drawing at 4x with every display-pixel
        // parameter scaled 4x (the same material at 4x density), so the thin rim is resolved.
        float zoom = 4f, outer = 50, inner = 20, cx = 320, cy = 210;
        Path ring = new Path();
        ring.setFillType(Path.FillType.EVEN_ODD);
        ring.addCircle(outer, outer, outer, Path.Direction.CW);
        ring.addCircle(outer, outer, inner, Path.Direction.CW);
        java.util.Map<String, Double> dense = new java.util.HashMap<>();
        dense.put("clock.rim.width", 1.6 * zoom);
        dense.put("clock.bevel.min", 1.2 * zoom);
        dense.put("clock.bevel.max", 12.0 * zoom);
        // The field's continuity, without the bevel relief: the relief's own directional swing is
        // largest at the edge since round 15d and is not a facet.
        dense.put("clock.body.shade", 0.0);
        GlyphGlass.Profile profile = GlyphGlass.Profile.of(dense);
        Bitmap backdrop = wallpaper(UNIFORM);
        RuntimeShader shader = GlyphGlass.create(profile, GlyphGlass.rasterize(ring), backdrop, W, H, 0f, 1f);
        Matrix toScreen = new Matrix();
        toScreen.setScale(zoom, zoom);
        toScreen.postTranslate(cx - outer * zoom, cy - outer * zoom);
        assertTrue(GlyphGlass.position(shader, toScreen, new float[9]));
        Bitmap out = HardwareRender.render(W, H, c -> {
            c.drawBitmap(backdrop, 0, 0, null);
            c.translate(cx - outer * zoom, cy - outer * zoom);
            c.scale(zoom, zoom);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            c.drawPath(ring, p);
        });
        try { save("ring-lighting.png", zoom(out, 100, 0, 220, 160)); } catch (Exception ignored) { }
        int samples = 720;
        double[] l = new double[samples];
        double r = outer * zoom;
        for (int i = 0; i < samples; i++) {
            double a = 2 * Math.PI * i / samples;
            // Rim energy at this angle: luminance integrated across the rim (0.5..4 local px inside).
            double energy = 0;
            for (double d = .5 * zoom; d <= 4 * zoom; d += .5) {
                energy += .5 / zoom * luma(out, cx + (r - d) * Math.cos(a), cy + (r - d) * Math.sin(a));
            }
            l[i] = energy;
        }
        double rough = 0, min = 1e9, max = -1e9;
        for (int i = 0; i < samples; i++) {
            rough += Math.abs(l[(i + 1) % samples] - 2 * l[i] + l[(i + samples - 1) % samples]);
            min = Math.min(min, l[i]);
            max = Math.max(max, l[i]);
        }
        rough /= samples;
        double range = max - min;
        double mean = 0;
        for (double v : l) mean += v / samples;
        System.out.printf("rim continuity: mean |2nd diff| %.3f level-px over a %.1f level-px rim swing (mean %.1f)%n",
                rough, range, mean);
        // Round 15: the anti-aliased distance transform left an octagonal (45-degree) modulation of
        // ~7% (roughness 1.19); with the exact vector distance near the contour (VectorDistance) it
        // measured 2.8% with the relief (one smooth period) and roughness 0.78; measured here with
        // the relief off. Absolute bounds.
        // Facets are what remains after the smooth directional term (first harmonic of the angle):
        // the transform's octagonal facets were an 8th harmonic of ~3.5% amplitude.
        double a1 = 0, b1 = 0;
        for (int i = 0; i < samples; i++) {
            double a = 2 * Math.PI * i / samples;
            a1 += 2.0 / samples * (l[i] - mean) * Math.cos(a);
            b1 += 2.0 / samples * (l[i] - mean) * Math.sin(a);
        }
        double residual = 0;
        for (int i = 0; i < samples; i++) {
            double a = 2 * Math.PI * i / samples;
            residual = Math.max(residual, Math.abs(l[i] - mean - a1 * Math.cos(a) - b1 * Math.sin(a)));
        }
        System.out.printf("rim facets: residual %.2f%% of the mean after a %.2f%% directional term%n",
                100 * residual / mean, 100 * Math.hypot(a1, b1) / mean);
        assertTrue("rim is lit: " + mean, mean > 100);
        assertTrue("rim roughness " + rough, rough < 1.0);
        assertTrue("rim facets (residual after the directional term): " + residual / mean, residual / mean < .015);
    }

    static double luma(Bitmap b, double x, double y) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        double fx = x - x0, fy = y - y0, sum = 0;
        for (int j = 0; j <= 1; j++) {
            for (int i = 0; i <= 1; i++) {
                int c = b.getPixel(x0 + i, y0 + j);
                double w = (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fy : fy);
                sum += w * (.2126 * Color.red(c) + .7152 * Color.green(c) + .0722 * Color.blue(c));
            }
        }
        return sum;
    }

    /**
     * Optics independent of the glyph transform: the rim's width, measured in display pixels at the
     * ring's left edge, is the same at 1x, 2x, 3x, non-uniform scale and rotation (the material is
     * not stretched with the glyph). Lighting only, uniform backdrop.
     */
    @Test public void rimWidthIsInDisplayPixelsWhateverTheGlyphTransform() {
        float outer = 30, inner = 12;
        Path ring = new Path();
        ring.setFillType(Path.FillType.EVEN_ODD);
        ring.addCircle(0, 0, outer, Path.Direction.CW);
        ring.addCircle(0, 0, inner, Path.Direction.CW);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(ring);
        Bitmap backdrop = wallpaper(UNIFORM);
        float[][] transforms = {{1, 1, 0}, {2, 2, 0}, {3, 3, 0}, {3, 1.2f, 0}, {2.5f, 2.5f, 30}};
        double[] widths = new double[transforms.length];
        for (int t = 0; t < transforms.length; t++) {
            float sx = transforms[t][0], sy = transforms[t][1], deg = transforms[t][2];
            Matrix m = new Matrix();
            m.setScale(sx, sy);
            m.postRotate(deg);
            m.postTranslate(320, 210);
            // The rim alone: the bevel relief (round 15) lights the bevel by its orientation to the
            // light, which a rotation changes by design; it is measured by its own test.
            RuntimeShader shader = GlyphGlass.create(RIM_ONLY_LIGHT, geometry, backdrop, W, H, 0f, 1f);
            assertTrue(GlyphGlass.position(shader, m, new float[9]));
            Bitmap out = HardwareRender.render(W, H, c -> {
                c.drawBitmap(backdrop, 0, 0, null);
                c.concat(m);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setShader(shader);
                c.drawPath(ring, p);
            });
            // Left outer edge in display space, along the local -x direction mapped by m.
            float[] edge = {-outer, 0}, centre = {0, 0};
            m.mapPoints(edge);
            m.mapPoints(centre);
            double dx = centre[0] - edge[0], dy = centre[1] - edge[1], len = Math.hypot(dx, dy);
            dx /= len;
            dy /= len;
            // The display normal at that point is the gradient of the transformed circle; measure along
            // the inward display normal (J^-T n), not along the stretched radius.
            float[] n = {-1 / sx, 0};
            Matrix rot = new Matrix();
            rot.setRotate(deg);
            rot.mapVectors(n);
            double nl = Math.hypot(n[0], n[1]);
            double ix = -n[0] / nl, iy = -n[1] / nl;
            double body = luma(out, edge[0] + ix * 14, edge[1] + iy * 14), peak = 0, energy = 0;
            for (double d = .2; d <= 10; d += .1) {
                double v = Math.max(0, luma(out, edge[0] + ix * d, edge[1] + iy * d) - body);
                peak = Math.max(peak, v);
                energy += v * .1;
            }
            widths[t] = energy / Math.max(peak, 1e-6);
            System.out.printf("transform %s rim width %.2f display px%n", java.util.Arrays.toString(transforms[t]), widths[t]);
        }
        for (double w : widths) assertEquals("rim width in display px", widths[0], w, .6);
    }

    static final GlyphGlass.Profile RIM_ONLY_LIGHT = GlyphGlass.Profile.of(java.util.Map.of(
            io.github.igorcv88.oneuiliquidglass.config.ClockSettings.SHADE, 0.0));

    /**
     * Round 16c: the edge is a lip and a step down into a flat face, so the relief shades inverted:
     * the step's wall on the side facing the light turns away from it (darker), the far wall faces
     * it (brighter). Round 15's convex edge did the opposite and read as a bulge.
     */
    @Test public void stepReliefShadesTheWallsInverted() {
        float outer = 60, inner = 30;
        Path ring = new Path();
        ring.setFillType(Path.FillType.EVEN_ODD);
        ring.addCircle(0, 0, outer, Path.Direction.CW);
        ring.addCircle(0, 0, inner, Path.Direction.CW);
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(ring);
        Bitmap backdrop = wallpaper(UNIFORM);
        Matrix m = new Matrix();
        m.setTranslate(320, 210);
        float[][] lumas = new float[2][2];
        GlyphGlass.Profile[] profiles = {RIM_ONLY_LIGHT, GlyphGlass.CLOCK};
        for (int i = 0; i < 2; i++) {
            RuntimeShader shader = GlyphGlass.create(profiles[i], geometry, backdrop, W, H, 0f, 1f);
            assertTrue(GlyphGlass.position(shader, m, new float[9]));
            Bitmap out = HardwareRender.render(W, H, c -> {
                c.drawBitmap(backdrop, 0, 0, null);
                c.concat(m);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setShader(shader);
                c.drawPath(ring, p);
            });
            // Default light 236 deg: from the upper left. Mid-bevel on the upper-left outer edge
            // (facing the light) and on the lower-right one (facing away), past the rim.
            // Inside the bevel (round 16: a narrow slab edge, 7.5 px on this ring), past the rim.
            double d = 3, o = (outer - d) / Math.sqrt(2);
            lumas[i][0] = (float) luma(out, 320 - o, 210 - o);
            lumas[i][1] = (float) luma(out, 320 + o, 210 + o);
        }
        assertTrue("lit-side wall darker (step): " + java.util.Arrays.deepToString(lumas), lumas[1][0] < lumas[0][0] - 3);
        assertTrue("far wall brighter (step): " + java.util.Arrays.deepToString(lumas), lumas[1][1] > lumas[0][1] + 4);
    }
}
