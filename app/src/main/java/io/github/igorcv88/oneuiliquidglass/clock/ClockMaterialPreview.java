package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Typeface;
import java.util.Map;

/**
 * In-app preview of the clock material: the same {@link GlyphGlass} AGSL, field and profile the
 * lock screen uses, over a sample backdrop blurred like the producer blurs the wallpaper. Faithful
 * for the material; the sample backdrops are synthetic and the device's GPU may differ slightly.
 */
public final class ClockMaterialPreview {
    public static final String[] BACKDROPS = {"swirl", "dark", "light", "detail"};

    private Path glyphs;
    private GlyphGlass.Geometry geometry;
    private RectF bounds = new RectF();

    /** The time drawn by the preview, in the chosen face, origin at its top left. */
    public void text(String text, Typeface face, float size) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(face);
        p.setTextSize(size);
        Path path = new Path();
        p.getTextPath(text, 0, text.length(), 0, 0, path);
        path.computeBounds(bounds, true);
        path.offset(-bounds.left, -bounds.top);
        path.computeBounds(bounds, true);
        glyphs = path;
        geometry = GlyphGlass.rasterize(path);
    }

    public Path glyphs() {
        return glyphs;
    }

    public RectF bounds() {
        return bounds;
    }

    /** The adaptive clock face shipped in the module, or null if it cannot be read. */
    public static Typeface adaptiveFace() {
        try {
            return AdaptiveFont.typeface("'HEGT' 400");
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    /** Synthetic sample backdrop of the given kind (see {@link #BACKDROPS}). */
    public static Bitmap backdrop(String kind, int w, int h) {
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c;
                switch (kind) {
                    case "dark" -> c = Color.rgb(12 + x * 30 / w, 16, 34 + y * 30 / h);
                    case "light" -> c = Color.rgb(226 - y * 30 / h, 230 - y * 24 / h, 238);
                    case "detail" -> c = ((x / 10 + y / 10) % 2 == 0) ? Color.rgb(235, 235, 235)
                            : ((x / 30) % 2 == 0 ? Color.rgb(20, 60, 160) : Color.rgb(200, 50, 30));
                    default -> {
                        double v = Math.sin(x * 2.0 / w * 6 + Math.sin(y * 1.3 / h * 6) * 2.2)
                                + .6 * Math.cos(y * 1.7 / h * 6 - x * .6 / w * 6);
                        c = Color.rgb(clamp((int) (110 + 100 * Math.sin(v * 1.6 + 2.2))),
                                clamp((int) (90 + 70 * Math.sin(v * 1.1 + .4))), clamp((int) (170 + 80 * Math.cos(v * 1.3))));
                    }
                }
                px[y * w + x] = c;
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** The backdrop as the producer serves it: Gaussian blur with the profile's sigma. */
    public static Bitmap blurred(Bitmap source, float sigma) {
        int w = source.getWidth(), h = source.getHeight();
        int[] px = new int[w * h];
        source.getPixels(px, 0, w, 0, 0, w, h);
        if (sigma > 0f) BackdropBlur.gaussian(px, w, h, sigma);
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    public static float blurSigma(Map<String, Double> values) {
        return GlyphGlass.Profile.of(values).blurSigma();
    }

    /**
     * Paint for the glyph path drawn with {@code glyphToView} over a backdrop of the view's size.
     * Null before {@link #text}.
     */
    public Paint paint(Map<String, Double> values, Bitmap backdrop, int viewWidth, int viewHeight,
            Matrix glyphToView) {
        if (geometry == null) return null;
        GlyphGlass.Profile profile = GlyphGlass.Profile.of(values);
        RuntimeShader shader = GlyphGlass.create(profile, geometry, backdrop, viewWidth, viewHeight,
                profile.amplitude(), profile.intensity());
        if (!GlyphGlass.position(shader, glyphToView, new float[9])) return null;
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setShader(shader);
        return paint;
    }
}
