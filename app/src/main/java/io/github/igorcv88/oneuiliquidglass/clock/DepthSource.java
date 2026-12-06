package io.github.igorcv88.oneuiliquidglass.clock;

import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.github.igorcv88.oneuiliquidglass.config.ProductFlags;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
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
            String route, LandscapeMatte matte, Path blurPath) {
        Mask(String identity, String scene, Region subject, Path path, Rect bounds, int width, int height,
                String route) {
            this(identity, scene, subject, path, bounds, width, height, route, null, path);
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), r -> new Thread(r, "oulg-clock-depth"),
            new ThreadPoolExecutor.DiscardPolicy());
    private static final long CHECK_MS = 1000L;

    record Frame(String identity, String scene, int width, int height, int rotation, long revision,
            Choices choices, String source, String skyStatus, String subjectStatus,
            long skyCheckedAt, String skyEvidence, long subjectCheckedAt, String subjectEvidence,
            float[] captureProbe) {
        Frame(String identity, String scene, int width, int height, int rotation, long revision,
                Choices choices, String source, String skyStatus, String subjectStatus, long skyCheckedAt, String skyEvidence) {
            this(identity, scene, width, height, rotation, revision, choices, source, skyStatus, subjectStatus,
                    skyCheckedAt, skyEvidence, skyCheckedAt, "producer", null);
        }

        boolean negativeSubject() {
            return choices.subject() == null && !"error".equals(subjectStatus);
        }
        Frame(String identity, String scene, int width, int height, int rotation, long revision,
                Choices choices, String source, String skyStatus, String subjectStatus) {
            this(identity, scene, width, height, rotation, revision, choices, source, skyStatus, subjectStatus,
                    SystemClock.uptimeMillis(), "producer");
        }

        boolean negativeSky() {
            return choices.landscape() == null && ("noSky".equals(skyStatus) || "invalidBorder".equals(skyStatus));
        }

        boolean matches(String token, int w, int h, int r, long rev) {
            return scene.equals(token) && width == w && height == h && rotation == r && revision == rev;
        }

        boolean retry() {
            return "error".equals(skyStatus) || "error".equals(subjectStatus);
        }
    }

    private static volatile Frame current;
    private static volatile String failedIdentity;
    private static int failures;
    /** Engine owned by Samsung: next attempt not before this (uptime ms). */
    private static volatile long busyUntil;
    static final long BUSY_WAIT_MS = 5_000L;
    static final long SKY_INITIAL_RECHECK_MS = 2_000L, SKY_CAPTURE_RETRY_MS = 15_000L,
            SKY_CONFIRMED_RECHECK_MS = 180_000L;
    private static volatile String forceSkyIdentity;
    static final long SUBJECT_FIRST_RECHECK_MS = 2_000L, SUBJECT_CONFIRMED_RECHECK_MS = 180_000L;

    static boolean subjectDue(Frame frame, boolean rotating, long now) {
        return rotating && frame != null && frame.negativeSubject()
                && now - frame.subjectCheckedAt() >= ("paired".equals(frame.subjectEvidence())
                        ? SUBJECT_CONFIRMED_RECHECK_MS : SUBJECT_FIRST_RECHECK_MS);
    }

    /** Do not choose a background occluder while rotating foreground evidence is provisional. */
    static boolean pendingForeground(Frame frame) {
        return frame != null && frame.captureProbe() != null && frame.choices().subject() == null
                && !"paired".equals(frame.subjectEvidence());
    }

    static boolean compatibleCapture(float[] a, float[] b) {
        return a != null && b != null && a.length == 24 * 52 && a.length == b.length
                && CaptureBackdrop.difference(a, b) < CaptureBackdrop.SETTLED;
    }
    private static int lastRequestedMode = 0;

    static boolean negativeDue(Frame f, long now, boolean forced) {
        if (f == null || !f.negativeSky()) return false;
        long delay = forced ? SKY_INITIAL_RECHECK_MS : "shown".equals(f.skyEvidence()) ? SKY_CONFIRMED_RECHECK_MS
                : "captureFailed".equals(f.skyEvidence()) ? SKY_CAPTURE_RETRY_MS : SKY_INITIAL_RECHECK_MS;
        return now - f.skyCheckedAt() >= delay;
    }
    private static long failedAt, checkedAt;
    private static boolean running;
    private static WeakReference<Object> solverCache = new WeakReference<>(null);

    static Frame current() {
        Frame frame = current;
        return frame != null && frame.matches(WallpaperScene.last(), lastWidth, lastHeight, lastRotation,
                contentRevision) ? frame : null;
    }

    static Mask currentSubject() {
        Frame frame = current();
        return frame == null ? null : frame.choices().subject();
    }

    /** Bumped when a wallpaper is set (a native save may keep the wallpaper ids and scene token). */
    private static volatile long contentRevision;

    /** A wallpaper was set: new content revision; the shown mask stops matching and is replaced. */
    static void contentChanged() {
        contentRevision++;
        busyUntil = 0;
        forceSkyIdentity = null;
        current = null;
        synchronized (RECENT) {
            RECENT.clear();
        }
        wallpaperChanged();
        NotificationAnchor.subjectChanged();
    }

    /** Main thread: a wallpaper change re-checks at once and forgets a failure. */
    static void wallpaperChanged() {
        checkedAt = 0;
        failedIdentity = null;
        failures = 0;
        clearSolverCache();
    }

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
        if (token == null || !token.equals(WallpaperScene.last())) return;
        Frame shown = current;
        if (shown != null && shown.matches(token, lastWidth, lastHeight, lastRotation, contentRevision)) return;
        Frame kept = null;
        synchronized (RECENT) {
            for (Frame f : RECENT.values()) {
                if (f.matches(token, lastWidth, lastHeight, lastRotation, contentRevision)) kept = f;
            }
            if (kept != null) RECENT.get(kept.identity());
        }
        current = kept;
        NotificationAnchor.subjectChanged();
        checkedAt = 0;
        if (kept != null) {
            clearSolverCache();
            ClockHooks.event("CLOCK_DEPTH_MASK", "reused key=" + hash(kept.identity()) + " sync=sceneChange");
        } else if (shown != null) {
            ClockHooks.event("CLOCK_DEPTH_MASK", "cleared scene=" + token + " reason=sceneChange");
        }
        ClockHooks.invalidateGlyphs();
    }

    /** Main thread: throttled checks, with segmentation scoped to the current photo and projection. */
    static void refresh(Context context, int width, int height, int rotation) {
        if (lastWidth != width || lastHeight != height || lastRotation != rotation) {
            lastWidth = width;
            lastHeight = height;
            lastRotation = rotation;
            checkedAt = 0;
        }
        int requested = mode();
        if (requested != lastRequestedMode) {
            lastRequestedMode = requested;
            Frame frame = current();
            if (requested != MODE_SUBJECT && frame != null && frame.negativeSky()) {
                forceSkyIdentity = frame.identity();
                checkedAt = 0;
            }
        }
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
        return identity(wallpaper, scene, width, height, rotation, contentRevision);
    }

    private static String identity(String wallpaper, String scene, int width, int height, int rotation, long revision) {
        return wallpaper + "|" + scene + "|c" + revision + "|sky25|" + width + "x" + height + "|r" + rotation;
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
        Frame frame = current();
        return "mask=" + (frame == null ? "none" : "subject:" + frame.subjectStatus() + ",sky:" + frame.skyStatus())
                + " failures=" + failures + "/" + MAX_FAILURES + " lastFailure=" + lastFailure + " running=" + running
                + " landscapeDepth{" + VexFwkDepth.last() + "}";
    }

    private static volatile String lastFailure = "none";

    static final int RECENT_MASKS = 4;
    private static final java.util.LinkedHashMap<String, Frame> RECENT = new java.util.LinkedHashMap<>(8, .75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Frame> eldest) {
            return size() > RECENT_MASKS;
        }
    };

    /**
     * Mask state of one scene for the policy log: ready (published for this scene), failed (the
     * producer's last reason: noSubject, error) or pending. Depth on never means stretch in any of
     * them; only occlusion depends on it.
     */
    static String state(String token) {
        Frame frame = current();
        if (frame != null && frame.scene().equals(token)) {
            return frame.choices().subject() != null || frame.choices().landscape() != null
                    ? "mask=ready" : "mask=unavailable";
        }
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
        long revision = contentRevision;
        String identity = identity(wallpaper, scene, width, height, rotation, revision);
        Frame kept;
        synchronized (RECENT) {
            kept = RECENT.get(identity);
        }
        boolean recoverSubject = subjectDue(kept, rotating, SystemClock.uptimeMillis());
        if (kept != null) {
            MAIN.post(() -> publish(kept, "maskReused"));
            long now = SystemClock.uptimeMillis();
            boolean forced = identity.equals(forceSkyIdentity);
            if (!recoverSubject && !kept.retry() && negativeDue(kept, now, forced)) {
                if (forced) forceSkyIdentity = null;
                verifyLandscape(context, managerSource, wallpaper, kept);
                return;
            }
            ClockHooks.event("CLOCK_DEPTH_CACHE", "consumer hit key=" + hash(identity)
                    + " sky=" + kept.skyStatus() + " evidence=" + kept.skyEvidence());
            if (!kept.retry() && !recoverSubject) return;
            if (recoverSubject) ClockHooks.trace("CLOCK_DEPTH_CACHE", "subjectRecheck",
                    "scene=" + scene + " key=" + hash(identity) + " previous=" + kept.subjectStatus());
        } else {
            ClockHooks.trace("CLOCK_DEPTH_CACHE", "consumer miss key=" + hash(identity),
                    "scene=" + scene + " revision=" + revision + " rotating=" + rotating
                            + " projection=" + width + "x" + height + "/" + rotation);
            Frame old = current;
            if (old != null && !old.identity().equals(identity)) MAIN.post(() -> {
                if (current == old) {
                    current = null;
                    NotificationAnchor.subjectChanged();
                    ClockHooks.invalidateGlyphs();
                }
            });
        }
        long now = SystemClock.uptimeMillis();
        if (now < busyUntil || !retryAllowed(identity, failedIdentity, failures, failedAt, now)) return;
        Bundle reply;
        try {
            reply = rotating ? sceneReply(context, identity, scene, width, height)
                    : context.getContentResolver().call(DepthProducer.AUTHORITY, DepthProducer.METHOD, identity, null);
        } catch (RuntimeException e) {
            reply = DepthProducer.error("binder:" + e.getClass().getSimpleName());
        }
        if (reply != null && reply.getFloatArray("luma") != null)
            LumaAudit.original(scene, wallpaper, "depth:" + reply.getString("lumaRoute"), reply.getFloatArray("luma"));
        managerSource.forgetIdentity();
        if (!publishable(identity, identity(managerSource.wallpaperIdentity(), WallpaperScene.token(context),
                width, height, rotation)) || !scene.equals(WallpaperScene.freshToken(context))
                || width != lastWidth || height != lastHeight || rotation != lastRotation) {
            report("stale", "projectionOrSceneChanged");
            return;
        }
        SubjectRegion.Semantics priorSemantics = kept == null ? null : semantics(kept.identity());
        Choices choices = choices(reply, identity, scene, width, height);
        if (choices == null) {
            String reason = reply == null ? "noReply" : reply.getString("error", "invalidReply");
            if (reason.startsWith("busy")) {
                busyUntil = SystemClock.uptimeMillis() + BUSY_WAIT_MS;
                report(reason, "native priority wait=" + BUSY_WAIT_MS);
                if (kept != null) scheduleSkyCheck(context, kept, BUSY_WAIT_MS);
                return;
            }
            failure(identity, reason, width, height);
            if (kept != null && failures <= MAX_FAILURES)
                scheduleSkyCheck(context, kept, RETRY_MS * failures);
            return;
        }
        String skyStatus = reply.getString("skyStatus", "none");
        if (choices.landscape() != null) skyStatus = "ready";
        else if ("ready".equals(skyStatus)) skyStatus = "invalidBorder";
        String subjectStatus = reply.getString("subjectStatus", "none");
        if (choices.subject() != null) subjectStatus = "ready";
        else if ("ready".equals(subjectStatus)) subjectStatus = "invalidMask";
        float[] probe = reply.getFloatArray("captureProbe");
        // A recovery request processes both layers from one captured frame. A previously
        // positive layer may survive a failed new detection only when the captures agree.
        if (kept != null && compatibleCapture(kept.captureProbe(), probe)) {
            if (choices.subject() == null && kept.choices().subject() != null) {
                choices = new Choices(kept.choices().subject(), choices.landscape());
                subjectStatus = "ready";
                if (priorSemantics != null) SEMANTICS.put(identity, priorSemantics);
            }
            if (choices.landscape() == null && kept.choices().landscape() != null) {
                choices = new Choices(choices.subject(), kept.choices().landscape());
                skyStatus = "ready";
            }
        }
        long checked = SystemClock.uptimeMillis();
        Frame next = new Frame(identity, scene, width, height, rotation, revision, choices,
                reply.getString("wallpaperRoute", "unknown"), skyStatus, subjectStatus,
                checked, "producer", checked, recoverSubject ? "paired" : "producer", probe);
        if (next.retry()) failure(identity, "error".equals(skyStatus) ? "skyFailed" : "subjectFailed", width, height);
        else {
            failedIdentity = null;
            failures = 0;
        }
        MAIN.post(() -> publish(next, "mask"));
        if (next.retry()) scheduleRetry(context, next);
        else if (next.negativeSky() || (rotating && next.negativeSubject() && !recoverSubject))
            scheduleSkyCheck(context, next, SKY_INITIAL_RECHECK_MS);
    }

    /** Recheck ONLY the landscape on a settled capture of the shown wallpaper. Never touch the
     * native subject engine or discard a valid subject because a landscape is unavailable. */
    private static void verifyLandscape(Context context, ManagerBackdrop manager, String wallpaper, Frame kept) {
        Bundle sky = new Bundle();
        String route = "!capture:unavailable";
        int w = kept.width(), h = kept.height();
        android.graphics.Bitmap image = null;
        try {
            float scale = DepthProducer.skyScale(w, h);
            image = android.graphics.Bitmap.createBitmap(Math.max(1, Math.round(w * scale)),
                    Math.max(1, Math.round(h * scale)), android.graphics.Bitmap.Config.ARGB_8888);
            CaptureBackdrop capture = settledCapture(context);
            route = capture.drawNative(image, kept.scene());
            if (route != null && !route.startsWith("!")) {
                sky.putFloatArray("captureProbe", CaptureBackdrop.probe(image));
                DepthProducer.putLandscape(sky, image, route, hash(kept.identity()));
            }
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            route = "!capture:" + e.getClass().getSimpleName();
        } finally {
            if (image != null) image.recycle();
        }
        manager.forgetIdentity();
        if (!publishable(kept.identity(), identity(manager.wallpaperIdentity(), WallpaperScene.token(context),
                w, h, kept.rotation())) || !kept.scene().equals(WallpaperScene.freshToken(context))
                || w != lastWidth || h != lastHeight || kept.rotation() != lastRotation) {
            report("stale", "skyRecheckProjectionOrSceneChanged");
            return;
        }
        String status = sky.getString("skyStatus", "error");
        Mask landscape = decodeLandscape(sky, kept.identity(), kept.scene(), w, h);
        boolean captured = "noSky".equals(status) || landscape != null;
        float[] probe = sky.getFloatArray("captureProbe");
        // Rotating frames must not combine a subject from one photo with the ridge of another.
        if (captured && kept.captureProbe() != null && !compatibleCapture(kept.captureProbe(), probe)) {
            synchronized (RECENT) {
                if (RECENT.get(kept.identity()) == kept) RECENT.remove(kept.identity());
            }
            MAIN.post(() -> {
                if (current == kept) {
                    current = null;
                    NotificationAnchor.subjectChanged();
                    checkedAt = 0;
                    ClockHooks.invalidateGlyphs();
                    refresh(context, w, h, kept.rotation());
                }
            });
            report("stale", "skyRecheckCaptureMismatch key=" + hash(kept.identity()));
            return;
        }
        Frame next = new Frame(kept.identity(), kept.scene(), w, h, kept.rotation(), kept.revision(),
                new Choices(kept.choices().subject(), landscape), kept.source(),
                landscape != null ? "ready" : kept.skyStatus(), kept.subjectStatus(), SystemClock.uptimeMillis(),
                captured ? "shown" : "captureFailed", kept.subjectCheckedAt(), kept.subjectEvidence(),
                kept.captureProbe());
        ClockHooks.trace("CLOCK_DEPTH_CACHE", "recheck key=" + hash(kept.identity()),
                "scene=" + kept.scene() + " route=" + route + " sky=" + next.skyStatus()
                        + " evidence=" + next.skyEvidence() + " input=" + sky.getInt("skyWidth") + "x" + sky.getInt("skyHeight")
                        + " detail=" + sky.getString("skyDetail", "none"));
        MAIN.post(() -> publish(next, "skyRechecked"));
        if (!captured) scheduleSkyCheck(context, next, SKY_CAPTURE_RETRY_MS);
    }

    private static CaptureBackdrop settledCapture(Context context) {
        android.app.KeyguardManager keyguard = context.getSystemService(android.app.KeyguardManager.class);
        android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
        CaptureBackdrop capture = CaptureBackdrop.of(context, () -> keyguard != null && keyguard.isKeyguardLocked()
                && power != null && power.isInteractive());
        // Require settled frames even on static wallpapers: a transient old frame is not evidence.
        capture.rotating = () -> true;
        capture.scene = () -> WallpaperScene.freshToken(context);
        return capture;
    }

    private static void scheduleSkyCheck(Context context, Frame next, long delay) {
        MAIN.postDelayed(() -> {
            android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
            android.app.KeyguardManager keyguard = context.getSystemService(android.app.KeyguardManager.class);
            if (current() == next && ClockHooks.enabled(ProductFlags.CLOCK_DEPTH)
                    && power != null && power.isInteractive() && keyguard != null && keyguard.isKeyguardLocked())
                refresh(context, next.width(), next.height(), next.rotation());
        }, delay + 100L);
    }

    private static void failure(String identity, String reason, int width, int height) {
        failures = identity.equals(failedIdentity) ? failures + 1 : 1;
        failedIdentity = identity;
        failedAt = SystemClock.uptimeMillis();
        lastFailure = reason;
        report(reason, "key=" + hash(identity) + " attempt=" + failures + "/" + MAX_FAILURES
                + " display=" + width + "x" + height);
    }

    private static void scheduleRetry(Context context, Frame next) {
        int attempt = failures;
        if (attempt >= MAX_FAILURES) return;
        MAIN.postDelayed(() -> {
            android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
            android.app.KeyguardManager keyguard = context.getSystemService(android.app.KeyguardManager.class);
            if (current() == next && ClockHooks.enabled(ProductFlags.CLOCK_DEPTH)
                    && power != null && power.isInteractive() && keyguard != null && keyguard.isKeyguardLocked()) {
                refresh(context, next.width(), next.height(), next.rotation());
            }
        }, RETRY_MS * attempt);
    }

    private static void publish(Frame next, String why) {
        Frame before = current;
        if (before == next || !next.matches(WallpaperScene.last(), lastWidth, lastHeight, lastRotation,
                contentRevision)) return;
        // A reused result loses to a newer result for the same projection.
        if ("maskReused".equals(why) && before != null && before.identity().equals(next.identity())) return;
        synchronized (RECENT) {
            RECENT.put(next.identity(), next);
        }
        current = next;
        if (before == null || before.choices().subject() != next.choices().subject())
            NotificationAnchor.subjectChanged();
        ClockHooks.trace("CLOCK_DEPTH_MASK", "key=" + hash(next.identity()), "scene=" + next.scene()
                + " source=" + next.source() + " subject=" + next.subjectStatus() + " landscape=" + next.skyStatus()
                + " projection=" + next.width() + "x" + next.height() + "/" + next.rotation() + " why=" + why
                + " skyEvidence=" + next.skyEvidence() + " subjectEvidence=" + next.subjectEvidence());
        clearSolverCache();
        ClockHooks.invalidateGlyphs();
        ClockHooks.depthScene(next.scene(), why);
    }

    static String hash(String identity) {
        return Integer.toHexString(identity.hashCode());
    }

    /**
     * Rotating collection: the settled capture of the scene on screen (route D rules: shown lock
     * screen only, wallpaper layers only) is what gets segmented, so mask and texture are one photo.
     */
    private static Bundle sceneReply(Context context, String identity, String scene, int width, int height) {
        CaptureBackdrop capture = settledCapture(context);
        int w = Math.max(1, Math.round(width * DepthProducer.SCALE)), h = Math.max(1, Math.round(height * DepthProducer.SCALE));
        float scale = DepthProducer.skyScale(width, height);
        android.graphics.Bitmap projected = null, image = null;
        try {
            projected = android.graphics.Bitmap.createBitmap(Math.max(w, Math.round(width * scale)),
                    Math.max(h, Math.round(height * scale)), android.graphics.Bitmap.Config.ARGB_8888);
            String route = capture.drawNative(projected, scene);
            if (route == null || route.startsWith("!")) return DepthProducer.error("scene:" + route);
            float[] probe = CaptureBackdrop.probe(projected);
            // Exactly one settled capture: full border locally, previous half-size JPEG for the
            // native subject SDK. The high-resolution image never crosses Binder.
            image = android.graphics.Bitmap.createScaledBitmap(projected, w, h, true);
            Bundle high = new Bundle();
            DepthProducer.putLandscape(high, projected, route, hash(identity));
            if (projected != image) { projected.recycle(); projected = null; }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out);
            Bundle extras = new Bundle();
            extras.putByteArray("image", out.toByteArray());
            extras.putInt("displayWidth", width);
            extras.putInt("displayHeight", height);
            extras.putString("scene", scene);
            Bundle reply = context.getContentResolver().call(DepthProducer.AUTHORITY, DepthProducer.METHOD_IMAGE, identity, extras);
            if (reply != null && !reply.containsKey("error")) {
                reply.putFloatArray("captureProbe", probe);
                // Keep an already valid half-size border if the higher-resolution detector
                // disagrees. Never regress a positive mask merely to change its resolution.
                if ("ready".equals(high.getString("skyStatus"))
                        || ("noSky".equals(high.getString("skyStatus")) && !reply.containsKey("skyBorder"))) {
                    reply.putAll(high);
                }
            }
            return reply;
        } catch (OutOfMemoryError e) {
            return DepthProducer.error("scene:memory");
        } finally {
            if (image != null && image != projected) image.recycle();
            if (projected != null) projected.recycle();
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
        return c.subject() != null ? c.subject() : c.landscape();
    }

    /** Independently decoded layers of the same photo and projection. */
    record Choices(Mask subject, Mask landscape) {}

    static final int MODE_AUTO = 0, MODE_SUBJECT = 1, MODE_LANDSCAPE = 2;

    static Choices choices(Bundle reply, String identity, String scene, int width, int height) {
        if (reply == null || reply.containsKey("error")) return null;
        int w = reply.getInt("width"), h = reply.getInt("height");
        if (w <= 0 || h <= 0 || (long) w * h > 16L << 20
                || reply.getInt("displayWidth") != width || reply.getInt("displayHeight") != height) return null;
        String route = reply.getString("route", "objectCapture");
        int skyW = reply.getInt("skyWidth", w), skyH = reply.getInt("skyHeight", h);
        Mask landscape = decodeLandscape(reply, identity, scene, width, height);
        ClockHooks.trace("CLOCK_DEPTH_MASK", "decoded key=" + hash(identity),
                "subjectInput=" + w + "x" + h + " skyInput=" + skyW + "x" + skyH
                        + " sky=" + reply.getString("skyStatus", "none")
                        + " detail=" + reply.getString("skyDetail", "none")
                        + " matte=" + (landscape != null && landscape.matte() != null));
        byte[] mask = SubjectMask.inflate(reply.getByteArray("mask"), w * h);
        Mask subject = null;
        if (mask != null && !route.startsWith("sky")) {
            Region r = SubjectMask.region(mask, w, h, width, height);
            if (!r.isEmpty()) subject = new Mask(identity, scene, r, r.getBoundaryPath(), r.getBounds(), width, height, route);
        } else if (mask != null && landscape == null) {
            // R21 replies used a bitmap for the ground layer.
            Region r = SubjectMask.region(mask, w, h, width, height);
            if (!r.isEmpty()) landscape = new Mask(identity, scene, r, r.getBoundaryPath(), r.getBounds(), width, height, route);
        }
        if (subject == null && landscape == null && !reply.getBoolean("noLayers")) return null;
        semantics(identity, reply, width / (float) w, height / (float) h);
        return new Choices(subject, landscape);
    }

    static Mask decodeLandscape(Bundle reply, String identity, String scene, int width, int height) {
        int w = reply.getInt("skyWidth", reply.getInt("width"));
        int h = reply.getInt("skyHeight", reply.getInt("height"));
        float[] border = reply.getFloatArray("skyBorder");
        if (border == null || w <= 0 || h <= 0 || border.length != w || (long) w * h > (16L << 20)) return null;
        for (float y : border) if (!Float.isFinite(y) || y < 0f || y > h) return null;
        Path path = groundPath(border, h, width, height);
        Region region = new Region();
        region.setPath(path, new Region(0, 0, width, height));
        float fraction = DepthMask.area(region) / (float) ((long) width * height);
        if (fraction < .05f || fraction > .95f) return null;
        LandscapeMatte matte = null;
        try {
            matte = LandscapeMatte.create(border, reply.getByteArray("skyCoverage"), w, h, width, height, reply.getIntArray("skyForegroundColors"));
        } catch (RuntimeException | OutOfMemoryError e) {
            report("matte", "fallback=" + e.getClass().getSimpleName());
        }
        Path blur = matte == null ? path : groundPath(matte.blurBorder, h, width, height);
        Rect bounds = region.getBounds();
        if (matte != null) {
            android.graphics.RectF blurBounds = new android.graphics.RectF();
            blur.computeBounds(blurBounds, true);
            bounds.top = Math.min(bounds.top, (int) Math.floor(blurBounds.top));
        }
        return new Mask(identity, scene, region, path, bounds, width, height,
                reply.getString("skyRoute", "sky"), matte, blur);
    }

    private static Path groundPath(float[] border, int h, int width, int height) {
        int w = border.length;
        float sx = width / (float) w, sy = height / (float) h;
        Path path = new Path();
        path.moveTo(0, height);
        path.lineTo(0, border[0] * sy);
        for (int x = 0; x < w; x++) path.lineTo((x + .5f) * sx, border[x] * sy);
        path.lineTo(width, border[w - 1] * sy);
        path.lineTo(width, height);
        path.close();
        return path;
    }

    static int mode() {
        String raw = io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(
                io.github.igorcv88.oneuiliquidglass.config.ClockSettings.DEPTH_MODE);
        return parseMode(raw);
    }

    static int parseMode(String raw) {
        try {
            int m = raw == null ? MODE_AUTO : (int) Math.round(Double.parseDouble(raw));
            return m == MODE_SUBJECT || m == MODE_LANDSCAPE ? m : MODE_AUTO;
        } catch (NumberFormatException e) {
            return MODE_AUTO;
        }
    }

    static String modeName(int mode) {
        return switch (mode) {
            case MODE_SUBJECT -> "subject";
            case MODE_LANDSCAPE -> "landscape";
            default -> "automatic";
        };
    }

    /** Automatic uses the actual painted clock area. Prefer the subject when both work. */
    static Mask select(Choices c, int mode, long subjectHidden, long landscapeHidden, long painted) {
        if (mode == MODE_LANDSCAPE) return c.landscape();
        if (mode == MODE_SUBJECT) return c.subject() != null ? c.subject() : c.landscape();
        // A meaningful foreground must not turn into a background-landscape cut merely
        // because the foreground would hide too much time. Draw whole in that case.
        if (c.subject() != null && painted > 0 && subjectHidden > painted * .01)
            return DepthMask.groupOccludes(subjectHidden, painted) ? c.subject() : null;
        if (c.landscape() != null && meaningful(landscapeHidden, painted)) return c.landscape();
        return null;
    }

    private static boolean meaningful(long hidden, long painted) {
        return hidden > painted * .01 && DepthMask.groupOccludes(hidden, painted);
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
