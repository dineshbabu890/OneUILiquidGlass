package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.SurfaceControl;
import android.view.View;
import android.view.WindowManager;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One capture loop shared by every glass view that samples the backdrop. Each tick captures the
 * union of the clients' on-screen rectangles (plus a margin for motion) below their windows, at
 * half resolution, and hands the same frame to all clients. Normal clients must be shown;
 * the explicitly registered shade/QS preview clients may sample while hidden so the first
 * panel frame has a recent backdrop tone. Captures are skipped while the screen is off.
 *
 * <p>Measured on S938BXXUCZZIC with the earlier probe (15 Hz, heads-up rect + 80 px, scale 0.5):
 * ready P50 7.9 ms, P95 10.3 ms, P99 13.7 ms, no failures, no secure layers.</p>
 */
public final class CaptureHub {
    public static final float SCALE = 0.5f;
    private static final int MARGIN_PX = 80;
    private static final long TIMEOUT_MS = 500;
    private static final int MAX_CONSECUTIVE_FAILURES = 5;
    private static final long SECURE_BACKOFF_MS = 3000;
    private static final long IDLE_POLL_MS = 33;

    /**
     * A captured frame: a hardware bitmap of {@code crop} (screen px) scaled by {@code scale}.
     * Drawables that record it into a display list retain it and release it once a frame without it
     * has been committed; a superseded frame nobody retains is recycled at once, so each capture's
     * graphics buffer is freed within a few frames instead of waiting for GC. Main thread only.
     */
    public static final class Frame {
        public final Bitmap bitmap;
        public final Rect crop;
        public final float scale;
        /** Uptime (ms) when the capture was requested: its content is at least this old. */
        public final long capturedAt;
        private final boolean owned;
        private int refs;
        private boolean superseded;
        Frame(Bitmap bitmap, Rect crop, float scale, boolean owned) { this(bitmap, crop, scale, owned, SystemClock.uptimeMillis()); }
        Frame(Bitmap bitmap, Rect crop, float scale, boolean owned, long capturedAt) {
            this.bitmap = bitmap; this.crop = crop; this.scale = scale; this.owned = owned; this.capturedAt = capturedAt;
        }
        public void retain() { refs++; }
        public void release() { refs--; reclaim(); }
        void supersede() { superseded = true; reclaim(); }
        private void reclaim() { if (owned && superseded && refs <= 0 && !bitmap.isRecycled()) bitmap.recycle(); }
    }
    private static Frame latest;

    public interface Client {
        View view();
        /** Requested rate; the loop runs at the highest rate among shown clients. */
        int hz();
        void onFrame(Frame frame);
        /** Capture became unusable (secure content, failures): the client should be replaced. */
        void onUnavailable();
        /**
         * Captured even while its view is not shown (attached is enough): a one-shot measurement
         * asked for on the first frame of the shade opening, before its window is made visible.
         */
        default boolean evenHidden() { return false; }
        /**
         * Capture scale this client needs (screen px to bitmap px). A capture serves every shown
         * client at the largest scale among them; a luminance measurement needs far less than a
         * refracted band.
         */
        default float scale() { return SCALE; }
        /** A luminance preview classifies the entire app frame, never a tile's local crop. */
        default boolean fullDisplayCapture() { return false; }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<WeakReference<Client>> clients = new ArrayList<>();
    private static Handler worker;
    private static boolean ticking, inFlight, disabled;
    private static long secureUntil;
    private static int consecutiveFailures;
    private static final Stats stats = new Stats();

    private CaptureHub() {}

    /** Whether new clients should sample a capture right now. */
    public static boolean available() {
        return !disabled && SystemClock.uptimeMillis() >= secureUntil && CaptureApi.get() != null;
    }

