package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.app.KeyguardManager;
import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.LayerCapture;

/** One committed ink polarity for the verified ongoing Now Bar card, across both layouts.
 * The card's existing glass body is unchanged. Individual glyphs never sample independently.
 */
final class NowBarGroupTone {
    private static final double ENTER_BLACK_LUMA = 0.90;
    private static final double EXIT_BLACK_LUMA = 0.85;
    private final ToastTone.Ink ink = new ToastTone.Ink();
    private final NowBarIconLease compact, expanded, other, info;
    private final NowBarIconVisibilityBridge bridge;
    private WeakReference<View> root = new WeakReference<>(null);
    private Projection projection;
    private boolean light;

    NowBarGroupTone(NowBarIconLease compact, NowBarIconLease expanded,
                    NowBarIconLease other, NowBarIconLease info, NowBarIconVisibilityBridge bridge) {
        this.compact = compact; this.expanded = expanded; this.other = other; this.info = info;
        this.bridge = bridge;
    }

    boolean light() { return light; }

    void sync(View card, View fill, boolean shown, String packageName) {
        if (!shown || card == null || fill == null) { stop(); return; }
        if (root.get() != card) {
            stop();
            root = new WeakReference<>(card);
        }
        Scene scene = Scene.INSTANCE;
        scene.register(card.getContext());
        projection = Projection.of(card);
        scene.visible.put(this, projection);
        apply(card, scene.black(projection));
        scene.request(projection);
    }

    /** One main-thread commit for all text and all already eligible monochrome glyphs. */
    void apply(View card, boolean lightBackdrop) {
        light = lightBackdrop;
        ink.apply(card, light ? Color.BLACK : Color.WHITE);
        compact.applyTone(light);
        expanded.applyTone(light);
        other.applyTone(light);
        info.applyTone(light);
        syncBridge();
    }

    void syncBridge() {
        bridge.applyGroupTone(expanded.currentTarget(), light ? Color.BLACK : Color.WHITE);
    }

    void stop() {
        if (root.get() != null) Scene.INSTANCE.visible.remove(this);
        ink.restore();
        root.clear();
        projection = null;
        light = false;
    }

    private record Projection(int display, int width, int height, int rotation, int density) {
        @SuppressWarnings("deprecation")
        static Projection of(View card) {
            Display screen = card.getDisplay();
            if (screen == null) return null;
            Point size = new Point();
            screen.getRealSize(size);
            return size.x > 0 && size.y > 0
                    ? new Projection(screen.getDisplayId(), size.x, size.y, screen.getRotation(),
                            card.getResources().getConfiguration().densityDpi)
                    : null;
        }
    }

    /** One capture per event and projection. Per-view leases consume the same committed ink. */
    private static final class Scene {
        static final Scene INSTANCE = new Scene();
        final Handler main = new Handler(Looper.getMainLooper());
        final java.util.concurrent.Executor worker =
                Executors.newSingleThreadExecutor(r -> new Thread(r, "oulg-nowbar-wallpaper"));
        final Map<NowBarGroupTone, Projection> visible = new WeakHashMap<>();
        final Map<Projection, Sample> decisions = new LinkedHashMap<>();
        final Map<Projection, Integer> requested = new HashMap<>();
        KeyguardManager keyguard;
        Context wallpaperContext;
        volatile int generation;
        boolean registered;
        boolean asleep;

        void register(Context context) {
            if (registered) return;
            registered = true;
            Context application = context.getApplicationContext();
            if (application != null) context = application;
            keyguard = context.getSystemService(KeyguardManager.class);
            wallpaperContext = context;
            IntentFilter filter = new IntentFilter(Intent.ACTION_WALLPAPER_CHANGED);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            try {
                context.registerReceiver(new BroadcastReceiver() {
                    @Override public void onReceive(Context c, Intent intent) {
                        String action = intent.getAction();
                        if (Intent.ACTION_SCREEN_OFF.equals(action)) asleep = true;
                        if (Intent.ACTION_SCREEN_ON.equals(action)) asleep = false;
                        invalidate(Intent.ACTION_WALLPAPER_CHANGED.equals(action));
                    }
                }, filter, Context.RECEIVER_EXPORTED);
                WallpaperManager.getInstance(context).addOnColorsChangedListener((colors, which) -> {
                    if ((which & (WallpaperManager.FLAG_LOCK | WallpaperManager.FLAG_SYSTEM)) != 0) invalidate(true);
                }, main);
            } catch (RuntimeException | LinkageError e) {
                Probe.error("NOWBAR_SCENE_LISTENER_FAILED", e);
            }
        }

        void invalidate(boolean wallpaperChanged) {
            generation++;
            if (wallpaperChanged) decisions.clear();
            else decisions.values().removeIf(sample -> !sample.identity().staticImage());
            requested.clear();
            for (NowBarGroupTone tone : new ArrayList<>(visible.keySet())) {
                View card = tone.root.get();
                if (card != null && card.isAttachedToWindow()) {
                    tone.apply(card, black(tone.projection));
                    card.invalidate();
                }
            }
        }

        boolean black(Projection p) {
            Sample cached = decisions.get(p);
            return cached != null && blackInkForLuma(cached.luma(), false);
        }

        boolean active(Projection p) {
            return !asleep && p != null && visible.containsValue(p) && keyguard != null && keyguard.isKeyguardLocked();
        }

