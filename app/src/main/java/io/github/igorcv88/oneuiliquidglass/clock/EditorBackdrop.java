package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.Region;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Backdrop and depth source of the Samsung lock-screen editor (Dressroom process).
 *
 * <p>The editor shows the scene being edited, possibly an unsaved wallpaper, in its own window, with
 * the clock (the AOD plugin's views, loaded into Dressroom by {@code ClockManager}) drawn on top.
 * The texture is that scene: every view drawn <em>below</em> the clock in the editor window, in
 * drawing order, recorded into a {@link Picture} and rendered by HWUI. Nothing above the clock, no
 * other window, no lock-screen capture and no SystemUI surface is read, so the unsaved scene is what
 * refracts and a saved wallpaper never stands in for it.</p>
 *
 * <p>A {@link SurfaceView} in the scene (video or live previews) is read with {@code PixelCopy} of
 * that SurfaceView: Dressroom's own surface, asynchronously, at most every 250 ms, and drawn at the
 * view's place in the recording. Content that is not in that surface (a child surface of another
 * process) copies as blank or fails: reported as {@code editorSurface}/{@code editorBlank}, and the
 * editor clock stays native; nothing is simulated.</p>
 *
 * <p>Depth: ObjectCapture runs in this process (the SDK lives in Dressroom) on the same scene image,
 * debounced, once per scene content, so the subject mask follows the unsaved wallpaper and its crop.</p>
 */
