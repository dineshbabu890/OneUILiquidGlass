package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * PR 235 R5i: the minimal text protection of a shade card (ShadeSpatialContrast.plate): one feathered
 * plate behind the card's text lines, black under light ink and white under dark ink, at one alpha.
 * It sits in the overlay of the card's background view, so it draws over the glass (the compositor's
 * blur region and the card's tint) and under the card's content; the card's material, edges, blur and
 * refraction are not touched. Overlapping lines are one path (no double darkening). Alpha 0 draws
 * nothing.
 */
final class TextPlate extends Drawable {
    private final Path path = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float feather = -1f;
    private int[] rects = new int[0];
    private float alpha;
    private boolean light;

    TextPlate() { paint.setStyle(Paint.Style.FILL); }

    /**
     * Rectangles relative to the background view (left, top, right, bottom, repeated), the plate's
     * alpha and colour, and the feather in px. Returns whether anything drawn changed.
     */
    boolean set(int[] next, float a, boolean white, float featherPx) {
        int[] r = next == null ? new int[0] : next;
        if (a == alpha && white == light && featherPx == feather && java.util.Arrays.equals(r, rects)) return false;
        rects = r; alpha = a; light = white;
        if (featherPx != feather) {
            feather = featherPx;
            paint.setMaskFilter(featherPx > 0f ? new BlurMaskFilter(featherPx, BlurMaskFilter.Blur.NORMAL) : null);
        }
        paint.setColor(((Math.round(255f * Math.max(0f, Math.min(1f, a)))) << 24) | (white ? 0x00ffffff : 0));
        path.reset();
        path.setFillType(Path.FillType.WINDING);
        // The plate's flat core covers the lines; the feather fades it outside them.
        float padX = feather * .9f, padY = feather * .45f, radius = feather;
        for (int k = 0; k + 3 < r.length; k += 4) {
            rect.set(r[k] - padX, r[k + 1] - padY, r[k + 2] + padX, r[k + 3] + padY);
            path.addRoundRect(rect, radius, radius, Path.Direction.CW);
        }
        invalidateSelf();
        return true;
    }

    float alpha() { return alpha; }

    @Override public void draw(Canvas canvas) {
        if (alpha <= 0f || rects.length < 4) return;
        canvas.drawPath(path, paint);
    }
    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
