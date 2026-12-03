package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.ContentProvider;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Dressroom-process side of the depth effect. The deepsky ObjectCapture SDK ships inside
 * Dressroom (not SystemUI), so segmentation runs there, on request.
 *
 * <p>Entry point: {@code DressRoomProvider} (exported, guarded by WRITE_SECURE_SETTINGS, which
 * SystemUI holds). A {@code call(METHOD, identity, null)} on it is answered here before the
 * provider sees it; any other method goes to Dressroom untouched. The caller must be SystemUI's uid.
 * The image is the lock wallpaper projected onto the display exactly like the glass backdrop
 * ({@link ManagerBackdrop}), so the mask needs no further alignment. Reply: an 8-bit coverage mask
 * (deflated) with its size; one result is cached per identity. Nothing of the image or the mask is
 * logged.</p>
 */
public final class DepthProducer {
    public static final String PACKAGE = "com.samsung.android.app.dressroom";
    static final String AUTHORITY = "com.samsung.android.app.dressroom.provider";
    static final String PROVIDER = "com.samsung.android.app.dressroom.provider.DressRoomProvider";
    static final String METHOD = "oulg.clock.subjectMask";
    /**
     * Wallpaper frame broker: SystemUI's own call to the Samsung Wallpaper Live provider needs a
     * signature permission its manifest does not request; Dressroom (system uid) holds it. The
     * reply is the live provider's own reply (an image file descriptor), passed through.
     */
    static final String METHOD_FRAME = "oulg.clock.wallpaperFrame";
    /**
     * Rotating collections (round 12): SystemUI sends the settled capture of the scene on screen
     * (JPEG, mask resolution, wallpaper layers only) and the subject is segmented from exactly that
     * image, so texture and mask are the same photo. Nothing of it is stored or logged.
     */
    static final String METHOD_IMAGE = "oulg.clock.subjectMaskOf";
    static final String CAPTURE = "com.samsung.android.app.sdk.deepsky.objectcapture.ObjectCaptureProvider";
    /** Mask resolution relative to the display: half, as a compromise of segmentation cost and edge. */
    static final float SCALE = .5f;
    private static final String TAG = "OULG_CLOCK";

    private static final android.os.Handler CLOSER = new android.os.Handler(android.os.Looper.getMainLooper());
    private static String cachedIdentity;
    private static Bundle cached;
    private static boolean installed;

