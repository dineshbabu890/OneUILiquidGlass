package io.github.igorcv88.oneuiliquidglass.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import io.github.igorcv88.oneuiliquidglass.clock.ClockMaterialPreview;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Live clock material preview: the lock screen's own glyph glass shader over a sample backdrop,
 * redrawn while a value is dragged. The backdrop shown is the sharp sample; the glass samples it
 * blurred with the current sigma, like the device.
 */
@android.annotation.SuppressLint("ViewConstructor")
final class ClockPreviewView extends View {
    private final ClockMaterialPreview preview = new ClockMaterialPreview();
    private final Map<String, Double> values = new LinkedHashMap<>();
    private String kind = ClockMaterialPreview.BACKDROPS[0];
    private Typeface face;
    private Bitmap shown, blurred;
    private float blurredSigma = -1f;
    private final Matrix matrix = new Matrix();

    ClockPreviewView(Context c, Typeface face) {
        super(c);
        this.face = face;
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    void face(Typeface next) {
        face = next;
        preview.text("19:04", face, 400f);
        invalidate();
    }

    void backdrop(String next) {
        kind = next;
        shown = null;
        invalidate();
    }

    void values(Map<String, Double> next) {
        values.clear();
        values.putAll(next);
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, Math.round(width * .55f));
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (preview.glyphs() == null) preview.text("19:04", face, 400f);
        if (shown == null || shown.getWidth() != w || shown.getHeight() != h) {
            shown = ClockMaterialPreview.backdrop(kind, w, h);
            blurredSigma = -1f;
        }
        float sigma = ClockMaterialPreview.blurSigma(values);
        if (sigma != blurredSigma) {
            blurred = ClockMaterialPreview.blurred(shown, sigma);
            blurredSigma = sigma;
        }
        canvas.drawBitmap(shown, 0, 0, null);
        android.graphics.RectF b = preview.bounds();
        float scale = Math.min(w * .86f / b.width(), h * .78f / b.height());
        matrix.setScale(scale, scale);
        matrix.postTranslate((w - b.width() * scale) / 2f, (h - b.height() * scale) / 2f);
        if (!canvas.isHardwareAccelerated()) return;
        Paint paint = preview.paint(values, blurred, w, h, matrix);
        if (paint == null) return;
        int save = canvas.save();
        canvas.concat(matrix);
        canvas.drawPath(preview.glyphs(), paint);
        canvas.restoreToCount(save);
    }
}
