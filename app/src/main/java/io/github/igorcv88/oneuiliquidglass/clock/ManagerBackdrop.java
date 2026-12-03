package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Display;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Lock wallpaper source that does not need a SystemUI {@code ImageEngine}.
 *
 * <p>Samsung's {@code ImageWallpaper.IntegratedEngine} only creates an {@code ImageEngine} for
 * wallpaper type 0. Other types run Multipack, Motion, Animated, Gif or Video engines, so after a
 * wallpaper change, or after a SystemUI restart on such a wallpaper, no ImageEngine registers.
 * Without this route the clock never got a backdrop. This route reads the image the way the native
 * {@code WallpaperManagerImageSupplier.getWallpaperImage} does (DZIF, decompiled):
 * <ul>
 *   <li>wallpaper extras with {@code cropHints} (Gson {@code List<Rect>}): the original file
 *   ({@code getWallpaperFile(which, user, false, 0)}) plus those hints;</li>
 *   <li>otherwise the cropped bitmap ({@code getBitmapAsUser(user, false, which, false)}) with one
 *   full-image hint.</li>
 * </ul>
 * Projection onto the display is the native {@code drawFrameOnCanvas} transform
 * ({@link NativeProjection}: nearest-aspect hint, cover fit, rounded centring), not an assumed
 * centre crop. Animated types (motion, animated, gif, video) are refused: their surface does not
 * show a still image.</p>
 */
// Runs inside SystemUI and Dressroom, which hold READ_WALLPAPER_INTERNAL; the which values are the
// framework FLAG_SYSTEM/FLAG_LOCK chosen at runtime.
@android.annotation.SuppressLint({"MissingPermission", "WrongConstant"})
final class ManagerBackdrop implements LockBackdropSource.Engine {
    static final int FLAG_SYSTEM = 1, FLAG_LOCK = 2, MODE_MAIN = 4;
    /** semGetWallpaperType values whose surface is a still image (image, multipack, unknown). */
    static boolean stillType(int type) {
        return type == 0 || type == 3 || type == 1000 || type < 0;
    }

    private final Context context;
    private String idCache;
    private long idAt;

    ManagerBackdrop(Context context) {
        this.context = context;
    }

    static Context systemContext() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            return (Context) thread.getMethod("currentApplication").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private WallpaperManager manager() {
        return WallpaperManager.getInstance(context);
    }

    /** Lock wallpaper's own which, or the system one when the lock screen shows the home image. */
    int which() {
        return manager().getWallpaperId(FLAG_LOCK) >= 0 ? FLAG_LOCK : FLAG_SYSTEM;
    }

    int type(int which) {
        try {
            Method m = WallpaperManager.class.getMethod("semGetWallpaperType", int.class);
            return (int) m.invoke(manager(), which | MODE_MAIN);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return -1;
        }
    }

    @Override public boolean mainLock() { return true; }
    @Override public boolean visible() { return false; }
    @Override public boolean alive() { return true; }
    @Override public boolean preview() { return false; }
    /** Rendered at display size, so the surface is the display: no offset to apply. */
    @Override public float[] wallpaperOffsets() { return new float[] {0f, 0f}; }
    @Override public boolean transforming() { return false; }
    @Override public String stateKey() { return "manager"; }

    /** Lock and system wallpaper ids plus type: changes with every wallpaper change. Cached 1 s. */
    @Override public String wallpaperIdentity() {
        long now = SystemClock.uptimeMillis();
        if (idCache != null && now - idAt < 1000) return idCache + ":" + WallpaperScene.token(context);
        String id;
        try {
            WallpaperManager wm = manager();
            int which = which();
            id = "mgr:" + wm.getWallpaperId(FLAG_LOCK) + ":" + wm.getWallpaperId(FLAG_SYSTEM) + ":t" + type(which);
        } catch (RuntimeException e) {
            id = "mgr:unknown";
        }
        idCache = id;
        idAt = now;
        return id + ":" + WallpaperScene.token(context);
    }

    void forgetIdentity() {
        idCache = null;
    }

