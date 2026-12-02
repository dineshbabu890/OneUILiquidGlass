package io.github.igorcv88.oneuiliquidglass.clock;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Typeface;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** The app's Clock page preview runs the lock screen shader and follows every parameter. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ClockMaterialPreviewTest {
    private static Bitmap render(Map<String, Double> values) {
        ClockMaterialPreview preview = new ClockMaterialPreview();
        preview.text("19:04", Typeface.DEFAULT_BOLD, 200f);
        int w = 480, h = 260;
        Bitmap shown = ClockMaterialPreview.backdrop("detail", w, h);
        Bitmap blurred = ClockMaterialPreview.blurred(shown, ClockMaterialPreview.blurSigma(values));
        Matrix m = new Matrix();
        m.setTranslate(20, 30);
        Paint paint = preview.paint(values, blurred, w, h, m);
        assertNotNull(paint);
        return HardwareRender.render(w, h, c -> {
            c.drawBitmap(shown, 0, 0, null);
            c.concat(m);
            c.drawPath(preview.glyphs(), paint);
        });
    }

    private static int diff(Bitmap a, Bitmap b) {
        int n = 0;
        for (int y = 0; y < a.getHeight(); y += 2) for (int x = 0; x < a.getWidth(); x += 2) if (a.getPixel(x, y) != b.getPixel(x, y)) n++;
        return n;
    }

    @Test public void previewFollowsTheParameters() {
        Map<String, Double> base = new HashMap<>();
        Bitmap defaults = render(base);
        Map<String, Double> refract = new HashMap<>(base);
        // At this size the 0.30 bevel caps the amplitude (fold guard): widen it with the amplitude.
        refract.put("clock.refract.amplitude", 14.0);
        refract.put("clock.bevel.ratio", .8);
        Map<String, Double> light = new HashMap<>(base);
        light.put("clock.rim.key", 1.0);
        Map<String, Double> blur = new HashMap<>(base);
        blur.put("clock.body.blur", 0.0);
        assertTrue("refraction changes pixels", diff(defaults, render(refract)) > 100);
        assertTrue("rim changes pixels", diff(defaults, render(light)) > 50);
        assertTrue("blur changes pixels", diff(defaults, render(blur)) > 100);
    }
}
