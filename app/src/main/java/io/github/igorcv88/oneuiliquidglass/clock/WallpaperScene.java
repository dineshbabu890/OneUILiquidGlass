package io.github.igorcv88.oneuiliquidglass.clock;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import java.lang.reflect.Method;

/**
 * The scene the lock wallpaper shows now, as an opaque token for texture and mask identities
 * (round 12, rotating wallpapers).
 *
 * <p>A rotating collection (custompack, {@code UnifiedWallpaperService}, type 3) keeps the same
 * wallpaper ids while the photo changes: round-12 evidence showed three scene ids over 18 queries
 * with every composition served from one generation, i.e. the previous photo refracted. Contract
 * (AOD {@code GetWallpaperSceneIdUseCase}): {@code WallpaperManager.semGetWallpaperSceneId(which,
 * userId)} with {@code which = FLAG_LOCK | FLAG_DISPLAY_PHONE} (6); the reply is a String or
 * null.</p>
 *
 * <p>When the API is unavailable or answers nothing, the token is a wake epoch (incremented on every
 * screen-on), so a rotating wallpaper's texture and mask are never reused across a lock/wake cycle.
 * Only the token is logged, hashed; never an image.</p>
 */
final class WallpaperScene {
    static final int WHICH_LOCK_PHONE = 2 | 4;
    private static final long CACHE_MS = 250L;
    private static String cached;
    private static long cachedAt;
    private static volatile int wakeEpoch;
    private static boolean registered;
    private static String lastLogged;

