package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * The primary lock wallpaper as a blurred texture, independent of any optical consumer.
 *
 * <p>Producer model adapted from WaEnhancerX Community (ConversationBackdropSource/BackdropEpoch):
 * one revision per wallpaper key, rendering on a single worker, stale completions dropped, the
 * last ready texture published atomically. Routes, in order of fidelity:</p>
 * <ol>
 *   <li>{@code engine}: SystemUI's ImageEngine draws its own frame into a module canvas
 *   (drawFrameOnCanvas on its in-memory down-scaled source, else drawFullQualityFrame — the path
 *   Samsung uses for wallpaper screenshots). Crop hint, cover fit, colour decor filter and dim are
 *   the native ones.</li>
 *   <li>{@code surface}: a copy of the wallpaper's own surface buffer only (never the screen).</li>
 *   <li>{@code wallpaperManager}: the stored image replayed through {@link NativeProjection} with
 *   crop hints and source scale observed from the engine's last surface draw. Without such an
 *   observation it reports unavailable rather than assuming a centre crop.</li>
 * </ol>
 * The texture is requested whenever a consumer asks for it, so enabling glass over an already drawn
 * wallpaper does not wait for the engine to redraw.
 */
final class LockBackdropSource {
    /** Texture scale relative to the wallpaper surface; the aspect ratio is kept exactly. */
    static final float TEXTURE_SCALE = .5f;
    /**
     * Gaussian sigma of the transmitted blur, in surface pixels, from the clock profile: lower than
     * the notification glass (7 before round 7, 4.5 in round 7).
     */
    static final float BLUR_SIGMA_PIXELS = GlyphGlass.CLOCK.blurSigma();

    interface Engine {
        boolean mainLock();
        /** WallpaperService.Engine#isVisible: the window is shown. Producer state, not texture validity. */
        boolean visible();
        /** ImageEngine.mIsEngineAlive: between onCreate and onDestroy. */
        boolean alive();
        /** A picker/editor preview engine: never the lock screen's wallpaper. */
        boolean preview();
        /** Which wallpaper is shown (WallpaperManager lock/system ids, user, flags). */
        String wallpaperIdentity();
        /**
         * WallpaperService.Engine mPendingXOffset/mPendingYOffset: the wallpaper offsets WMS last
         * dispatched (0..1), or null when they cannot be read.
         */
        float[] wallpaperOffsets();
        /** Surface frame in pixels, or null when the surface is not created. */
        int[] surfaceSize();
        /** True while the keyguard zoom animates or holds a non-identity scale. */
        boolean transforming();
        /** Everything that changes the native frame besides the image itself (dim, filter, type). */
        String stateKey();
        /** Native draw into {@code target}; returns the route used, or a "!reason" on failure. */
        String drawNative(Bitmap target);

        /**
         * A capture for the wake content check (round 15): the source already in use only, without
         * changing which source is chosen (it runs beside production). Default: none.
         */
        default String checkNative(Bitmap target) {
            return "!check:unsupported";
        }
        /** Copies the wallpaper surface buffer, scaled, into {@code target}; null or "!reason". */
        String copySurface(Bitmap target);
    }

    interface Replay {
        /** WallpaperManager replay with the observed native projection; null or "!reason". */
        String draw(Canvas canvas, Observation observation);
    }

    /** What the engine's last surface draw used: crop hints, source scale and source size. */
    record Observation(List<android.graphics.Rect> hints, float scale, int bitmapWidth, int bitmapHeight,
            int surfaceWidth, int surfaceHeight) {}

    record Frame(Bitmap bitmap, int width, int height, long revision, String route, Object engine,
            String identity) {}

    interface Listener {
        void backdropChanged(Frame frame);
        void backdropRejected(String stage, String reason, long revision, String route);

        /** A scene's earlier texture is served again (same identity) while a fresh one is made. */
        default void backdropReused(Frame frame) {}

        /** Content check of the texture in use: {@code diff} -1 when no check could be made. */
        default void backdropVerified(Frame frame, String why, float diff, boolean replaced) {}
    }

    private final Executor worker, main;
    /**
     * Wake content checks run here, never on the production worker: a scene change during a check
     * must not wait behind it (the texture for the new scene is produced at once).
     */
    private Executor verifier;

