package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/**
 * Lock wallpaper served by Samsung Wallpaper Live (LayeredWallpaperService and the other
 * UnifiedWallpaperService engines: wallpaper types 7, 5, 8, 1000 on that component). Its frame is
 * requested from the running engine through {@link LiveWallpaperShot}: the engine's own surface,
 * at surface size, so the texture is the surface and the usual surface placement applies.
 *
 * <p>Routes, in order, each validated by its content (opaque coverage) before it is used:
 * <ol>
 *   <li>the provider directly from SystemUI (platform signature);</li>
 *   <li>through Dressroom ({@link DepthProducer#METHOD_FRAME}), which runs as the system uid and
 *   already holds the provider's signature permission, when SystemUI's call is refused;</li>
 * </ol>
 * each first with the displayed surface (dimming included), then with the engine's fresh render.</p>
 *
 * <p>Placement: the live engine's wallpaper offsets are not readable from SystemUI. The surface is
 * placed centred (offset 0.5), which is what the lock ImageEngine reported on this device
 * (round 6: offsets [0.5, 0.5], 1442-wide surface at -1). Logged with the route.</p>
 */
final class LiveBackdrop implements LockBackdropSource.Engine {
    static final float OFFSET = .5f;

    private final Context context;
    private final LiveWallpaperShot.Caller direct, broker;
    private String idCache;
    private long idAt;
    private int[] lastSize;
    /** Last failure per route, for the producer's rejection reason. */
    final List<String> failures = new ArrayList<>();

    LiveBackdrop(Context context, LiveWallpaperShot.Caller direct, LiveWallpaperShot.Caller broker) {
        this.context = context;
        this.direct = direct;
        this.broker = broker;
    }

    static LiveBackdrop of(Context context) {
        LiveWallpaperShot.Caller resolver = LiveWallpaperShot.resolver(context);
        return new LiveBackdrop(context, resolver, (authority, method, extras) ->
                resolver.call(DepthProducer.AUTHORITY, DepthProducer.METHOD_FRAME, extras));
    }

    /** Whether the lock screen's wallpaper is a Samsung Wallpaper Live component. */
    @android.annotation.SuppressLint("MissingPermission")
    boolean applicable() {
        if (android.os.Build.VERSION.SDK_INT < 34) return false;
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            WallpaperInfo info = wm.getWallpaperInfo(WallpaperManager.FLAG_LOCK);
            return info != null && LiveWallpaperShot.PACKAGE.equals(info.getPackageName());
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override public boolean mainLock() { return true; }
    @Override public boolean visible() { return false; }
    @Override public boolean alive() { return true; }
    @Override public boolean preview() { return false; }
    @Override public float[] wallpaperOffsets() { return new float[] {OFFSET, OFFSET}; }
    @Override public boolean transforming() { return false; }
    @Override public String stateKey() { return "live"; }

    @Override public String wallpaperIdentity() {
        long now = SystemClock.uptimeMillis();
        if (idCache != null && now - idAt < 1000) return idCache + ":" + WallpaperScene.token(context);
        String id;
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            id = "live:" + wm.getWallpaperId(WallpaperManager.FLAG_LOCK) + ":" + wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
        } catch (RuntimeException e) {
            id = "live:unknown";
        }
        if (idCache != null && !idCache.equals(id)) lastSize = null;
        idCache = id;
        idAt = now;
        return id + ":" + WallpaperScene.token(context);
    }

    void forgetIdentity() {
        idCache = null;
        lastSize = null;
    }

    /** The engine's surface size once a frame was read; the display size before that. */
    @Override public int[] surfaceSize() {
        if (lastSize != null) return lastSize;
        android.hardware.display.DisplayManager dm = context.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display display = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
        if (display == null) return null;
        android.graphics.Point real = new android.graphics.Point();
        display.getRealSize(real);
        return real.x > 0 && real.y > 0 ? new int[] {real.x, real.y} : null;
    }

    @Override public String drawNative(Bitmap target) {
        failures.clear();
        int user = android.os.Process.myUserHandle().hashCode();
        String[][] routes = {{"direct", LiveWallpaperShot.PURPOSE_SURFACE}, {"direct", LiveWallpaperShot.PURPOSE_RENDER},
                {"dressroom", LiveWallpaperShot.PURPOSE_SURFACE}, {"dressroom", LiveWallpaperShot.PURPOSE_RENDER}};
        boolean directRefused = false;
        for (String[] route : routes) {
            boolean viaBroker = route[0].equals("dressroom");
            if (!viaBroker && directRefused) continue;
            String name = "live:" + route[0] + ":" + (route[1].equals(LiveWallpaperShot.PURPOSE_RENDER) ? "render" : "surface");
            Bundle reply;
            try {
                reply = (viaBroker ? broker : direct).call(LiveWallpaperShot.AUTHORITY, LiveWallpaperShot.METHOD,
                        LiveWallpaperShot.extras(LiveWallpaperShot.LOCK_MAIN, user, route[1]));
            } catch (SecurityException e) {
                if (!viaBroker) directRefused = true;
                failures.add(name + ":refused");
                continue;
            } catch (RuntimeException e) {
                failures.add(name + ":" + e.getClass().getSimpleName());
                continue;
            }
            ParcelFileDescriptor fd = LiveWallpaperShot.descriptor(reply);
            if (fd == null) {
                failures.add(name + ":" + (reply == null ? "noReply" : reply.getString("error", "noImage")));
                continue;
            }
            int[] size = LiveWallpaperShot.size(fd);
            if (size == null) {
                failures.add(name + ":undecodable");
                closeQuietly(fd);
                continue;
            }
            int sample = 1;
            while (size[0] / (sample * 2) >= target.getWidth() && size[1] / (sample * 2) >= target.getHeight()) sample *= 2;
            Bitmap frame = LiveWallpaperShot.decode(fd, sample);
            if (frame == null) {
                failures.add(name + ":undecodable");
                continue;
            }
            try {
                target.eraseColor(0);
                draw(frame, target);
                if (!LockBackdropSource.covered(target)) {
                    failures.add(name + ":empty");
                    continue;
                }
                lastSize = size;
                return name;
            } finally {
                frame.recycle();
            }
        }
        return "!" + String.join(",", failures);
    }

    /** The surface image fills the texture (texture = surface, scaled). */
    static void draw(Bitmap frame, Bitmap target) {
        new Canvas(target).drawBitmap(frame, new Rect(0, 0, frame.getWidth(), frame.getHeight()),
                new Rect(0, 0, target.getWidth(), target.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
    }

    private static void closeQuietly(ParcelFileDescriptor fd) {
        try {
            fd.close();
        } catch (java.io.IOException ignored) {
            // Already closed.
        }
    }

    @Override public String copySurface(Bitmap target) {
        return "!live:noSurfaceAccess";
    }
}
