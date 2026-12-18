package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import io.github.igorcv88.oneuiliquidglass.glass.LayerCapture;
import java.util.function.BooleanSupplier;

/**
 * Backdrop route D: the composited layers below every SystemUI window ({@link LayerCapture}), i.e.
 * the wallpaper as SurfaceFlinger shows it, whatever service draws it. Display space, so the
 * texture is the display (origin 0). Taken once per wallpaper identity and display size, only on
 * the shown, unlocked-transition-free lock screen, and reused while that identity holds: no capture
 * per frame. Secure frames are refused. Full refraction (the texture feeds GlyphGlass).
 */
final class CaptureBackdrop implements LockBackdropSource.Engine {
    interface Capturer {
        LayerCapture.Result capture(int displayId, Rect crop, float scale);
    }

    static final long TIMEOUT_MS = 600;
    /** Two captures this far apart must agree before a frame is accepted (round 12). */
    static final long SETTLE_MS = 300;
    static final int SETTLE_TRIES = 4;
    /** Mean absolute luminance difference (0..255) on the 24x52 probe below which two captures agree. */
    static final float SETTLED = 3f;

    interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    private final Context context;
    private final BooleanSupplier ready;
    private final Capturer capturer;
    Sleeper sleeper = Thread::sleep;
    /** Scene token as read by this engine (tests replace it). */
    java.util.function.Supplier<String> scene;
    /** Whether the wallpaper is a rotating collection (stability is then mandatory). */
    BooleanSupplier rotating = () -> false;
    private String idCache;
    private long idAt;
    /** Last capture latency, for the route log. */
    volatile long lastMs = -1;

    CaptureBackdrop(Context context, BooleanSupplier ready, Capturer capturer) {
        this.context = context;
        this.ready = ready;
        this.capturer = capturer;
        this.scene = () -> WallpaperScene.token(context);
    }

    static CaptureBackdrop of(Context context, BooleanSupplier ready) {
        return new CaptureBackdrop(context, ready, (display, crop, scale) ->
                LayerCapture.belowProcess(display, crop, scale, TIMEOUT_MS));
    }

    @Override public boolean mainLock() { return true; }
    @Override public boolean visible() { return false; }
    @Override public boolean alive() { return true; }
    @Override public boolean preview() { return false; }
    @Override public float[] wallpaperOffsets() { return new float[] {0f, 0f}; }
    @Override public boolean transforming() { return false; }
    @Override public String stateKey() { return "capture"; }