    @Override public int[] surfaceSize() {
        DisplayManager dm = context.getSystemService(DisplayManager.class);
        Display display = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) return null;
        Point real = new Point();
        display.getRealSize(real);
        return real.x > 0 && real.y > 0 ? new int[] {real.x, real.y} : null;
    }

    /** Still image plus the native crop hints, in that image's pixels. */
    record Image(Bitmap bitmap, List<Rect> hints, float scale, String route) {}

    @Override public String drawNative(Bitmap target) {
        int[] surface = surfaceSize();
        if (surface == null) return "!manager:noDisplay";
        int which;
        try {
            which = which();
        } catch (RuntimeException e) {
            return "!manager:" + e.getClass().getSimpleName();
        }
        int type = type(which);
        WallpaperScene.lockType(type);
        if (!stillType(type)) return "!manager:animatedType" + type;
        // A rotating collection keeps its ids while the photo changes; the stored image (cropped or
        // file) cannot be proven to be the photo on screen now, so this route declines and the
        // capture route (what SurfaceFlinger shows) serves it.
        if (WallpaperScene.rotating(type)) return "!manager:rotatingUnproven";
        Image image;
        try {
            image = load(which, surface[0], surface[1]);
        } catch (RuntimeException | OutOfMemoryError e) {
            return "!manager:" + e.getClass().getSimpleName();
        }
        if (image == null) return "!manager:noImage";
        try {
            return draw(image, target, surface[0], surface[1]) ? image.route() : "!manager:projection";
        } finally {
            image.bitmap().recycle();
        }
    }

    /** Surface-space projection drawn into a texture scaled to {@code target}. */
    static boolean draw(Image image, Bitmap target, int surfaceWidth, int surfaceHeight) {
        Matrix matrix = NativeProjection.matrix(image.bitmap().getWidth(), image.bitmap().getHeight(),
                image.hints(), image.scale(), surfaceWidth, surfaceHeight);
        if (matrix == null) return false;
        matrix.postScale(target.getWidth() / (float) surfaceWidth, target.getHeight() / (float) surfaceHeight);
        Canvas canvas = new Canvas(target);
        canvas.drawBitmap(image.bitmap(), matrix, new Paint(Paint.FILTER_BITMAP_FLAG));
        return true;
    }

    private Image load(int which, int width, int height) {
        int user = android.os.Process.myUserHandle().hashCode();
        List<Rect> hints = null;
        for (int w : new int[] {which | MODE_MAIN, which}) {
            hints = parseCropHints(extras(w, user));
            if (hints != null && !hints.isEmpty()) break;
        }
        if (hints != null && !hints.isEmpty()) {
            Image original = original(which, user, hints, width, height);
            if (original != null) return original;
        }
        Bitmap cropped = cropped(which, user);
        if (cropped != null) return full(cropped, "manager:cropped");
        try (ParcelFileDescriptor file = manager().getWallpaperFile(which)) {
            Bitmap decoded = file == null ? null : BitmapFactory.decodeFileDescriptor(file.getFileDescriptor());
            if (decoded != null) return full(decoded, "manager:file");
        } catch (java.io.IOException | RuntimeException e) {
            // Next route.
        }
        return null;
    }

    private static Image full(Bitmap bitmap, String route) {
        List<Rect> hints = new ArrayList<>(1);
        hints.add(new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight()));
        return new Image(bitmap, hints, 1f, route);
    }

    private String extras(int which, int user) {
        try {
            Method m = WallpaperManager.class.getMethod("getWallpaperExtras", int.class, int.class);
            Object bundle = m.invoke(manager(), which, user);
            return bundle instanceof Bundle b ? b.getString("cropHints") : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** Original image, decoded at a power-of-two reduction that still covers the display. */
    private Image original(int which, int user, List<Rect> hints, int width, int height) {
        try {
            Method m = WallpaperManager.class.getMethod("getWallpaperFile", int.class, int.class, boolean.class,
                    int.class);
            try (ParcelFileDescriptor file = (ParcelFileDescriptor) m.invoke(manager(), which, user, false, 0)) {
                if (file == null) return null;
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFileDescriptor(file.getFileDescriptor(), null, bounds);
                Rect hint = NativeProjection.nearestHint(width, height, hints);
                int sample = sampleSize(hint == null ? bounds.outWidth : hint.width(),
                        hint == null ? bounds.outHeight : hint.height(), width, height);
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample;
                android.system.Os.lseek(file.getFileDescriptor(), 0, android.system.OsConstants.SEEK_SET);
                Bitmap bitmap = BitmapFactory.decodeFileDescriptor(file.getFileDescriptor(), null, options);
                if (bitmap == null) return null;
                float scale = bounds.outWidth > 0 ? bitmap.getWidth() / (float) bounds.outWidth : 1f / sample;
                return new Image(bitmap, hints, scale, "manager:intelligent");
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | java.io.IOException
                | android.system.ErrnoException e) {
            return null;
        }
    }

    /** Largest power of two that keeps the cropped source at least the display size. */
    static int sampleSize(int sourceWidth, int sourceHeight, int width, int height) {
        int sample = 1;
        while (sourceWidth / (sample * 2) >= width && sourceHeight / (sample * 2) >= height) sample *= 2;
        return sample;
    }

    private Bitmap cropped(int which, int user) {
        try {
            Method m = WallpaperManager.class.getMethod("getBitmapAsUser", int.class, boolean.class, int.class,
                    boolean.class);
            Object bitmap = m.invoke(manager(), user, false, which, false);
            return bitmap instanceof Bitmap b ? b.copy(Bitmap.Config.ARGB_8888, false) : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        } finally {
            try {
                manager().forgetLoadedWallpaper();
            } catch (RuntimeException ignored) {
                // Cache release only.
            }
        }
    }

    /** Samsung's cropHints extra: a Gson {@code List<Rect>}; null if absent or unreadable. */
    static List<Rect> parseCropHints(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONArray array = new JSONArray(json);
            List<Rect> hints = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                Rect r = new Rect(o.getInt("left"), o.getInt("top"), o.getInt("right"), o.getInt("bottom"));
                if (!r.isEmpty()) hints.add(r);
            }
            return hints;
        } catch (org.json.JSONException | RuntimeException e) {
            return null;
        }
    }

    @Override public String copySurface(Bitmap target) {
        return "!manager:noSurface";
    }
}
