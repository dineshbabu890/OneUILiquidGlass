package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.SurfaceControl;
import android.view.View;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Trace-only check of what a shade card actually presents (device 6/12, locked shade: the body
 * read dark while the measurement under it read 0.63). Two captures of the same rectangle, taken
 * back to back on a worker:
 * <ul>
 *   <li>{@code source}: the display with the card's window excluded, i.e. what SurfaceFlinger's
 *   blur under that window receives (the layers below it, with their alpha, colour transform and
 *   any dim the wallpaper applies to itself);</li>
 *   <li>{@code presented}: the display as composed, the card included (blur, native material,
 *   glass, body light, text).</li>
 * </ul>
 * Only luma statistics leave this class (sRGB-encoded Rec.709, as ShadeTone): no pixels are kept
 * or logged. ShadeTone and the clock exclude every SystemUI window, so their measurement equals
 * {@code source} unless a SystemUI layer lies between the wallpaper and the shade. A dim applied
 * inside the compositor's blur pass (absent from any capture of the layers) appears as
 * presented well below what the material over {@code source} can produce. Independent of
 * CaptureHub: it touches neither its in-flight state nor its failure counts.
 */
public final class PresentedProbe {
    private PresentedProbe() {}

    private static final long TIMEOUT_MS = 400L;
    private static Handler main, worker;
    private static boolean busy;

    /** Luma statistics of one capture, or {@code error} set. */
    public record Stats(float mean, float p10, float p50, float p90, int samples, String error) {
        static Stats failed(String error) { return new Stats(Float.NaN, Float.NaN, Float.NaN, Float.NaN, 0, error); }
        public String describe() {
            if (error != null) return "{error=" + error + "}";
            return String.format(java.util.Locale.ROOT, "{mean=%.3f p10=%.3f p50=%.3f p90=%.3f n=%d}", mean, p10, p50, p90, samples);
        }
    }

    /** Statistics of packed ARGB pixels, every {@code step}-th pixel; pure (tests). */
    static Stats stats(int[] px, int step) {
        if (px == null || px.length == 0) return Stats.failed("empty");
        int s = Math.max(1, step), n = (px.length + s - 1) / s;
        float[] l = new float[n];
        double sum = 0;
        int k = 0;
        for (int i = 0; i < px.length && k < n; i += s) {
            int c = px[i];
            float v = (float) ((0.2126 * ((c >> 16) & 255) + 0.7152 * ((c >> 8) & 255) + 0.0722 * (c & 255)) / 255.0);
            l[k++] = v;
            sum += v;
        }
        Arrays.sort(l, 0, k);
        return new Stats((float) (sum / k), l[Math.min(k - 1, (int) (k * .1f))], l[Math.min(k - 1, (int) (k * .5f))],
                l[Math.min(k - 1, (int) (k * .9f))], k, null);
    }

