package io.github.igorcv88.oneuiliquidglass.hooks;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/**
 * PR 235 R5d: what a drawable actually puts on screen, read once per change (never per frame) by
 * drawing it into a small software bitmap. Used for the surfaces that own their ink (SurfaceInk): the
 * media art and a text view's own fill. Hardware bitmaps cannot be drawn on a software canvas; a
 * BitmapDrawable's hardware bitmap is read back once through Bitmap.copy, any other drawable that
 * refuses is reported unknown.
 */
public final class DrawnColour {
    private DrawnColour() { }

    static final int SIZE = 8;

    /**
     * Mean colour of the centre of a drawable drawn at its own bounds (a view's background: the view's
     * size), as ARGB with the mean alpha; 0 when nothing is drawn or it cannot be read. The rounded
     * corners and the ripple's edge are left out: only the central quarter of the grid counts.
     */
    public static int centre(Drawable d) {
        if (d == null) return 0;
        Rect b = d.getBounds();
        if (b.width() <= 0 || b.height() <= 0) return 0;
        Bitmap bm = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(bm);
            c.scale(SIZE / (float) b.width(), SIZE / (float) b.height());
            c.translate(-b.left, -b.top);
            d.draw(c);
            return mean(bm, SIZE / 4, SIZE - SIZE / 4);
        } catch (RuntimeException e) {
            return 0;
        } finally { bm.recycle(); }
    }

    /** Mean sRGB luma (0-1) of a drawable's image, alpha-weighted; NaN when it cannot be read. */
    public static float imageLuma(Drawable d) {
        if (d == null) return Float.NaN;
        try {
            Bitmap src = null;
            boolean copied = false;
            if (d instanceof BitmapDrawable) {
                src = ((BitmapDrawable) d).getBitmap();
                if (src != null && android.os.Build.VERSION.SDK_INT >= 26 && src.getConfig() == Bitmap.Config.HARDWARE) {
                    src = src.copy(Bitmap.Config.ARGB_8888, false);
                    copied = true;
                }
            }
            Bitmap bm = Bitmap.createBitmap(SIZE * 2, SIZE * 2, Bitmap.Config.ARGB_8888);
            try {
                Canvas c = new Canvas(bm);
                if (src != null) {
                    c.drawBitmap(src, null, new Rect(0, 0, SIZE * 2, SIZE * 2), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                } else {
                    int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : SIZE * 2;
                    int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : SIZE * 2;
                    Rect old = d.copyBounds();
                    d.setBounds(0, 0, w, h);
                    try {
                        c.scale(SIZE * 2f / w, SIZE * 2f / h);
                        d.draw(c);
                    } finally { d.setBounds(old); }
                }
                int argb = mean(bm, 0, SIZE * 2);
                if ((argb >>> 24) < 16) return Float.NaN;
                return io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.luma(((argb >> 16) & 255) / 255f,
                        ((argb >> 8) & 255) / 255f, (argb & 255) / 255f);
            } finally {
                bm.recycle();
                if (copied && src != null) src.recycle();
            }
        } catch (RuntimeException e) {
            return Float.NaN;
        }
    }

    /** Alpha-weighted mean colour of the square [from, to) of a bitmap, unpremultiplied, with the mean alpha. */
    private static int mean(Bitmap bm, int from, int to) {
        long r = 0, g = 0, b = 0, a = 0;
        int n = 0;
        for (int y = from; y < to; y++) for (int x = from; x < to; x++) {
            int p = bm.getPixel(x, y);
            int pa = p >>> 24;
            r += (long) ((p >> 16) & 255) * pa; g += (long) ((p >> 8) & 255) * pa; b += (long) (p & 255) * pa;
            a += pa; n++;
        }
        if (a == 0 || n == 0) return 0;
        int ma = (int) (a / n);
        return (ma << 24) | ((int) (r / a) << 16) | ((int) (g / a) << 8) | (int) (b / a);
    }
}