    public static synchronized void install(ClassLoader dressroom) {
        if (installed) return;
        installed = true;
        // Before any activity or SDK call of the process: the module segments only on an engine
        // the gate has seen idle (EngineOwnership).
        DressroomEngineGate.install(dressroom);
        try {
            XposedHelpers.findAndHookMethod(ContentProvider.class, "call", String.class, String.class, String.class,
                    Bundle.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            if (!PROVIDER.equals(p.thisObject.getClass().getName())) return;
                            Context context = ((ContentProvider) p.thisObject).getContext();
                            if (METHOD.equals(p.args[1])) p.setResult(answer(context, dressroom, (String) p.args[2]));
                            else if (METHOD_FRAME.equals(p.args[1])) p.setResult(frame(context, (Bundle) p.args[3]));
                            else if (METHOD_IMAGE.equals(p.args[1])) p.setResult(ofImage(context, dressroom, (Bundle) p.args[3]));
                        }
                    });
            // DressRoomProvider overrides the 3-argument call(); hook it too in case a caller path
            // reaches it without the base 4-argument method.
            XposedHelpers.findAndHookMethod(PROVIDER, dressroom, "call", String.class, String.class, Bundle.class,
                    new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) {
                            Context context = ((ContentProvider) p.thisObject).getContext();
                            if (METHOD.equals(p.args[0])) p.setResult(answer(context, dressroom, (String) p.args[1]));
                            else if (METHOD_FRAME.equals(p.args[0])) p.setResult(frame(context, (Bundle) p.args[2]));
                            else if (METHOD_IMAGE.equals(p.args[0])) p.setResult(ofImage(context, dressroom, (Bundle) p.args[2]));
                        }
                    });
            Log.i(TAG, "CLOCK_DEPTH_PRODUCER installed");
        } catch (RuntimeException | LinkageError e) {
            Log.i(TAG, "CLOCK_DEPTH_PRODUCER unavailable " + e.getClass().getSimpleName());
        }
    }

    static Bundle error(String reason) {
        Bundle b = new Bundle();
        b.putString("error", reason);
        return b;
    }

    static boolean fromSystemUi(Context context) {
        String[] callers = context.getPackageManager().getPackagesForUid(Binder.getCallingUid());
        boolean systemUi = false;
        if (callers != null) for (String c : callers) systemUi |= "com.android.systemui".equals(c);
        return systemUi;
    }

    /** Broker: the live provider's lock frame, for SystemUI only; only which/user/purpose pass. */
    private static Bundle frame(Context context, Bundle extras) {
        if (context == null) return error("noContext");
        if (!fromSystemUi(context)) return error("caller");
        if (extras == null) return error("noExtras");
        Bundle request = LiveWallpaperShot.extras(extras.getInt("which", LiveWallpaperShot.LOCK_MAIN),
                extras.getInt("user_id", 0), String.valueOf(extras.getString("purpose", LiveWallpaperShot.PURPOSE_SURFACE)));
        long token = Binder.clearCallingIdentity();
        try {
            Bundle reply = LiveWallpaperShot.resolver(context).call(LiveWallpaperShot.AUTHORITY, LiveWallpaperShot.METHOD,
                    request);
            if (reply == null) return error("noFrame");
            // The reply is marshalled after this returns (the descriptor is duplicated into it);
            // Dressroom's own copy is closed shortly after, so no descriptor leaks per frame.
            android.os.ParcelFileDescriptor mine = LiveWallpaperShot.descriptor(reply);
            if (mine != null) CLOSER.postDelayed(() -> {
                try {
                    mine.close();
                } catch (java.io.IOException ignored) {
                    // Already closed.
                }
            }, 10_000L);
            return reply;
        } catch (RuntimeException e) {
            return error("live:" + e.getClass().getSimpleName());
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static synchronized Bundle answer(Context context, ClassLoader loader, String identity) {
        if (context == null) return error("noContext");
        if (!fromSystemUi(context)) return error("caller");
        if (identity != null && identity.equals(cachedIdentity) && cached != null) return cached;
        long token = Binder.clearCallingIdentity();
        try {
            Bundle result = segment(context, loader);
            if (!result.containsKey("error")) {
                cachedIdentity = identity;
                cached = result;
            }
            return result;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static synchronized Bundle ofImage(Context context, ClassLoader loader, Bundle extras) {
        if (context == null) return error("noContext");
        if (!fromSystemUi(context)) return error("caller");
        if (extras == null) return error("noExtras");
        byte[] jpeg = extras.getByteArray("image");
        int dw = extras.getInt("displayWidth"), dh = extras.getInt("displayHeight");
        if (jpeg == null || jpeg.length > 900_000 || dw <= 0 || dh <= 0) return error("badImage");
        Bitmap decoded = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (decoded == null) return error("badImage");
        long token = Binder.clearCallingIdentity();
        try {
            Bitmap image = decoded.copy(Bitmap.Config.ARGB_8888, false);
            decoded.recycle();
            try {
                return segmentImage(context, loader, image, new int[] {dw, dh}, "capture:scene");
            } finally {
                image.recycle();
            }
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static Bundle segment(Context context, ClassLoader loader) {
        ManagerBackdrop source = new ManagerBackdrop(context);
        int[] display = source.surfaceSize();
        if (display == null) return error("noDisplay");
        int w = Math.max(1, Math.round(display[0] * SCALE)), h = Math.max(1, Math.round(display[1] * SCALE));
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            String route = source.drawNative(image);
            if (route == null || route.startsWith("!")) {
                // Samsung Wallpaper Live (e.g. layered, type 7): its engine's frame, placed on the
                // display like the glass backdrop places it (centred surface).
                String live = liveFrame(context, image, display);
                if (live == null) return error("wallpaper:" + route);
                route = live;
            }
            // R22 luminance audit: aggregates of the photo as drawn here (native = the original;
            // live = the engine's frame), returned with the mask or its failure. Metadata only.
            int[] px = new int[w * h];
            image.getPixels(px, 0, w, 0, 0, w, h);
            float[] luma = LockBackdropSource.signature(px, w, h);
            Bundle reply = segmentImage(context, loader, image, display, route);
            reply.putFloatArray("luma", luma);
            reply.putString("lumaRoute", route);
            return reply;
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            return error("capture:" + e.getClass().getSimpleName());
        } finally {
            image.recycle();
        }
    }

    /** Segments one display-space image (mask resolution) into the reply bundle. */
    private static Bundle segmentImage(Context context, ClassLoader loader, Bitmap image, int[] display, String route) {
        int w = image.getWidth(), h = image.getHeight();
        try {
            // R22: the landscape mask is made for every photo, people included, and travels beside
            // ObjectCapture's (independent masks, one segmentation per photo; SystemUI picks by mode).
            SkySegmentation.Result landscape = landscape(image);
            List<ObjectCaptureContract.Subject> subjects;
            try {
                subjects = new ObjectCaptureContract(loader).segment(context.getApplicationContext(), image);
            } catch (ObjectCaptureContract.Failure f) {
                Log.i(TAG, "CLOCK_DEPTH_PRODUCER failure=" + f.getMessage());
                // R21 landscape Depth: no subject (a landscape): the sky/ground border, locally.
                if (f.getMessage().contains("noSubject")) {
                    Bundle sky = sky(context, loader, image, display, route, landscape);
                    if (sky != null) return sky;
                }
                return error(f.stage + ":" + f.getMessage().substring(f.stage.length() + 1));
            }
            byte[] mask = new byte[w * h];
            for (ObjectCaptureContract.Subject subject : subjects) {
                byte[] part = SubjectMask.fromCutout(subject.cutout(), subject.bounds(), w, h);
                for (int i = 0; i < mask.length; i++) if ((part[i] & 0xff) > (mask[i] & 0xff)) mask[i] = part[i];
            }
            float covered = SubjectMask.coverage(mask);
            if (covered <= 0f) return error("invalidMask:empty");
            if (covered > .95f) return error("invalidMask:fullFrame");
            Bundle b = new Bundle();
            b.putInt("width", w);
            b.putInt("height", h);
            b.putInt("displayWidth", display[0]);
            b.putInt("displayHeight", display[1]);
            b.putByteArray("mask", SubjectMask.deflate(mask));
            b.putString("route", "objectCapture+" + route);
            b.putFloat("coverage", covered);
            putLandscape(b, landscape, route);
            SemanticProbe.detect(context, loader, image, b);
            Log.i(TAG, "CLOCK_SEMANTIC " + b.getString(SemanticProbe.STATUS));
            return b;
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            return error("capture:" + e.getClass().getSimpleName());
        }
    }

    /** The sky/horizon segmentation of one photo (null: no confident sky), logged once. */
    private static SkySegmentation.Result landscape(Bitmap image) {
        int w = image.getWidth(), h = image.getHeight();
        long t0 = android.os.SystemClock.uptimeMillis();
        int[] px = new int[w * h];
        image.getPixels(px, 0, w, 0, 0, w, h);
        SkySegmentation.Result r = SkySegmentation.segment(px, w, h);
        long ms = android.os.SystemClock.uptimeMillis() - t0;
        Log.i(TAG, "CLOCK_DEPTH_PRODUCER sky " + (r == null ? "none" : r.why() + " confidence=" + r.confidence()) + " ms=" + ms);
        return r;
    }

    /** The landscape border beside another mask: per mask column, subpixel rows. */
    private static void putLandscape(Bundle b, SkySegmentation.Result r, String route) {
        if (r == null) return;
        float covered = SubjectMask.coverage(r.mask());
        if (covered <= 0f || covered > .95f) return;
        b.putFloatArray("skyBorder", r.border());
        b.putString("skyRoute", "sky+" + route);
    }

    /** Landscape: the ground (mountains, buildings, trees) as the subject, the sky behind the clock. */
    private static Bundle sky(Context context, ClassLoader loader, Bitmap image, int[] display, String route,
            SkySegmentation.Result r) {
        int w = image.getWidth(), h = image.getHeight();
        if (r == null) return null;
        float covered = SubjectMask.coverage(r.mask());
        if (covered <= 0f || covered > .95f) return null;
        Bundle b = new Bundle();
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("displayWidth", display[0]);
        b.putInt("displayHeight", display[1]);
        b.putByteArray("mask", SubjectMask.deflate(r.mask()));
        b.putString("route", "sky+" + route);
        b.putFloat("coverage", covered);
        putLandscape(b, r, route);
        SemanticProbe.detect(context, loader, image, b);
        return b;
    }

    /** The live engine's frame (fresh render first: no dim) drawn into a display-space image. */
    static String liveFrame(Context context, Bitmap image, int[] display) {
        for (String purpose : new String[] {LiveWallpaperShot.PURPOSE_RENDER, LiveWallpaperShot.PURPOSE_SURFACE}) {
            Bitmap frame;
            try {
                frame = LiveWallpaperShot.decode(LiveWallpaperShot.descriptor(LiveWallpaperShot.resolver(context).call(
                        LiveWallpaperShot.AUTHORITY, LiveWallpaperShot.METHOD, LiveWallpaperShot.extras(
                                LiveWallpaperShot.LOCK_MAIN, android.os.Process.myUserHandle().hashCode(), purpose))), 1);
            } catch (RuntimeException e) {
                frame = null;
            }
            if (frame == null) continue;
            try {
                placeOnDisplay(frame, image, display[0], display[1], LiveBackdrop.OFFSET);
                if (LockBackdropSource.covered(image)) return "live:" + purpose;
            } finally {
                frame.recycle();
            }
        }
        return null;
    }

    /** A surface image placed on the display (surface origin from the offsets), scaled into image. */
    static void placeOnDisplay(Bitmap surface, Bitmap image, int displayW, int displayH, float offset) {
        int[] origin = LockBackdropSource.surfaceOrigin(surface.getWidth(), surface.getHeight(), displayW, displayH,
                new float[] {offset, offset});
        android.graphics.Canvas c = new android.graphics.Canvas(image);
        c.scale(image.getWidth() / (float) displayW, image.getHeight() / (float) displayH);
        c.drawBitmap(surface, origin[0], origin[1], new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
    }


    private DepthProducer() {}
}
