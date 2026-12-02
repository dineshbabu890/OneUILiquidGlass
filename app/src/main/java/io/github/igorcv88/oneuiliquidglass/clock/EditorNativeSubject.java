package io.github.igorcv88.oneuiliquidglass.clock;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The editor's subject, taken from Samsung's own ObjectCapture result instead of running the SDK
 * again (Dressroom 301038000, decompiled; obfuscated names pinned):
 *
 * <ul>
 *   <li>{@code d7.i(Bitmap a, int b, ObjectResult c, Uri d, ...)}: the image handed to capture.</li>
 *   <li>{@code d7.m}: per-image object data. {@code h} = {@code ObjectInfo.getObjBitmap()} (the
 *   cut-out, alpha = coverage), {@code f} = {@code getBoundRect()} (its place in the capture image),
 *   {@code n} = "objectRegion": a binary run-length Region of the cut-out's non-zero pixels,
 *   translated by the bound rect (ObjectBitmapRegionDetector), so it is a silhouette at capture
 *   resolution, not a placement box. {@code c} Uri, {@code b} index.</li>
 *   <li>{@code p8.h0.j(Region)} (EditorStretchAreaMediatorImpl.setObjectRegion) receives that same
 *   Region object ({@code MultiplePreviewController}): identity binds this call to its d7.m.</li>
 *   <li>{@code p8.h0.h(CropImageView)}: the preview view; {@code getDrawableBounds()} is where the
 *   image is drawn in the view, i.e. the effective projection after crop, zoom and pan.</li>
 * </ul>
 *
 * The coverage comes from the cut-out's alpha (pre-threshold), not from objectRegion. Nothing is
 * modified, nothing of the image is logged; publication needs: the image size of that capture, an
 * unrotated preview, and the drawable's aspect equal to the capture image's.
 */
