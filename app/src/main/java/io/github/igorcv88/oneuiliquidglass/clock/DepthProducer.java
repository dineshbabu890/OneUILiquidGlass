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
    private static long cachedAt;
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
                            else if (METHOD_IMAGE.equals(p.args[1])) p.setResult(ofImage(context, dressroom, (String) p.args[2], (Bundle) p.args[3]));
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
                            else if (METHOD_IMAGE.equals(p.args[0])) p.setResult(ofImage(context, dressroom, (String) p.args[1], (Bundle) p.args[2]));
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
        long now = android.os.SystemClock.uptimeMillis();
        if (identity != null && identity.equals(cachedIdentity) && cached != null
                && (!"noSky".equals(cached.getString("skyStatus")) || now - cachedAt < 15_000L)) {
            Log.i(TAG, "CLOCK_DEPTH_CACHE producer hit key=" + Integer.toHexString(identity.hashCode())
                    + " sky=" + cached.getString("skyStatus") + " ageMs=" + (now - cachedAt));
            return cached;
        }
        Log.i(TAG, "CLOCK_DEPTH_CACHE producer miss key=" + Integer.toHexString(java.util.Objects.hashCode(identity)));
        long token = Binder.clearCallingIdentity();
        try {
            Bundle result = segment(context, loader, identity);
            if (!result.containsKey("error") && !"error".equals(result.getString("skyStatus"))
                    && !"error".equals(result.getString("subjectStatus"))) {
                cachedIdentity = identity;
                cached = result;
                cachedAt = android.os.SystemClock.uptimeMillis();
            }
            return result;
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static synchronized Bundle ofImage(Context context, ClassLoader loader, String identity, Bundle extras) {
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
                return segmentImage(context, loader, image, new int[] {dw, dh}, "capture:scene", identity);
            } finally {
                image.recycle();
            }
        } finally {
            Binder.restoreCallingIdentity(token);
        }
    }

    private static Bundle segment(Context context, ClassLoader loader, String identity) {
        ManagerBackdrop source = new ManagerBackdrop(context);
        int[] display = source.surfaceSize();
        if (display == null) return error("noDisplay");
        int w = Math.max(1, Math.round(display[0] * SCALE)), h = Math.max(1, Math.round(display[1] * SCALE));
        // Capture once in display projection. Subject segmentation keeps its previous half-size
        // input; only the landscape border is refined on the higher-resolution projected frame.
        float skyScale = skyScale(display[0], display[1]);
        Bitmap projected = null, image = null;
        try {
            try {
                projected = Bitmap.createBitmap(Math.max(w, Math.round(display[0] * skyScale)),
                        Math.max(h, Math.round(display[1] * skyScale)), Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError highResolutionUnavailable) {
                projected = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            }
            String route = source.drawNative(projected);
            if (route == null || route.startsWith("!")) {
                // Samsung Wallpaper Live (e.g. layered, type 7): its engine's frame, placed on the
                // display like the glass backdrop places it (centred surface).
                String live = liveFrame(context, projected, display);
                if (live == null) return error("wallpaper:" + route);
                route = live;
            }
            image = Bitmap.createScaledBitmap(projected, w, h, true);
            // R22 luminance audit: aggregates of the photo as drawn here (native = the original;
            // live = the engine's frame), returned with the mask or its failure. Metadata only.
            int[] px = new int[w * h];
            image.getPixels(px, 0, w, 0, 0, w, h);
            float[] luma = LockBackdropSource.signature(px, w, h);
            Bundle reply = segmentImage(context, loader, image, projected, display, route, identity);
            reply.putFloatArray("luma", luma);
            reply.putString("lumaRoute", route);
            return reply;
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            return error("capture:" + e.getClass().getSimpleName());
        } finally {
            if (image != null && image != projected) image.recycle();
            if (projected != null) projected.recycle();
        }
    }

    // Bound the projected sky image to one 1440x3120 frame (about 18 MB ARGB).
    static float skyScale(int width, int height) {
        return (float) Math.min(1.0, Math.sqrt(4_500_000.0 / Math.max(1.0, (double) width * height)));
    }

    /** Both layers refer to this display-space image. A missing layer is reported independently. */
    private static Bundle segmentImage(Context context, ClassLoader loader, Bitmap image, int[] display, String route,
            String identity) {
        return segmentImage(context, loader, image, image, display, route, identity);
    }

    private static Bundle segmentImage(Context context, ClassLoader loader, Bitmap image, Bitmap skyImage,
            int[] display, String route, String identity) {
        int w = image.getWidth(), h = image.getHeight();
        Bundle b = new Bundle();
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("displayWidth", display[0]);
        b.putInt("displayHeight", display[1]);
        b.putString("wallpaperRoute", route);
        try {
            putSubject(b, context, loader, image, route);
        } catch (ObjectCaptureContract.Failure f) {
            Log.i(TAG, "CLOCK_DEPTH_PRODUCER failure=" + f.getMessage());
            if ("busy".equals(f.stage)) return error(f.getMessage());
            b.putString("subjectStatus", switch (f.stage) {
                case "noSubject", "invalidMask" -> f.stage;
                default -> "error";
            });
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            Log.i(TAG, "CLOCK_DEPTH_PRODUCER subject error=" + e.getClass().getSimpleName());
            if (!b.containsKey("mask")) b.putString("subjectStatus", "error");
        }
        String key = Integer.toHexString(java.util.Objects.hashCode(identity));
        putLandscape(b, skyImage, route, key);
        // Higher-resolution detection can disagree with a previously accepted coarse candidate.
        // Preserve the previous half-resolution route as a fallback rather than lose a mask.
        if (skyImage != image && !b.containsKey("skyBorder")) {
            Bundle fallback = new Bundle();
            putLandscape(fallback, image, route + ":halfFallback", key);
            if (fallback.containsKey("skyBorder")) b.putAll(fallback);
        }
        if (!b.containsKey("mask") && !b.containsKey("skyBorder")) {
            if ("error".equals(b.getString("subjectStatus"))) return error("subjectFailed");
            if ("error".equals(b.getString("skyStatus"))) return error("skyFailed");
            b.putBoolean("noLayers", true);
        }
        return b;
    }

    private static void putSubject(Bundle reply, Context context, ClassLoader loader, Bitmap image, String route)
            throws ObjectCaptureContract.Failure {
        int w = image.getWidth(), h = image.getHeight();
        List<ObjectCaptureContract.Subject> subjects =
                new ObjectCaptureContract(loader).segment(context.getApplicationContext(), image);
        byte[] mask = new byte[w * h];
        for (ObjectCaptureContract.Subject subject : subjects) {
            byte[] part = SubjectMask.fromCutout(subject.cutout(), subject.bounds(), w, h);
            for (int i = 0; i < mask.length; i++) if ((part[i] & 0xff) > (mask[i] & 0xff)) mask[i] = part[i];
        }
        float covered = SubjectMask.coverage(mask);
        if (covered <= 0f || covered > .95f) {
            reply.putString("subjectStatus", covered == 0f ? "empty" : "fullFrame");
            return;
        }
        reply.putByteArray("mask", SubjectMask.deflate(mask));
        reply.putString("route", "objectCapture+" + route);
        reply.putFloat("coverage", covered);
        reply.putString("subjectStatus", "ready");
        SemanticProbe.detect(context, loader, image, reply);
        Log.i(TAG, "CLOCK_SEMANTIC " + reply.getString(SemanticProbe.STATUS));
    }

    /** Transport the ridge for overlap and a narrow alpha strip for drawing. */
    static void putLandscape(Bundle reply, Bitmap image, String route, String key) {
        int w = image.getWidth(), h = image.getHeight();
        long t0 = android.os.SystemClock.uptimeMillis();
        try {
            int[] px = new int[w * h];
            image.getPixels(px, 0, w, 0, 0, w, h);
            SkySegmentation.Detection detection = SkySegmentation.detect(px, w, h, false);
            SkySegmentation.Result result = detection.result();
            reply.putString("skyStatus", result == null ? "noSky" : "ready");
            reply.putString("skyDetail", detection.detail());
            reply.putInt("skyWidth", w);
            reply.putInt("skyHeight", h);
            reply.remove("skyBorder");
            reply.remove("skyRoute");
            reply.remove("skyCoverage");
            reply.remove("skyForegroundColors");
            if (result != null) {
                reply.putFloatArray("skyBorder", result.border());
                reply.putString("skyRoute", "sky+" + route);
                reply.putByteArray("skyCoverage", SkyCoverage.estimate(px, w, h, result.border()));
                reply.putIntArray("skyForegroundColors", SkyCoverage.foregroundColors(px, w, h, result.border()));
            }
            Log.i(TAG, "CLOCK_DEPTH_PRODUCER sky key=" + key + " route=" + route + " input=" + w + "x" + h
                    + (result == null ? " rejected=" : " accepted=") + detection.detail()
                    + " ms=" + (android.os.SystemClock.uptimeMillis() - t0));
        } catch (RuntimeException | OutOfMemoryError e) {
            reply.putString("skyStatus", "error");
            Log.i(TAG, "CLOCK_DEPTH_PRODUCER sky key=" + key + " error=" + e.getClass().getSimpleName());
        }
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
