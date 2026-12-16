package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Backdrop legibility from a capture (debug.oulg.shadetone=3, debug.oulg.popuptone=1).
 *
 * <p>Shade: {@link #prefetch} takes one capture of everything behind the shade window as soon as
 * the shade starts to open, before any card is visible, and reduces it to a {@link ToneGrid}; each
 * card's veil comes from the bands under it. The compositor tag recomputed this every frame and was
 * recognised on some frames only, which flashed the cards in motion; a capture taken once cannot.
 * Earlier each card measured itself once it was shown, which left the veil of the previous opening
 * on screen for 100-500 ms (device log, 25/10).</p>
 *
 * <p>Pop-up: {@link #measure} takes the mean luminance under the card.</p>
 *
 * <p>The veil is capped (debug.oulg.veilmax): a black veil strong enough to give white text full
 * contrast over a white app turned shade cards lead grey, darker than the blur around them. What the
 * cap would leave out is not faked with a shadow on each glyph: on the far side of the theme the card
 * changes style instead, light glass with dark text over a light app ({@link #materialFor}). The
 * arithmetic is in {@link VeilMath}.</p>
 */
public final class ShadeTone implements CaptureHub.Client {
    /** One low-resolution pixel source shared by QS and the notification shade. */
    private static final Map<View,Preview> PREVIEWS=new WeakHashMap<>();
    private static volatile ToneGrid liveGrid;
    private static final PanelScene PANELS=new PanelScene();
    private static PanelScene.Snapshot lastPublished;
    private static final java.util.List<java.util.function.Consumer<PanelScene.Snapshot>> listeners=new java.util.ArrayList<>();
    private static int previewEpoch;
    public static void listen(java.util.function.Consumer<PanelScene.Snapshot> listener) {listeners.add(listener);}
    public static PanelScene.Snapshot decision(ToneGrid grid) {return PANELS.accept(grid);}
    /** A task event (any thread): the shared scene may confirm the next consistent samples quickly. */
    public static void taskChanged(long at) {PANELS.task(at);}
    private static void publish(ToneGrid grid) {
        if(grid==null || (liveGrid!=null&&grid.takenAt<=liveGrid.takenAt))return;
        PanelScene.Snapshot previous=lastPublished;
        PanelScene.Snapshot snapshot=PANELS.accept(grid);
        // A one-shot capture can have committed a newer snapshot while this preview was reduced.
        // Never publish the older grid as "live" with the newer palette attached to it.
        if(snapshot==null||snapshot.grid.takenAt!=grid.takenAt)return;
        liveGrid=grid;
        lastPublished=snapshot;
        if(Probe.trace && (previous==null || previous.body!=snapshot.body || previous.header!=snapshot.header))
            Probe.log("PANEL_SCENE_COMMIT", "body="+snapshot.body+" header="+snapshot.header
                    +" sampleAgeMs="+Math.max(0L,android.os.SystemClock.uptimeMillis()-grid.takenAt)
                    +" prev="+(previous==null?"none":previous.body+"/"+previous.header));
        for(java.util.function.Consumer<PanelScene.Snapshot> listener:new java.util.ArrayList<>(listeners)) {
            try {listener.accept(snapshot);}catch(RuntimeException|LinkageError e){Probe.error("PANEL_SCENE_LISTENER",e);}
        }
    }
    private static boolean previewWorking;
    private static long previewFrameAt;
    private static long previewAcceptedAt;
    private static long previewReportAt;
    /** A preview older than this is not allowed to choose a first-frame palette. */
    public static final long LIVE_MAX_AGE_MS=250;

    /** Track actual display pixels even while the panel is closed; never classify by app identity. */
    public static void observe(View anchor, BooleanSupplier enabled) {
        if(anchor==null || enabled==null)return;
        synchronized(PREVIEWS) {
            if(PREVIEWS.containsKey(anchor))return;
            Preview client=new Preview(anchor,enabled);
            PREVIEWS.put(anchor,client);
            anchor.addOnAttachStateChangeListener(client);
            if(anchor.isAttachedToWindow())CaptureHub.register(client);
        }
    }

    /** Latest full-display capture, if still current enough for the panel's first frame. */
    public static ToneGrid live() {
        ToneGrid grid=liveGrid;
        long now=android.os.SystemClock.uptimeMillis();
        boolean fresh=ToneGrid.recent(grid,now,LIVE_MAX_AGE_MS);
        if(Probe.trace && !fresh && now-previewReportAt>=1000) {
            previewReportAt=now;
            Probe.log("PANEL_PREVIEW_MISS","ageMs="+(grid==null?-1:now-grid.takenAt)
                    +" reducing="+previewWorking+" registered="+PREVIEWS.size()+" captureAvailable="+CaptureHub.available());
        }
        return fresh?grid:null;
    }

    /** Age of the shared preview's latest grid in ms (-1: none), any age (diagnostics; SHADE_OPEN_BEGIN). */
    public static long liveAge() {
        ToneGrid grid=liveGrid;
        return grid==null?-1:android.os.SystemClock.uptimeMillis()-grid.takenAt;
    }

    /** Read the palette paired with a live preview without advancing the scene's tone gate.
     * The shelf can use this when its own shade-opening callback has not committed a grid yet. */
    public static Boolean liveBodyLight(ToneGrid grid) {
        PanelScene.Snapshot snapshot = lastPublished;
        if (grid == null || snapshot == null || snapshot.grid == null
                || snapshot.grid.takenAt != grid.takenAt) return null;
        return snapshot.body == QsScene.Tone.LIGHT_SCENE;
    }

    private static final class Preview implements CaptureHub.Client,View.OnAttachStateChangeListener {
        private final WeakReference<View> anchor;
        private final BooleanSupplier enabled;
        private long registeredAt;
        Preview(View anchor,BooleanSupplier enabled) {this.anchor=new WeakReference<>(anchor);this.enabled=enabled;registeredAt=android.os.SystemClock.uptimeMillis();}
        @Override public void onViewAttachedToWindow(View v) {registeredAt=android.os.SystemClock.uptimeMillis();CaptureHub.register(this);}
        @Override public void onViewDetachedFromWindow(View v) {CaptureHub.unregister(this);}
        @Override public View view() {return anchor.get();}
        @Override public int hz() {return enabled.getAsBoolean()?PreviewGate.HZ:0;}
        @Override public boolean evenHidden() {return true;}
        @Override public boolean fullDisplayCapture() {return true;}
        @Override public float scale() {return PREFETCH_SCALE;}
        @Override public void onUnavailable() {liveGrid=null;lastPublished=null;previewEpoch++;PANELS.clear();}
        @Override public void onFrame(CaptureHub.Frame frame) {
            // QS and shade may both own a preview client. They receive one shared Frame;
            // convert it only once and keep only luminance bands, never the bitmap.
            View v=anchor.get();
            if(v==null||!v.isAttachedToWindow()||!enabled.getAsBoolean()||frame.capturedAt<=registeredAt)return;
            android.view.WindowManager wm=v.getContext().getSystemService(android.view.WindowManager.class);
            if(wm==null||!frame.crop.contains(wm.getMaximumWindowMetrics().getBounds()))return;
            if(previewWorking || previewFrameAt==frame.capturedAt
                    || !PreviewGate.accept(frame.capturedAt,previewAcceptedAt))return;
            previewWorking=true;previewFrameAt=frame.capturedAt;
            int epoch=previewEpoch;
            previewAcceptedAt=frame.capturedAt;
            frame.retain();
            float blur=glassBlurPx();
            worker().post(() -> {
                ToneGrid grid=grid(frame,-1,blur);
                MAIN.post(() -> {
                    frame.release();previewWorking=false;
                    if(epoch==previewEpoch)publish(grid);
                });
            });
        }
    }
    private final WeakReference<View> view;
    private final java.util.function.DoubleConsumer result;
    /** Stage 2 (hupolicy): the whole reading instead of the mean alone (see {@link #measureSample}). */
    private java.util.function.Consumer<float[]> stats;
    private boolean done;
    private boolean cancelled;
    private long freshAfter = -1;

    private ShadeTone(View view, java.util.function.DoubleConsumer result) { this.view = new WeakReference<>(view); this.result = result; }

    /** Measures the backdrop under {@code card} once; {@code result} gets its mean luma on the main thread. */
    public static void measure(View card, java.util.function.DoubleConsumer result) {
        if (!CaptureHub.available()) { Probe.log("SHADE_TONE", "capture=unavailable"); return; }
        CaptureHub.register(new ShadeTone(card, result));
    }

    /**
     * As {@link #measure}, with the reading the heads-up policy weighs: {@code {mean, p90, r, g, b}}
     * (luma and mean sRGB channels, 0-1) of the same pixels {@link #measure} averages. Its mean is
     * {@link #measure}'s value; the p90 and the colour come from the same pass (no second read).
     */
    public static void measureSample(View card, java.util.function.Consumer<float[]> result) {
        if (!CaptureHub.available()) { Probe.log("SHADE_TONE", "capture=unavailable"); return; }
        ShadeTone measurement = new ShadeTone(card, null);
        measurement.stats = result;
        CaptureHub.register(measurement);
    }

    /** A cancellable, fresh one-shot for transient surfaces. The returned lease also holds
     * the weakly registered client alive until completion or cancellation. */
    public static Runnable measureTransient(View card, java.util.function.DoubleConsumer result) {
        if (!CaptureHub.available()) return () -> { };
        ShadeTone measurement = new ShadeTone(card, result);
        measurement.freshAfter = android.os.SystemClock.uptimeMillis();
        CaptureHub.register(measurement);
        return () -> {
            measurement.cancelled = true;
            measurement.finish();
        };
    }

    /**
     * {@link #measureSample}'s reading as a cancellable, fresh one-shot ({@link #measureTransient}).
     * The capture excludes the window of {@code card}, so the surface's own pixels never enter it.
     */
    public static Runnable measureSampleTransient(View card, java.util.function.Consumer<float[]> result) {
        if (!CaptureHub.available()) return () -> { };
        ShadeTone measurement = new ShadeTone(card, null);
        measurement.stats = result;
        measurement.freshAfter = android.os.SystemClock.uptimeMillis();
        CaptureHub.register(measurement);
        return () -> {
            measurement.cancelled = true;
            measurement.finish();
        };
    }

    /**
     * One capture of the whole backdrop behind {@code panel}'s window, reduced to luminance bands on
     * a worker; {@code result} gets the grid on the main thread, or null when no capture can be taken
     * (secure content, capture unavailable). The panel need not be shown yet: the capture is asked
     * for on the first frame of the opening.
     */
    public static Runnable prefetch(View panel, int generation, java.util.function.Consumer<ToneGrid> result) {
        if (!CaptureHub.available()) {
            if (Probe.trace) Probe.log("SHADE_CAPTURE_UNAVAILABLE", "generation=" + generation
                    + " reason=" + CaptureHub.unavailableReason());
            result.accept(null);
            return () -> {};
        }
        Prefetch client = new Prefetch(panel, generation, result);
        CaptureHub.register(client);
        return client::cancel;
    }
    private static final class Prefetch implements CaptureHub.Client {
        final WeakReference<View> panel;
        final int generation;
        final java.util.function.Consumer<ToneGrid> result;
        /** A capture already in flight covers only the earlier clients (a pop-up's band): skip it. */
        final long registeredAt = android.os.SystemClock.uptimeMillis();
        final int epoch=previewEpoch;
        boolean done, cancelled;
        void cancel() { cancelled = true; done = true; CaptureHub.unregister(this); }
        Prefetch(View panel, int generation, java.util.function.Consumer<ToneGrid> result) {
            this.panel = new WeakReference<>(panel); this.generation = generation; this.result = result;
        }
        @Override public View view() { return done ? null : panel.get(); }
        @Override public int hz() { return 60; }
        @Override public boolean evenHidden() { return true; }
        /**
         * An eighth of the screen's resolution: the bands need ~2 000 samples, not 1.8 M. At the
         * band's 0.5 the software copy and the bands took 55-100 ms, so the capture landed after the
         * cards' first visible frame (42-58 ms) and their text turned dark on screen (device log
         * 25/10). At 0.125 the copy is 16x smaller.
         */
        @Override public float scale() { return PREFETCH_SCALE; }
        @Override public boolean fullDisplayCapture() { return true; }
        @Override public void onUnavailable() {
            if (done) return;
            done = true;
            CaptureHub.unregister(this);
            result.accept(null);
        }
        @Override public void onFrame(CaptureHub.Frame frame) {
            if (done || frame.capturedAt <= registeredAt) return;
            done = true;
            CaptureHub.unregister(this);
            frame.retain();
            float blur = glassBlurPx();
            worker().post(() -> {
                ToneGrid grid = grid(frame, generation, blur);
                MAIN.post(() -> { frame.release(); if (!cancelled) { if(epoch==previewEpoch)publish(grid); result.accept(epoch==previewEpoch?grid:null); } scheduleDrop(); });
            });
        }
    }
    private static android.os.Handler worker() {
        if (worker == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("oulg-shadetone");
            t.start();
            worker = new android.os.Handler(t.getLooper());
        }
        return worker;
    }
    private static void scheduleDrop() { MAIN.removeCallbacks(DROP); MAIN.postDelayed(DROP, 1000); }
    static final int BANDS = 32;
    /**
     * R5i: the shade glass's blur radius (screen px): the panel region's while it is known (the card
     * radius is matched to it, SHADE_RADII_MATCHED), else the configured cap (debug.oulg.panelblurcap).
     */
    static float glassBlurPx() {
        int r = ShadePanelState.SHADE.regionRadius();
        if (r > 0) return r;
        int cap = Tuning.get().panelBlurCap;
        return cap > 0 ? cap : 0f;
    }
    static final float PREFETCH_SCALE = 0.125f;
    /** Luminance bands of the whole frame (screen coordinates), or null. Worker thread. */
    /**
     * R5i: {@code blurPx}, the shade glass's blur radius in screen px (read on the main thread when the
     * frame is handed over): the cells' quantiles are those of the backdrop as the glass blurs it.
     */
    private static ToneGrid grid(CaptureHub.Frame frame, int generation, float blurPx) {
        try {
            if (!software(frame)) return null;
            int w = soft.getWidth(), h = soft.getHeight();
            // Every pixel of a low-resolution prefetch, every third of a full one.
            int step = frame.scale < 0.3f ? 1 : 3;
            return ToneGrid.reduce((y, row) -> soft.getPixels(row, 0, w, 0, y, w, 1), w, h, step, BANDS,
                    frame.crop.left, frame.crop.top, frame.scale, blurPx, generation, frame.capturedAt);
        } catch (RuntimeException e) { Probe.error("SHADE_PREFETCH_FAILED", e); return null; }
    }
    /** Keeps a software copy of the frame in {@link #soft}; false if it cannot. Worker thread. */
    private static boolean software(CaptureHub.Frame frame) {
        if (softOf != frame) {
            if (soft != null) soft.recycle();
            soft = frame.bitmap.isRecycled() ? null : frame.bitmap.copy(Bitmap.Config.ARGB_8888, false);
            softOf = frame;
        }
        return soft != null;
    }

    @Override public View view() { return done ? null : view.get(); }
    @Override public int hz() { return 30; }
    @Override public void onUnavailable() { finish(); }
    /** Ends this measurement; the worker's software copy is dropped a second after the last one. */
    private void finish() {
        if (done) return;
        done = true;
        CaptureHub.unregister(this);
        scheduleDrop();
    }
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static android.os.Handler worker;
    private static final Runnable DROP = () -> { if (worker != null) worker.post(ShadeTone::drop); };
    private static void drop() { if (soft != null) { soft.recycle(); soft = null; softOf = null; } }
    /**
     * The GPU readback and the sampling run on a worker thread: on the main thread they stalled the
     * shade's opening animation for a few frames (a bump as the cards slid in).
     */
    @Override public void onFrame(CaptureHub.Frame frame) {
        if (done || (freshAfter >= 0 && frame.capturedAt <= freshAfter)) return;
        View v = view.get();
        if (v == null) { finish(); return; }
        if (!v.isShown()) return;
        finish();
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        Rect r = new Rect(xy[0], xy[1], xy[0] + v.getWidth(), xy[1] + v.getHeight());
        frame.retain();
        java.util.function.Consumer<float[]> whole = stats;
        worker().post(() -> {
            if (whole != null) {
                float[] reading = sampleStats(frame, r);
                MAIN.post(() -> {
                    frame.release();
                    if (!cancelled && reading != null) whole.accept(reading);
                });
                return;
            }
            float luma = meanLuma(frame, r);
            MAIN.post(() -> {
                frame.release();
                if (!cancelled && luma >= 0f) result.accept(luma);
            });
        });
    }

    /** Worker thread only. */
    private static Bitmap soft;
    private static CaptureHub.Frame softOf;
    /** Mean luminance (0-1) of the frame under the screen rect r, or -1 if r lies outside it. Worker thread. */
    private static float meanLuma(CaptureHub.Frame frame, Rect r) {
        try {
            if (!software(frame)) return -1f;
            r = new Rect(r);
            if (!r.intersect(frame.crop)) return -1f;
            int x0 = Math.round((r.left - frame.crop.left) * frame.scale), y0 = Math.round((r.top - frame.crop.top) * frame.scale);
            int x1 = Math.min(soft.getWidth(), Math.round((r.right - frame.crop.left) * frame.scale));
            int y1 = Math.min(soft.getHeight(), Math.round((r.bottom - frame.crop.top) * frame.scale));
            double sum = 0; int n = 0;
            for (int y = Math.max(0, y0); y < y1; y += 3) {
                for (int x = Math.max(0, x0); x < x1; x += 3) {
                    int c = soft.getPixel(x, y);
                    sum += 0.2126 * ((c >> 16) & 255) + 0.7152 * ((c >> 8) & 255) + 0.0722 * (c & 255);
                    n++;
                }
            }
            return n == 0 ? -1f : (float) (sum / n / 255.0);
        } catch (RuntimeException e) { Probe.error("SHADE_TONE_FAILED", e); return -1f; }
    }

    /**
     * {@code {mean, p90, r, g, b}} of the frame under the screen rect r on {@link #meanLuma}'s grid
     * (every third pixel), or null if r lies outside it. Worker thread. The p90 comes from a
     * 256-bin luma histogram.
     */
    private static float[] sampleStats(CaptureHub.Frame frame, Rect r) {
        try {
            if (!software(frame)) return null;
            r = new Rect(r);
            if (!r.intersect(frame.crop)) return null;
            int x0 = Math.round((r.left - frame.crop.left) * frame.scale), y0 = Math.round((r.top - frame.crop.top) * frame.scale);
            int x1 = Math.min(soft.getWidth(), Math.round((r.right - frame.crop.left) * frame.scale));
            int y1 = Math.min(soft.getHeight(), Math.round((r.bottom - frame.crop.top) * frame.scale));
            int[] histogram = new int[256];
            double sum = 0; long sr = 0, sg = 0, sb = 0; int n = 0;
            for (int y = Math.max(0, y0); y < y1; y += 3) {
                for (int x = Math.max(0, x0); x < x1; x += 3) {
                    int c = soft.getPixel(x, y);
                    int red = (c >> 16) & 255, green = (c >> 8) & 255, blue = c & 255;
                    double l = 0.2126 * red + 0.7152 * green + 0.0722 * blue;
                    sum += l;
                    histogram[Math.min(255, (int) Math.round(l))]++;
                    sr += red; sg += green; sb += blue;
                    n++;
                }
            }
            if (n == 0) return null;
            int rank = Math.min(n - 1, (int) (n * 0.9f)), seen = 0, bin = 0;
            for (; bin < 255; bin++) { seen += histogram[bin]; if (seen > rank) break; }
            return new float[] {(float) (sum / n / 255.0), bin / 255f,
                    (float) (sr / (255.0 * n)), (float) (sg / (255.0 * n)), (float) (sb / (255.0 * n))};
        } catch (RuntimeException e) { Probe.error("SHADE_TONE_FAILED", e); return null; }
    }

    /**
     * The material for a backdrop of mean {@code luma}; {@code scene} is the decision for the scene the
     * card is in (null: none yet), see {@link VeilMath#classify}. See {@link VeilMath#material}: native look with a veil capped at debug.oulg.veilmax
     * on the theme's side, light or dark glass with swapped text on the other (debug.oulg.stylelo,
     * stylehi, lightglass).
     */
    public static Material materialFor(float luma, Boolean scene, boolean shade) {
        return materialForInk(luma, scene, shade, lightText());
    }
    /** Same material classifier for a surface whose native text may differ from the shade theme. */
    public static Material materialForInk(float luma, Boolean scene, boolean shade, boolean nativeLightText) {
        Tuning t = Tuning.get();
        if (!t.textSwap) {
            boolean light = VeilMath.classify(luma, scene, t.styleLo, t.styleHi);
            return new Material(VeilMath.veil(VeilMath.need(luma, nativeLightText, t.shadeCap, t.shadeLift), nativeLightText, t.veilMax), false, light);
        }
        return VeilMath.material(luma, scene, nativeLightText, t.shadeCap, t.shadeLift, t.veilMax, t.styleLo, t.styleHi,
                lightGlass(t, shade), darkGlass(t, shade));
    }
    private static int lightGlass(Tuning t, boolean shade) {
        return Math.round(255f * (shade ? t.shadeLightGlass : t.lightGlass) * t.lightToneOpacity) << 24 | t.lightTone;
    }
    private static int darkGlass(Tuning t, boolean shade) {
        return shade ? MaterialMath.shadeDarkOpacity(DARK_GLASS, t.shadeDarkGlass) : DARK_GLASS;
    }
    /**
     * Final round of PR 233: the material with the other ink than {@code current} for {@code luma},
     * without the style hysteresis (stylelo/stylehi) that keeps an opening's classification stable.
     * The open shade's policy weighs it against a veil repair (ShadePerceptualPolicy.offer).
     */
    public static Material oppositeFor(float luma, Material current, boolean shade) {
        Tuning t = Tuning.get();
        if (!t.textSwap || current == null) return materialFor(luma, current == null ? null : current.light, shade);
        boolean lightText = lightText();
        return VeilMath.side(VeilMath.oppositeSide(current.swap, lightText), luma, lightText, t.shadeCap, t.shadeLift,
                t.veilMax, lightGlass(t, shade), darkGlass(t, shade));
    }
    /**
     * A native-side veil laid over the card's native tint instead of replacing it: the veil
     * replaced the tint, so a 2-7 % black veil dropped the native frost and the card read much
     * darker than its neighbours with no veil (oulg42, 26/10). 0 stays 0 (the tint itself).
     */
    public static int overNative(int veil, int nativeTint) {
        return veil == 0 || nativeTint == 0 ? veil : VeilMath.over(veil, nativeTint);
    }
    /** Whether a backdrop of mean {@code luma} reads as light in {@code scene} (see {@link VeilMath#classify}). */
    public static boolean lightBackdrop(float luma, Boolean scene) {
        Tuning t = Tuning.get();
        return VeilMath.classify(luma, scene, t.styleLo, t.styleHi);
    }
    /** Dark glass under light text in the light theme: the dark theme's pop-up colour (GlassSpec.liveDarkColor). */
    static final int DARK_GLASS = 0x1cffffff;
    /** Whether notification text is light (dark theme). */
    public static boolean lightText() { return SemBlurBridge.shadeStrength() < 0.65f; }

}