final class EditorNativeSubject {
    /** Long side of the coverage grid in capture-image space. */
    static final int GRID = 720;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "oulg-editor-subject");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** A subject in capture-image space: covered grid region, grid size, capture image size. */
    record Source(String key, Region grid, int gridW, int gridH, int imageW, int imageH) {}

    private static final Map<Object, Object> DATA = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<String, int[]> IMAGE_SIZE = Collections.synchronizedMap(new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, int[]> e) {
            return size() > 8;
        }
    });
    private static Field mUri, mIndex, mBounds, mCutout, mRegion;
    private static Method drawableBounds, orientation;
    private static WeakReference<View> cropView = new WeakReference<>(null);
    private static volatile Source source;
    private static long generation;
    private static boolean installed;

    // Projection cache (main thread).
    private static String projectedKey;
    private static DepthSource.Mask projected;
    private static String lastUnprojected;

    static synchronized void install(ClassLoader dressroom) {
        if (installed) return;
        installed = true;
        try {
            Class<?> data = Class.forName("d7.m", false, dressroom);
            Class<?> image = Class.forName("d7.i", false, dressroom);
            Class<?> mediator = Class.forName("p8.h0", false, dressroom);
            Class<?> crop = Class.forName("com.samsung.android.app.dressroom.presentation.preview.widget.CropImageView",
                    false, dressroom);
            mUri = ClockContract.field(data, "c", Uri.class);
            mIndex = ClockContract.field(data, "b", int.class);
            mBounds = ClockContract.field(data, "f", Rect.class);
            mCutout = ClockContract.field(data, "h", Bitmap.class);
            mRegion = ClockContract.field(data, "n", Region.class);
            Field iBitmap = ClockContract.field(image, "a", Bitmap.class);
            Field iIndex = ClockContract.field(image, "b", int.class);
            Field iUri = ClockContract.field(image, "d", Uri.class);
            drawableBounds = crop.getMethod("getDrawableBounds");
            orientation = crop.getMethod("getOrientation");
            Method setRegion = ClockContract.method(mediator, "j", void.class, Region.class);
            Method setView = ClockContract.method(mediator, "h", void.class, crop);
            XposedBridge.hookAllConstructors(data, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    DATA.put(p.thisObject, Boolean.TRUE);
                }
            });
            XposedBridge.hookAllConstructors(image, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Bitmap b = (Bitmap) iBitmap.get(p.thisObject);
                        if (b != null) IMAGE_SIZE.put(imageKey((Uri) iUri.get(p.thisObject), iIndex.getInt(p.thisObject)),
                                new int[] {b.getWidth(), b.getHeight()});
                    } catch (ReflectiveOperationException | RuntimeException ignored) {
                        // Size unknown: the subject of this image is not published.
                    }
                }
            });
            XposedBridge.hookMethod(setRegion, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (EditorStretchArea.supported()) objectRegion((Region) p.args[0]);
                }
            });
            XposedBridge.hookMethod(setView, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args[0] instanceof View v) cropView = new WeakReference<>(v);
                }
            });
            ClockHooks.event("CLOCK_EDITOR_SUBJECT", "installed");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            ClockHooks.event("CLOCK_EDITOR_SUBJECT", "unavailable " + e.getClass().getSimpleName());
        }
    }

    static String imageKey(Uri uri, int index) {
        return (uri == null ? "null" : Integer.toHexString(uri.hashCode())) + "#" + index;
    }

    /** Samsung set (or cleared) the object region: find its d7.m by identity, read its cut-out. */
    private static void objectRegion(Region region) {
        long gen;
        synchronized (EditorNativeSubject.class) {
            gen = ++generation;
        }
        source = null;
        if (region == null) {
            ClockHooks.event("CLOCK_EDITOR_SUBJECT", "cleared");
            return;
        }
        Object owner = null;
        synchronized (DATA) {
            for (Object m : DATA.keySet()) {
                try {
                    if (mRegion.get(m) == region) {
                        owner = m;
                        break;
                    }
                } catch (ReflectiveOperationException ignored) {
                    // Next.
                }
            }
        }
        if (owner == null) {
            ClockHooks.event("CLOCK_EDITOR_SUBJECT", "unavailable reason=noObjectData");
            return;
        }
        try {
            String image = imageKey((Uri) mUri.get(owner), mIndex.getInt(owner));
            int[] size = IMAGE_SIZE.get(image);
            Rect bounds = (Rect) mBounds.get(owner);
            Bitmap cut = (Bitmap) mCutout.get(owner);
            if (size == null || bounds == null || cut == null || cut.isRecycled() || bounds.isEmpty()) {
                ClockHooks.event("CLOCK_EDITOR_SUBJECT", "unavailable reason=" + (size == null ? "imageSize" : "cutout"));
                return;
            }
            int gw, gh;
            if (size[0] >= size[1]) {
                gw = Math.min(GRID, size[0]);
                gh = Math.max(1, Math.round(size[1] * gw / (float) size[0]));
            } else {
                gh = Math.min(GRID, size[1]);
                gw = Math.max(1, Math.round(size[0] * gh / (float) size[1]));
            }
            float s = gw / (float) size[0];
            Rect gridBounds = new Rect(Math.round(bounds.left * s), Math.round(bounds.top * s),
                    Math.round(bounds.right * s), Math.round(bounds.bottom * s));
            // Copy now, on Samsung's thread: its bitmap may be recycled later. Scaled once to grid.
            Bitmap small = Bitmap.createScaledBitmap(cut, Math.max(1, gridBounds.width()), Math.max(1, gridBounds.height()), true);
            String key = image + ":" + bounds.toShortString() + ":" + size[0] + "x" + size[1];
            Rect regionBounds = region.getBounds();
            int fw = gw, fh = gh;
            WORKER.execute(() -> {
                Region grid = null;
                String failure = null;
                try {
                    byte[] mask = SubjectMask.fromCutout(small, gridBounds, fw, fh);
                    float covered = SubjectMask.coverage(mask);
                    if (covered <= 0f) failure = "empty";
                    else if (covered > .95f) failure = "fullFrame";
                    else grid = SubjectMask.region(mask, fw, fh, fw, fh);
                } catch (RuntimeException | OutOfMemoryError e) {
                    failure = e.getClass().getSimpleName();
                } finally {
                    if (small != cut) small.recycle();
                }
                Region published = grid;
                String reason = failure;
                MAIN.post(() -> {
                    synchronized (EditorNativeSubject.class) {
                        if (gen != generation) return; // A newer setObjectRegion: stale.
                    }
                    source = published == null ? null : new Source(key, published, fw, fh, size[0], size[1]);
                    ClockHooks.event("CLOCK_EDITOR_SUBJECT", published == null ? "unavailable reason=" + reason
                            : "native image=" + size[0] + "x" + size[1] + " cutout=" + cut.getWidth() + "x" + cut.getHeight()
                            + " bound=" + bounds.toShortString() + " objectRegion=" + regionBounds.toShortString()
                            + " grid=" + fw + "x" + fh + " subject=" + published.getBounds().toShortString());
                    ClockHooks.invalidateGlyphs();
                });
            });
        } catch (ReflectiveOperationException | RuntimeException | OutOfMemoryError e) {
            ClockHooks.event("CLOCK_EDITOR_SUBJECT", "unavailable reason=" + e.getClass().getSimpleName());
        }
    }

    /**
     * Main thread. The subject in display pixels for an editor window whose root is the whole
     * display at the origin, projected through the preview's current drawable bounds; null with a
     * logged reason otherwise.
     */
    static DepthSource.Mask mask(int displayW, int displayH) {
        Source s = source;
        View view = cropView.get();
        if (s == null || view == null || !view.isAttachedToWindow()) return null;
        RectF drawn;
        int rotation;
        try {
            drawn = (RectF) drawableBounds.invoke(view);
            rotation = (Integer) orientation.invoke(view);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
        if (drawn == null || drawn.isEmpty() || rotation % 360 != 0 || !aspectMatches(drawn, s.imageW(), s.imageH())) {
            String why = drawn == null || drawn.isEmpty() ? "noDrawable" : rotation % 360 != 0 ? "rotated" : "aspect";
            if (!why.equals(lastUnprojected)) ClockHooks.event("CLOCK_EDITOR_SUBJECT", "unprojected reason=" + why);
            lastUnprojected = why;
            return null;
        }
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        String key = s.key() + "@" + at[0] + "," + at[1] + ":" + drawn.toShortString() + ":" + displayW + "x" + displayH;
        lastUnprojected = null;
        if (key.equals(projectedKey)) return projected;
        Region subject = project(s.grid(), s.gridW(), s.gridH(), drawn, at[0], at[1], displayW, displayH);
        projectedKey = key;
        projected = subject.isEmpty() ? null : new DepthSource.Mask(key, "editor", subject, subject.getBoundaryPath(),
                subject.getBounds(), displayW, displayH, "native+editor");
        return projected;
    }

    static boolean aspectMatches(RectF drawn, int imageW, int imageH) {
        float a = drawn.width() / drawn.height(), b = imageW / (float) imageH;
        return Math.abs(a - b) <= .02f * b;
    }

    /** Grid region (capture-image space) to display pixels: drawable rect offset by the view's screen origin. */
    static Region project(Region grid, int gridW, int gridH, RectF drawn, int viewX, int viewY, int displayW, int displayH) {
        Matrix m = new Matrix();
        m.setScale(drawn.width() / gridW, drawn.height() / gridH);
        m.postTranslate(viewX + drawn.left, viewY + drawn.top);
        Path path = grid.getBoundaryPath();
        path.transform(m);
        Region out = new Region();
        out.setPath(path, new Region(0, 0, displayW, displayH));
        return out;
    }

    private EditorNativeSubject() {}
}
