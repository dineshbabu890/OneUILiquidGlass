package io.github.igorcv88.oneuiliquidglass.hooks.ongoing;

import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.glass.LiveGlassDrawable;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;

/**
 * Album art over the module's glass in the shade's media player and in the Live Updates stack's
 * media card (both QSMediaCornerRoundedView#media_carousel_layout, same subtree on DZIF).
 *
 * <p>Two layers occlude the glass (PR #159, DZIF, 04/11/2026, both surfaces): shade_album_art
 * (originImage, circleReveal/newImage, and its own opaque ColorDrawable) and its sibling above,
 * sec_album_art, which leaves a dark film over the glass when only the art is hidden. Hiding only
 * sec_album_art changed nothing visible; hiding both showed the glass with working controls. #158
 * lowered only shade_album_art, so the film stayed and nothing changed on screen.</p>
 *
 * <p>Applied while glass is behind, in one pre-draw (no frame with only one of them changed):
 * shade_album_art gets the configured opacity as a group alpha (originImage and newImage share it
 * and the circle reveal composes inside one layer, so their overlap is not denser during a track
 * change), its ColorDrawable alpha 0, and sec_album_art alpha 0. Controls, header, text and
 * WaveSeekbar are not touched. A value Samsung (or a framework Fade) writes meanwhile becomes the
 * native value and ours follows it proportionally (native x opacity, native x 0). Without glass,
 * with the property off, on detach or error, every native value is handed back exactly.</p>
 *
 * <p>Opacity: the app's "Opacidade da capa de mídia" slider (5%-100% in 5% steps), the same
 * key as {@code debug.oulg.mediaart}, read through Tuning (app setting first, then the system
 * property): unset = 0.50; a number is clamped to [0.05, 1.00]; "0" or "off" keeps the media
 * native. {@code debug.oulg.mediaart.alpha}: "transition" (default,
 * View.setTransitionAlpha, which leaves Samsung's own alpha field alone) or "view"
 * (View.setAlpha, the call #159 showed effective). Both are read when a root attaches and when it
 * draws again after a pause of {@link #SESSION_GAP_MS}, never on every frame. The layer binding
 * is resolved after layout or when a cached layer detaches or changes visibility. Stable frames
 * use the cached views without walking the media subtree.</p>
 */
