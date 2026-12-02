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

    /** Same static shape as SribObjectCaptureImpl: process-wide lock and init flag. */
    public static final class Impl implements Capture {
        private static final Object CLASS_LOCK = new Object();
        private static final java.util.concurrent.atomic.AtomicBoolean IS_INIT_STATE =
                new java.util.concurrent.atomic.AtomicBoolean();

        public static void reset(boolean initialized) { IS_INIT_STATE.set(initialized); }
        public static boolean initialized() { return IS_INIT_STATE.get(); }

        @Override public boolean isObjectCaptureSupported() { return supported; }
        @Override public void init() {
            synchronized (CLASS_LOCK) {
                if (IS_INIT_STATE.get()) return;
                if (initThrows) throw new IllegalStateException("model");
                IS_INIT_STATE.set(true);
            }
        }
        @Override public Object capture(Bitmap bitmap) {
            if (!IS_INIT_STATE.get()) throw new IllegalStateException("init api must be called first");
            return new Result();
        }
        @Override public void release() {
            synchronized (CLASS_LOCK) {
                if (IS_INIT_STATE.getAndSet(false)) releases++;
            }
        }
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
