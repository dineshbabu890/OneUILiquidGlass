package io.github.igorcv88.oneuiliquidglass.hooks;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.view.View;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.installerx.IxBackdropContract;
import io.github.igorcv88.oneuiliquidglass.glass.CaptureHub;
import java.lang.ref.WeakReference;

/**
 * SystemUI's side of {@link IxBackdropContract}: one CaptureHub acquisition of the display for an
 * InstallerX dialog, reduced on a worker to the luma statistics of the dialog's rectangle. Nothing else
 * leaves SystemUI. One request at a time; a request still running when another arrives is answered
 * by the later capture only.
 */
public final class IxBackdropRelay {
    private IxBackdropRelay() {}

    private static final long TIMEOUT_MS = 1500;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Handler worker;
    private static boolean registered;
    private static Measure pending;

    /** Registers the receiver once SystemUI's Application exists. */
    public static void install() {
        try {
            de.robv.android.xposed.XposedHelpers.findAndHookMethod(android.app.Application.class, "onCreate",
                    new de.robv.android.xposed.XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            register((Context) p.thisObject);
                        }
                    });
        } catch (RuntimeException | LinkageError e) { Probe.error("IX_BACKDROP_INSTALL_FAILED", e); }
    }

    private static synchronized void register(Context context) {
        if (registered) return;
        registered = true;
        try {
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) { receive(this, intent); }
            }, new IntentFilter(IxBackdropContract.ACTION), Context.RECEIVER_EXPORTED);
        } catch (RuntimeException e) { Probe.error("IX_BACKDROP_REGISTER_FAILED", e); }
    }

    private static void receive(BroadcastReceiver receiver, Intent intent) {
        ResultReceiver reply;
        int[] rect;
        long nonce;
        try {
            reply = intent.getParcelableExtra(IxBackdropContract.EXTRA_REPLY, ResultReceiver.class);
            rect = intent.getIntArrayExtra(IxBackdropContract.EXTRA_RECT);
            nonce = intent.getLongExtra(IxBackdropContract.EXTRA_NONCE, 0);
        } catch (RuntimeException e) { return; }
        String from = android.os.Build.VERSION.SDK_INT >= 34 ? receiver.getSentFromPackage() : null;
        if (reply == null) return;
        if (!IxBackdropContract.allowed(from)) {
            Probe.log("IX_BACKDROP", "rejected from=" + from);
            reply.send(IxBackdropContract.REJECTED, null);
            return;
        }
        View anchor = anchor();
        android.util.DisplayMetrics m = anchor == null ? null : anchor.getResources().getDisplayMetrics();
        android.view.WindowManager wm = anchor == null ? null : anchor.getContext().getSystemService(android.view.WindowManager.class);
        Rect display = wm == null ? null : wm.getMaximumWindowMetrics().getBounds();
        if (anchor == null || m == null || display == null || !CaptureHub.available()
                || !IxBackdropContract.plausible(rect, display.width(), display.height())) {
            Probe.log("IX_BACKDROP", "unavailable anchor=" + (anchor != null) + " capture=" + CaptureHub.available()
                    + " rect=" + (rect == null ? "null" : rect.length));
            reply.send(IxBackdropContract.UNAVAILABLE, null);
            return;
        }
        if (pending != null) pending.finish(IxBackdropContract.TIMEOUT, null);
        Measure measure = new Measure(anchor, new Rect(rect[0], rect[1], rect[2], rect[3]), reply, nonce);
        pending = measure;
        CaptureHub.register(measure);
        MAIN.postDelayed(() -> measure.finish(IxBackdropContract.TIMEOUT, null), TIMEOUT_MS);
    }

    /** Any attached view of SystemUI: CaptureHub needs one for its display and window bookkeeping. */
    private static View anchor() {
        try {
            Object global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null);
            java.lang.reflect.Field f = global.getClass().getDeclaredField("mViews");
            f.setAccessible(true);
            Object views = f.get(global);
            if (!(views instanceof java.util.List)) return null;
            View any = null;
            for (Object o : new java.util.ArrayList<>((java.util.List<?>) views)) {
                if (!(o instanceof View) || !((View) o).isAttachedToWindow()) continue;
                if (((View) o).isShown()) return (View) o;
                if (any == null) any = (View) o;
            }
            return any;
        } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    private static Handler worker() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("oulg-ixbackdrop");
            t.start();
            worker = new Handler(t.getLooper());
        }
        return worker;
    }

    private static final class Measure implements CaptureHub.Client {
        final WeakReference<View> anchor;
        final Rect rect;
        final ResultReceiver reply;
        final long nonce, registeredAt = SystemClock.uptimeMillis();
        boolean done;

        Measure(View anchor, Rect rect, ResultReceiver reply, long nonce) {
            this.anchor = new WeakReference<>(anchor); this.rect = rect; this.reply = reply; this.nonce = nonce;
        }

        private String diagnostic;

        @Override public View view() { return done ? null : anchor.get(); }
        @Override public int hz() { return 60; }
        @Override public boolean evenHidden() { return true; }
        @Override public boolean fullDisplayCapture() { return true; }
        @Override public float scale() { return 0.25f; }

        @Override public void onFrame(CaptureHub.Frame frame) {
            if (done || frame.capturedAt <= registeredAt) return;
            done = true;
            CaptureHub.unregister(this);
            frame.retain();
            worker().post(() -> {
                float[] stats = stats(frame, rect);
                // Diagnostic only: the same capture just outside the card (a band above it, else below),
                // to tell the plate's own reading from the backdrop's. Never sent to the app.
                Rect band = IxBackdropContract.band(rect, frame.crop);
                float[] outside = band == null ? null : stats(frame, band);
                String geometry = " frame=" + (frame.bitmap == null ? "-" : frame.bitmap.getWidth() + "x" + frame.bitmap.getHeight())
                        + " crop=" + frame.crop.toShortString() + " scale=" + frame.scale
                        + (outside == null ? " outside=-" : String.format(java.util.Locale.ROOT, " outside=%.3f@%s", outside[0], band.toShortString()));
                MAIN.post(() -> { frame.release(); diagnostic = geometry; send(stats == null ? IxBackdropContract.UNAVAILABLE : IxBackdropContract.OK, stats); });
            });
        }

        @Override public void onUnavailable() { finish(IxBackdropContract.UNAVAILABLE, null); }

        void finish(int code, float[] stats) {
            if (done) return;
            done = true;
            CaptureHub.unregister(this);
            send(code, stats);
        }

        private void send(int code, float[] stats) {
            if (pending == this) pending = null;
            Bundle b = new Bundle();
            b.putLong(IxBackdropContract.EXTRA_NONCE, nonce);
            if (stats != null) b.putFloatArray(IxBackdropContract.KEY_STATS, stats);
            Probe.log("IX_BACKDROP", "code=" + code + " rect=" + rect.width() + "x" + rect.height()
                    + (stats == null ? "" : String.format(java.util.Locale.ROOT, " median=%.3f mean=%.3f p10=%.3f p90=%.3f",
                    stats[0], stats[1], stats[2], stats[3])) + " ms=" + (SystemClock.uptimeMillis() - registeredAt)
                    + (diagnostic == null ? "" : diagnostic));
            try { reply.send(code, b); } catch (RuntimeException ignored) { }
        }
    }

    private static float[] stats(CaptureHub.Frame frame, Rect screen) {
        Bitmap soft = null;
        try {
            if (frame.bitmap == null || frame.bitmap.isRecycled()) return null;
            Rect r = new Rect(screen);
            if (!r.intersect(frame.crop)) return null;
            int x0 = Math.max(0, Math.round((r.left - frame.crop.left) * frame.scale));
            int y0 = Math.max(0, Math.round((r.top - frame.crop.top) * frame.scale));
            int x1 = Math.min(frame.bitmap.getWidth(), Math.round((r.right - frame.crop.left) * frame.scale));
            int y1 = Math.min(frame.bitmap.getHeight(), Math.round((r.bottom - frame.crop.top) * frame.scale));
            if (x1 <= x0 || y1 <= y0) return null;
            soft = frame.bitmap.getConfig() == Bitmap.Config.ARGB_8888 ? frame.bitmap
                    : frame.bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (soft == null) return null;
            int w = x1 - x0, h = y1 - y0;
            int[] px = new int[w * h];
            soft.getPixels(px, 0, w, x0, y0, w, h);
            return IxBackdropContract.reduce(px, px.length);
        } catch (RuntimeException e) {
            Probe.error("IX_BACKDROP_FAILED", e);
            return null;
        } finally {
            if (soft != null && soft != frame.bitmap) soft.recycle();
        }
    }
}