    @Override public String wallpaperIdentity() {
        long now = SystemClock.uptimeMillis();
        if (idCache != null && now - idAt < 1000) return idCache + ":" + WallpaperScene.token(context);
        String id;
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            id = "cap:" + wm.getWallpaperId(WallpaperManager.FLAG_LOCK) + ":" + wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
        } catch (RuntimeException e) {
            id = "cap:unknown";
        }
        idCache = id;
        idAt = now;
        return id + ":" + WallpaperScene.token(context);
    }

    void forgetIdentity() {
        idCache = null;
    }

    @Override public int[] surfaceSize() {
        android.hardware.display.DisplayManager dm = context.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display display = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
        if (display == null) return null;
        android.graphics.Point real = new android.graphics.Point();
        display.getRealSize(real);
        return real.x > 0 && real.y > 0 ? new int[] {real.x, real.y} : null;
    }

    /**
     * The first capture after a wake or a scene change may still show the previous photo (the new
     * one is presented a few frames later): a frame is accepted only when two captures SETTLE_MS
     * apart agree and the scene token did not change in between. A rotating collection never takes
     * an unsettled frame; other wallpapers take the last one after SETTLE_TRIES (subtle animation).
     */
    /** Used directly (not through a fallback): the check is the same settled capture. */
    @Override public String checkNative(Bitmap target) {
        return drawNative(target);
    }

    @Override public String drawNative(Bitmap target) {
        return drawNative(target, null);
    }

    /** Depth requests are bound to a specific scene; do not restart into a different one. */
    String drawNative(Bitmap target, String expectedScene) {
        if (!ready.getAsBoolean()) return "!capture:notOnLockScreen";
        int[] size = surfaceSize();
        if (size == null) return "!capture:noDisplay";
        String sceneBefore = scene.get();
        if (expectedScene != null && !expectedScene.equals(sceneBefore)) return "!capture:sceneChanged";
        // Round 16f: read the wallpaper type on every capture (worker thread). It was read only on an
        // unsettled capture or by the depth producer, so with Depth off a static wallpaper without a
        // scene id (type 7 layered) stayed "unknown" and the wake epoch advanced on every screen-on:
        // a new identity per wake, no reusable texture, ~800 ms of native body on every wake.
        boolean rotatingNow = rotating.getAsBoolean();
        long t0 = SystemClock.uptimeMillis();
        Bitmap previous = null;
        float[] previousProbe = null;
        try {
            for (int i = 0; i < SETTLE_TRIES; i++) {
                if (i > 0) {
                    try {
                        sleeper.sleep(SETTLE_MS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return "!capture:interrupted";
                    }
                    if (!ready.getAsBoolean()) return "!capture:notOnLockScreen";
                }
                // The generic backdrop follows scene changes; only bound Depth requests
                // need an extra uncached fence immediately before each capture.
                String beforeShot = expectedScene != null ? scene.get() : sceneBefore;
                if (expectedScene != null && !expectedScene.equals(beforeShot)) return "!capture:sceneChanged";
                Bitmap soft = shoot(size, target.getWidth() / (float) size[0]);
                if (soft == null) return "!capture:" + lastError;
                float[] probe = probe(soft);
                String sceneNow = scene.get();
                // A generic capture can also finish after the lock screen has gone away.
                // Never let that result become the settled pair or the final static fallback.
                if (!ready.getAsBoolean()) {
                    soft.recycle();
                    ClockHooks.trace("CLOCK_CAPTURE", "reject=lostReadiness", "try=" + (i + 1)
                            + " bound=" + (expectedScene != null) + " ms=" + (SystemClock.uptimeMillis() - t0));
                    return expectedScene == null ? "!capture:notOnLockScreen" : "!capture:sceneChanged";
                }
                if (expectedScene != null && !expectedScene.equals(sceneNow)) {
                    soft.recycle();
                    return "!capture:sceneChanged";
                }
                if (!sceneNow.equals(sceneBefore) || !sceneNow.equals(beforeShot)) {
                    // The shot spans two identities. It cannot serve as the final static fallback.
                    if (i == SETTLE_TRIES - 1) {
                        soft.recycle();
                        ClockHooks.trace("CLOCK_CAPTURE", "reject=sceneChanged", "try=" + (i + 1));
                        return "!capture:sceneChanged";
                    }
                    // Require another matching capture for the new identity.
                    sceneBefore = sceneNow;
                    if (previous != null) previous.recycle();
                    previous = soft;
                    previousProbe = probe;
                    continue;
                }
                if (previousProbe != null && difference(previousProbe, probe) < SETTLED) {
                    draw(soft, target);
                    soft.recycle();
                    lastMs = SystemClock.uptimeMillis() - t0;
                    ClockHooks.trace("CLOCK_CAPTURE", "settled tries=" + (i + 1), "scene=" + sceneNow + " ms=" + lastMs);
                    return "capture:belowSystemUi";
                }
                if (previous != null) previous.recycle();
                previous = soft;
                previousProbe = probe;
            }
            lastMs = SystemClock.uptimeMillis() - t0;
            if (rotatingNow || previous == null) {
                ClockHooks.trace("CLOCK_CAPTURE", "unsettled tries=" + SETTLE_TRIES, "scene=" + sceneBefore + " refused");
                return "!capture:unsettled";
            }
            ClockHooks.trace("CLOCK_CAPTURE", "staticFallback tries=" + SETTLE_TRIES, "ms=" + lastMs);
            draw(previous, target);
            return "capture:belowSystemUi";
        } finally {
            if (previous != null && !previous.isRecycled()) previous.recycle();
        }
    }

    private volatile String lastError = "unknown";

    /** One capture as a software bitmap, or null (lastError set). */
    private Bitmap shoot(int[] size, float scale) {
        LayerCapture.Result r = capturer.capture(android.view.Display.DEFAULT_DISPLAY, new Rect(0, 0, size[0], size[1]), scale);
        if (r == null || r.bitmap() == null) {
            lastError = r == null ? "unknown" : r.error();
            return null;
        }
        Bitmap shot = r.bitmap();
        if (shot.getConfig() != Bitmap.Config.HARDWARE) return shot;
        Bitmap soft = shot.copy(Bitmap.Config.ARGB_8888, false);
        shot.recycle();
        if (soft == null) lastError = "readback";
        return soft;
    }

    private static void draw(Bitmap soft, Bitmap target) {
        new Canvas(target).drawBitmap(soft, new Rect(0, 0, soft.getWidth(), soft.getHeight()),
                new Rect(0, 0, target.getWidth(), target.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
    }

    /** 24x52 luminance probe. */
    static float[] probe(Bitmap b) {
        Bitmap small = Bitmap.createScaledBitmap(b, 24, 52, true);
        float[] out = new float[24 * 52];
        int[] px = new int[out.length];
        small.getPixels(px, 0, 24, 0, 0, 24, 52);
        if (small != b) small.recycle();
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            out[i] = .2126f * ((c >> 16) & 255) + .7152f * ((c >> 8) & 255) + .0722f * (c & 255);
        }
        return out;
    }

    static float difference(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += Math.abs(a[i] - b[i]);
        return (float) (sum / a.length);
    }

    @Override public String copySurface(Bitmap target) {
        return "!capture:noSurface";
    }
}
