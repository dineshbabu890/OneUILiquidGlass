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
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Round 16: profiles against a backdrop in the reference's composition (navy, a lighter blue disc,
 * a teal shape) and a grey photo-like one. The wallpaper outside the glyphs is sharp; the shader
 * samples the blurred texture, as on the device. Board written to OULG_RENDER_DIR.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReferenceLookBoardTest {
    static final int W = 520, H = 640;

    static Bitmap referenceWall() {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.rgb(10, 18, 62));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.RadialGradient(330, 330, 250, Color.rgb(140, 160, 235),
                Color.rgb(80, 100, 200), android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(330, 330, 250, p);
        p.setShader(null);
        p.setColor(Color.rgb(78, 170, 158));
        c.drawOval(new RectF(-260, 420, 300, 900), p);
        return b;
    }

    static Bitmap greyWall() {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.rgb(176, 178, 180));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.rgb(150, 146, 138));
        c.drawRect(300, 0, 380, H, p);
        p.setColor(Color.rgb(48, 78, 40));
        for (int i = 0; i < 9; i++) c.drawCircle(40 + i * 30, 380 + (i % 3) * 40, 70, p);
        return b;
    }

    /** Overcast sky with a dark vertical column (the owner's obelisk photo): sharp local gradients. */
    static Bitmap columnWall() {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.LinearGradient(0, 0, 0, H, Color.rgb(205, 208, 212), Color.rgb(160, 164, 168),
                android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        p.setColor(Color.rgb(112, 106, 98));
        Path column = new Path();
        column.moveTo(250, 0);
        column.lineTo(300, 0);
        column.lineTo(330, H);
        column.lineTo(220, H);
        column.close();
        c.drawPath(column, p);
        return b;
    }

    static Bitmap blurred(Bitmap src, float sigma) {
        int[] px = new int[W * H];
        src.getPixels(px, 0, W, 0, 0, W, H);
        if (sigma > 0) BackdropBlur.gaussian(px, W, H, sigma);
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, W, 0, 0, W, H);
        return out;
    }

    static Path digits(String text) throws Exception {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(AdaptiveFont.typeface("'wght' 860, 'HEGT' 260"));
        paint.setTextSize(150);
        Path path = new Path();
        paint.getTextPath(text, 0, text.length(), 0, 0, path);
        RectF box = new RectF();
        path.computeBounds(box, true);
        float s = 440f / box.height();
        Matrix m = new Matrix();
        m.setTranslate(-box.left, -box.top);
        m.postScale(s, s);
        path.transform(m);
        return path;
    }

    static Bitmap render(GlyphGlass.Profile profile, Bitmap wall, Path local) {
        Bitmap texture = blurred(wall, profile.blurSigma());
        GlyphGlass.Geometry geometry = GlyphGlass.rasterize(local);
        RuntimeShader shader = GlyphGlass.create(profile, geometry, texture, W, H, profile.amplitude(),
                profile.intensity());
        Matrix m = new Matrix();
        m.setTranslate(30, 90);
        assertTrue(GlyphGlass.position(shader, m, new float[9]));
        return HardwareRender.render(W, H, c -> {
            c.drawBitmap(wall, 0, 0, null);
            c.translate(30, 90);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(shader);
            c.drawPath(local, p);
        });
    }

    /** Candidates by name: overrides of the shipped defaults. */
    /** Candidates by name: overrides of the shipped defaults (round 16: candidate E became them). */
    static Map<String, Map<String, Double>> candidates() {
        Map<String, Map<String, Double>> c = new LinkedHashMap<>();
        c.put("round 15 convex edge", Map.of("edge", 1.0, "clock.bevel.ratio", .5, "clock.bevel.max", 14.0));
        c.put("round 16c defaults (lip and step)", Map.of());
        return c;
    }

    static Map<String, Double> candidateE() {
        return Map.ofEntries(Map.entry("clock.bevel.ratio", .5), Map.entry("clock.bevel.max", 14.0),
                Map.entry("clock.bevel.min", 2.0), Map.entry("clock.refract.amplitude", 6.0),
                Map.entry("clock.body.shade", 2.0), Map.entry("clock.rim.width", 1.2), Map.entry("clock.rim.key", .6),
                Map.entry("clock.rim.back", .05), Map.entry("clock.rim.fresnel", .02), Map.entry("clock.body.lift", .3),
                Map.entry("clock.body.blur", 12.0), Map.entry("clock.body.saturation", 1.12));
    }

    @Test public void board() throws Exception {
        Path text = digits(System.getProperty("oulg.text", "19"));
        Map<String, Map<String, Double>> cands = candidates();
        Bitmap[] walls = {referenceWall(), greyWall()};
        Bitmap board = Bitmap.createBitmap(W * cands.size(), H * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(board);
        int col = 0;
        for (Map<String, Double> v : cands.values()) {
            GlyphGlass.EDGE_FORM = v.getOrDefault("edge", -1.0).floatValue();
            Map<String, Double> settings = new LinkedHashMap<>(v);
            settings.remove("edge");
            GlyphGlass.Profile profile = GlyphGlass.Profile.of(settings);
            for (int row = 0; row < 2; row++) canvas.drawBitmap(render(profile, walls[row], text), col * W, row * H, null);
            col++;
        }
        GlyphGlass.EDGE_FORM = -1f;
        GlyphMaterialBoardTest.save("r16-reference-look.png", board);
    }
}