    /** Diagnostic only: explain a rejected one-shot request, without changing capture policy. */
    static String unavailableReason() {
        if (disabled) return "disabledAfterFailures";
        long remaining = secureUntil - SystemClock.uptimeMillis();
        if (remaining > 0) return "secureBackoff remainingMs=" + remaining;
        return CaptureApi.get() == null ? "captureApiMissing" : "available";
    }

    private static final Runnable TICK = CaptureHub::tick;
    /**
     * A new client is served at once: with no client shown the loop sleeps 500 ms between ticks, and
     * a one-shot measurement registered then waited that long (616 ms to the first shade capture in
     * a device log, 25/10).
     */
    public static void register(Client client) {
        clients.add(new WeakReference<>(client));
        ticking = true;
        MAIN.removeCallbacks(TICK);
        MAIN.post(TICK);
    }

    public static void unregister(Client client) {
        for (int i = clients.size() - 1; i >= 0; i--) {
            Client c = clients.get(i).get();
            if (c == null || c == client) clients.remove(i);
        }
    }

    /**
     * Why the last tick captured nothing (null: it captured, or nobody asked), and the last
     * delivery. Logged once per change of reason while a one-shot (evenHidden) client waits
     * (CAPTURE_SKIP), so a measurement that never lands says where it stopped.
     */
    private static String skip, lastError;
    private static long lastDeliveredAt, lastRequestedAt;
    private static void skipped(String reason, boolean oneShotWaiting) {
        if (reason != null && reason.equals(skip)) return;
        skip = reason;
        if (reason != null && oneShotWaiting) Probe.log("CAPTURE_SKIP", "reason=" + reason + " " + state());
    }
    /** One-line hub state for a stalled measurement (SHADE_PREFETCH state=stalled). */
    public static String state() {
        long now = SystemClock.uptimeMillis();
        return "clients=" + clients.size() + " ticking=" + ticking + " inFlight=" + inFlight
                + " available=" + available() + " why=" + unavailableReason()
                + " skip=" + skip + " failures=" + consecutiveFailures + " lastError=" + lastError
                + " requestedAgo=" + (lastRequestedAt == 0 ? -1 : now - lastRequestedAt)
                + " deliveredAgo=" + (lastDeliveredAt == 0 ? -1 : now - lastDeliveredAt);
    }

