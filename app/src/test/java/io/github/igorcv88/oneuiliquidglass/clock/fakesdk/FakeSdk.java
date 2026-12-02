package io.github.igorcv88.oneuiliquidglass.clock.fakesdk;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import java.util.List;

/**
 * Stand-in for the deepsky SDK with the bytecode shapes found in Dressroom's APK: a Kotlin data
 * class result whose boolean getter is isCaptured() (there is no getIsCaptured()), getOutput(),
 * getObjects(), and an info with getObjBitmap()/getBoundRect(). Behaviour is set per test.
 */
public final class FakeSdk {
    public static boolean supported = true, initThrows, captured = true, withOutput = true;
    public static Bitmap cutout;
    public static Rect bounds;
    public static int releases;

    public interface Capture {
        boolean isObjectCaptureSupported();
        void init();
        Object capture(Bitmap bitmap);
        void release();
    }

    public static final class Provider {
        public static Capture getInstance(Context context) {
            return new Impl();
        }
    }

    public static final class Impl implements Capture {
        @Override public boolean isObjectCaptureSupported() { return supported; }
        @Override public void init() { if (initThrows) throw new IllegalStateException("model"); }
        @Override public Object capture(Bitmap bitmap) { return new Result(); }
        @Override public void release() { releases++; }
    }

    public static final class Info {
        public Bitmap getObjBitmap() { return cutout; }
        public Rect getBoundRect() { return bounds; }
        public Bitmap component1() { return cutout; }
    }

    public static final class Result {
        public boolean isCaptured() { return captured; }
        public boolean component1() { return captured; }
        public Object getOutput() { return withOutput ? new Info() : null; }
        public List<Object> getObjects() { return List.of(new Info()); }
    }

    /** The shape of a result built by another SDK build: no getOutput at all. */
    public static final class OldResult {
        public boolean isCaptured() { return true; }
    }

    private FakeSdk() {}
}