    /**
     * Captures {@code rect} (screen pixels) below the window of {@code inWindow} and as presented;
     * {@code result} gets (source, presented) on the main thread. One probe at a time.
     */
    public static boolean run(View inWindow, Rect rect, java.util.function.BiConsumer<Stats, Stats> result) {
        if (busy || inWindow == null || rect == null || rect.isEmpty()) return false;
        CaptureApi api = CaptureApi.get();
        if (api == null) return false;
        SurfaceControl own;
        try {
            Object root = inWindow.getClass().getMethod("getViewRootImpl").invoke(inWindow);
            Object sc = root == null ? null : root.getClass().getMethod("getSurfaceControl").invoke(root);
            if (!(sc instanceof SurfaceControl) || !((SurfaceControl) sc).isValid()) return false;
            Constructor<SurfaceControl> c = SurfaceControl.class.getDeclaredConstructor(SurfaceControl.class, String.class);
            c.setAccessible(true);
            own = c.newInstance((SurfaceControl) sc, "oulg-presented-probe");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
        int displayId = inWindow.getDisplay() == null ? 0 : inWindow.getDisplay().getDisplayId();
        if (worker == null) {
            HandlerThread t = new HandlerThread("oulg-presented-probe");
            t.start();
            worker = new Handler(t.getLooper());
        }
        if (main == null) main = new Handler(Looper.getMainLooper());
        Handler mainHandler = main;
        busy = true;
        Rect crop = new Rect(rect);
        worker.post(() -> {
            Stats source, presented;
            try {
                source = shoot(api, displayId, crop, new SurfaceControl[] {own});
                presented = shoot(api, displayId, crop, new SurfaceControl[0]);
            } finally {
                try { own.release(); } catch (RuntimeException ignored) { }
            }
            Stats s = source, p = presented;
            mainHandler.post(() -> { busy = false; result.accept(s, p); });
        });
        return true;
    }

    private static Stats shoot(CaptureApi api, int displayId, Rect crop, SurfaceControl[] exclude) {
        Object r = grab(api, displayId, crop, exclude);
        return r instanceof Pixels ? stats(((Pixels) r).px(), 1) : (Stats) r;
    }

    /** Captured pixels (sRGB ARGB) of a crop at the capture's scale. */
    record Pixels(int[] px, int width, int height) {}

    /** Pixels, or a failed Stats. */
    private static Object grab(CaptureApi api, int displayId, Rect crop, SurfaceControl[] exclude) {
        Object[] out = new Object[1];
        int[] status = {-1};
        boolean[] abandoned = {false};
        Object lock = new Object();
        CountDownLatch done = new CountDownLatch(1);
        try {
            Object listener = api.listener((shot, st) -> {
                synchronized (lock) {
                    if (abandoned[0]) { api.closeQuietly(shot); return; }
                    out[0] = shot; status[0] = st;
                }
                done.countDown();
            });
            // Scale 0.25: statistics of a card-sized rectangle need no more.
            api.capture(displayId, api.args(crop, .25f, exclude), listener);
            boolean ok = done.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            Object shot;
            synchronized (lock) {
                if (!ok) { abandoned[0] = true; if (out[0] != null) api.closeQuietly(out[0]); return Stats.failed("timeout"); }
                shot = out[0];
            }
            if (status[0] != 0 || shot == null) { if (shot != null) api.closeQuietly(shot); return Stats.failed("status=" + status[0]); }
            HardwareBuffer hb = api.hardwareBuffer(shot);
            try {
                if (api.secure(shot)) return Stats.failed("secure");
                ColorSpace space = api.colorSpace(shot);
                Bitmap hw = Bitmap.wrapHardwareBuffer(hb, space);
                if (hw == null) return Stats.failed("wrapFailed");
                Bitmap soft = hw.copy(Bitmap.Config.ARGB_8888, false);
                hw.recycle();
                if (soft == null) return Stats.failed("readback");
                // Read back as sRGB, as ShadeTone's samples.
                if (soft.getColorSpace() != null && !soft.getColorSpace().equals(ColorSpace.get(ColorSpace.Named.SRGB))) {
                    Bitmap srgb = Bitmap.createBitmap(soft.getWidth(), soft.getHeight(), Bitmap.Config.ARGB_8888, true,
                            ColorSpace.get(ColorSpace.Named.SRGB));
                    new android.graphics.Canvas(srgb).drawBitmap(soft, 0, 0, null);
                    soft.recycle();
                    soft = srgb;
                }
                int[] px = new int[soft.getWidth() * soft.getHeight()];
                int w = soft.getWidth(), h = soft.getHeight();
                soft.getPixels(px, 0, w, 0, 0, w, h);
                soft.recycle();
                return new Pixels(px, w, h);
            } finally {
                hb.close();
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | InterruptedException e) {
            return Stats.failed(e.getClass().getSimpleName());
        }
    }

    /**
     * Round 10: the light distribution of one card, inside and outside its outline. {@code body}:
     * the outline inset by 15 %; {@code rim}: the band of {@code band} px just inside the outline
     * (the compositor's bevel, edge light and the module's outline); {@code outside}: the ring of
     * {@code band} px just outside it (light that spills off the card, or the panel's own blur).
     */
    public record Zones(Stats body, Stats rim, Stats outside) {
        public String describe() {
            return "body=" + body.describe() + " rim=" + rim.describe() + " outside=" + outside.describe();
        }
        static Zones failed(String error) { Stats f = Stats.failed(error); return new Zones(f, f, f); }
    }

    /**
     * Splits packed pixels into the three zones of a rounded card; pure (tests). The card occupies
     * [left, top, right, bottom) of the image with corner radius {@code radius}, all in image
     * pixels; {@code band} is the rim and ring width.
     */
    static Zones zones(int[] px, int w, int h, float left, float top, float right, float bottom, float radius, float band) {
        if (px == null || w <= 0 || h <= 0 || px.length < w * h) return Zones.failed("empty");
        float ix = (right - left) * .15f, iy = (bottom - top) * .15f;
        int nb = 0, nr = 0, no = 0;
        int[] body = new int[w * h], rim = new int[w * h], out = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float cx = x + .5f, cy = y + .5f;
                float d = signedDistance(cx, cy, left, top, right, bottom, radius);
                int c = px[y * w + x];
                if (d <= 0f) {
                    if (cx >= left + ix && cx < right - ix && cy >= top + iy && cy < bottom - iy) body[nb++] = c;
                    else if (d > -band) rim[nr++] = c;
                } else if (d < band) out[no++] = c;
            }
        }
        return new Zones(stats(Arrays.copyOf(body, nb), 1), stats(Arrays.copyOf(rim, nr), 1), stats(Arrays.copyOf(out, no), 1));
    }