    private static void tick() {
        List<Client> shown = new ArrayList<>();
        for (int i = clients.size() - 1; i >= 0; i--) {
            Client c = clients.get(i).get();
            View v = c == null ? null : c.view();
            if (v == null || !v.isAttachedToWindow()) { clients.remove(i); continue; }
            if (v.isShown() || c.evenHidden()) shown.add(c);
        }
        if (clients.isEmpty()) {
            ticking = false; stats.flush("idle");
            if (latest != null) { latest.supersede(); latest = null; }
            return;
        }
        // A client asking 0 Hz wants no frames for now (a lens band blocked by motion) but may soon:
        // the loop keeps polling every IDLE_POLL_MS, capturing nothing, so it resumes promptly.
        int hz = 0;
        boolean anyShown = !shown.isEmpty();
        float scale = 0f;
        for (int i = shown.size() - 1; i >= 0; i--) {
            int h = shown.get(i).hz();
            if (h <= 0) shown.remove(i); else { hz = Math.max(hz, h); scale = Math.max(scale, shown.get(i).scale()); }
        }
        float captureScale = scale > 0f ? Math.min(SCALE, scale) : SCALE;
        MAIN.postDelayed(TICK, hz > 0 ? 1000L / hz : anyShown ? IDLE_POLL_MS : 500L);
        boolean oneShot = false;
        for (Client c : shown) if (c.evenHidden()) { oneShot = true; break; }
        if (shown.isEmpty()) { skipped(anyShown ? "zeroHz" : "noneShown", oneShot); return; }
        if (inFlight) {
            // inFlight is cleared by deliver(); a capture is bounded by TIMEOUT_MS, so one this old is stuck.
            if (SystemClock.uptimeMillis() - lastRequestedAt > 4 * TIMEOUT_MS) skipped("inFlightStuck", oneShot);
            return;
        }
        if (!available()) { skipped("unavailable:" + unavailableReason(), oneShot); return; }
        View first = shown.get(0).view();
        PowerManager pm = first.getContext().getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) { skipped("notInteractive", oneShot); return; }
        Rect display = displayBounds(first), crop = null;
        int[] xy = new int[2];
        Map<Object, SurfaceControl> windows = new IdentityHashMap<>();
        // PR 235 R5e: clients whose window has no surface at all (read without error, none valid). The
        // closed shade's window is in that state: R5d's 16 openings all found the
        // shared preview 1.2-3 s old and no pre-open capture, because every capture while the shade was
        // closed stopped here (CAPTURE_SKIP reason=noWindowSurface) for want of a window to exclude.
        int surfaceless = 0;
        for (Client c : shown) {
            View v = c.view();
            v.getLocationOnScreen(xy);
            Rect r = new Rect(xy[0] - MARGIN_PX, xy[1] - MARGIN_PX, xy[0] + v.getWidth() + MARGIN_PX, xy[1] + v.getHeight() + MARGIN_PX);
            if (crop == null) crop = r; else crop.union(r);
            try {
                Object root = rootOf(v);
                if (root != null && !windows.containsKey(root)) {
                    Object sc = surfaceOf(root);
                    if (sc instanceof SurfaceControl && ((SurfaceControl) sc).isValid()) windows.put(root, copy((SurfaceControl) sc));
                    else surfaceless++;
                }
            } catch (ReflectiveOperationException | RuntimeException e) { stats.note(e.getClass().getSimpleName()); }
        }
        boolean full = false;
        for (Client c : shown) if (c.fullDisplayCapture()) { crop = new Rect(display); full = true; break; }
        // Without excluding our own window the capture would contain the glass it is drawn into. A window
        // without a surface has no layer that could appear in the capture: when no client's window has
        // one, a full-display capture needs nothing excluded (and is dropped if one appears meanwhile).
        boolean noSurface = windows.isEmpty() && full && surfaceless > 0;
        if (crop == null || (windows.isEmpty() && !noSurface) || !crop.intersect(display)) {
            release(windows.values());
            skipped(windows.isEmpty() ? "noWindowSurface" : "offDisplay", oneShot);
            return;
        }
        skipped(null, oneShot);
        SurfaceControl[] exclude = windows.values().toArray(new SurfaceControl[0]);
        int displayId = first.getDisplay() == null ? 0 : first.getDisplay().getDisplayId();
        Rect finalCrop = crop;
        if (worker == null) {
            HandlerThread t = new HandlerThread("oulg-capture");
            t.start();
            worker = new Handler(t.getLooper());
        }
        inFlight = true;
        unexcluded.clear();
        if (exclude.length == 0) for (Client c : shown) unexcluded.add(new WeakReference<>(c.view()));
        long requestedAt = SystemClock.uptimeMillis();
        lastRequestedAt = requestedAt;
        worker.post(() -> capture(displayId, finalCrop, exclude, captureScale, requestedAt));
    }

