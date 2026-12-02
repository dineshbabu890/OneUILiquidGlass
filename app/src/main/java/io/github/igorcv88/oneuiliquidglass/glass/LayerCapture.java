package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.view.SurfaceControl;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One synchronous display capture with every window of this process excluded (CaptureApi, the
 * mechanism CaptureHub uses). In SystemUI on the lock screen that removes the notification shade
 * (clock, notifications, Now Bar, media), the status bar and the navigation bar: what remains is
 * the wallpaper layer. A frame flagged as containing secure content is never returned.
 * Worker thread only (it blocks up to {@code timeoutMs}).
 */
public final class LayerCapture {
    public record Result(Bitmap bitmap, String error, int excludedWindows) {}

    private LayerCapture() {}

    public static boolean available() {
        return CaptureApi.get() != null;
    }

    /** SurfaceControls of every attached window root in this process (copies; caller releases). */
    static List<SurfaceControl> processWindows() {
        List<SurfaceControl> out = new ArrayList<>();
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object instance = global.getMethod("getInstance").invoke(null);
            java.lang.reflect.Field rootsField = global.getDeclaredField("mRoots");
            rootsField.setAccessible(true);
            Object lock = null;
            try {
                java.lang.reflect.Field l = global.getDeclaredField("mLock");
                l.setAccessible(true);
                lock = l.get(instance);
            } catch (NoSuchFieldException ignored) {
                // Unlocked copy below.
            }
            List<?> roots;
            if (lock != null) synchronized (lock) { roots = new ArrayList<>((List<?>) rootsField.get(instance)); }
            else roots = new ArrayList<>((List<?>) rootsField.get(instance));
            Constructor<SurfaceControl> copy = SurfaceControl.class.getDeclaredConstructor(SurfaceControl.class, String.class);
            copy.setAccessible(true);
            for (Object root : roots) {
                Object sc = root.getClass().getMethod("getSurfaceControl").invoke(root);
                if (sc instanceof SurfaceControl s && s.isValid()) out.add(copy.newInstance(s, "oulg-clock-capture"));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            for (SurfaceControl sc : out) sc.release();
            out.clear();
        }
        return out;
    }

    /** The display region {@code crop} at {@code scale}, below every window of this process. */
    public static Result belowProcess(int displayId, Rect crop, float scale, long timeoutMs) {
        CaptureApi api = CaptureApi.get();
        if (api == null) return new Result(null, "captureApiMissing", 0);
        List<SurfaceControl> windows = processWindows();
        // Without our own windows excluded the capture would contain the clock and the shade.
        if (windows.isEmpty()) return new Result(null, "noProcessWindows", 0);
        Object lock = new Object();
        Object[] shot = new Object[1];
        int[] status = {-1};
        boolean[] abandoned = {false};
        CountDownLatch done = new CountDownLatch(1);
        try {
            Object listener = api.listener((s, st) -> {
                synchronized (lock) {
                    if (abandoned[0]) {
                        api.closeQuietly(s);
                        return;
                    }
                    shot[0] = s;
                    status[0] = st;
                }
                done.countDown();
            });
            api.capture(displayId, api.args(crop, scale, windows.toArray(new SurfaceControl[0])), listener);
            boolean ok = done.await(timeoutMs, TimeUnit.MILLISECONDS);
            synchronized (lock) {
                if (!ok) {
                    abandoned[0] = true;
                    if (shot[0] != null) api.closeQuietly(shot[0]);
                    return new Result(null, "timeout", windows.size());
                }
            }
            if (status[0] != 0 || shot[0] == null) {
                if (shot[0] != null) api.closeQuietly(shot[0]);
                return new Result(null, "status=" + status[0], windows.size());
            }
            HardwareBuffer hb = null;
            try {
                hb = api.hardwareBuffer(shot[0]);
                if (api.secure(shot[0])) return new Result(null, "secure", windows.size());
                ColorSpace space = api.colorSpace(shot[0]);
                Bitmap bitmap = Bitmap.wrapHardwareBuffer(hb, space);
                return bitmap == null ? new Result(null, "wrapFailed", windows.size()) : new Result(bitmap, null, windows.size());
            } finally {
                if (hb != null) hb.close();
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | InterruptedException e) {
            return new Result(null, e.getClass().getSimpleName(), windows.size());
        } finally {
            for (SurfaceControl sc : windows) {
                try {
                    sc.release();
                } catch (RuntimeException ignored) {
                    // Released.
                }
            }
        }
    }
}