final class EditorBackdrop {
    /** Texture scale relative to the window (half: the material blurs and refracts a few px). */
    static final float SCALE = .5f;
    static final long RENDER_MS = 250L, DEPTH_DEBOUNCE_MS = 600L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "oulg-editor-depth");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private final ClassLoader dressroom;
    private LockBackdropSource.Frame frame;
    private long renderedAt, revision;
    private int contentKey;
    private String lastReason;
    private volatile DepthSource.Mask mask;
    private String maskKey, pendingKey;
    private final Runnable segment = this::segmentLatest;
    private Bitmap depthImage;
    private int[] depthDisplay;

    EditorBackdrop(ClassLoader dressroom) {
        this.dressroom = dressroom;
    }

    DepthSource.Mask mask() {
        return mask;
    }

    /** Main thread. The editor scene below this glyph's clock, or null with a logged reason. */
    ClockBackdrop.Placed forView(View glyph, View owner) {
        View root = glyph.getRootView();
        int[] onScreen = new int[2];
        root.getLocationOnScreen(onScreen);
        long now = SystemClock.uptimeMillis();
        if (frame == null || now - renderedAt >= RENDER_MS) {
            renderedAt = now;
            String reason = render(root, owner);
            if (reason != null) {
                if (!reason.equals(lastReason)) ClockHooks.event("CLOCK_EDITOR_BACKDROP", "rejected reason=" + reason);
                lastReason = reason;
                frame = null;
                return null;
            }
        }
        if (frame == null) return null;
        return new ClockBackdrop.Placed(frame, onScreen[0], onScreen[1], onScreen[0], onScreen[1]);
    }

    /** Records and renders the scene below {@code owner}; null on success, else the reason. */
    private String render(View root, View owner) {
        int w = root.getWidth(), h = root.getHeight();
        if (w <= 0 || h <= 0) return "noRoot";
        List<View> chain = chain(root, owner);
        if (chain == null) return "detachedOwner";
        Picture picture = new Picture();
        Canvas canvas = picture.beginRecording(w, h);
        boolean[] surface = {false};
        try {
            drawBelow(canvas, chain, surface);
        } catch (RuntimeException e) {
            picture.endRecording();
            return "record:" + e.getClass().getSimpleName();
        }
        picture.endRecording();
        Bitmap probe;
        try {
            probe = Bitmap.createBitmap(picture, Math.max(1, w / 16), Math.max(1, h / 16), Bitmap.Config.ARGB_8888)
                    .copy(Bitmap.Config.ARGB_8888, false);
        } catch (RuntimeException | OutOfMemoryError e) {
            return "probe:" + e.getClass().getSimpleName();
        }
        try {
            if (!LockBackdropSource.covered(probe)) return surface[0] ? "editorSurface" : "uncovered";
            if (blank(probe)) return "editorBlank";
            int key = contentKey(probe);
            if (frame != null && key == contentKey && frame.width() == w && frame.height() == h) return null;
            Bitmap texture;
            try {
                texture = Bitmap.createBitmap(picture, Math.max(1, Math.round(w * SCALE)),
                        Math.max(1, Math.round(h * SCALE)), Bitmap.Config.ARGB_8888);
            } catch (RuntimeException | OutOfMemoryError e) {
                return "render:" + e.getClass().getSimpleName();
            }
            contentKey = key;
            revision++;
            frame = new LockBackdropSource.Frame(texture, w, h, revision, "editor:belowClock", this,
                    "editor#" + Integer.toHexString(key) + "@" + w + "x" + h);
            lastReason = null;
            ClockHooks.event("CLOCK_EDITOR_BACKDROP", "frame gen=" + revision + " size=" + w + "x" + h
                    + " texture=" + texture.getWidth() + "x" + texture.getHeight() + " config=" + texture.getConfig());
            depthRequest(root, picture, w, h);
            return null;
        } finally {
            probe.recycle();
        }
    }

    /** Root-to-owner path, or null when the owner is not in this window. */
    static List<View> chain(View root, View owner) {
        List<View> chain = new ArrayList<>();
        View v = owner;
        while (v != null) {
            chain.add(0, v);
            if (v == root) return chain;
            v = v.getParent() instanceof View p ? p : null;
        }
        return null;
    }

    /** Draws, for each ancestor of the clock, its background and the children before the clock's branch. */
    static void drawBelow(Canvas canvas, List<View> chain, boolean[] surface) {
        for (int i = 0; i < chain.size() - 1; i++) {
            ViewGroup parent = (ViewGroup) chain.get(i);
            View next = chain.get(i + 1);
            if (i == 0) background(canvas, parent);
            for (View child : drawingOrder(parent)) {
                if (child == next) break;
                if (child.getVisibility() == View.VISIBLE) drawChild(canvas, parent, child, surface);
            }
            // Into the clock's branch: its own transform, then its background (never its content).
            canvas.translate(next.getLeft() - parent.getScrollX(), next.getTop() - parent.getScrollY());
            canvas.concat(next.getMatrix());
            if (i + 1 < chain.size() - 1) background(canvas, next);
        }
    }

    private static void background(Canvas canvas, View view) {
        Drawable bg = view.getBackground();
        if (bg == null) return;
        bg.setBounds(0, 0, view.getWidth(), view.getHeight());
        bg.draw(canvas);
    }

    /** Children in drawing order: index order, stable by Z (ViewGroup's default order). */
    static List<View> drawingOrder(ViewGroup parent) {
        List<View> out = new ArrayList<>(parent.getChildCount());
        for (int i = 0; i < parent.getChildCount(); i++) out.add(parent.getChildAt(i));
        out.sort((a, b) -> Float.compare(a.getZ(), b.getZ()));
        return out;
    }

    private static void drawChild(Canvas canvas, ViewGroup parent, View child, boolean[] surface) {
        int save = canvas.save();
        canvas.translate(child.getLeft() - parent.getScrollX(), child.getTop() - parent.getScrollY());
        canvas.concat(child.getMatrix());
        if (child.getAlpha() < 1f) canvas.saveLayerAlpha(0, 0, child.getWidth(), child.getHeight(),
                Math.round(child.getAlpha() * 255));
        drawTree(canvas, child, surface);
        canvas.restoreToCount(save);
    }

    private static final java.util.Map<SurfaceView, Bitmap> COPIES = new java.util.WeakHashMap<>();
    private static final java.util.Map<SurfaceView, Long> COPIED_AT = new java.util.WeakHashMap<>();
    private static final java.util.Map<SurfaceView, String> COPY_STATE = new java.util.WeakHashMap<>();

    /** Main thread: asks for a fresh copy of a SurfaceView's own surface (rate-limited). */
    static void requestCopy(SurfaceView view) {
        long now = SystemClock.uptimeMillis();
        Long at = COPIED_AT.get(view);
        if (at != null && now - at < RENDER_MS) return;
        COPIED_AT.put(view, now);
        int w = Math.max(1, Math.round(view.getWidth() * SCALE)), h = Math.max(1, Math.round(view.getHeight() * SCALE));
        if (view.getHolder() == null || view.getHolder().getSurface() == null || !view.getHolder().getSurface().isValid()) {
            state(view, "noSurface");
            return;
        }
        Bitmap dest = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            android.view.PixelCopy.request(view, dest, result -> {
                if (result == android.view.PixelCopy.SUCCESS) {
                    Bitmap old = COPIES.put(view, dest);
                    if (old != null && old != dest) old.recycle();
                    state(view, "copied");
                    ClockHooks.invalidateGlyphs();
                } else {
                    dest.recycle();
                    state(view, "copyFailed:" + result);
                }
            }, MAIN);
        } catch (RuntimeException e) {
            dest.recycle();
            state(view, "copy:" + e.getClass().getSimpleName());
        }
    }

    private static void state(SurfaceView view, String state) {
        if (!state.equals(COPY_STATE.put(view, state))) {
            ClockHooks.trace("CLOCK_EDITOR_BACKDROP", "surface=" + Integer.toHexString(System.identityHashCode(view)), state);
        }
    }

    /** A subtree; TextureView by its bitmap, SurfaceView by its last PixelCopy (else reported). */
    private static void drawTree(Canvas canvas, View view, boolean[] surface) {
        if (view instanceof SurfaceView sv) {
            requestCopy(sv);
            Bitmap copy = COPIES.get(sv);
            if (copy == null || copy.isRecycled()) {
                surface[0] = true;
                return;
            }
            canvas.drawBitmap(copy, null, new android.graphics.Rect(0, 0, view.getWidth(), view.getHeight()),
                    new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            return;
        }
        if (view instanceof TextureView texture) {
            Bitmap b = texture.isAvailable() ? texture.getBitmap() : null;
            if (b != null) {
                canvas.drawBitmap(b, null, new android.graphics.Rect(0, 0, view.getWidth(), view.getHeight()), null);
                b.recycle();
            }
            return;
        }
        if (view instanceof ViewGroup group && special(group)) {
            background(canvas, group);
            for (View child : drawingOrder(group)) {
                if (child.getVisibility() == View.VISIBLE) drawChild(canvas, group, child, surface);
            }
            return;
        }
        view.draw(canvas);
    }

    /** Whether a subtree holds a SurfaceView or TextureView (drawn by hand, not by View.draw). */
    private static boolean special(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c instanceof SurfaceView || c instanceof TextureView) return true;
            if (c instanceof ViewGroup g && special(g)) return true;
        }
        return false;
    }

    /** A uniform near-black probe: a surface that copied nothing (another process's layer). */
    static boolean blank(Bitmap probe) {
        int n = probe.getWidth() * probe.getHeight();
        int[] px = new int[n];
        probe.getPixels(px, 0, probe.getWidth(), 0, 0, probe.getWidth(), probe.getHeight());
        double sum = 0, sq = 0;
        for (int c : px) {
            double l = .2126 * ((c >> 16) & 255) + .7152 * ((c >> 8) & 255) + .0722 * (c & 255);
            sum += l;
            sq += l * l;
        }
        double mean = sum / n, var = sq / n - mean * mean;
        return mean < 6 && var < 4;
    }

    static int contentKey(Bitmap probe) {
        int[] px = new int[probe.getWidth() * probe.getHeight()];
        probe.getPixels(px, 0, probe.getWidth(), 0, 0, probe.getWidth(), probe.getHeight());
        return java.util.Arrays.hashCode(px);
    }

    /**
     * Depth on the edited scene. The mask is in display pixels, so it is produced only for a
     * full-screen editor window at the display origin (the editor's own layout); otherwise depth is
     * reported unavailable in the editor and the clock is drawn whole.
     */
    private void depthRequest(View root, Picture picture, int w, int h) {
        if (!ClockHooks.enabled(io.github.igorcv88.oneuiliquidglass.config.ProductFlags.CLOCK_DEPTH)) return;
        android.view.Display display = root.getDisplay();
        if (display == null) return;
        android.graphics.Point real = new android.graphics.Point();
        display.getRealSize(real);
        int[] at = new int[2];
        root.getLocationOnScreen(at);
        if (at[0] != 0 || at[1] != 0 || w != real.x || h != real.y) {
            ClockHooks.event("CLOCK_EDITOR_DEPTH", "unavailable reason=window root=" + at[0] + "," + at[1] + "+" + w + "x"
                    + h + " display=" + real.x + "x" + real.y);
            mask = null;
            return;
        }
        String key = frame.identity();
        if (key.equals(maskKey) || key.equals(pendingKey)) return;
        Bitmap image;
        try {
            image = Bitmap.createBitmap(picture, Math.max(1, Math.round(w * DepthProducer.SCALE)),
                    Math.max(1, Math.round(h * DepthProducer.SCALE)), Bitmap.Config.ARGB_8888)
                    .copy(Bitmap.Config.ARGB_8888, false);
        } catch (RuntimeException | OutOfMemoryError e) {
            return;
        }
        if (depthImage != null) depthImage.recycle();
        depthImage = image;
        depthDisplay = new int[] {real.x, real.y};
        pendingKey = key;
        // Debounced: a drag or crop gesture produces many scenes; only the one it settles on is segmented.
        MAIN.removeCallbacks(segment);
        MAIN.postDelayed(segment, DEPTH_DEBOUNCE_MS);
    }

    private void segmentLatest() {
        Bitmap image = depthImage;
        int[] display = depthDisplay;
        String key = pendingKey;
        View any = ClockHooks.anyGlyphView();
        Context context = any == null ? null : any.getContext().getApplicationContext();
        if (image == null || display == null || key == null || context == null) return;
        depthImage = null;
        WORKER.execute(() -> {
            long started = SystemClock.uptimeMillis();
            DepthSource.Mask next = null;
            String failure = null;
            try {
                List<ObjectCaptureContract.Subject> subjects = new ObjectCaptureContract(dressroom).segment(context, image);
                int w = image.getWidth(), h = image.getHeight();
                byte[] m = new byte[w * h];
                for (ObjectCaptureContract.Subject s : subjects) {
                    byte[] part = SubjectMask.fromCutout(s.cutout(), s.bounds(), w, h);
                    for (int i = 0; i < m.length; i++) if ((part[i] & 0xff) > (m[i] & 0xff)) m[i] = part[i];
                }
                float covered = SubjectMask.coverage(m);
                if (covered <= 0f) failure = "invalidMask:empty";
                else if (covered > .95f) failure = "invalidMask:fullFrame";
                else {
                    Region subject = SubjectMask.region(m, w, h, display[0], display[1]);
                    if (subject.isEmpty()) failure = "invalidMask:region";
                    else next = new DepthSource.Mask(key, "editor", subject, subject.getBoundaryPath(), subject.getBounds(),
                            display[0], display[1], "objectCapture+editor");
                }
            } catch (ObjectCaptureContract.Failure f) {
                failure = f.stage;
            } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
                failure = "capture:" + e.getClass().getSimpleName();
            } finally {
                image.recycle();
            }
            DepthSource.Mask published = next;
            String reason = failure;
            long ms = SystemClock.uptimeMillis() - started;
            MAIN.post(() -> {
                if (!key.equals(pendingKey)) return; // A newer scene is pending: this one is stale.
                pendingKey = null;
                maskKey = key;
                mask = published;
                ClockHooks.event("CLOCK_EDITOR_DEPTH", published == null ? "failure=" + reason + " ms=" + ms
                        : "mask subject=" + published.bounds().toShortString() + " ms=" + ms);
                ClockHooks.invalidateGlyphs();
            });
        });
    }
}