public final class MediaArtGlass implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener,
        ViewTreeObserver.OnGlobalLayoutListener {
    public static final String PROPERTY = "debug.oulg.mediaart";
    public static final String PROBE_PROPERTY = "debug.oulg.mediaart.probe";
    public static final String ALPHA_PROPERTY = "debug.oulg.mediaart.alpha";
    static final float DEFAULT_OPACITY = io.github.igorcv88.oneuiliquidglass.glass.Tuning.MEDIA_ART_DEFAULT,
            MIN_OPACITY = io.github.igorcv88.oneuiliquidglass.glass.Tuning.MEDIA_ART_MIN, MAX_OPACITY = 1.00f,
            OFF = io.github.igorcv88.oneuiliquidglass.glass.Tuning.MEDIA_ART_NATIVE;
    static final long SESSION_GAP_MS = 1000;
    static final long GLASS_HANDOFF_MS = 100;
    private static final String ROOT_CLASS = "com.android.systemui.media.QSMediaCornerRoundedView";

    /** Whether the module's glass is drawn under a shade notification row right now. */
    public interface RowGlass { boolean drawsGlass(View row); }
    interface PropertySource { String get(); }

    /** Resource entry names; tests swap them for framework ids that Robolectric knows. */
    static final class Names {
        final String root, art, stackHolder, overlay;
        Names(String root, String art, String stackHolder) { this(root, art, stackHolder, "sec_album_art"); }
        Names(String root, String art, String stackHolder, String overlay) {
            this.root = root; this.art = art; this.stackHolder = stackHolder; this.overlay = overlay;
        }
    }
    static final Names DZIF = new Names("media_carousel_layout", "shade_album_art", "stack_expand_contents");

    static Names names = DZIF;
    static RowGlass rowGlass = row -> false;
    private static java.util.function.Consumer<View> shadeCompositionChanged = row -> {};
    private static RimSource rimSource = (row, art, rim) -> {};
    public interface RimSource { void apply(View row, View art, MediaArtRim rim); }
    private final MediaArtRim rim = new MediaArtRim();
    private boolean nativeForeground = true;
    /** The opacity, already parsed (production: Tuning, which reads the app setting first). */
    interface OpacitySource { float get(); }
    static OpacitySource opacitySource = () -> io.github.igorcv88.oneuiliquidglass.glass.Tuning.get().mediaArt;
    static PropertySource probeProperty = () -> systemProperty(PROBE_PROPERTY);
    static PropertySource alphaProperty = () -> systemProperty(ALPHA_PROPERTY);
    static LongSupplier clock = SystemClock::uptimeMillis;
    private static final Map<View, MediaArtGlass> WATCHED = new WeakHashMap<>();
    private static final Map<View, WeakReference<MediaArtGlass>> SHADE_ROWS = new WeakHashMap<>();
    private static Method getter;
    private final android.os.Handler detachHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean pendingStackDetach;
    private final Runnable finishStackDetach = this::expireStackDetach;

    static boolean hasStackComposition(View host) {
        if (!(host instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) host;
        for (int i = 0; i < group.getChildCount(); i++) {
            MediaArtGlass media = WATCHED.get(group.getChildAt(i));
            if (media != null && media.context == Context.STACK && media.artLease.held()) return true;
        }
        return false;
    }

    /** The row reads the composition committed by the media pre-draw listener. */
    public static boolean usesNativeShadeForeground(View row) {
        WeakReference<MediaArtGlass> ref = SHADE_ROWS.get(row);
        MediaArtGlass media = ref == null ? null : ref.get();
        if (media == null) return false;
        View root = media.root.get();
        if (root == null || !root.isShown()) return false;
        return media.nativeForeground;
    }

    /**
     * PR 235 R5d: the media card's composition for its ink (SurfaceInk.media): the art's mean sRGB luma
     * (NaN unknown) and its drawn alpha (1 when native). Read on the pre-draw that binds a new art image,
     * never per frame.
     */
    public static float shadeArtLuma(View row) {
        MediaArtGlass media = shadeMedia(row);
        return media == null ? Float.NaN : media.artLuma;
    }
    /** R5h: whether this row is a media card the shade follows (its art owns its body and ink). */
    public static boolean isShadeMedia(View row) { return shadeMedia(row) != null; }
    /** R5h: changes whenever the shown art's cells are read again (a cache key for the hooks). */
    public static int shadeArtVersion(View row) {
        MediaArtGlass media = shadeMedia(row);
        return media == null ? 0 : media.artMapVersion;
    }
    public static float shadeArtAlpha(View row) {
        MediaArtGlass media = shadeMedia(row);
        if (media == null || media.art == null || !media.artLease.held()) return 1f;
        return media.art.getAlpha() * media.art.getTransitionAlpha();
    }
    private static MediaArtGlass shadeMedia(View row) {
        WeakReference<MediaArtGlass> ref = SHADE_ROWS.get(row);
        MediaArtGlass media = ref == null ? null : ref.get();
        if (media == null) return null;
        View root = media.root.get();
        return root == null || !root.isShown() ? null : media;
    }
    private float artLuma = Float.NaN;
    private Object artKey;
    /**
     * PR 235 R5h: the art as cropped on screen, {@link #MAP_COLS} x {@link #MAP_ROWS} cells of sRGB
     * luma over the art view's bounds (NaN: not covered), read with {@link #artLuma}; null unknown.
     */
    private float[] artMap;
    private int artMapVersion;
    private int artMapW, artMapH;
    private java.lang.ref.WeakReference<View> artMapView;
    static final int MAP_COLS = 24, MAP_ROWS = 12;

    /**
     * PR 235 R5h: the shown art under the screen rectangle {@code rect} (left, top, right, bottom):
     * {mean, p10, p90, coverage} of its cells (coverage: share of the rectangle the image covers),
     * or null when the row has no measured art in the shade. Cheap: cached cells, no drawing.
     */
    public static float[] shadeArtArea(View row, int[] rect) {
        MediaArtGlass media = shadeMedia(row);
        if (media == null || media.artMap == null || rect == null || rect.length < 4) return null;
        View v = media.artMapView == null ? null : media.artMapView.get();
        if (v == null || v.getWidth() != media.artMapW || v.getHeight() != media.artMapH) return null;
        int[] xy = new int[2];
        v.getLocationOnScreen(xy);
        return io.github.igorcv88.oneuiliquidglass.glass.SurfaceInk.mapArea(media.artMap, MAP_COLS, MAP_ROWS, v.getWidth(), v.getHeight(),
                rect[0] - xy[0], rect[1] - xy[1], rect[2] - xy[0], rect[3] - xy[1]);
    }

    private static android.widget.ImageView artImageView(View v, int depth) {
        if (v == null || !v.isShown() || depth > 3) return null;
        if (v instanceof android.widget.ImageView) return (android.widget.ImageView) v;
        if (!(v instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) v;
        android.widget.ImageView best = null;
        int bestArea = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            android.widget.ImageView iv = artImageView(c, depth + 1);
            int area = c.getWidth() * c.getHeight();
            if (iv != null && iv.getDrawable() != null && area > bestArea) { best = iv; bestArea = area; }
        }
        return best;
    }
    /** The art's image (the largest shown ImageView drawable under the art), identified by its bitmap. */
    private static android.graphics.drawable.Drawable artImage(View v, int depth) {
        if (v == null || !v.isShown() || depth > 3) return null;
        if (v instanceof android.widget.ImageView) return ((android.widget.ImageView) v).getDrawable();
        if (!(v instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) v;
        android.graphics.drawable.Drawable best = null;
        int bestArea = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            android.graphics.drawable.Drawable d = artImage(c, depth + 1);
            int area = c.getWidth() * c.getHeight();
            if (d != null && area > bestArea) { best = d; bestArea = area; }
        }
        return best;
    }
    /** Re-reads the art's luma when its image changed; true when the ink may have to change. */
    private boolean measureArt() {
        android.graphics.drawable.Drawable d = art == null ? null : artImage(art, 0);
        Object key = d instanceof android.graphics.drawable.BitmapDrawable ? ((android.graphics.drawable.BitmapDrawable) d).getBitmap() : d;
        android.widget.ImageView shown = art == null ? null : artImageView(art, 0);
        boolean resized = shown != null && (shown.getWidth() != artMapW || shown.getHeight() != artMapH
                || artMapView == null || artMapView.get() != shown);
        if (key == artKey && !resized) return false;
        boolean imageChanged = key != artKey;
        artKey = key;
        float before = artLuma;
        if (imageChanged) artLuma = io.github.igorcv88.oneuiliquidglass.hooks.DrawnColour.imageLuma(d);
        // R5h: the crop shown on screen, for the areas under the title and the controls.
        float[] map = shown == null ? null : io.github.igorcv88.oneuiliquidglass.hooks.DrawnColour.shownLuma(shown, MAP_COLS, MAP_ROWS);
        artMap = map;
        artMapVersion++;
        artMapW = shown == null ? 0 : shown.getWidth(); artMapH = shown == null ? 0 : shown.getHeight();
        artMapView = shown == null ? null : new java.lang.ref.WeakReference<>(shown);
        Probe.log("MEDIA_ART_LUMA", "art=" + id(art) + " image=" + (d == null ? "null" : d.getClass().getSimpleName())
                + " luma=" + fmt(artLuma) + " root=" + id(root.get()) + " map=" + (map == null ? "none" : MAP_COLS + "x" + MAP_ROWS)
                + " view=" + artMapW + "x" + artMapH + " scale=" + (shown == null ? "none" : String.valueOf(shown.getScaleType())));
        return imageChanged ? !(Float.isNaN(before) && Float.isNaN(artLuma)) && Math.abs(before - artLuma) > .005f : map != null;
    }

    enum Context { NONE, SHADE, STACK }

    private final java.lang.ref.WeakReference<View> root;
    private ViewTreeObserver observer;
    private Context context = Context.NONE;
    private java.lang.ref.WeakReference<View> anchor;
    private View art;
    private boolean bindingDirty;
    private boolean artShown, overlayShown;
    private long missingGlassSince = -1;
    private final Runnable finishHandoff = this::invalidateRoot;
    private View overlayView;
    private float opacity = DEFAULT_OPACITY;
    /** true: View.setAlpha; false: View.setTransitionAlpha (debug.oulg.mediaart.alpha). */
    private boolean viewAlpha;
    private int probeMode;
    private int appliedProbeMode;
    private View leasedProbeArt, leasedProbeOverlay;
    private float nativeProbeArtAlpha, nativeProbeOverlayAlpha;
    private long probeStartMs;
    private long lastFrame = Long.MIN_VALUE / 2;
    private boolean rootChecked, isRoot;
    // Leases: what was changed, on which object, and the native value to hand back.
    private final AlphaLease artLease = new AlphaLease(), overlayLease = new AlphaLease();
    private ColorDrawable leasedFill;
    private int nativeFillAlpha;
    private int reasserts;
    /** The reason of the last native line; null while applied (and before any line). */
    private String lastReason;

    private MediaArtGlass(View root) { this.root = new java.lang.ref.WeakReference<>(root); }

    /** From the hook installation: follows every QSMediaCornerRoundedView SystemUI creates. */
    public static void install(ClassLoader loader, RowGlass rows,
            java.util.function.Consumer<View> foregroundChanged, RimSource shadeRim) {
        shadeCompositionChanged = foregroundChanged;
        rimSource = shadeRim;
        if (rows != null) rowGlass = rows;
        Class<?> c;
        try { c = XposedHelpers.findClassIfExists(ROOT_CLASS, loader); }
        catch (RuntimeException | LinkageError e) { c = null; }
        if (c == null) { Probe.log("MEDIA_ART", "install=false reason=noClass"); return; }
        XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try { if (p.thisObject instanceof View) watch((View) p.thisObject); }
                catch (RuntimeException | LinkageError e) { Probe.error("MEDIA_ART_WATCH_FAILED", e); }
            }
        });
        Probe.log("MEDIA_ART", "install=true");
    }

    /** Idempotent. The resource id is only known after inflation, so the root test waits for attach. */
    static MediaArtGlass watch(View v) {
        MediaArtGlass m = WATCHED.get(v);
        if (m != null) return m;
        m = new MediaArtGlass(v);
        WATCHED.put(v, m);
        v.addOnAttachStateChangeListener(m);
        if (v.isAttachedToWindow()) m.onViewAttachedToWindow(v);
        return m;
    }

    @Override public void onViewAttachedToWindow(View v) {
        if (!rootChecked) {
            rootChecked = true;
            isRoot = names.root.equals(LiveStackExternalProbe.resourceName(v));
            if (!isRoot) {
                // sec_qs_media_controls shares the class: nothing to follow there.
                v.removeOnAttachStateChangeListener(this);
                WATCHED.remove(v);
                return;
            }
        }
        // The same carousel may be re-hosted: the context is resolved again on every attach.
        View previousHost = anchor == null ? null : anchor.get();
        resolveContext(v);
        if (pendingStackDetach) {
            cancelStackDetach();
            if (context != Context.STACK || anchor.get() != previousHost) clearDetachedLayers();
        }
        bindingDirty = true;
        nativeForeground = true;
        readProperties();
        lastFrame = clock.getAsLong();
        observer = v.getViewTreeObserver();
        observer.addOnPreDrawListener(this);
        observer.addOnGlobalLayoutListener(this);
    }

    @Override public void onViewDetachedFromWindow(View v) {
        if (observer != null && observer.isAlive()) {
            observer.removeOnPreDrawListener(this);
            observer.removeOnGlobalLayoutListener(this);
        }
        View row = anchor == null ? null : anchor.get();
        WeakReference<MediaArtGlass> owner = SHADE_ROWS.get(row);
        if (owner != null && owner.get() == this) SHADE_ROWS.remove(row);
        observer = null;
        endHandoff(v);
        if (context == Context.STACK && artLease.held() && appliedProbeMode == 0) {
            cancelStackDetach();
            pendingStackDetach = true;
            detachHandler.postDelayed(finishStackDetach, LiveGlass.CARD_DETACH_GRACE_MS);
        } else clearDetachedLayers();
    }

    private void cancelStackDetach() {
        pendingStackDetach = false;
        detachHandler.removeCallbacks(finishStackDetach);
    }

    private void expireStackDetach() {
        if (!pendingStackDetach) return;
        pendingStackDetach = false;
        clearDetachedLayers();
    }

    private void clearDetachedLayers() {
        restore("detached", null);
        restoreProbe("detached");
        overlayView = null;
        artKey = null; artLuma = Float.NaN; artMap = null; artMapView = null; artMapW = artMapH = 0;
        // WATCHED holds this strongly: a child of the root kept here would keep its weak key
        // (the root, through the parent chain) and the whole card alive. Attach finds it again.
        art = null;
    }

    @Override public void onGlobalLayout() { bindingDirty = true; }

    @Override public boolean onPreDraw() {
        try { sync(); }
        catch (RuntimeException | LinkageError e) {
            restore("error", null);
            restoreProbe("error");
            Probe.error("MEDIA_ART_FAILED", e);
        }
        if (context == Context.SHADE) {
            boolean nativeNow = !artLease.held() || (art.getAlpha() >= 1f && art.getTransitionAlpha() >= 1f);
            boolean artChanged = false;
            if (!nativeNow) {
                try { artChanged = measureArt(); }
                catch (RuntimeException | LinkageError e) { artLuma = Float.NaN; Probe.error("MEDIA_ART_LUMA_FAILED", e); }
            }
            if (nativeNow != nativeForeground || artChanged) {
                nativeForeground = nativeNow;
                View row = anchor == null ? null : anchor.get();
                if (row != null) {
                    try { shadeCompositionChanged.accept(row); }
                    catch (RuntimeException | LinkageError e) { Probe.error("MEDIA_FOREGROUND_FAILED", e); }
                }
            }
        }
        return true;
    }

    void sync() {
        View r = root.get();
        if (r == null) return;
        long now = clock.getAsLong();
        if (context == Context.NONE) return;
        if (now - lastFrame > SESSION_GAP_MS) {
            readProperties();
            bindingDirty = true;
        }
        lastFrame = now;
        // A hidden carousel has no pixels. Keep its current lease across visibility changes
        // during opening; rebind before it next becomes visible.
        if (opacity == OFF && probeMode == 0) {
            restoreProbe("disabled");
            restore("off", null);
            return;
        }
        if (!r.isShown()) return;
        if (bindingDirty || (art != null && (!art.isAttachedToWindow() || art.isShown() != artShown))
                || (overlayView != null && (!overlayView.isAttachedToWindow()
                || overlayView.getParent() != art.getParent()
                || overlayView.isShown() != overlayShown))) {
            View nextArt = findVisibleArt(r);
            View nextOverlay = findOverlaySibling(nextArt);
            if (nextArt != art) {
                restore("rebind", null);
                restoreProbe("rebind");
                art = nextArt;
            } else if (nextOverlay != overlayView) {
                overlayLease.release();
                restoreProbe("overlayRebind");
            }
            overlayView = nextOverlay;
            artShown = art != null && art.isShown();
            overlayShown = overlayView != null && overlayView.isShown();
            bindingDirty = false;
        }
        if (probeMode != 0) {
            // Diagnostic-only: isolate the real pixel producer even if glass eligibility flickers.
            restore("probe", null);
            applyProbe(probeMode);
            return;
        }
        restoreProbe("disabled");
        if (art == null) { restore("noArt", null); return; }
        boolean hasGlass = glassBehind();
        if (hasGlass) {
            endHandoff(r);
        } else {
            if (!artLease.held()) { restore("noGlass", null); return; }
            if (missingGlassSince < 0) {
                missingGlassSince = now;
                r.postDelayed(finishHandoff, GLASS_HANDOFF_MS);
            }
            if (now - missingGlassSince >= GLASS_HANDOFF_MS) {
                restore("noGlass", null);
                return;
            }
        }
        Drawable fill = art.getBackground();
        if (fill != null && !(fill instanceof ColorDrawable)) {
            // An unknown opaque layer: a lower alpha would only darken the art over it.
            restore("unknownFill", fill);
            return;
        }
        apply(fill == null ? null : (ColorDrawable) fill);
        View host = anchor == null ? null : anchor.get();
        if (!hasGlass || host == null || !art.isHardwareAccelerated()) return;
        if (context == Context.SHADE) rimSource.apply(host, art, rim);
        else if (host.getBackground() instanceof LiveGlassDrawable) {
            ((LiveGlassDrawable) host.getBackground()).applyMediaRim(host, host, art, rim);
        }
    }

    private void invalidateRoot() {
        View v = root.get();
        if (v != null) v.invalidate();
    }

    private void endHandoff(View view) {
        if (missingGlassSince < 0) return;
        missingGlassSince = -1;
        view.removeCallbacks(finishHandoff);
    }

    private boolean glassBehind() {
        View a = anchor == null ? null : anchor.get();
        if (a == null) return false;
        if (context == Context.STACK) return a.getBackground() instanceof LiveGlassDrawable
                && ((LiveGlassDrawable) a.getBackground()).showsGlassBehindMedia();
        return rowGlass.drawsGlass(a);
    }

    private void apply(ColorDrawable fill) {
        boolean entering = !artLease.held() && leasedFill == null;
        // Both layers change in this same pre-draw: no frame shows the art translucent under the
        // film, or the film gone over the opaque art.
        boolean changed = artLease.hold(art, viewAlpha, opacity);
        if (overlayView != null) changed |= overlayLease.hold(overlayView, viewAlpha, 0f);
        else overlayLease.release();
        if (fill != leasedFill) {
            restoreFill();
            if (fill != null) {
                // mutate(): a ColorDrawable inflated from a resource shares its state.
                leasedFill = (ColorDrawable) fill.mutate();
                nativeFillAlpha = leasedFill.getAlpha();
            }
            changed = true;
        }
        if (leasedFill != null && leasedFill.getAlpha() != 0) {
            // Samsung's setColor() brings the alpha back: that value is the native one now.
            if (!entering) { nativeFillAlpha = leasedFill.getAlpha(); reasserts++; }
            leasedFill.setAlpha(0);
        }
        if (!changed) return;
        lastReason = null;
        Probe.log("MEDIA_ART", "state=applied context=" + context.name().toLowerCase(Locale.ROOT)
                + " method=" + (viewAlpha ? "view" : "transition") + " opacity=" + fmt(opacity)
                + " art=" + id(art) + " artNative=" + fmt(artLease.nativeValue) + " artApplied=" + fmt(artLease.applied)
                + " overlay=" + id(overlayView)
                + (overlayView == null ? "" : " overlayNative=" + fmt(overlayLease.nativeValue) + " overlayApplied=" + fmt(overlayLease.applied))
                + " fill=" + (leasedFill == null ? "none" : "ColorDrawable/alpha" + nativeFillAlpha)
                + " artShown=" + art.isShown() + " root=" + id(root.get()));
    }

    /** reason is a literal: an unchanged reason is recognised by identity, without building a string. */
    private void restore(String reason, Drawable fill) {
        View r = root.get();
        if (r != null) endHandoff(r);
        boolean held = artLease.held() || overlayLease.held() || leasedFill != null;
        int nativeWrites = artLease.nativeWrites + overlayLease.nativeWrites;
        rim.release();
        artLease.release();
        overlayLease.release();
        restoreFill();
        if (!held && reason == lastReason) return;
        lastReason = reason;
        Probe.log("MEDIA_ART", "state=native context=" + context.name().toLowerCase(Locale.ROOT) + " reason=" + reason
                + (fill == null ? "" : " fill=" + fill.getClass().getName())
                + " restored=" + held + " artAlpha=" + (art == null ? "null" : fmt(art.getAlpha()) + "/" + fmt(art.getTransitionAlpha()))
                + " overlayAlpha=" + (overlayView == null ? "null" : fmt(overlayView.getAlpha()) + "/" + fmt(overlayView.getTransitionAlpha()))
                + " nativeWrites=" + nativeWrites + " fillReasserts=" + reasserts + " root=" + id(root.get()));
        reasserts = 0;
    }

    /**
     * One view's alpha (View alpha or transition alpha) held at native x factor. A value written
     * by someone else while held is taken as the new native value; release hands back the native
     * value only if ours is still in place.
     */
    static final class AlphaLease {
        private View view;
        private boolean viewAlpha;
        float nativeValue = Float.NaN, applied = Float.NaN;
        int nativeWrites;

        boolean held() { return view != null; }

        /** True when the target, the method or the factor changed (a line worth logging). */
        boolean hold(View v, boolean viewMode, float factor) {
            boolean fresh = v != view || viewMode != viewAlpha;
            if (fresh) {
                release();
                view = v;
                viewAlpha = viewMode;
                nativeValue = read();
                applied = Float.NaN;
            }
            float current = read();
            boolean nativeWrite = !fresh && current != applied;
            if (nativeWrite) { nativeValue = current; nativeWrites++; }
            float want = nativeValue * factor;
            boolean factorChanged = !fresh && !nativeWrite && want != applied;
            if (current != want) write(want);
            applied = want;
            return fresh || factorChanged;
        }

        void release() {
            if (view != null && read() == applied) write(nativeValue);
            view = null;
            applied = Float.NaN;
            nativeWrites = 0;
        }

        private float read() { return viewAlpha ? view.getAlpha() : view.getTransitionAlpha(); }
        private void write(float f) { if (viewAlpha) view.setAlpha(f); else view.setTransitionAlpha(f); }
    }

    private void restoreFill() {
        // Only our own zero is undone: a value Samsung wrote meanwhile is already native.
        if (leasedFill != null && leasedFill.getAlpha() == 0) leasedFill.setAlpha(nativeFillAlpha);
        leasedFill = null;
    }

    /**
     * Opt-in visual isolation. Modes: 1=shade_album_art, 2=sec_album_art, 3=both.
     * Only cached view references and float comparisons run per frame; logs occur on transitions.
     * These tests intentionally ignore the glass gate to distinguish compositing from eligibility.
     */
    private void applyProbe(int mode) {
        boolean hideArt = (mode & 1) != 0;
        boolean hideOverlay = (mode & 2) != 0;
        boolean entering = appliedProbeMode != mode
                || (hideArt && leasedProbeArt != art)
                || (hideOverlay && leasedProbeOverlay != overlayView);
        if (entering) {
            restoreProbe("changed");
            appliedProbeMode = mode;
            probeStartMs = clock.getAsLong();
            if (hideArt && art != null) {
                leasedProbeArt = art;
                nativeProbeArtAlpha = art.getAlpha();
            }
            if (hideOverlay && overlayView != null) {
                leasedProbeOverlay = overlayView;
                nativeProbeOverlayAlpha = overlayView.getAlpha();
            }
        }
        // Reassert only if Samsung overwrote our diagnostic alpha; no reflection or allocations.
        if (leasedProbeArt != null && leasedProbeArt.getAlpha() != 0f) leasedProbeArt.setAlpha(0f);
        if (leasedProbeOverlay != null && leasedProbeOverlay.getAlpha() != 0f) leasedProbeOverlay.setAlpha(0f);
        if (entering) {
            Rect visible = new Rect();
            boolean onScreen = art != null && art.getGlobalVisibleRect(visible);
            Probe.log("MEDIA_ART_PROBE", "state=applied mode=" + mode
                    + " context=" + context.name().toLowerCase(Locale.ROOT)
                    + " art=" + id(art) + " overlay=" + id(overlayView)
                    + " artShown=" + (art != null && art.isShown())
                    + " onScreen=" + onScreen + " rect=" + visible.flattenToString()
                    + " glassBehind=" + glassBehind()
                    + " artNativeAlpha=" + (art == null ? "null" : fmt(hideArt ? nativeProbeArtAlpha : art.getAlpha()))
                    + " overlayNativeAlpha=" + (overlayView == null ? "null" : fmt(hideOverlay ? nativeProbeOverlayAlpha : overlayView.getAlpha()))
                    + " artAppliedAlpha=" + (art == null ? "null" : fmt(art.getAlpha()))
                    + " overlayAppliedAlpha=" + (overlayView == null ? "null" : fmt(overlayView.getAlpha())));
        }
    }

    private void restoreProbe(String reason) {
        if (appliedProbeMode == 0) return;
        if (leasedProbeArt != null && leasedProbeArt.getAlpha() == 0f) {
            leasedProbeArt.setAlpha(nativeProbeArtAlpha);
        }
        if (leasedProbeOverlay != null && leasedProbeOverlay.getAlpha() == 0f) {
            leasedProbeOverlay.setAlpha(nativeProbeOverlayAlpha);
        }
        Probe.log("MEDIA_ART_PROBE", "state=restored mode=" + appliedProbeMode
                + " context=" + context.name().toLowerCase(Locale.ROOT)
                + " reason=" + reason + " durationMs=" + (clock.getAsLong() - probeStartMs));
        leasedProbeArt = null;
        leasedProbeOverlay = null;
        appliedProbeMode = 0;
    }

    private static View findVisibleArt(View root) {
        View first = NativeIds.find(root, names.art);
        if (first == null || first.isShown()) return first;
        return findShownById(root, first.getId());
    }

    private static View findShownById(View view, int id) {
        if (!view.isShown()) return null;
        if (view.getId() == id) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findShownById(group.getChildAt(i), id);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static View findOverlaySibling(View art) {
        if (art == null || !(art.getParent() instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) art.getParent();
        int index = g.indexOfChild(art);
        for (int i = index + 1; i < g.getChildCount(); i++) {
            View child = g.getChildAt(i);
            if (child.isShown() && names.overlay.equals(LiveStackExternalProbe.resourceName(child))) return child;
        }
        return null;
    }

    static int parseProbe(String raw) {
        if (raw == null) return 0;
        String mode = raw.trim();
        return ("1".equals(mode) || "2".equals(mode) || "3".equals(mode))
                ? Integer.parseInt(mode) : 0;
    }

    private static String readProbeProperty() {
        try { return probeProperty.get(); } catch (RuntimeException e) { return null; }
    }

    private void resolveContext(View v) {
        context = Context.NONE;
        anchor = null;
        ViewParent p = v.getParent();
        for (int i = 0; i < 12 && p instanceof View; i++, p = p.getParent()) {
            View a = (View) p;
            if (i == 0 && names.stackHolder.equals(LiveStackExternalProbe.resourceName(a))) {
                context = Context.STACK; anchor = new java.lang.ref.WeakReference<>(a); return;
            }
            if (a.getClass().getName().endsWith("ExpandableNotificationRow")) {
                context = Context.SHADE;
                anchor = new WeakReference<>(a);
                SHADE_ROWS.put(a, new WeakReference<>(this));
                return;
            }
        }
    }

    private static String id(View v) { return v == null ? "null" : Integer.toHexString(System.identityHashCode(v)); }

    static float parse(String raw) { return io.github.igorcv88.oneuiliquidglass.glass.Tuning.mediaArtOpacity(raw); }

    private static float readOpacity() {
        try { return opacitySource.get(); } catch (RuntimeException | LinkageError e) { return DEFAULT_OPACITY; }
    }

    private void readProperties() {
        opacity = readOpacity();
        probeMode = parseProbe(readProbeProperty());
        viewAlpha = parseAlphaMethod(read(alphaProperty));
    }

    /** "view" selects View.setAlpha; anything else keeps setTransitionAlpha. */
    static boolean parseAlphaMethod(String raw) {
        return raw != null && "view".equals(raw.trim().toLowerCase(Locale.ROOT));
    }

    private static String read(PropertySource source) {
        try { return source.get(); } catch (RuntimeException e) { return null; }
    }

    private static String systemProperty(String name) {
        try {
            if (getter == null) getter = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            return (String) getter.invoke(null, name);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static String fmt(float f) { return Float.isNaN(f) ? "none" : String.format(Locale.ROOT, "%.2f", f); }

    // Tests.
    Context contextForTest() { return context; }
    View artForTest() { return art; }
    static void resetForTest() {
        WATCHED.clear();
        SHADE_ROWS.clear();
        names = DZIF;
        rowGlass = row -> false;
        opacitySource = () -> io.github.igorcv88.oneuiliquidglass.glass.Tuning.get().mediaArt;
        probeProperty = () -> systemProperty(PROBE_PROPERTY);
        alphaProperty = () -> systemProperty(ALPHA_PROPERTY);
        clock = SystemClock::uptimeMillis;
    }
}