        private Sample settledLuma(Projection p, int epoch, Sample cached) {
            WallpaperIdentity before = wallpaperIdentity(wallpaperContext);
            if (before == null || generation != epoch) return null;
            if (before.staticImage() && cached != null && before.equals(cached.identity())) return cached;
            double lower = backdropLuma(p);
            if (generation != epoch || !Double.isFinite(lower)) return null;
            // Only the exceptional black result requires two bright submissions.
            if (blackInkForLuma(lower, false)) {
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                if (generation != epoch) return null;
                lower = Math.min(lower, backdropLuma(p));
            }
            return Double.isFinite(lower) && before.equals(wallpaperIdentity(wallpaperContext))
                    ? new Sample(before, lower) : null;
        }

        void request(Projection p) {
            request(p, false);
        }

        private void request(Projection p, boolean retry) {
            if (!active(p) || requested.containsKey(p)) return;
            if (requested.size() >= 8) {
                requested.clear();
                decisions.clear();
            }
            int epoch = generation;
            requested.put(p, epoch);
            Sample cached = decisions.get(p);
            // Let the lockscreen/wallpaper transaction settle, including multipack on wake.
            main.postDelayed(() -> {
                if (generation != epoch || !Objects.equals(requested.get(p), epoch)) return;
                if (!active(p)) { requested.remove(p); return; }
                worker.execute(() -> {
                    if (generation != epoch) return;
                    Sample sample = settledLuma(p, epoch, cached);
                    main.post(() -> {
                        if (generation != epoch || !Objects.equals(requested.get(p), epoch)) return;
                        if (!active(p)) { requested.remove(p); return; }
                        if (sample == null) decisions.remove(p);
                        else decisions.put(p, sample);
                        boolean darkInk = black(p);
                        for (NowBarGroupTone tone : new ArrayList<>(visible.keySet())) {
                            View card = tone.root.get();
                            if (p.equals(tone.projection) && card != null && card.isAttachedToWindow())
                                tone.apply(card, darkInk);
                        }
                        Probe.log("NOWBAR_GROUP_CONTRAST", "sceneGeneration=" + epoch + " light="
                                + darkInk + " display=" + p.display() + " outcome="
                                + (sample == null ? "invalid" : sample == cached ? "cache" : "capture")
                                + " attempt=" + (retry ? 2 : 1)
                                + " lowerLuma=" + (sample == null ? "-" : sample.luma()));
                        if (sample == null && !retry) {
                            requested.remove(p);
                            request(p, true);
                        }
                    });
                });
            }, 650L);
        }
    }

    private record Sample(WallpaperIdentity identity, double luma) {}

    private record WallpaperIdentity(int lock, int system, String scene, int type) {
        boolean staticImage() { return type == 0 && (lock >= 0 || system >= 0); }
    }

    private static WallpaperIdentity wallpaperIdentity(Context context) {
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            String scene = null;
            try {
                Object reply = WallpaperManager.class.getMethod("semGetWallpaperSceneId", int.class, int.class)
                        .invoke(wm, WallpaperManager.FLAG_LOCK | 4, android.os.Process.myUserHandle().hashCode());
                if (reply instanceof String) scene = (String) reply;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Wake and wallpaper callbacks fence providers without Samsung's scene API.
            }
            int lock = wm.getWallpaperId(WallpaperManager.FLAG_LOCK);
            int system = wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
            int type = -1;
            try {
                int which = lock >= 0 ? WallpaperManager.FLAG_LOCK : WallpaperManager.FLAG_SYSTEM;
                type = (int) WallpaperManager.class.getMethod("semGetWallpaperType", int.class)
                        .invoke(wm, which | 4);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                // Unknown providers are revalidated at wake.
            }
            return new WallpaperIdentity(lock, system, scene, type);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static double backdropLuma(Projection p) {
        Bitmap shot = null;
        Bitmap pixels = null;
        try {
            float scale = 64f / Math.max(p.width(), p.height());
            shot = LayerCapture.belowProcess(p.display(), new Rect(0, 0, p.width(), p.height()),
                    scale, 600L).bitmap();
            if (shot == null) return Double.NaN;
            pixels = shot.copy(Bitmap.Config.ARGB_8888, false);
            if (pixels == null) return Double.NaN;
            int[] colors = new int[pixels.getWidth() * pixels.getHeight()];
            pixels.getPixels(colors, 0, pixels.getWidth(), 0, 0, pixels.getWidth(), pixels.getHeight());
            return lowerLuma(colors);
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            return Double.NaN;
        } finally {
            if (pixels != null && pixels != shot) pixels.recycle();
            if (shot != null) shot.recycle();
        }
    }

    /** A conservative exception across both layout projections: even the darker tiles must
     * be nearly white. Use encoded sRGB luma normalized to 0..1, matching the thresholds. */
    static double lowerLuma(int[] colors) {
        if (colors.length == 0) return Double.NaN;
        double[] values = new double[colors.length];
        for (int i = 0; i < colors.length; i++) {
            int c = colors[i];
            if ((c >>> 24) != 255) return Double.NaN;
            values[i] = (.2126 * ((c >> 16) & 255) + .7152 * ((c >> 8) & 255)
                    + .0722 * (c & 255)) / 255.0;
        }
        java.util.Arrays.sort(values);
        return values[(values.length - 1) / 20];
    }

    /** Dedicated conservative policy, independent of global shade/pop-up tuning. */
    static boolean blackInkForLuma(double luma, boolean wasBlack) {
        if (!Double.isFinite(luma) || luma < 0.0 || luma > 1.0) return wasBlack;
        return luma >= (wasBlack ? EXIT_BLACK_LUMA : ENTER_BLACK_LUMA);
    }
}