    /**
     * R5f: the window's SurfaceControl through hidden API, with the two methods looked up once
     * (getMethod on every tick of every client allocated and searched the class 8 times a second).
     * Null: no root yet. Throws as the reflective calls do.
     */
    private static java.lang.reflect.Method rootGetter, surfaceGetter;
    static Object rootOf(View v) throws ReflectiveOperationException {
        java.lang.reflect.Method m = rootGetter;
        if (m == null) rootGetter = m = View.class.getMethod("getViewRootImpl");
        return m.invoke(v);
    }
    static Object surfaceOf(Object root) throws ReflectiveOperationException {
        if (root == null) return null;
        java.lang.reflect.Method m = surfaceGetter;
        if (m == null || m.getDeclaringClass() != root.getClass()) surfaceGetter = m = root.getClass().getMethod("getSurfaceControl");
        return m.invoke(root);
    }
    /** The clients' views of an in-flight capture taken with nothing excluded (empty otherwise). */
    private static final List<WeakReference<View>> unexcluded = new ArrayList<>();
    /** Whether any client's window now has a valid surface (it may have appeared in an unexcluded capture). */
    private static boolean anyClientSurface() {
        for (WeakReference<View> ref : unexcluded) {
            View v = ref.get();
            if (v == null) continue;
            try {
                Object sc = surfaceOf(rootOf(v));
                if (sc instanceof SurfaceControl && ((SurfaceControl) sc).isValid()) return true;
            } catch (ReflectiveOperationException | RuntimeException e) { return true; }
        }
        return false;
    }

    private static void capture(int displayId, Rect crop, SurfaceControl[] exclude, float scale, long requestedAt) {
        long perfToken = Perf.start(Perf.CAPTURE_IO);
        CaptureApi api = CaptureApi.get();
        long t0 = SystemClock.elapsedRealtimeNanos();
        Object lock = new Object();
        Object[] result = new Object[1];
        int[] status = {-1};
        boolean[] abandoned = {false};
        CountDownLatch done = new CountDownLatch(1);
        try {
            Object listener = api.listener((shot, st) -> {
                synchronized (lock) {
                    // A result arriving after the timeout is nobody's: release its buffer here.
                    if (abandoned[0]) { api.closeQuietly(shot); return; }
                    result[0] = shot; status[0] = st;
                }
                done.countDown();
            });
            api.capture(displayId, api.args(crop, scale, exclude), listener);
            boolean ok = done.await(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!ok) synchronized (lock) { abandoned[0] = true; if (result[0] != null) { api.closeQuietly(result[0]); result[0] = null; } }
            double ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6;
            Frame frame = null;
            boolean secure = false;
            String error = !ok ? "timeout" : status[0] != 0 || result[0] == null ? "status=" + status[0] : null;
            // A failed status can still carry a buffer.
            if (error != null && result[0] != null) { api.closeQuietly(result[0]); result[0] = null; }
            if (error == null) {
                Object shot = result[0];
                HardwareBuffer hb = null;
                try {
                    hb = api.hardwareBuffer(shot);
                    secure = api.secure(shot);
                    ColorSpace space = api.colorSpace(shot);
                    // The bitmap keeps its own reference to the buffer; the handle is closed below.
                    Bitmap bitmap = secure ? null : Bitmap.wrapHardwareBuffer(hb, space);
                    if (bitmap != null) frame = new Frame(bitmap, crop, scale, true, requestedAt);
                    else if (!secure) error = "wrapFailed";
                } finally { if (hb != null) hb.close(); }
            }
            Frame f = frame; boolean sec = secure; String err = error;
            MAIN.post(() -> deliver(f, sec, err, ms));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | InterruptedException e) {
            String name = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null
                    ? e.getCause().getClass().getSimpleName() + ":" + e.getCause().getMessage() : e.getClass().getSimpleName();
            MAIN.post(() -> deliver(null, false, name, -1));
        } finally {
            release(java.util.Arrays.asList(exclude));
            Perf.end(Perf.CAPTURE_IO, perfToken);
        }
    }

