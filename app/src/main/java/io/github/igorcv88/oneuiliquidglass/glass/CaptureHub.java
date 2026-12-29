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
    private static boolean ticking, inFlight;
    private static long secureUntil;
    /**
     * Captures stop until then after CaptureScheduler.MAX_CONSECUTIVE_FAILURES. It used to be for the life of the
     * process: five refused captures in a row (one app or profile is enough) froze every surface on
     * its last colour until SystemUI restarted.
     */
    private static long failedUntil;
    private static int consecutiveFailures;
    private static final Stats stats = new Stats("ALL");
    private static final Stats[] classStats = {
            new Stats("A"), new Stats("P"), new Stats("L")
    };
    private static final long[] lastServedAt = new long[3];
    /** Classes that had shown clients on the previous tick: one that empties flushes its stats. */
    private static final boolean[] classActive = new boolean[3];
    private static volatile java.util.function.BooleanSupplier qsAnimating = () -> false;

    /** WP4: hooks QS animation state so PREVIEW/LENS ticks defer out of active animation frames. */
    public static void setQsAnimating(java.util.function.BooleanSupplier supplier) {
        qsAnimating = supplier == null ? () -> false : supplier;
    }

    private CaptureHub() {}

    /** Whether new clients should sample a capture right now. */
    public static boolean available() {
        return SystemClock.uptimeMillis() >= Math.max(secureUntil, failedUntil) && CaptureApi.get() != null;
    }

    /** Whether the last capture was refused for secure content, within its backoff. */
    public static boolean secureRefused() { return SystemClock.uptimeMillis() < secureUntil; }
    /** Another task came to the front: what was secure may be gone, so the next capture need not wait. Main thread. */
    public static void retrySecure() { secureUntil = 0; }

    /** Diagnostic only: explain a rejected one-shot request, without changing capture policy. */
    static String unavailableReason() {
        long paused = failedUntil - SystemClock.uptimeMillis();
        if (paused > 0) return "failureBackoff remainingMs=" + paused;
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
        // Only preempt the scheduled tick immediately for acquisition one-shots or when no tick
        // is already due soon, preventing observedHz from inflating above the declared 8 Hz cap.
        boolean immediate = client != null && (client.evenHidden() && (!client.fullDisplayCapture() || client.hz() > PreviewGate.HZ));
        if (immediate || lastRequestedAt == 0L) {
            MAIN.removeCallbacks(TICK);
            MAIN.post(TICK);
        }
    }

    public static void unregister(Client client) {
        for (int i = clients.size() - 1; i >= 0; i--) {
            Client c = clients.get(i).get();
            if (c == null || c == client) clients.remove(i);
        }
    }

    /** Wakes the capture loop immediately when a short-lived overlay client attaches. */
    public static void kick() {
        if (clients.isEmpty()) return;
        ticking = true;
        MAIN.removeCallbacks(TICK);
        MAIN.post(TICK);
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
            for (Stats cs : classStats) cs.flush("idle");
            if (latest != null) { latest.supersede(); latest = null; }
            return;
        }
        // WP4: partition active clients by class (ACQUISITION > PREVIEW > LENS) so each class keeps
        // its own cadence, scale and crop without cross-class inflation.
        long now = SystemClock.uptimeMillis();
        boolean anyShown = !shown.isEmpty();
        List<Client> acq = new ArrayList<>(), preview = new ArrayList<>(), lens = new ArrayList<>();
        int acqHz = 0, previewHz = 0, lensHz = 0;
        for (Client c : shown) {
            int h = c.hz();
            if (h <= 0) continue;
            CaptureScheduler.CaptureClass cls = CaptureScheduler.classify(
                    c.evenHidden(), c.fullDisplayCapture(), h, c.scale());
            if (cls == CaptureScheduler.CaptureClass.ACQUISITION) { acq.add(c); acqHz = Math.max(acqHz, h); }
            else if (cls == CaptureScheduler.CaptureClass.PREVIEW) { preview.add(c); previewHz = Math.max(previewHz, h); }
            else { lens.add(c); lensHz = Math.max(lensHz, h); }
        }
        boolean deferOn = CaptureScheduler.qsDeferEnabled();
        boolean animating = false;
        try { animating = qsAnimating.getAsBoolean(); } catch (RuntimeException ignored) { }
        flushInactive(!acq.isEmpty(), !preview.isEmpty(), !lens.isEmpty());
        CaptureScheduler.CaptureClass chosen = CaptureScheduler.pickDue(
                now, !acq.isEmpty(), previewHz, lastServedAt[1], lensHz, lastServedAt[2], deferOn, animating);
        countDeferred(now, chosen, previewHz, lensHz, deferOn, animating);
        long delay = CaptureScheduler.nextTickDelayMs(
                now, !acq.isEmpty(), previewHz, lastServedAt[1], lensHz, lastServedAt[2],
                deferOn, animating, anyShown ? IDLE_POLL_MS : 500L);
        MAIN.removeCallbacks(TICK);
        MAIN.postDelayed(TICK, delay);
        boolean oneShot = !acq.isEmpty();
        if (acq.isEmpty() && preview.isEmpty() && lens.isEmpty()) {
            skipped(anyShown ? "zeroHz" : "noneShown", oneShot);
            return;
        }
        if (chosen == null) return;
        if (inFlight) {
            if (now - lastRequestedAt > 4 * TIMEOUT_MS) skipped("inFlightStuck", oneShot);
            return;
        }
        if (!available()) { skipped("unavailable:" + unavailableReason(), oneShot); return; }
        List<Client> batch = chosen == CaptureScheduler.CaptureClass.ACQUISITION ? acq
                : chosen == CaptureScheduler.CaptureClass.PREVIEW ? preview : lens;
        View first = batch.get(0).view();
        PowerManager pm = first.getContext().getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) { skipped("notInteractive", oneShot); return; }
        Rect display = displayBounds(first);
        // Merge PREVIEW + LENS only if both are due and lens union covers >= 50% of display.
        boolean mergedPreview = false;
        if (chosen == CaptureScheduler.CaptureClass.PREVIEW && !lens.isEmpty()
                && CaptureScheduler.dueInMs(now, lastServedAt[2], lensHz) == 0L
                && !(deferOn && animating)) {
            Rect lensUnion = unionRect(lens);
            long displayArea = (long) display.width() * display.height();
            long lensArea = lensUnion == null ? 0L : (long) lensUnion.width() * lensUnion.height();
            if (CaptureScheduler.shouldMergePreviewAndLens(lensArea, displayArea)) {
                batch = new ArrayList<>(preview.size() + lens.size());
                batch.addAll(preview);
                batch.addAll(lens);
                mergedPreview = true;
            }
        }
        float scale = 0f;
        for (Client c : batch) scale = Math.max(scale, c.scale());
        float captureScale = scale > 0f ? Math.min(SCALE, scale) : SCALE;
        Rect crop = null;
        int[] xy = new int[2];
        Map<Object, SurfaceControl> windows = new IdentityHashMap<>();
        int surfaceless = 0;
        for (Client c : batch) {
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
        for (Client c : batch) if (c.fullDisplayCapture()) { crop = new Rect(display); full = true; break; }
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
        if (exclude.length == 0) for (Client c : batch) unexcluded.add(new WeakReference<>(c.view()));
        long requestedAt = SystemClock.uptimeMillis();
        lastRequestedAt = requestedAt;
        int hzChosen = chosen == CaptureScheduler.CaptureClass.PREVIEW ? previewHz
                : chosen == CaptureScheduler.CaptureClass.LENS ? lensHz : 0;
        classStats[chosen.ordinal()].late(CaptureScheduler.latenessMs(requestedAt, lastServedAt[chosen.ordinal()], hzChosen));
        lastServedAt[chosen.ordinal()] = requestedAt;
        if (mergedPreview) {
            classStats[2].late(CaptureScheduler.latenessMs(requestedAt, lastServedAt[2], lensHz));
            lastServedAt[CaptureScheduler.CaptureClass.LENS.ordinal()] = requestedAt;
        }
        final CaptureScheduler.CaptureClass targetClass = chosen;
        final List<Client> targetBatch = new ArrayList<>(batch);
        final long areaPx = (long) finalCrop.width() * finalCrop.height();
        worker.post(() -> capture(displayId, finalCrop, exclude, captureScale, requestedAt, targetClass, targetBatch, areaPx));
    }

    /** A class whose clients all left flushes its partial stats now, not at the next global idle. */
    private static void flushInactive(boolean acq, boolean preview, boolean lens) {
        boolean[] now = { acq, preview, lens };
        for (int i = 0; i < 3; i++) {
            if (classActive[i] && !now[i]) classStats[i].flush("classIdle");
            classActive[i] = now[i];
        }
    }

    /** A due PREVIEW or LENS held back by the QS animation this tick. */
    private static void countDeferred(long now, CaptureScheduler.CaptureClass chosen, int previewHz, int lensHz,
                                      boolean deferOn, boolean animating) {
        if (chosen == CaptureScheduler.CaptureClass.ACQUISITION) return;
        if (previewHz > 0 && chosen != CaptureScheduler.CaptureClass.PREVIEW
                && CaptureScheduler.dueInMs(now, lastServedAt[1], previewHz) == 0L
                && CaptureScheduler.shouldDeferPreview(deferOn, animating, now, lastServedAt[1])) classStats[1].deferred++;
        if (lensHz > 0 && chosen != CaptureScheduler.CaptureClass.LENS
                && CaptureScheduler.dueInMs(now, lastServedAt[2], lensHz) == 0L
                && CaptureScheduler.shouldDeferLens(deferOn, animating, now, lastServedAt[2])) classStats[2].deferred++;
    }

    private static Rect unionRect(List<Client> list) {
        Rect out = null;
        int[] xy = new int[2];
        for (Client c : list) {
            View v = c.view();
            if (v == null) continue;
            v.getLocationOnScreen(xy);
            Rect r = new Rect(xy[0] - MARGIN_PX, xy[1] - MARGIN_PX, xy[0] + v.getWidth() + MARGIN_PX, xy[1] + v.getHeight() + MARGIN_PX);
            if (out == null) out = r; else out.union(r);
        }
        return out;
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

    private static void capture(int displayId, Rect crop, SurfaceControl[] exclude, float scale, long requestedAt,
                                CaptureScheduler.CaptureClass cls, List<Client> batch, long areaPx) {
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
            MAIN.post(() -> deliver(f, sec, err, ms, cls, batch, areaPx, scale));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | InterruptedException e) {
            String name = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null
                    ? e.getCause().getClass().getSimpleName() + ":" + e.getCause().getMessage() : e.getClass().getSimpleName();
            MAIN.post(() -> deliver(null, false, name, -1, cls, batch, areaPx, scale));
        } finally {
            release(java.util.Arrays.asList(exclude));
            Perf.end(Perf.CAPTURE_IO, perfToken);
        }
    }

    private static void deliver(Frame frame, boolean secure, String error, double ms,
                                CaptureScheduler.CaptureClass cls, List<Client> batch, long areaPx, float scale) {
        inFlight = false;
        lastDeliveredAt = SystemClock.uptimeMillis();
        stats.add(ms, error, secure, areaPx, scale);
        classStats[cls.ordinal()].add(ms, error, secure, areaPx, scale);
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
            long pause = CaptureScheduler.failureBackoff(++consecutiveFailures);
            if (pause > 0) {
                failedUntil = SystemClock.uptimeMillis() + pause;
                Probe.log("CAPTURE_PAUSED", "consecutiveFailures=" + consecutiveFailures + " backoffMs=" + pause
                        + " lastError=" + error);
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
        // Targeted delivery: only clients in the served class batch receive this frame (preventing
        // low-res full-display previews from feeding lens clients or local crops from feeding previews).
        for (Client c : batch) {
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

    /** Latency and outcome counters per capture class, logged every 120 captures and on idle. */
    private static final class Stats {
        final String label;
        final List<Double> ready = new ArrayList<>();
        int failed, secure;
        long totalAreaPx;
        float lastScale;
        String firstError;
        long firstAt, lastAt;
        /** Ticks held back by the QS animation, and the worst lateness past the class deadline. */
        int deferred;
        long maxLateMs;

        void late(long ms) { if (ms > maxLateMs) maxLateMs = ms; }

        Stats(String label) { this.label = label; }

        void note(String error) { if (firstError == null) firstError = error; }

        void add(double ms, String error, boolean sec, long areaPx, float scale) {
            long now = SystemClock.uptimeMillis();
            if (firstAt == 0) firstAt = now;
            lastAt = now;
            lastScale = scale;
            if (sec) secure++;
            if (error != null) { failed++; note(error); }
            else if (ms >= 0) { ready.add(ms); totalAreaPx += Math.max(0L, areaPx); }
            if (ready.size() + failed + secure >= 120) flush("periodic");
        }

        void flush(String why) {
            if (ready.isEmpty() && failed == 0 && secure == 0 && deferred == 0) return;
            int total = ready.size() + failed + secure;
            long elapsed = Math.max(1L, lastAt - firstAt);
            long avgArea = ready.isEmpty() ? 0L : totalAreaPx / ready.size();
            Probe.log("CAPTURE_STATS", "class=" + label + " reason=" + why + " ok=" + ready.size()
                    + " failed=" + failed + " secure=" + secure
                    + " observedHz=" + String.format(java.util.Locale.ROOT, "%.1f", (total - 1) * 1000.0 / elapsed)
                    + " readyP50=" + pct(50) + " readyP95=" + pct(95) + " readyMax=" + pct(100)
                    + " areaPx=" + avgArea + " scale=" + String.format(java.util.Locale.ROOT, "%.3f", lastScale)
                    + " deferred=" + deferred + " maxLateMs=" + maxLateMs
                    + " firstError=" + firstError);
            ready.clear(); failed = 0; secure = 0; totalAreaPx = 0L; firstError = null; firstAt = 0; lastAt = 0;
            deferred = 0; maxLateMs = 0L;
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
