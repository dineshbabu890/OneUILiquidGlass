package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Route B body when Samsung's own clock blur is off: the same contract Samsung's
 * CombinedBlurStrategy uses (AOD tx0.b → e70.a): {@code SemBlurInfo.Builder(0)},
 * {@code setBackgroundClipPath(union of the slots' getPathForBlur, in the blur container's
 * coordinates)}, {@code setRadius}, then {@code semSetBlurInfo} on the clock blur container
 * (tag {@code lock_clock_blur}). The compositor draws the translucent body clipped to the real glyph
 * outlines, counters included; the module draws only the light over it. Cleared (null) whenever
 * another route takes over or the glass is switched off, and the container's visibility restored.
 * When Samsung's clock blur is on, this class does nothing: Samsung's blur is the body (no double
 * blur).
 */
final class ClockPathBlur {
    static final String CONTAINER_TAG = "lock_clock_blur";
    private static final String INFO = "android.view.SemBlurInfo";

    private View container;
    private int restoreVisibility = -1;
    private String installedKey;

    /** Union of slot outlines (slot-local paths with their slot-to-screen matrices), container space. */
    static Path union(List<Path> outlines, List<Matrix> toScreen, int containerLeft, int containerTop) {
        Path out = new Path();
        for (int i = 0; i < outlines.size(); i++) {
            Path p = new Path();
            outlines.get(i).transform(toScreen.get(i), p);
            p.offset(-containerLeft, -containerTop);
            out.op(p, Path.Op.UNION);
        }
        return out;
    }

    /** Stable key of what is installed (bounds rounded to a pixel and radius). */
    static String key(Path path, int radius) {
        RectF b = new RectF();
        path.computeBounds(b, true);
        return Math.round(b.left) + "," + Math.round(b.top) + "," + Math.round(b.right) + "," + Math.round(b.bottom)
                + "|" + radius + "|" + path.hashCode();
    }

    static int radius(float sigma) {
        return Math.max(4, Math.round(sigma * 3f));
    }

    boolean installed() {
        return installedKey != null;
    }

    /** Main thread, outside a draw. Returns a reason when the body cannot be installed, else null. */
    String install(View owner, Path union, int radius) {
        View host = owner.getRootView() == null ? null : owner.getRootView().findViewWithTag(CONTAINER_TAG);
        if (host == null) return "noContainer";
        String key = key(union, radius);
        if (host == container && key.equals(installedKey)) return null;
        try {
            Class<?> info = Class.forName(INFO);
            Class<?> builderClass = Class.forName(INFO + "$Builder");
            Constructor<?> ctor = builderClass.getConstructor(int.class);
            Object builder = ctor.newInstance(0);
            Method radiusSetter;
            try {
                radiusSetter = builderClass.getMethod("setRadius", int.class);
            } catch (NoSuchMethodException e) {
                radiusSetter = builderClass.getMethod("setBlurRadius", int.class);
            }
            builderClass.getMethod("setBackgroundClipPath", Path.class).invoke(builder, union);
            radiusSetter.invoke(builder, radius);
            Object built = builderClass.getMethod("build").invoke(builder);
            if (container != null && container != host) clear();
            if (host.getVisibility() != View.VISIBLE) {
                restoreVisibility = host.getVisibility();
                host.setVisibility(View.VISIBLE);
            }
            View.class.getMethod("semSetBlurInfo", info).invoke(host, built);
            container = host;
            installedKey = key;
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return "semBlur:" + e.getClass().getSimpleName();
        }
    }

    /** Main thread: removes the module's body and restores the container. */
    void clear() {
        View host = container;
        container = null;
        installedKey = null;
        if (host == null) return;
        try {
            View.class.getMethod("semSetBlurInfo", Class.forName(INFO)).invoke(host, (Object) null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // The view keeps no module state beyond this.
        }
        if (restoreVisibility == View.INVISIBLE) host.setVisibility(View.INVISIBLE);
        else if (restoreVisibility == View.GONE) host.setVisibility(View.GONE);
        restoreVisibility = -1;
    }
}
