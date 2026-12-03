package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Subject segmentation for the depth effect.
 *
 * <p><b>Semantics, from the seventh device log.</b> {@code background_region} was 8 rectangles whose
 * complement covered [2,2]-[1439,3115] of a 1440x3120 display: it is a coarse placement region for
 * the stretch solver (where the clock may sit), not a silhouette. It is no longer used as a mask.</p>
 *
 * <p><b>Mask.</b> Samsung's deepsky ObjectCapture, run in the Dressroom process
 * ({@link DepthProducer}) on the lock wallpaper as projected on the display, returned over binder
 * through {@code DressRoomProvider.call}. One request per identity (wallpaper ids, scene, display,
 * rotation) on a worker; results for a superseded identity are dropped; a failure is retried with
 * backoff (bounded) and immediately after a wallpaper change. No mask: native drawing.</p>
 *
 * <p><b>Solver.</b> Only the AOD's stretch-clock region provider ({@code aod.k49},
 * WallpaperBgRegionProvider[clock_position]) gets a modified region, and only with a mask for the
 * same scene: native background, plus everything outside the subject, plus the top {@link
 * DepthMask#OVERLAP} of the subject. Every other caller gets the native bundle. The provider's
 * per-scene cache is cleared when the flag or the mask changes, so the next measurement uses it.</p>
 */
final class DepthSource {
    static final int FLAG_LOCK = 2;
    /** AOD classes whose calls may see the relaxed region (stretch clock placement only). */
    static final String SOLVER_CONSUMER = "aod.k49";
    static final long RETRY_MS = 15_000L;
    static final int MAX_FAILURES = 3;

    record Mask(String identity, String scene, Region subject, Path path, Rect bounds, int width, int height,
            String route) {}

    private static final ThreadLocal<Boolean> OWN_CALL = new ThreadLocal<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r, "oulg-clock-depth"),
            new ThreadPoolExecutor.DiscardPolicy());
    private static final long CHECK_MS = 1000L;

    private static volatile Mask current;
    /** Identity the latest request was made for; a result for any other identity is stale. */
    private static volatile String wanted;
    private static volatile String failedIdentity;
    private static int failures;
    /** Engine owned by Samsung: next attempt not before this (uptime ms). */
    private static volatile long busyUntil;
    static final long BUSY_WAIT_MS = 5_000L;
    private static long failedAt, checkedAt;
    private static boolean running;
    private static String lastSolverLog;
    private static WeakReference<Object> solverCache = new WeakReference<>(null);

    static Mask current() {
        return current;
    }

    /** Bumped when a wallpaper is set (a native save may keep the wallpaper ids and scene token). */
    private static volatile long contentRevision;

    /** A wallpaper was set: new content revision; the shown mask stops matching and is replaced. */
    static void contentChanged() {
        contentRevision++;
        wallpaperChanged();
    }

    /** Main thread: a wallpaper change re-checks at once and forgets a failure. */
    static void wallpaperChanged() {
        forgetRecent();
        checkedAt = 0;
        failedIdentity = null;
        failures = 0;
        clearSolverCache();
    }

    /** Main thread. Throttled identity check; segmentation only runs for a new identity. */
    /** Display projection of the last refresh (main thread): what a cached mask must match. */
    private static volatile int lastWidth, lastHeight, lastRotation = -1;

    /**
     * R19 (E2: cache hits published 250-870 ms after the new scene's first draw: the reuse went
     * through the worker, an IPC for the wallpaper ids, a post back and the 1 s check throttle).
     * Main thread, at the scene change itself: the scene's cached mask becomes current at once
     * (same scene token, content revision and projection; rotating collections keep their wallpaper
     * ids), or none. Never the previous scene's. The full identity check still runs at the next
     * draw, unthrottled.
     */
    static void sceneShown(String token) {
        if (token == null) return;
        Mask shown = current;
        if (shown != null && token.equals(shown.scene())) return;
        String revision = "|c" + contentRevision + "|", projection = "|r" + lastRotation;
        Mask kept = null;
        synchronized (RECENT) {
            for (Mask m : RECENT.values()) {
                if (token.equals(m.scene()) && m.width() == lastWidth && m.height() == lastHeight
                        && m.identity().contains(revision) && m.identity().endsWith(projection)) kept = m;
            }
        }
        kept = chosen(kept);
        current = kept;
        checkedAt = 0;
        if (kept != null) {
            clearSolverCache();
            ClockHooks.event("CLOCK_DEPTH_MASK", "reused scene#" + Integer.toHexString(kept.scene().hashCode())
                    + " sync=sceneChange");
        } else if (shown != null) {
            ClockHooks.event("CLOCK_DEPTH_MASK", "cleared scene=" + token + " reason=sceneChange");
        }
        ClockHooks.invalidateGlyphs();
    }

    static void refresh(Context context, int width, int height, int rotation) {
        lastWidth = width;
        lastHeight = height;
        lastRotation = rotation;
        long now = SystemClock.uptimeMillis();
        if (now - checkedAt < CHECK_MS || running) return;
        checkedAt = now;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        running = true;
        WORKER.execute(() -> {
            try {
                load(app, width, height, rotation);
            } finally {
                MAIN.post(() -> running = false);
            }
        });
    }

    /**
     * Content identity of a mask: the photo (wallpaper ids, scene token, content revision) and its
     * projection (display size, rotation). Nothing optical (blur, light, refraction, wake, clock
     * geometry or the glass frame's revision) is part of it, so those never re-segment.
     */
    static String identity(String wallpaper, String scene, int width, int height, int rotation) {
        return wallpaper + "|" + scene + "|c" + contentRevision + "|" + width + "x" + height + "|r" + rotation;
    }

    /** Whether a failed identity may be retried now (bounded, with backoff). */
    static boolean retryAllowed(String identity, String failed, int failures, long failedAt, long now) {
        if (!identity.equals(failed)) return true;
        // Bounded, never permanent: after MAX_FAILURES the same identity is tried again only after
        // EXHAUSTED_RETRY_MS (Dressroom may come up late, the SDK may finish loading).
        if (failures >= MAX_FAILURES) return now - failedAt >= EXHAUSTED_RETRY_MS;
        return now - failedAt >= RETRY_MS * failures;
    }

    static final long EXHAUSTED_RETRY_MS = 10 * 60_000L;

    /** Producer state for logs, also after failures ran out. */
    static String status() {
        Mask m = current;
        return "mask=" + (m == null ? "none" : m.route() + " " + m.bounds().toShortString()) + " failures=" + failures
                + "/" + MAX_FAILURES + " lastFailure=" + lastFailure + " running=" + running + " landscapeDepth{"
                + VexFwkDepth.last() + "}";
    }

    private static volatile String lastFailure = "none";

    static final int RECENT_MASKS = 4;
    private static final java.util.LinkedHashMap<String, Mask> RECENT = new java.util.LinkedHashMap<>(8, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Mask> eldest) {
            return size() > RECENT_MASKS;
        }
    };

    static Mask recent(String identity) {
        synchronized (RECENT) {
            return RECENT.get(identity);
        }
    }

    static void remember(Mask mask) {
        synchronized (RECENT) {
            RECENT.put(mask.identity(), mask);
        }
    }

    static void forgetRecent() {
        synchronized (RECENT) {
            RECENT.clear();
        }
    }

    /**
     * Mask state of one scene for the policy log: ready (published for this scene), failed (the
     * producer's last reason: noSubject, error) or pending. Depth on never means stretch in any of
     * them; only occlusion depends on it.
     */
    static String state(String token) {
        Mask m = current;
        if (m != null && m.scene().equals(token)) return "mask=ready";
        String failed = failedIdentity;
        if (failed != null && token != null && failed.contains("|" + token + "|")) return "mask=failed:" + lastFailure;
        return "mask=pending";
    }

    /** Whether a finished result may be published: it must answer the latest request. */
    static boolean publishable(String resultIdentity, String latest) {
        return resultIdentity != null && resultIdentity.equals(latest);
    }

    private static void load(Context context, int width, int height, int rotation) {
        // R21: the VexFwk probe is settled (R20: bind=securityException, SystemUI lacks
        // BIND_BROKER_SERVICE) and no longer runs; landscapes use SkySegmentation.
        ManagerBackdrop managerSource = new ManagerBackdrop(context);
        // The scene token is in the identity (rotating collections keep their wallpaper ids).
        String scene = WallpaperScene.token(context);
        String wallpaper = managerSource.wallpaperIdentity();
        int type = managerSource.type(managerSource.which());
        WallpaperScene.lockType(type);
        boolean rotating = WallpaperScene.rotating(type);
        String identity = identity(wallpaper, scene, width, height, rotation);
        Mask mask = current;
        if (mask != null && mask.identity().equals(identity)) return;
        // Round 14: the scene shown again (rotating collection, next lap): its own mask, at once.
        // Same identity = same wallpaper ids, scene token, display size and rotation.
        Mask kept = chosen(recent(identity));
        if (kept != null) {
            MAIN.post(() -> {
                if (current != null && current.identity().equals(identity)) return;
                current = kept;
                ClockHooks.event("CLOCK_DEPTH_MASK", "reused scene#" + Integer.toHexString(kept.scene().hashCode()));
                clearSolverCache();
                ClockHooks.invalidateGlyphs();
                ClockHooks.depthScene(kept.scene(), "maskReused");
            });
            return;
        }
        if (mask != null) MAIN.post(() -> {
            // Another wallpaper/scene/display: the old mask never applies to it.
            if (current != null && !current.identity().equals(identity)) {
                current = null;
                ClockHooks.invalidateGlyphs();
            }
        });
        long now = SystemClock.uptimeMillis();
        if (now < busyUntil || !retryAllowed(identity, failedIdentity, failures, failedAt, now)) return;
        wanted = identity;
        Bundle reply;
        try {
            reply = rotating ? sceneReply(context, identity, scene, width, height)
                    : context.getContentResolver().call(DepthProducer.AUTHORITY, DepthProducer.METHOD, identity, null);
        } catch (RuntimeException e) {
            reply = DepthProducer.error("binder:" + e.getClass().getSimpleName());
        }
        if (reply != null && reply.getFloatArray("luma") != null)
            LumaAudit.original(scene, wallpaper, "depth:" + reply.getString("lumaRoute"), reply.getFloatArray("luma"));
        if (!scene.equals(WallpaperScene.token(context))) {
            // The photo changed while the mask was made: it belongs to the previous scene.
            report("stale", "sceneChanged");
            return;
        }
        Mask next = decode(reply, identity, scene, width, height);
        if (next == null) {
            String reason = reply == null ? "noReply" : reply.getString("error", "invalidReply");
            if (reason.startsWith("busy")) {
                // Samsung is using its engine (editor, analysis, save): wait, never count it as a
                // failure, and keep whatever mask/policy is current (no fallback to adaptive stretch).
                busyUntil = SystemClock.uptimeMillis() + BUSY_WAIT_MS;
                report(reason, "native priority wait=" + BUSY_WAIT_MS);
                return;
            }
            failures = identity.equals(failedIdentity) ? failures + 1 : 1;
            failedIdentity = identity;
            failedAt = SystemClock.uptimeMillis();
            lastFailure = reason;
            report(reason, "attempt=" + failures + "/" + MAX_FAILURES + " display=" + width + "x" + height);
            return;
        }
        ClockHooks.event("CLOCK_DEPTH_MASK", "route=" + next.route() + " subject=" + next.bounds().toShortString()
                + " rects=" + DepthMask.rects(next.subject()) + " mask=" + next.width() + "x" + next.height()
                + " display=" + width + "x" + height + " scene#" + Integer.toHexString(scene.hashCode()));
        MAIN.post(() -> {
            if (!publishable(next.identity(), wanted)) {
                report("stale", "dropped");
                return;
            }
            failedIdentity = null;
            failures = 0;
            current = next;
            remember(next);
            clearSolverCache();
            ClockHooks.invalidateGlyphs();
            // Mask committed: the scene's layout is checked again (no new save, owner or toggle).
            ClockHooks.depthScene(next.scene(), "mask");
        });
    }

    /**
     * Rotating collection: the settled capture of the scene on screen (route D rules: shown lock
     * screen only, wallpaper layers only) is what gets segmented, so mask and texture are one photo.
     */
    private static Bundle sceneReply(Context context, String identity, String scene, int width, int height) {
        android.app.KeyguardManager keyguard = context.getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
        CaptureBackdrop capture = CaptureBackdrop.of(context, () -> keyguard != null && keyguard.isKeyguardLocked()
                && power != null && power.isInteractive());
        capture.rotating = () -> true;
        int w = Math.max(1, Math.round(width * DepthProducer.SCALE)), h = Math.max(1, Math.round(height * DepthProducer.SCALE));
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        try {
            String route = capture.drawNative(image);
            if (route == null || route.startsWith("!")) return DepthProducer.error("scene:" + route);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
            Bundle extras = new Bundle();
            extras.putByteArray("image", out.toByteArray());
            extras.putInt("displayWidth", width);
            extras.putInt("displayHeight", height);
            extras.putString("scene", scene);
            return context.getContentResolver().call(DepthProducer.AUTHORITY, DepthProducer.METHOD_IMAGE, identity, extras);
        } finally {
            image.recycle();
        }
    }

    /** R20: native semantic detections per mask identity (display px), beside the mask. */
    private static final java.util.Map<String, SubjectRegion.Semantics> SEMANTICS =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(8, .75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, SubjectRegion.Semantics> e) {
                    return size() > 8;
                }
            });

    static SubjectRegion.Semantics semantics(String identity) {
        return identity == null ? null : SEMANTICS.get(identity);
    }

    static void semantics(String identity, Bundle reply, float sx, float sy) {
        String status = reply.getString(SemanticProbe.STATUS);
        if (status == null) {
            SEMANTICS.remove(identity);
            return;
        }
        int[] faces = SemanticProbe.toDisplay(reply.getIntArray(SemanticProbe.FACES), 5, 0, sx, sy);
        int[] objects = SemanticProbe.toDisplay(reply.getIntArray(SemanticProbe.OBJECTS), 5, 1, sx, sy);
        SEMANTICS.put(identity, new SubjectRegion.Semantics(faces, objects, Float.NaN));
        ClockHooks.event("CLOCK_SEMANTIC", status + " labels=" + labels(objects));
    }

    private static String labels(int[] objects) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i + 4 < objects.length; i += 5) b.append(i == 0 ? "" : ",").append(objects[i]);
        return b.length() == 0 ? "-" : b.toString();
    }

    /** Reply to mask; null when absent, malformed or for another display size. */
    static Mask decode(Bundle reply, String identity, String scene, int width, int height) {
        Choices c = choices(reply, identity, scene, width, height);
        if (c == null) return null;
        synchronized (CHOICES) {
            CHOICES.put(identity, c);
        }
        return select(c, mode(), band);
    }

    /**
     * R22 Depth modes: the subject (ObjectCapture) and landscape (sky/horizon) masks of one photo,
     * both kept. A mode change or the clock moving picks again from these, never segments again.
     */
    record Choices(Mask subject, Mask landscape) {}

    static final int MODE_AUTO = 0, MODE_SUBJECT = 1, MODE_LANDSCAPE = 2;

    private static final java.util.LinkedHashMap<String, Choices> CHOICES = new java.util.LinkedHashMap<>(8, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Choices> eldest) {
            return size() > 8;
        }
    };

    /** Where the clock was last drawn on the display (main thread); empty until known. */
    private static volatile Rect band = new Rect();

    static Choices choices(Bundle reply, String identity, String scene, int width, int height) {
        if (reply == null || reply.containsKey("error")) return null;
        int w = reply.getInt("width"), h = reply.getInt("height");
        if (w <= 0 || h <= 0 || reply.getInt("displayWidth") != width || reply.getInt("displayHeight") != height) {
            return null;
        }
        byte[] mask = SubjectMask.inflate(reply.getByteArray("mask"), w * h);
        if (mask == null) return null;
        String route = reply.getString("route", "objectCapture");
        float[] border = reply.getFloatArray("skyBorder");
        Mask landscape = border != null && border.length == w
                ? landscape(border, w, h, identity, scene, width, height, reply.getString("skyRoute", "sky")) : null;
        Mask subject = null;
        if (!route.startsWith("sky")) {
            Region r = SubjectMask.region(mask, w, h, width, height);
            if (!r.isEmpty()) subject = new Mask(identity, scene, r, r.getBoundaryPath(), r.getBounds(), width, height, route);
        } else if (landscape == null) {
            // R21 replies: the ground mask only.
            Region r = SubjectMask.region(mask, w, h, width, height);
            if (!r.isEmpty()) landscape = new Mask(identity, scene, r, r.getBoundaryPath(), r.getBounds(), width, height, route);
        }
        if (subject == null && landscape == null) return null;
        semantics(identity, reply, width / (float) w, height / (float) h);
        return new Choices(subject, landscape);
    }

    /**
     * The ground as a smooth polyline through the subpixel border (one vertex per mask column),
     * closed along the bottom: the clip follows the ridge instead of the mask's pixel staircase.
     */
    static Mask landscape(float[] border, int w, int h, String identity, String scene, int width, int height,
            String route) {
        float sx = width / (float) w, sy = height / (float) h;
        Path path = new Path();
        path.moveTo(0, height);
        path.lineTo(0, Math.max(0, Math.min(height, border[0] * sy)));
        for (int x = 0; x < w; x++) path.lineTo((x + .5f) * sx, Math.max(0, Math.min(height, border[x] * sy)));
        path.lineTo(width, Math.max(0, Math.min(height, border[w - 1] * sy)));
        path.lineTo(width, height);
        path.close();
        // The region (coverage tests) per display column span, rounded to display rows.
        Region region = new Region();
        for (int x = 0; x < w; x++) {
            int left = Math.round(x * sx), right = Math.round((x + 1) * sx);
            int top = Math.max(0, Math.min(height, Math.round(border[x] * sy)));
            if (right > left && top < height) region.op(left, top, right, height, Region.Op.UNION);
        }
        if (region.isEmpty()) return null;
        return new Mask(identity, scene, region, path, region.getBounds(), width, height, route);
    }

    static int mode() {
        String raw = io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(
                io.github.igorcv88.oneuiliquidglass.config.ClockSettings.DEPTH_MODE);
        try {
            int m = raw == null ? MODE_AUTO : (int) Math.round(Double.parseDouble(raw));
            return m == MODE_SUBJECT || m == MODE_LANDSCAPE ? m : MODE_AUTO;
        } catch (NumberFormatException e) {
            return MODE_AUTO;
        }
    }

    /**
     * Subject: ObjectCapture's mask, the landscape only without one. Landscape: the sky/horizon
     * mask, people included, the subject only without a sky. Automatic, from the part of the
     * clock each mask covers:
     * <ul>
     *   <li>a mask that covers some of the clock but leaves it legible (DepthMask.MAX_HIDDEN)
     *       wins, the subject first;</li>
     *   <li>when none does, the one hiding the least;</li>
     *   <li>while the clock's place is unknown, the subject.</li>
     * </ul>
     */
    static Mask select(Choices c, int mode, Rect clock) {
        if (c == null) return null;
        if (c.subject() == null) return c.landscape();
        if (c.landscape() == null) return c.subject();
        if (mode == MODE_SUBJECT) return c.subject();
        if (mode == MODE_LANDSCAPE) return c.landscape();
        if (clock == null || clock.isEmpty()) return c.subject();
        float s = DepthMask.hiddenFraction(c.subject().subject(), clock);
        float l = DepthMask.hiddenFraction(c.landscape().subject(), clock);
        boolean sOk = s > .01f && s <= DepthMask.MAX_HIDDEN, lOk = l > .01f && l <= DepthMask.MAX_HIDDEN;
        if (sOk) return c.subject();
        if (lOk) return c.landscape();
        return s <= l ? c.subject() : c.landscape();
    }

    /** The mask chosen for a known photo now (mode, clock), from its kept choices; else {@code m}. */
    static Mask chosen(Mask m) {
        if (m == null) return null;
        Choices c;
        synchronized (CHOICES) {
            c = CHOICES.get(m.identity());
        }
        Mask out = c == null ? null : select(c, mode(), band);
        return out == null ? m : out;
    }

    /**
     * Main thread. The clock's display box (union of its slots). A move of more than a slot's
     * height can change the automatic choice; it is re-picked from the kept masks.
     */
    static void clockBand(Rect box) {
        if (box == null || box.isEmpty()) return;
        Rect before = band;
        if (Math.abs(before.top - box.top) < box.height() / 4 && Math.abs(before.bottom - box.bottom) < box.height() / 4
                && !before.isEmpty()) return;
        band = new Rect(box);
        if (mode() == MODE_AUTO) reselect("clock");
    }

    /** Main thread: configuration changed (the Depth mode may have). */
    static void configChanged() {
        reselect("config");
    }

    private static void reselect(String why) {
        Mask shown = current;
        Mask next = chosen(shown);
        if (next == null || next == shown) return;
        current = next;
        remember(next);
        ClockHooks.event("CLOCK_DEPTH_MASK", "mode=" + mode() + " route=" + next.route() + " why=" + why
                + " scene#" + Integer.toHexString(next.scene().hashCode()));
        clearSolverCache();
        ClockHooks.invalidateGlyphs();
        ClockHooks.depthScene(next.scene(), "mode");
    }

    private static String scene(WallpaperManager manager) {
        int user = android.os.Process.myUserHandle().hashCode();
        try {
            Method sceneId = WallpaperManager.class.getMethod("semGetWallpaperSceneId", int.class, int.class);
            return String.valueOf(sceneId.invoke(manager, FLAG_LOCK, user));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return "noScene";
        }
    }

    /** The AOD's region cache (aod.k49), captured when it is built; cleared on flag/mask change. */
    static void solverCacheOwner(Object provider) {
        solverCache = new WeakReference<>(provider);
    }

    static void clearSolverCache() {
        Object provider = solverCache.get();
        if (provider == null) return;
        for (Class<?> c = provider.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!java.util.Map.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    Object map = f.get(provider);
                    if (map instanceof java.util.concurrent.ConcurrentHashMap<?, ?> m) m.clear();
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    // Cache stays; the next scene change refreshes it natively.
                }
            }
        }
        ClockHooks.event("CLOCK_DEPTH_SOLVER", "cacheCleared");
    }

    /** True when the current call comes from the stretch-clock region provider. */
    static boolean stretchConsumer(StackTraceElement[] stack) {
        for (StackTraceElement e : stack) if (SOLVER_CONSUMER.equals(e.getClassName())) return true;
        return false;
    }

    /**
     * Region shown to the stretch solver: native background, everything that is not subject, and
     * the top {@code overlap} of the subject. Bounds stay the native ones (the AOD cache checks them).
     */
    static Region relax(Region background, Region subject, float overlap) {
        Region relaxed = new Region(background);
        if (subject == null || subject.isEmpty()) return relaxed;
        Rect bounds = background.getBounds();
        Region outside = new Region(bounds);
        outside.op(subject, Region.Op.DIFFERENCE);
        relaxed.op(outside, Region.Op.UNION);
        Rect box = subject.getBounds();
        Region band = new Region(box.left, box.top, box.right,
                box.top + Math.round(box.height() * Math.max(0f, Math.min(1f, overlap))));
        band.op(subject, Region.Op.INTERSECT);
        relaxed.op(band, Region.Op.UNION);
        relaxed.op(bounds, Region.Op.INTERSECT);
        return relaxed;
    }

    /** Depth layout for the stretch solver: the whole native region is free (no subject obstacle). */
    static Region depthLayout(Region background) {
        return new Region(background.getBounds());
    }

    private static void report(String reason, String detail) {
        ClockHooks.event("CLOCK_DEPTH_FALLBACK_NATIVE", "reason=" + reason + " " + detail);
    }

    private DepthSource() {}
}
