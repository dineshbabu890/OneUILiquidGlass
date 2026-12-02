package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Matrix;
import android.graphics.Point;
import android.graphics.Rect;
import java.util.List;

/**
 * The bitmap-to-surface transform of SystemUI 17 {@code ImageEngine.drawFrameOnCanvas} (DZIF):
 * the crop hint whose aspect is nearest the target (IntelligentCropHelper.getNearestCropHint),
 * scaled by the source bitmap scale and clipped to the bitmap, then a cover fit with rounded
 * centering offsets. Used only when the wallpaper must be replayed from WallpaperManager; the
 * engine routes run the native method itself.
 */
final class NativeProjection {
    static Rect nearestHint(int targetWidth, int targetHeight, List<Rect> hints) {
        if (hints == null || hints.isEmpty() || targetWidth <= 0) return null;
        float aspect = targetHeight / (float) targetWidth;
        float best = 10000f;
        int index = 0;
        for (int i = 0; i < hints.size(); i++) {
            Rect hint = hints.get(i);
            float delta = Math.abs(aspect - hint.height() / (float) hint.width());
            if (best > delta) {
                index = i;
                best = delta;
            }
        }
        return hints.get(index);
    }

    /** Null when the native method would not draw (empty source, crop outside the bitmap). */
    static Matrix matrix(int bitmapWidth, int bitmapHeight, List<Rect> hints, float sourceScale,
            int targetWidth, int targetHeight) {
        if (bitmapWidth <= 0 || bitmapHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return null;
        Rect hint = nearestHint(targetWidth, targetHeight, hints);
        Rect crop = null;
        if (hint != null) {
            crop = new Rect((int) (hint.left * sourceScale), (int) (hint.top * sourceScale),
                    (int) (hint.right * sourceScale), (int) (hint.bottom * sourceScale));
            crop.intersect(0, 0, bitmapWidth, bitmapHeight);
        }
        int w = crop != null ? crop.width() : bitmapWidth;
        int h = crop != null ? crop.height() : bitmapHeight;
        if (w <= 0 || h <= 0) return null;
        float fit = (long) w * targetHeight > (long) targetWidth * h
                ? targetHeight / (float) h : targetWidth / (float) w;
        Matrix matrix = new Matrix();
        matrix.setScale(fit, fit);
        if (crop != null) matrix.preTranslate(-crop.left, -crop.top);
        matrix.postTranslate(Math.round((targetWidth - w * fit) * .5f), Math.round((targetHeight - h * fit) * .5f));
        return matrix;
    }

    static Point size(int width, int height, float scale) {
        return new Point(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
    }

    private NativeProjection() {}
}
