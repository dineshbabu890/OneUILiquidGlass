package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

/**
 * Samsung Wallpaper Live (com.samsung.android.wallpaper.live, 2.8.78) frame contract, decompiled:
 *
 * <ul>
 *   <li>Provider {@code com.samsung.android.wallpaper.live.provider.sepwallpaper} ({@code C2.a.call}),
 *   callers signed with the platform key, read permission READ_SEPWALLPAPER_PROVIDER (signature).</li>
 *   <li>{@code get_screenshot} with extras {@code which} (the engine's which, 6 = lock on the main
 *   display), {@code user_id}, {@code purpose} and {@code image_format} ("png"). The running engine
 *   answers ({@code BaseEngine.onGetScreenshot}); the layered engine ({@code f3.a}, wallpaper type 7,
 *   contentType "layered") PixelCopies its own wallpaper surface for any purpose but {@code next},
 *   for which it renders the scene afresh at surface size. Without an engine answer the dispatcher
 *   PixelCopies the engine's surface itself ({@code T4.a.m}).</li>
 *   <li>Reply: {@code image_file_descriptor}, a ParcelFileDescriptor of the encoded image.</li>
 * </ul>
 *
 * <p>Only the wallpaper engine's own surface is read: no clock, notification or other window.</p>
 */
final class LiveWallpaperShot {
    static final String PACKAGE = "com.samsung.android.wallpaper.live";
    static final String AUTHORITY = "com.samsung.android.wallpaper.live.provider.sepwallpaper";
    static final String METHOD = "get_screenshot";
    static final String RESULT = "image_file_descriptor";
    /** Any purpose but "next": the engine's displayed surface (dimming included). */
    static final String PURPOSE_SURFACE = "oulg_clock";
    /** The layered engine renders the scene afresh at surface size. */
    static final String PURPOSE_RENDER = "next";
    static final int LOCK_MAIN = 6;

    /** One binder call returning the provider's reply; throws on refusal. */
    interface Caller {
        Bundle call(String authority, String method, Bundle extras);
    }

    static Bundle extras(int which, int user, String purpose) {
        Bundle b = new Bundle();
        b.putInt("which", which);
        b.putInt("user_id", user);
        b.putString("purpose", purpose);
        b.putString("image_format", "png");
        return b;
    }

    static Caller resolver(Context context) {
        return (authority, method, extras) -> context.getContentResolver().call(authority, method, null, extras);
    }

    /** The reply's file descriptor, or null. */
    static ParcelFileDescriptor descriptor(Bundle reply) {
        if (reply == null) return null;
        Object fd = reply.getParcelable(RESULT, ParcelFileDescriptor.class);
        return fd instanceof ParcelFileDescriptor p ? p : null;
    }

    /** Decodes and closes the descriptor; {@code sample} is a power-of-two reduction. */
    static Bitmap decode(ParcelFileDescriptor fd, int sample) {
        if (fd == null) return null;
        try (ParcelFileDescriptor owned = fd) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = Math.max(1, sample);
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFileDescriptor(owned.getFileDescriptor(), null, o);
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    /** Size of the encoded image without decoding it (the descriptor stays open). */
    static int[] size(ParcelFileDescriptor fd) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(fd.getFileDescriptor(), null, o);
            android.system.Os.lseek(fd.getFileDescriptor(), 0, android.system.OsConstants.SEEK_SET);
            return o.outWidth > 0 && o.outHeight > 0 ? new int[] {o.outWidth, o.outHeight} : null;
        } catch (android.system.ErrnoException | RuntimeException e) {
            return null;
        }
    }

    private LiveWallpaperShot() {}
}
