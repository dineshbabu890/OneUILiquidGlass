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
 * Round 12: Samsung's own clock blur no longer takes this container from the module while the
 * clock glass is on ({@link SamsungClockBlur}); in the lock screen editor it is still Samsung's body.
 */
final class ClockPathBlur {
    static final String CONTAINER_TAG = "lock_clock_blur";
    private static final String INFO = "android.view.SemBlurInfo";

    // Injectable only to exercise lifecycle with the real owner/view logic on the host JVM.
    interface NativeAccess {
        Object build(Path union, int radius) throws ReflectiveOperationException;
        void set(View host, Object info) throws ReflectiveOperationException;
        Object held(View host);
    }
    private static final NativeAccess FRAMEWORK = new NativeAccess() {
        @Override public Object build(Path union, int radius) throws ReflectiveOperationException {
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
            return builderClass.getMethod("build").invoke(builder);
        }
        @Override public void set(View host, Object info) throws ReflectiveOperationException {
            View.class.getMethod("semSetBlurInfo", Class.forName(INFO)).invoke(host, info);
        }
        @Override public Object held(View host) {
            return io.github.igorcv88.oneuiliquidglass.glass.SemBlurBridge.heldInfo(host);
        }
    };
    private final NativeAccess nativeAccess;
    /** Main thread: true while this class itself calls the setter (see SamsungClockBlur). */
    static boolean applying;

    private void setInfo(View host, Object info) throws ReflectiveOperationException {
        applying = true;
        try { nativeAccess.set(host, info); } finally { applying = false; }
    }

    ClockPathBlur() { this(FRAMEWORK); }
    ClockPathBlur(NativeAccess nativeAccess) { this.nativeAccess = nativeAccess; }

    private View container;
    private View owner;
    private long generation;
    // The framework can retain its own copy; remember the actual held object when readable.
    private Object appliedInfo;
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
        return container != null;
    }

    View owner() { return owner; }
    boolean installedOn(View host) { return container != null && container == host; }
    boolean owns(View candidate) { return container != null && owner == candidate && installedKey != null; }
    long generation() { return generation; }

    /** Main thread, outside a draw. Returns a reason when the body cannot be installed, else null. */
    String install(View owner, Path union, int radius) {
        View host = owner.getRootView() == null ? null : owner.getRootView().findViewWithTag(CONTAINER_TAG);
        if (host == null || !host.isAttachedToWindow() || union.isEmpty()) {
            if (this.owner == owner) clear();
            return host == null || !host.isAttachedToWindow() ? "noContainer" : "emptyPath";
        }
        String key = key(union, radius);
        if (host == container && owner == this.owner && key.equals(installedKey)) return null;
        try {
            Object built = nativeAccess.build(union, radius);
            if (container != null && (container != host || this.owner != owner)) {
                clear();
                if (container != null) return "previousClearFailed";
            }
            boolean first = !owns(owner);
            if (host.getVisibility() != View.VISIBLE) {
                restoreVisibility = host.getVisibility();
                host.setVisibility(View.VISIBLE);
            }
            // Retain ownership even if the setter partially succeeds and throws.
            container = host;
            this.owner = owner;
            appliedInfo = null;
            setInfo(host, built);
            appliedInfo = nativeAccess.held(host);
            installedKey = key;
            if (first) android.util.Log.i("OULG_CLOCK", "CLOCK_PATH_BODY_INSTALL host="
                    + Integer.toHexString(System.identityHashCode(host)) + " radius=" + radius);
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            clear();
            return "semBlur:" + e.getClass().getSimpleName();
        }
    }

    /** Main thread: removes the module's body and restores the container. */
    void clear() {
        generation++;
        View host = container;
        installedKey = null;
        if (host == null) return;
        try {
            Object held = nativeAccess.held(host);
            // If a different non-null native request has replaced our known request, do not erase it.
            boolean replaced = appliedInfo != null && held != null && held != appliedInfo;
            if (!replaced) {
                setInfo(host, null);
                if (host.getVisibility() == View.VISIBLE) {
                    if (restoreVisibility == View.INVISIBLE) host.setVisibility(View.INVISIBLE);
                    else if (restoreVisibility == View.GONE) host.setVisibility(View.GONE);
                }
                host.invalidate();
            }
            android.util.Log.i("OULG_CLOCK", "CLOCK_PATH_BODY_CLEAR host="
                    + Integer.toHexString(System.identityHashCode(host)) + " nativeReplacement=" + replaced);
            container = null;
            owner = null;
            appliedInfo = null;
            restoreVisibility = -1;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Retain the host and retry on the next relevant lifecycle/pre-draw callback.
            android.util.Log.w("OULG_CLOCK", "CLOCK_PATH_BODY_CLEAR_FAILED", e);
        }
    }
}