    void verifier(Executor executor) {
        verifier = executor;
    }
    private final Replay replay;
    private final Listener listener;
    private final BackdropEpoch epoch = new BackdropEpoch();
    private WeakReference<Engine> engine = new WeakReference<>(null);
    private final java.util.Map<Engine, Boolean> known = new java.util.WeakHashMap<>();
    /**
     * Engine-independent source (WallpaperManager + native projection), selected only while no
     * registered ImageEngine qualifies; a qualifying ImageEngine always replaces it.
     */
    private Engine fallback;

    void setFallback(Engine source) {
        fallback = source;
        select();
    }
    private Observation observation;
    private long generation;
    private volatile Frame frame;
    private boolean working, pending, enabled;
    private int attempts;
    /** Owner's blur sigma (ClockSettings clock.body.blur) in surface pixels. */
    private volatile float blur = BLUR_SIGMA_PIXELS;

    void setBlur(float sigma) {
        float next = Math.max(0f, Math.min(24f, sigma));
        if (next != blur) recent.clear();
        blur = next;
    }

    /**
     * Round 14 (P0-B/C): textures already produced for the scenes of a rotating collection. A
     * collection keeps one scene id per photo (the same token comes back on the next lap), but only
     * the current scene had a texture, so every wake re-ran the settled capture and the clock went
     * native, then rim-only, then glass (~1-1.5 s). Keyed by the full identity (wallpaper ids, scene
     * token, native state), surface size, engine and blur: another photo, crop or state never
     * matches. Cleared on a real wallpaper change, engine loss, blur change and switch-off.
     */
    static final int RECENT_SCENES = 3;
    private final java.util.LinkedHashMap<String, Frame> recent = new java.util.LinkedHashMap<>(8, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Frame> eldest) {
            return size() > RECENT_SCENES;
        }
    };

    private String recentKey(Engine e, String identity, int width, int height) {
        return System.identityHashCode(e) + "|" + identity + "|" + width + "x" + height + "|" + blur;
    }

    int recentScenes() {
        return recent.size();
    }
    private String lastReason;

    LockBackdropSource(Executor worker, Executor main, Replay replay, Listener listener) {
        this.worker = worker;
        this.main = main;
        this.replay = replay;
        this.listener = listener;
    }

    /**
     * Main thread. Records any engine seen in a hook and re-selects. A preview, destroyed or
     * non-lock engine is never selected; a hidden one never displaces a visible one.
     */
    void attach(Engine candidate) {
        if (candidate != null) known.put(candidate, Boolean.TRUE);
        select();
    }

    static int score(Engine e) {
        if (e == null || !e.mainLock() || e.preview() || !e.alive()) return 0;
        return e.visible() ? 2 : 1;
    }

    /** Keeps the current engine unless another one scores strictly higher. */
    void select() {
        Engine current = engine.get();
        Engine best = current != fallback && score(current) > 0 ? current : null;
        for (Engine e : new ArrayList<>(known.keySet())) {
            if (e != fallback && score(e) > score(best)) best = e;
        }
        if (best == null) best = fallback;
        if (best != current) {
            engine = new WeakReference<>(best);
            generation++;
        }
    }

    /** Main thread. A native surface draw happened: the content may have changed. */
    void nativeDrawn(Engine source, Observation seen) {
        attach(source);
        if (engine.get() != source) return;
        if (seen != null) observation = seen;
        generation++;
        if (enabled) request();
    }

    /** Main thread. Destroy, which/surface/dim change: drop the texture, rebuild on demand. */
    void invalidate(Engine source, boolean destroyed) {
        if (destroyed) known.remove(source);
        recent.values().removeIf(f -> f.engine == source);
        if (engine.get() != source) return;
        if (destroyed) {
            engine = new WeakReference<>(null);
            select();
        }
        generation++;
        frame = null;
        if (enabled) request();
    }

    /** Bumped by {@link #revalidate}: a new key under the same identity (re-render, old frame kept). */
    private long refresh;

    /**
     * Main thread. Content revalidation of a static wallpaper (round 17b), never an invalidation:
     * the identity is unchanged, so {@link #current} keeps serving the published frame. A capture
     * frame is checked by {@link #verify} on wake (signature diff, replaced only if different); an
     * engine frame (the engine draws the wallpaper itself) is re-rendered in the background.
     * Returns what was done, for the log.
     */
    String revalidate() {
        if (!enabled) return "disabled";
        Frame f = frame;
        if (f == null) return "noFrame";
        if (f.route != null && f.route.startsWith("capture")) return "verify";
        refresh++;
        request();
        return "rerender";
    }

    /**
     * Main thread. The wallpaper changed (any engine, or none): a new generation, so the producer
     * retries from zero for the new identity; the old frame is no longer served once its identity
     * differs.
     */
    void wallpaperChanged() {
        recent.clear();
        generation++;
        select();
        if (enabled) request();
    }

    void setEnabled(boolean on) {
        if (enabled == on) return;
        enabled = on;
        // Switching the glass on again starts from a clean slate.
        attempts = 0;
        cycles = 0;
        exhaustedAt = 0;
        if (!on) {
            frame = null;
            recent.clear();
            epoch.update(null);
        }
    }

    /** Main thread. The ready texture for the current wallpaper key, else null (and a request). */
    Frame current() {
        if (!enabled) return null;
        Engine e = engine.get();
        if (e == null) { reject("forView", "noEngine"); return null; }
        Object key = key(e);
        if (key == null) { reject("forView", "noSurface"); return null; }
        Frame f = frame;
        if (f != null && f.engine == e && f.revision == epoch.revision() && Objects.equals(key, epoch.key())
                && epoch.ready()) return f;
        request();
        // A published texture stays valid while a re-render runs if it still shows this wallpaper:
        // same wallpaper identity and surface size. A different identity is never served.
        f = frame;
        int[] size = e.surfaceSize();
        String id = identity(e);
        if (f != null && size != null && f.width == size[0] && f.height == size[1]
                && Objects.equals(f.identity, id)) return f;
        // The same scene shown again: its own texture, while a fresh one is produced.
        Frame kept = size == null ? null : recent.get(recentKey(e, id, size[0], size[1]));
        if (kept != null && kept.engine == e && Objects.equals(kept.identity, id)) {
            frame = kept;
            reused++;
            publishTone(kept);
            listener.backdropReused(kept);
            return kept;
        }
        reject("forView", working ? "rendering" : attempts >= MAX_ATTEMPTS ? "producerFailed" : "stale");
        return null;
    }

    /**
     * Where the wallpaper surface's origin sits on the display, in display pixels. AOSP
     * WallpaperController.updateWallpaperOffset positions a wallpaper surface larger than the
     * display at {@code -(int)(avail * offset + .5f)} per axis (avail = surface - display); the
     * engine receives the same offset in dispatchWallpaperOffsets (mPendingX/YOffset, 0 until WMS
     * reports one, which is also WMS's LTR default). Null when the offsets are unknown.
     */
    static int[] surfaceOrigin(int surfaceWidth, int surfaceHeight, int displayWidth, int displayHeight,
            float[] offsets) {
        if (offsets == null || offsets.length < 2 || !Float.isFinite(offsets[0]) || !Float.isFinite(offsets[1])) {
            return null;
        }
        int availW = surfaceWidth - displayWidth, availH = surfaceHeight - displayHeight;
        return new int[] {availW > 0 ? -(int) (availW * offsets[0] + .5f) : 0,
                availH > 0 ? -(int) (availH * offsets[1] + .5f) : 0};
    }

    /** Admission verdict plus the verified display position of the surface origin. */
    record Admission(String reason, int surfaceLeft, int surfaceTop) {
        boolean admitted() { return reason == null; }
    }

    /**
     * Texture validity for one glyph draw, separate from producer state. Engine visibility is
     * reported but does not reject: the selected engine may be hidden between frames while its
     * texture still shows the displayed wallpaper. The surface need not match the window size; it
     * must cover the window once placed on the display.
     */
    static Admission admission(Frame frame, Engine selected, boolean primaryDisplay, boolean rotation0,
            int displayWidth, int displayHeight, int rootLeft, int rootTop, int rootWidth, int rootHeight) {
        if (frame == null) return new Admission("noFrame", 0, 0);
        if (selected == null) return new Admission("noEngine", 0, 0);
        if (!selected.alive()) return new Admission("engineDestroyed", 0, 0);
        if (!Objects.equals(frame.identity, identity(selected))) return new Admission("wallpaperChanged", 0, 0);
        if (selected.visible() && selected.transforming()) return new Admission("zoom", 0, 0);
        if (!primaryDisplay) return new Admission("display", 0, 0);
        if (!rotation0) return new Admission("rotation", 0, 0);
        int[] origin = surfaceOrigin(frame.width, frame.height, displayWidth, displayHeight, selected.wallpaperOffsets());
        if (origin == null) return new Admission("placementUnknown", 0, 0);
        if (origin[0] > rootLeft || origin[1] > rootTop || origin[0] + frame.width < rootLeft + rootWidth
                || origin[1] + frame.height < rootTop + rootHeight) {
            return new Admission("coverage", origin[0], origin[1]);
        }
        return new Admission(null, origin[0], origin[1]);
    }

    Engine engine() { return engine.get(); }

    /** What the texture shows: the wallpaper and every native state that changes its pixels. */
    static String identity(Engine e) {
        return e.wallpaperIdentity() + "|" + e.stateKey();
    }

    /** Bounded retries per revision: a failed key is retried on later draws, not every frame forever. */
    static final int MAX_ATTEMPTS = 3;

    /** After MAX_ATTEMPTS failures the key is retried after a growing pause, never abandoned. */
    static final long BACKOFF_MS = 5_000L, BACKOFF_MAX_MS = 120_000L;
    /** A production that never reports back (a stuck worker) is abandoned after this. */
    static final long STUCK_MS = 15_000L;
    private int cycles;
    private long exhaustedAt, startedAt;
    private String lastFailure = "none";
    private long published;
    private long reacquired;
    private long reused;
    /** Test hook: the clock used for backoff and stuck detection. */
    java.util.function.LongSupplier clock = android.os.SystemClock::uptimeMillis;

    static long backoff(int cycles) {
        return Math.min(BACKOFF_MAX_MS, BACKOFF_MS << Math.min(cycles, 5));
    }

    String lastFailure() {
        return lastFailure;
    }

    /** One-line producer state, also after the attempts ran out (CLOCK_PRODUCER_STATUS). */
    String status() {
        Engine e = engine.get();
        return "engine=" + (e == null ? "none" : e.getClass().getSimpleName()) + " enabled=" + enabled
                + " working=" + working + " attempts=" + attempts + "/" + MAX_ATTEMPTS + " cycles=" + cycles
                + " ready=" + epoch.ready() + " rev=" + epoch.revision() + " published=" + published
                + " reacquired=" + reacquired
                + " reused=" + reused + " recent=" + recent.size()
                + " lastFailure=" + lastFailure;
    }

    void request() {
        Engine e = engine.get();
        if (e == null || !enabled) return;
        Object key = key(e);
        if (key == null) return;
        long now = clock.getAsLong();
        if (working && now - startedAt > STUCK_MS) {
            // The worker never reported back: free the producer, the late result is dropped by the epoch.
            working = false;
            pending = false;
            lastFailure = "stuck";
            epoch.abandon();
        }
        if (epoch.update(key)) {
            attempts = 0;
            cycles = 0;
        } else if (epoch.ready()) {
            return;
        } else if (attempts >= MAX_ATTEMPTS) {
            if (exhaustedAt == 0) exhaustedAt = now;
            if (now - exhaustedAt < backoff(cycles)) return;
            attempts = 0;
            cycles++;
            exhaustedAt = 0;
        }
        if (working) {
            pending = true;
            return;
        }
        attempts++;
        start(e, key);
    }

    private Object key(Engine e) {
        int[] size = e.surfaceSize();
        if (size == null || size[0] <= 0 || size[1] <= 0) return null;
        return List.of(System.identityHashCode(e), generation, refresh, size[0], size[1], String.valueOf(e.stateKey()),
                String.valueOf(e.wallpaperIdentity()), blur);
    }

    private void start(Engine e, Object key) {
        long token = epoch.revision();
        int[] size = e.surfaceSize();
        if (size == null) return;
        Observation seen = observation;
        working = true;
        startedAt = clock.getAsLong();
        try {
            worker.execute(() -> {
                Produced produced;
                try {
                    produced = produce(e, size[0], size[1], seen);
                } catch (Throwable t) {
                    // Any failure of a route still completes the request: working is always reset.
                    produced = new Produced(null, null, "exception:" + t.getClass().getSimpleName());
                }
                Produced done = produced;
                main.execute(() -> finish(e, key, token, size, done));
            });
        } catch (RuntimeException rejected) {
            working = false;
            lastFailure = "workerRejected";
        }
    }

    private record Produced(Bitmap bitmap, String route, String reason, float[] signature, float[] rows) {
        Produced(Bitmap bitmap, String route, String reason) {
            this(bitmap, route, reason, null, null);
        }
    }

    /**
     * The published texture's tone (its luma signature and mean sRGB per signature row), handed to
     * the locked shade (LockWallpaperTone) with the scene it was made for: the same wallpaper the
     * shade blurs, measured below SystemUI. Kept per bitmap like the signatures.
     */
    private final java.util.Map<Bitmap, float[][]> tones = new java.util.WeakHashMap<>();
    private void publishTone(Frame f) {
        float[][] tone = f == null ? null : tones.get(f.bitmap());
        if (tone == null) return;
        io.github.igorcv88.oneuiliquidglass.glass.LockWallpaperTone.publish(WallpaperScene.last(), f.route(),
                tone[0], tone[1], SIG_W, SIG_H, f.height(), android.os.SystemClock.uptimeMillis());
    }

    /** Mean sRGB (0..1) per signature row (SIG_H rows x 3). */
    static float[] rowColours(int[] px, int w, int h) {
        float[] out = new float[SIG_H * 3];
        int[] count = new int[SIG_H];
        for (int y = 0; y < h; y++) {
            int cy = Math.min(SIG_H - 1, y * SIG_H / h);
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                out[3 * cy] += ((c >> 16) & 255) / 255f;
                out[3 * cy + 1] += ((c >> 8) & 255) / 255f;
                out[3 * cy + 2] += (c & 255) / 255f;
            }
            count[cy] += w;
        }
        for (int r = 0; r < SIG_H; r++) for (int k = 0; k < 3; k++) out[3 * r + k] = count[r] == 0 ? 0f : out[3 * r + k] / count[r];
        return out;
    }

    /**
     * Round 15 (owner's photo after 37f10a5): the glass showed another image than the wallpaper behind
     * it, for minutes, until the editor was opened. The projection was right (sample box on the
     * clock, out=0%); the texture (one generation, the same scene identity at every wake) held wrong
     * content: a capture made while the wallpaper looked different (blurred, dimmed, mid-transition)
     * that passed the settle test because it was still. Identity alone never invalidated it. Now the
     * capture route's content is checked on every wake, in the background, with the old texture
     * kept on screen: a low-resolution luminance signature of a fresh capture against the one in
     * use; a texture that differs is replaced.
     */
    static final int SIG_W = 12, SIG_H = 26;
    static final float VERIFY_DIFF = .06f;
    private final java.util.Map<Bitmap, float[]> signatures = new java.util.WeakHashMap<>();
    private boolean verifying;

    /** Mean linear-ish luma (0..1) per cell of a SIG_W x SIG_H grid. */
    static float[] signature(int[] px, int w, int h) {
        float[] sum = new float[SIG_W * SIG_H];
        int[] count = new int[SIG_W * SIG_H];
        for (int y = 0; y < h; y++) {
            int cy = Math.min(SIG_H - 1, y * SIG_H / h);
            for (int x = 0; x < w; x++) {
                int c = px[y * w + x], cx = Math.min(SIG_W - 1, x * SIG_W / w), i = cy * SIG_W + cx;
                sum[i] += (.2126f * ((c >> 16) & 255) + .7152f * ((c >> 8) & 255) + .0722f * (c & 255)) / 255f;
                count[i]++;
            }
        }
        for (int i = 0; i < sum.length; i++) sum[i] = count[i] == 0 ? 0 : sum[i] / count[i];
        return sum;
    }

    /** R18: a capture this close to another scene's texture carries that scene's pixels. */
    static final float FOREIGN_DIFF = .03f;
    /** R18: every cell darker than this is an undrawn (black) wallpaper, not a photo. */
    static final float BLANK_LUMA = .03f;

    /**
     * R18 (R1 note: "o relógio ficou com o fundo do wallpaper anterior e o wallpaper atual sumiu
     * (ficou preto)"). A capture is stamped with the identity read when it is published. In a
     * rotating collection the engine can still show the previous photo, or nothing, right after the
     * scene id changes. Such a capture would be stored and served as the new scene's texture. Null
     * means admitted; otherwise the reason: {@code blank} or {@code foreignScene}.
     */
    static String admission(float[] signature, String identity, java.util.Map<String, float[]> others) {
        if (signature == null) return null;
        boolean blank = true;
        for (float v : signature) if (v > BLANK_LUMA) { blank = false; break; }
        if (blank) return "blank";
        for (java.util.Map.Entry<String, float[]> o : others.entrySet()) {
            if (Objects.equals(o.getKey(), identity)) continue;
            float d = difference(signature, o.getValue());
            if (d == d && d <= FOREIGN_DIFF) return "foreignScene";
        }
        return null;
    }

    /** Signatures of the recent scenes' textures, by identity (main thread). */
    private java.util.Map<String, float[]> recentSignatures() {
        java.util.Map<String, float[]> out = new java.util.HashMap<>();
        for (Frame f : recent.values()) {
            float[] sig = signatures.get(f.bitmap);
            if (sig != null && f.identity != null) out.put(f.identity, sig);
        }
        return out;
    }

    /** Mean absolute difference of two signatures. */
    static float difference(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return Float.NaN;
        float d = 0;
        for (int i = 0; i < a.length; i++) d += Math.abs(a[i] - b[i]);
        return d / a.length;
    }

    /**
     * Main thread. Re-captures the current scene in the background and replaces the texture in use
     * only when its content differs. Capture route only (engine routes draw the wallpaper itself);
     * never while a production runs; the result is dropped if the scene or key changed meanwhile.
     */
    void verify(String why) {
        if (!enabled || working || verifying) return;
        if (reacquire(why)) return;
        Engine e = engine.get();
        Frame f = frame;
        if (e == null || f == null || f.engine != e || f.route == null || !f.route.startsWith("capture")) return;
        Object key = key(e);
        if (key == null || !Objects.equals(key, epoch.key()) || !epoch.ready()) return;
        float[] before = signatures.get(f.bitmap);
        int[] size = e.surfaceSize();
        if (before == null || size == null) return;
        Observation seen = observation;
        long token = epoch.revision();
        verifying = true;
        try {
            (verifier != null ? verifier : worker).execute(() -> {
                Produced p;
                try {
                    p = produce(e, size[0], size[1], seen, true);
                } catch (Throwable t) {
                    p = new Produced(null, null, "exception:" + t.getClass().getSimpleName());
                }
                Produced done = p;
                main.execute(() -> verified(e, key, token, f, size, done, before, why));
            });
        } catch (RuntimeException rejected) {
            verifying = false;
        }
    }

    /**
     * R22: back on the lock screen with no texture for the wallpaper shown (a failed or refused
     * acquisition during an edit or its transition): a fresh, bounded round of attempts now,
     * instead of waiting out the backoff or a new edit. At most one round per wake; asynchronous.
     */
    boolean reacquire(String why) {
        Engine e = engine.get();
        if (e == null || !enabled || working) return false;
        Object key = key(e);
        if (key == null) return false;
        Frame f = frame;
        boolean served = f != null && f.engine == e && Objects.equals(f.identity, identity(e))
                && Objects.equals(key, epoch.key()) && epoch.ready();
        if (served) return false;
        attempts = 0;
        exhaustedAt = 0;
        reacquired++;
        listener.backdropRejected("reacquire", why + " lastFailure=" + lastFailure, epoch.revision(), null);
        request();
        return true;
    }

    private void verified(Engine e, Object key, long token, Frame f, int[] size, Produced done, float[] before,
            String why) {
        verifying = false;
        boolean still = frame == f && engine.get() == e && token == epoch.revision() && Objects.equals(key, epoch.key())
                && Objects.equals(key, key(e)) && Objects.equals(f.identity, identity(e));
        if (done.bitmap == null || done.signature == null || !still || done.route == null
                || !done.route.startsWith("capture")) {
            if (done.bitmap != null) done.bitmap.recycle();
            listener.backdropVerified(f, why + (still ? ":" + (done.reason == null ? "noCapture" : done.reason) : ":superseded"),
                    -1f, false);
            return;
        }
        float diff = difference(before, done.signature);
        if (!(diff > VERIFY_DIFF)) {
            done.bitmap.recycle();
            listener.backdropVerified(f, why, diff, false);
            return;
        }
        String refused = admission(done.signature, f.identity, recentSignatures());
        if (refused != null) {
            done.bitmap.recycle();
            listener.backdropVerified(f, why + ":" + refused, diff, false);
            return;
        }
        Frame next = new Frame(done.bitmap, size[0], size[1], token, done.route, e, identity(e));
        signatures.put(done.bitmap, done.signature);
        if (done.signature != null && done.rows != null) tones.put(done.bitmap, new float[][] {done.signature, done.rows});
        // The previous texture may still be referenced by a recorded display list: never recycled.
        frame = next;
        publishTone(next);
        recent.put(recentKey(e, next.identity, size[0], size[1]), next);
        published++;
        listener.backdropVerified(next, why, diff, true);
        listener.backdropChanged(next);
    }

    /** Worker thread. */
    Produced produce(Engine e, int width, int height, Observation seen) {
        return produce(e, width, height, seen, false);
    }

    /** {@code check}: the wake content check, through {@link Engine#checkNative} only. */
    Produced produce(Engine e, int width, int height, Observation seen, boolean check) {
        android.graphics.Point t = NativeProjection.size(width, height, TEXTURE_SCALE);
        List<String> failures = new ArrayList<>(3);
        Bitmap soft;
        String route;
        try {
            soft = Bitmap.createBitmap(t.x, t.y, Bitmap.Config.ARGB_8888);
        } catch (RuntimeException | OutOfMemoryError oom) {
            return new Produced(null, null, "allocation");
        }
        route = attempt(check ? e.checkNative(soft) : e.drawNative(soft), soft, failures);
        if (route == null && !check) {
            soft.eraseColor(0);
            route = attempt(e.copySurface(soft), soft, failures);
        }
        if (route == null && replay != null) {
            soft.eraseColor(0);
            route = seen == null ? fail(failures, "wallpaperManager:noProjection")
                    : attempt(replay.draw(new Canvas(soft), seen), soft, failures);
        }
        if (route == null) {
            soft.recycle();
            return new Produced(null, null, String.join(",", failures));
        }
        int[] pixels = new int[t.x * t.y];
        soft.getPixels(pixels, 0, t.x, 0, 0, t.x, t.y);
        float[] signature = signature(pixels, t.x, t.y);
        float[] rows = rowColours(pixels, t.x, t.y);
        audit(route, soft, signature, replay, seen, t, identity(e));
        float sigma = blur * TEXTURE_SCALE;
        if (sigma > 0f) BackdropBlur.gaussian(pixels, t.x, t.y, sigma);
        soft.setPixels(pixels, 0, t.x, 0, 0, t.x, t.y);
        Bitmap uploaded = null;
        try {
            uploaded = soft.copy(Bitmap.Config.HARDWARE, false);
        } catch (RuntimeException unsupported) {
            // Host JVM or a missing GPU: the software texture is still a valid shader input.
        }
        if (uploaded != null) soft.recycle();
        return new Produced(uploaded != null ? uploaded : soft, route, null, signature, rows);
    }

    /** R19 luminance audit: the shown wallpaper against the original photo, once per scene (metadata only). */
    private static void audit(String route, Bitmap shown, float[] signature, Replay replay, Observation seen,
            android.graphics.Point t, String wallpaper) {
        // R22: what is shown is recorded on every route, with its identity; the original comes
        // from replay() when there is one, else from the Depth producer (LumaAudit.original).
        LumaAudit.shown(WallpaperScene.last(), wallpaper, route, signature);
        // R20: no Observation (the engine's draw arguments) no longer skips the audit: the original
        // is then projected with the engine's no-hint centre crop, and the route says so.
        if (replay == null) {
            LumaAudit.skipped("noReplay:awaitingDepthOriginal", wallpaper);
            return;
        }
        if (!route.startsWith("capture")) {
            LumaAudit.skipped("route=" + route, wallpaper);
            return;
        }
        if (!LumaAudit.due(WallpaperScene.last(), wallpaper)) return; // audited: the result is in the status line
        Bitmap original = null;
        try {
            original = Bitmap.createBitmap(t.x, t.y, Bitmap.Config.ARGB_8888);
            String r = replay.draw(new Canvas(original), seen);
            float[] o = null;
            if (r != null && !r.startsWith("!")) {
                int[] px = new int[t.x * t.y];
                original.getPixels(px, 0, t.x, 0, 0, t.x, t.y);
                o = signature(px, t.x, t.y);
            }
            if (o == null) LumaAudit.skipped("original:" + r, wallpaper);
            LumaAudit.log(WallpaperScene.last(), route, signature, shown, o, original, r);
        } catch (RuntimeException | OutOfMemoryError e) {
            ClockHooks.event("CLOCK_LUMA_AUDIT", "unavailable " + e.getClass().getSimpleName());
        } finally {
            if (original != null) original.recycle();
        }
    }

    private static String fail(List<String> failures, String reason) {
        failures.add(reason);
        return null;
    }

    /** A route counts only if it produced opaque wallpaper pixels. */
    private static String attempt(String result, Bitmap target, List<String> failures) {
        if (result == null) return fail(failures, "unknown");
        if (result.startsWith("!")) return fail(failures, result.substring(1));
        if (!covered(target)) return fail(failures, result + ":empty");
        return result;
    }

    static boolean covered(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[][] probes = {{w / 2, h / 2}, {w / 8, h / 8}, {w - 1 - w / 8, h - 1 - h / 8}, {w / 8, h - 1 - h / 8}};
        for (int[] p : probes) if ((bitmap.getPixel(p[0], p[1]) >>> 24) < 250) return false;
        return true;
    }

    private void finish(Engine e, Object key, long token, int[] size, Produced produced) {
        working = false;
        if (produced.bitmap == null) {
            lastFailure = produced.reason;
            if (attempts >= MAX_ATTEMPTS && exhaustedAt == 0) exhaustedAt = clock.getAsLong();
        } else {
            published++;
            lastFailure = "none";
        }
        // The scene may have changed while this was produced (rotating wallpapers keep their ids):
        // a result whose key is not the engine's key now is the previous photo, never published.
        boolean current = Objects.equals(key, epoch.key()) && engine.get() == e && Objects.equals(key, key(e));
        if (!current && produced.bitmap != null && Objects.equals(key, epoch.key())) pending = true;
        // R22 (G5: the wallpaper saved, then tier B for every later wake until another edit): a
        // capture refused here (the previous photo still on screen during the save transition)
        // used to complete the epoch as ready. request() then never asked again for that key, and
        // the wake check needs a frame. Ready now means a texture was published for the key.
        String refused = produced.bitmap != null && produced.route != null && produced.route.startsWith("capture")
                ? admission(produced.signature, identity(e), recentSignatures()) : null;
        boolean publishes = produced.bitmap != null && refused == null;
        if (!epoch.complete(token, publishes) || !current) {
            if (produced.bitmap != null) produced.bitmap.recycle();
            reject("publish", "superseded", token, produced.route);
        } else if (produced.bitmap == null) {
            reject("publish", produced.reason, token, null);
        } else if (refused != null) {
            // Never stored or served under this scene; the scene's earlier texture (if any) stays,
            // and this key stays unready: the next draw or wake asks again (bounded, backed off).
            produced.bitmap.recycle();
            lastFailure = refused;
            if (attempts >= MAX_ATTEMPTS && exhaustedAt == 0) exhaustedAt = clock.getAsLong();
            reject("publish", refused, token, produced.route);
        } else {
            Frame published = new Frame(produced.bitmap, size[0], size[1], token, produced.route, e,
                    identity(e));
            // The previous texture may still be referenced by a recorded display list: never recycle it.
            frame = published;
            if (produced.signature != null) signatures.put(produced.bitmap, produced.signature);
            if (produced.signature != null && produced.rows != null) tones.put(produced.bitmap, new float[][] {produced.signature, produced.rows});
            publishTone(published);
            recent.put(recentKey(e, published.identity, size[0], size[1]), published);
            lastReason = null;
            listener.backdropChanged(published);
        }
        if (pending) {
            pending = false;
            request();
        }
    }

    private void reject(String stage, String reason) {
        reject(stage, reason, epoch.revision(), null);
    }

    private void reject(String stage, String reason, long revision, String route) {
        String tag = stage + ":" + reason;
        if (tag.equals(lastReason)) return;
        lastReason = tag;
        listener.backdropRejected(stage, reason, revision, route);
    }

    /** Pure revision gate (WaEnhancerX Community BackdropEpoch). */
    static final class BackdropEpoch {
        private Object key;
        private long revision;
        private boolean ready;

        long revision() { return revision; }
        Object key() { return key; }
        boolean ready() { return ready && key != null; }

        boolean update(Object next) {
            if (Objects.equals(key, next)) return false;
            key = next;
            revision++;
            ready = false;
            return true;
        }

        /** A request that never completed: its token no longer matches anything. */
        void abandon() {
            revision++;
            ready = false;
        }

        boolean complete(long token, boolean success) {
            if (token != revision || key == null) return false;
            ready = success;
            return true;
        }
    }
}
