package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.drawable.Drawable;
import android.view.View;
import java.lang.reflect.Method;

/**
 * The SystemUI scrims between the wallpaper and the lock-screen clock ({@code scrim_behind} and
 * {@code scrim_notifications}, below the notification panel that holds the clock), composited into
 * one sRGB colour and alpha. Route D captures the wallpaper with every SystemUI window excluded and
 * routes A read the wallpaper itself, so neither texture contains these scrims: the glass composites
 * them last ({@link GlyphGlass#dim}), exactly once. Read per draw from the views' own state
 * (ScrimView: drawable alpha × view alpha, ScrimDrawable main colour); no pixels.
 */
final class ScrimState {
    static final String[] IDS = {"scrim_behind", "scrim_notifications"};

    /** Packed result: colour (RGB) and alpha 0..1. */
    record Dim(int color, float alpha) {
        static final Dim NONE = new Dim(0, 0f);

        boolean differs(Dim other) {
            return other == null || Math.abs(alpha - other.alpha) > .004f || (alpha > 0f && color != other.color);
        }
    }

    /** Over-compositing of two scrims (lower first) into one colour and alpha. */
    static Dim composite(int c1, float a1, int c2, float a2) {
        float a = 1f - (1f - a1) * (1f - a2);
        if (a <= 0f) return Dim.NONE;
        int r = Math.round((red(c1) * a1 * (1f - a2) + red(c2) * a2) / a);
        int g = Math.round((green(c1) * a1 * (1f - a2) + green(c2) * a2) / a);
        int b = Math.round((blue(c1) * a1 * (1f - a2) + blue(c2) * a2) / a);
        return new Dim(0xff000000 | r << 16 | g << 8 | b, a);
    }

    private static int red(int c) { return c >> 16 & 0xff; }
    private static int green(int c) { return c >> 8 & 0xff; }
    private static int blue(int c) { return c & 0xff; }

    /** Current dim for the window that holds {@code view}; NONE when the scrims cannot be read. */
    static Dim read(View view) {
        View root = view.getRootView();
        if (root == null) return Dim.NONE;
        int[] colors = new int[2];
        float[] alphas = new float[2];
        for (int i = 0; i < IDS.length; i++) {
            if (ids == null) {
                ids = new int[IDS.length];
                for (int j = 0; j < IDS.length; j++) {
                    ids[j] = root.getResources().getIdentifier(IDS[j], "id", root.getContext().getPackageName());
                }
            }
            int id = ids[i];
            View scrim = id == 0 ? null : root.findViewById(id);
            if (scrim == null || !scrim.isShown()) continue;
            float drawableAlpha = 1f;
            int color = 0xff000000;
            try {
                Method drawable = scrim.getClass().getMethod("getDrawable");
                Object d = drawable.invoke(scrim);
                if (d instanceof Drawable dr) drawableAlpha = dr.getAlpha() / 255f;
                Method main = scrim.getClass().getMethod("getMainColor");
                int c = (int) main.invoke(scrim);
                if (c != -1) color = c;
            } catch (ReflectiveOperationException | RuntimeException e) {
                continue;
            }
            colors[i] = color;
            alphas[i] = Math.max(0f, Math.min(1f, drawableAlpha * scrim.getAlpha()));
        }
        return composite(colors[0], alphas[0], colors[1], alphas[1]);
    }

    /** Resource ids, resolved once (main thread). */
    private static int[] ids;

    private ScrimState() {}
}