    /** Raw scene id or null (API missing, or no scene). */
    static String sceneId(Context context) {
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            Method m = WallpaperManager.class.getMethod("semGetWallpaperSceneId", int.class, int.class);
            int user = android.os.Process.myUserHandle().hashCode();
            Object id = m.invoke(wm, WHICH_LOCK_PHONE, user);
            if (id == null) id = m.invoke(wm, ManagerBackdrop.FLAG_LOCK, user);
            String s = id == null ? null : String.valueOf(id);
            return s == null || s.isEmpty() || "null".equals(s) ? null : s;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * Identity token: "s" + hash of the scene id, or "w" + wake epoch when there is none. Cached for
     * a quarter second (several draws per frame ask).
     */
    static synchronized String token(Context context) {
        register(context);
        long now = SystemClock.uptimeMillis();
        if (cached != null && now - cachedAt < CACHE_MS) return cached;
        String scene = sceneId(context);
        cached = scene != null ? "s" + Integer.toHexString(scene.hashCode()) : "w" + wakeEpoch;
        cachedAt = now;
        if (!cached.equals(lastLogged)) {
            lastLogged = cached;
            ClockHooks.trace("CLOCK_SCENE", "token=" + cached, "source=" + (scene != null ? "sceneId" : "wakeEpoch"));
            ClockHooks.sceneChanged(cached);
        }
        return cached;
    }

    /** Uncached check for a worker that must not cross a wallpaper scene boundary. */
    static String freshToken(Context context) {
        String scene = sceneId(context);
        return scene == null ? "w" + wakeEpoch : DepthPolicy.token(scene);
    }

    /** Last token handed out (logged), or null before the first draw. */
    static synchronized String last() {
        return lastLogged;
    }

    static synchronized void forget() {
        cached = null;
    }

    /**
     * Round 13 (P0-B): the epoch advanced on every screen-on, so a static wallpaper with no scene id
     * (type 7 LayeredWallpaperService showed tokens w18…w30) lost its texture and mask at every wake
     * and the glass came back only after a new settled capture (median ~950 ms from native to route D
     * in the log). Now only a rotating type (or an unknown one) advances on every wake; a known
     * non-rotating wallpaper keeps its epoch across quick wakes and refreshes it after
     * {@link #STATIC_REFRESH_MS}, which bounds how long a layered wallpaper that changed its own
     * pixels can keep an older capture. A new wallpaper changes the ids, which are in every identity.
     */
    static final long STATIC_REFRESH_MS = 3 * 60_000L;
    static final int TYPE_UNKNOWN = Integer.MIN_VALUE;
    private static volatile int lockType = TYPE_UNKNOWN;
    private static volatile long epochAt;

    /**
     * Round 17b (owner's long-idle wake log): the expiry above also advanced the epoch, which is in
     * every texture identity, so the first wake after 3 min lost a valid texture (noFrame, native
     * body, firstRefraction ~1 s) while a quick second wake kept it (12 ms). Expiry is now a
     * revalidation, not an invalidation: the identity is kept, the texture stays on screen, and
     * its content is checked in the background (capture route: the wake verify; engine routes: a
     * re-render under the same identity). Only an unknown or rotating type invalidates per wake.
     */
    enum WakeAction { ADVANCE, REVALIDATE, KEEP }

    static WakeAction wakeAction(int type, long sinceLast) {
        if (type == TYPE_UNKNOWN || rotating(type)) return WakeAction.ADVANCE;
        return sinceLast >= STATIC_REFRESH_MS ? WakeAction.REVALIDATE : WakeAction.KEEP;
    }

    /** True only when the wake changes the identity (unknown or rotating type). */
    static boolean advanceEpoch(int type, long sinceLastAdvance) {
        return wakeAction(type, sinceLastAdvance) == WakeAction.ADVANCE;
    }

    private static volatile WakeAction lastAction = WakeAction.KEEP;

    static WakeAction lastWakeAction() {
        return lastAction;
    }

    /** The lock wallpaper's type, as last read by a backdrop or mask producer. */
    static void lockType(int type) {
        lockType = type < 0 ? TYPE_UNKNOWN : type;
    }

    private static volatile long wakeAt = -1;
    private static volatile boolean advanced;

    /** Milliseconds since the last screen-on, once per wake (then -1). */
    static synchronized long wakeLatency() {
        if (wakeAt < 0) return -1;
        long waited = SystemClock.uptimeMillis() - wakeAt;
        wakeAt = -1;
        return waited;
    }

    private static long stageWake = -1;
    private static boolean screenOff;

    static synchronized boolean wakeGeometryWindow() {
        return screenOff || (stageWake >= 0 && SystemClock.uptimeMillis() - stageWake < 1500L);
    }
    private static final java.util.Set<String> STAGES = new java.util.HashSet<>();

    /**
     * Milliseconds from the last screen-on to the first time this stage is reached, once per wake
     * (then -1). Stages are distinct: a glass route drawn ({@link #wakeLatency}) is not refraction
     * with an exact field ({@code "refraction"}).
     */
    static synchronized long wakeStage(String stage) {
        if (stageWake < 0 || !STAGES.add(stage)) return -1;
        return SystemClock.uptimeMillis() - stageWake;
    }

    static boolean lastWakeAdvanced() {
        return advanced;
    }

    static synchronized long wakeAgeMs() {
        return stageWake < 0 ? -1L : SystemClock.uptimeMillis() - stageWake;
    }

    static boolean staticWithoutScene() {
        return lockType != TYPE_UNKNOWN && !rotating(lockType);
    }

    static int wakeEpoch() {
        return wakeEpoch;
    }

    private static void register(Context context) {
        if (registered || context == null) return;
        registered = true;
        try {
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            filter.addAction(Intent.ACTION_WALLPAPER_CHANGED);
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    if (Intent.ACTION_WALLPAPER_CHANGED.equals(intent.getAction())) {
                        ClockHooks.wallpaperSaved();
                        return;
                    }
                    if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                        synchronized (WallpaperScene.class) {
                            screenOff = true;
                        }
                    }
                    if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                        long now = SystemClock.uptimeMillis();
                        WakeAction action = wakeAction(lockType, now - epochAt);
                        lastAction = action;
                        advanced = action == WakeAction.ADVANCE;
                        if (advanced) wakeEpoch++;
                        if (action != WakeAction.KEEP) epochAt = now;
                        wakeAt = now;
                        synchronized (WallpaperScene.class) {
                            screenOff = false;
                            stageWake = now;
                            STAGES.clear();
                        }
                        forget();
                        ClockHooks.woke(action == WakeAction.REVALIDATE);
                        return;
                    }
                    forget();
                }
            }, filter, Context.RECEIVER_NOT_EXPORTED);
        } catch (RuntimeException e) {
            // No receiver: the scene id alone (or the wallpaper ids) identify the texture.
        }
    }

    /** Wallpaper types whose photo changes without an id change (custompack / multipack). */
    static boolean rotating(int type) {
        return type == 3;
    }

    private WallpaperScene() {}
}