    /** Signed distance to a rounded rectangle's outline (negative inside). */
    static float signedDistance(float x, float y, float left, float top, float right, float bottom, float radius) {
        float hw = (right - left) / 2f, hh = (bottom - top) / 2f;
        float r = Math.max(0f, Math.min(radius, Math.min(hw, hh)));
        float qx = Math.abs(x - (left + hw)) - (hw - r), qy = Math.abs(y - (top + hh)) - (hh - r);
        float ox = Math.max(qx, 0f), oy = Math.max(qy, 0f);
        return (float) Math.sqrt(ox * ox + oy * oy) + Math.min(Math.max(qx, qy), 0f) - r;
    }

    /**
     * Captures the card {@code card} (screen px, corner radius in px) with a ring of {@code band}
     * px around it, below the card's window and as presented, and returns the zones of both on the
     * main thread. One probe at a time (shares {@link #run}'s lock).
     */
    public static boolean runZones(View inWindow, Rect card, float radius, int band, java.util.function.BiConsumer<Zones, Zones> result) {
        if (busy || inWindow == null || card == null || card.isEmpty() || band <= 0) return false;
        CaptureApi api = CaptureApi.get();
        if (api == null) return false;
        SurfaceControl own;
        try {
            Object root = inWindow.getClass().getMethod("getViewRootImpl").invoke(inWindow);
            Object sc = root == null ? null : root.getClass().getMethod("getSurfaceControl").invoke(root);
            if (!(sc instanceof SurfaceControl) || !((SurfaceControl) sc).isValid()) return false;
            Constructor<SurfaceControl> c = SurfaceControl.class.getDeclaredConstructor(SurfaceControl.class, String.class);
            c.setAccessible(true);
            own = c.newInstance((SurfaceControl) sc, "oulg-presented-zones");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
        int displayId = inWindow.getDisplay() == null ? 0 : inWindow.getDisplay().getDisplayId();
        if (worker == null) {
            HandlerThread t = new HandlerThread("oulg-presented-probe");
            t.start();
            worker = new Handler(t.getLooper());
        }
        if (main == null) main = new Handler(Looper.getMainLooper());
        Handler mainHandler = main;
        busy = true;
        Rect crop = new Rect(card.left - band, card.top - band, card.right + band, card.bottom + band);
        worker.post(() -> {
            Object source, presented;
            try {
                source = grab(api, displayId, crop, new SurfaceControl[] {own});
                presented = grab(api, displayId, crop, new SurfaceControl[0]);
            } finally {
                try { own.release(); } catch (RuntimeException ignored) { }
            }
            Zones s = split(source, crop, band, radius), p = split(presented, crop, band, radius);
            mainHandler.post(() -> { busy = false; result.accept(s, p); });
        });
        return true;
    }

    private static Zones split(Object grabbed, Rect crop, int band, float radius) {
        if (!(grabbed instanceof Pixels)) return Zones.failed(grabbed instanceof Stats ? ((Stats) grabbed).error() : "none");
        Pixels p = (Pixels) grabbed;
        float sx = p.width() / (float) crop.width(), sy = p.height() / (float) crop.height();
        return zones(p.px(), p.width(), p.height(), band * sx, band * sy, (crop.width() - band) * sx, (crop.height() - band) * sy,
                radius * sx, band * sx);
    }
}