    private static void deliver(Frame frame, boolean secure, String error, double ms) {
        inFlight = false;
        lastDeliveredAt = SystemClock.uptimeMillis();
        stats.add(ms, error, secure);
        // A failure below MAX_CONSECUTIVE_FAILURES was silent: logged once per new error.
        if (error != null && !error.equals(lastError)) Probe.log("CAPTURE_FAILED", "error=" + error + " consecutive=" + (consecutiveFailures + 1));
        lastError = error;
        if (secure) {
            secureUntil = SystemClock.uptimeMillis() + SECURE_BACKOFF_MS;
            Probe.log("CAPTURE_SECURE", "backoffMs=" + SECURE_BACKOFF_MS);
            notifyUnavailable();
            return;
        }
        if (frame == null) {
            if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES && !disabled) {
                disabled = true;
                Probe.log("CAPTURE_DISABLED", "consecutiveFailures=" + consecutiveFailures + " lastError=" + error);
                notifyUnavailable();
            }
            return;
        }
        consecutiveFailures = 0;
        // A capture taken with nothing excluded (the closed shade, R5e) is valid only if no client's window
        // got a surface by the time it arrived: an opening that began meanwhile may have reached the frame.
        // A one-shot client stays registered and is served by the next (excluding) capture.
        if (!unexcluded.isEmpty() && anyClientSurface()) {
            unexcluded.clear();
            stats.note("surfaceDuringUnexcluded");
            frame.supersede();
            return;
        }
        unexcluded.clear();
        for (WeakReference<Client> ref : new ArrayList<>(clients)) {
            Client c = ref.get();
            if (c != null) c.onFrame(frame);
        }
        Frame previous = latest;
        latest = frame;
        if (previous != null) previous.supersede();
    }

    private static void notifyUnavailable() {
        for (WeakReference<Client> ref : new ArrayList<>(clients)) {
            Client c = ref.get();
            if (c != null) c.onUnavailable();
        }
    }

    private static SurfaceControl copy(SurfaceControl sc) throws ReflectiveOperationException {
        Constructor<SurfaceControl> c = SurfaceControl.class.getDeclaredConstructor(SurfaceControl.class, String.class);
        c.setAccessible(true);
        return c.newInstance(sc, "oulg-capture");
    }

    private static void release(Iterable<SurfaceControl> controls) {
        for (SurfaceControl sc : controls) {
            try { sc.release(); } catch (RuntimeException ignored) { }
        }
    }

    private static Rect displayBounds(View v) {
        WindowManager wm = v.getContext().getSystemService(WindowManager.class);
        return wm == null ? new Rect(0, 0, v.getRootView().getWidth(), v.getRootView().getHeight())
                : wm.getMaximumWindowMetrics().getBounds();
    }

    /** Latency and outcome counters, logged every 120 captures and when the loop goes idle. */
    private static final class Stats {
        final List<Double> ready = new ArrayList<>();
        int failed, secure;
        String firstError;
        long firstAt, lastAt;

        void note(String error) { if (firstError == null) firstError = error; }

        void add(double ms, String error, boolean sec) {
            long now = SystemClock.uptimeMillis();
            if (firstAt == 0) firstAt = now;
            lastAt = now;
            if (sec) secure++;
            if (error != null) { failed++; note(error); }
            else if (ms >= 0) ready.add(ms);
            if (ready.size() + failed + secure >= 120) flush("periodic");
        }

        void flush(String why) {
            if (ready.isEmpty() && failed == 0 && secure == 0) return;
            int total = ready.size() + failed + secure;
            long elapsed = Math.max(1L, lastAt - firstAt);
            Probe.log("CAPTURE_STATS", "reason=" + why + " ok=" + ready.size() + " failed=" + failed + " secure=" + secure
                    + " observedHz=" + String.format(java.util.Locale.ROOT, "%.1f", (total - 1) * 1000.0 / elapsed)
                    + " readyP50=" + pct(50) + " readyP95=" + pct(95) + " readyMax=" + pct(100) + " firstError=" + firstError);
            ready.clear(); failed = 0; secure = 0; firstError = null; firstAt = 0; lastAt = 0;
        }

        String pct(int p) {
            if (ready.isEmpty()) return "na";
            List<Double> sorted = new ArrayList<>(ready);
            Collections.sort(sorted);
            int i = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
            return String.format(java.util.Locale.ROOT, "%.2f", sorted.get(Math.max(0, Math.min(sorted.size() - 1, i))));
        }
    }
}
