package io.github.igorcv88.oneuiliquidglass.glass;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import java.lang.ref.WeakReference;
import io.github.igorcv88.oneuiliquidglass.diagnostics.LiveMaterialTrace;
import io.github.igorcv88.oneuiliquidglass.diagnostics.LiveRenderProbe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;

/**
 * Background of a live update chip/card, a Now Bar card or a toast (hooks/ongoing). It wraps the
 * drawable Samsung last wrote ({@link #nativeDrawable}) and draws one of two things:
 *
 * <ul>
 *   <li><b>glass</b>: the compositor blur region ({@link BackgroundBlurBridge}, created by the
 *       owner once the host has a ViewRootImpl) tinted with the native colour at reduced alpha, RGB
 *       untouched, and a hairline rim lit from the upper left. No capture, no RenderNode loop.</li>
 *   <li><b>native</b>: the wrapped drawable exactly as Samsung built it. Used whenever the blur is
 *       not there (no ViewRootImpl yet, cross-window blur off, battery saver, doze, API missing),
 *       so a translucent pane never sits over a sharp backdrop.</li>
 * </ul>
 *
 * Geometry is the native one: padding, minimum and intrinsic sizes and state are delegated, so the
 * host measures exactly as before; the corner radii come from the native shape and are clamped to
 * the bounds at draw time. Tint written by SystemUI (setBackgroundTintList, as setChipBg does) is
 * forwarded to the native drawable and also recolours the glass, so a native recolour reaches the
 * glass without another hook.
 */
public final class LiveGlassDrawable extends Drawable implements Drawable.Callback {
    /** Material of one host kind; alpha is a fraction of the native colour's own alpha. */
    public static final class Spec {
        public final float tintAlpha;
        public final int blurPx;
        public final int rimHi, rimLo;
        public final float rimDp;
        /** Region colour when no native colour is known; a light frost, never a grey veil. */
        public final int neutral;
        /**
         * Share of the region colour turned to its own grey (same luma) under the outer line, 0-1;
         * 0 draws nothing extra (drawRimNeutral).
         */
        public final float rimNeutral;
        public Spec(float tintAlpha, int blurPx, int rimHi, int rimLo, float rimDp, int neutral) {
            this(tintAlpha, blurPx, rimHi, rimLo, rimDp, neutral, 0f);
        }
        public Spec(float tintAlpha, int blurPx, int rimHi, int rimLo, float rimDp, int neutral, float rimNeutral) {
            this.tintAlpha = tintAlpha; this.blurPx = blurPx; this.rimHi = rimHi; this.rimLo = rimLo;
            this.rimDp = rimDp; this.neutral = neutral;
            this.rimNeutral = Math.max(0f, Math.min(1f, rimNeutral));
        }
    }

    private Drawable nativeDrawable;
    private final float[] radii = new float[8];
    private final float[] clamped = new float[8];
    private final Spec spec;
    private final float density;
    private ColorStateList tintList;
    private PorterDuff.Mode tintMode;
    /** Colour of the native fill (GradientDrawable/CardView), null if unknown. */
    private Integer nativeColor;
    private BackgroundBlurBridge blur;
    private GlassDrawable optics;
    private boolean glass = true;
    private int alpha = 255;
    private float regionFade = 1f;
    /**
     * The last recording drew the region while its alpha was 0. AOSP BackgroundBlurDrawable.draw()
     * returns before drawRenderNode when its alpha is 0, so that recording holds no region node, no
     * RenderThread position and no tint. Raising the fade later goes through the blur drawable's
     * setAlpha, which has no callback to redraw the host: the card stays transparent until something
     * else redraws it (DZIF capture 04/11 16:11: every transparent episode ended at the next
     * DRAW_OWN_REGION with regionAlpha=255, ~0.3 s later).
     */
    private boolean drawnHidden;
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** The two SRC_ATOP strokes of drawRimNeutral, and their paths (rebuilt only on a new shape). */
    private final Paint neutralPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path neutralCore = new Path(), neutralSoft = new Path();
    private final Rect lastNeutralBounds = new Rect();
    private final float[] lastNeutralRadii = new float[8];
    private final float[] neutralInner = new float[8];
    private final RectF neutralRect = new RectF();
    /** The edge contour's sigma in liveEdge(): max(0.75 x hairline, 1.1 px). */
    private final float neutralSigma;
    private final Path rimPath = new Path();
    private final RectF rimRect = new RectF();
    private final Rect lastRimBounds = new Rect();
    private int lastTint, lastPx = -1;
    /** Told when the region fails mid-draw, so the owner restores layers it changed for the glass. */
    private Runnable onRegionFailed;
    private LiveRenderProbe renderProbe;
    private String renderSurface;
    private WeakReference<View> materialTraceHost = new WeakReference<>(null);
    /** Weak association for optional CARD and Now Bar submission diagnostics. */
    public void setMaterialTraceHost(View host) {
        if ("CARD".equals(renderSurface) || "NOWBAR".equals(renderSurface)) materialTraceHost = new WeakReference<>(host);
    }
    private void traceMaterial(String phase, Canvas canvas) {
        if ("CARD".equals(renderSurface))
            LiveMaterialTrace.note(materialTraceHost.get(), this, phase, canvas);
    }
    public void setOnRegionFailed(Runnable r) { onRegionFailed = r; }
    /**
     * Gain of the outer notification contour of the shared edge material (GlassDrawable
     * setNotificationLineGain): the live card takes the pop-up's (debug.oulg.popuplinegain), as the
     * heads-up does; 1 elsewhere. Applied to the optics when they are built and on change.
     */
    private float edgeLineGain = 1f;
    /** Basal light of that contour (GlassDrawable setNotificationLineBase): the pop-up's; 0 elsewhere. */
    private float edgeLineBase;
    private int contrastVeil;
    private boolean contrastLightStyle;
    private float contrastLightEdge, contrastOutline;
    private int toastSeparationAlpha;
    private final Paint toastSeparationPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path toastSeparationPath = new Path();
    private final Rect toastSeparationBounds = new Rect();
    private final float[] toastSeparationRadii = new float[8];

    /** Measured tint for the card's own region; the ancestor's Samsung region stays native. */
    public void setContrastVeil(int veil) {
        if (contrastVeil == veil) return;
        contrastVeil = veil;
        invalidateSelf();
    }

    /** Same light edge and outline used by the heads-up material. */
    public void setContrastEdge(boolean light, float edge, float outline) {
        if (contrastLightStyle == light && contrastLightEdge == edge && contrastOutline == outline) return;
        contrastLightStyle = light;
        contrastLightEdge = edge;
        contrastOutline = outline;
        if (optics != null) applyContrastEdge();
        invalidateSelf();
    }

    /** Only ToastTone requests this dark inner contour on an almost white backdrop. */
    public void setToastSeparation(int alpha) {
        int next = Math.max(0, Math.min(255, alpha));
        if (toastSeparationAlpha == next) return;
        toastSeparationAlpha = next;
        invalidateSelf();
    }

    private void applyContrastEdge() {
        optics.setLightStyle(contrastLightStyle, contrastLightEdge);
        optics.setOutline(contrastOutline);
    }
    public void setEdgeLineGain(float gain) {
        if (edgeLineGain == gain) return;
        edgeLineGain = gain;
        if (optics != null) optics.setNotificationLineGain(gain);
        invalidateSelf();
    }
    /** The live notification card's contour, as on the other cards (GlassDrawable). */
    private boolean cardContour;
    public void setCardContour(boolean outer) {
        if (cardContour == outer) return;
        cardContour = outer;
        if (optics != null) optics.setCardContour(outer);
        invalidateSelf();
    }
    public float edgeLineGainForTest() { return edgeLineGain; }
    public void setEdgeLineBase(float base) {
        if (edgeLineBase == base) return;
        edgeLineBase = base;
        if (optics != null) optics.setNotificationLineBase(base);
        invalidateSelf();
    }
    public float edgeLineBaseForTest() { return edgeLineBase; }
    /**
     * The P3 edge compatibility of the shared edge material (GlassDrawable): the live card follows
     * the same selection as the heads-up pop-up (P3EdgeSelection). Applied to the optics when they
     * are built and on change. This drawable is the host's background, so invalidateSelf()
     * reaches the host. Returns whether it changed. REGIONLESS draws its own rim (unchanged).
     */
    private boolean p3EdgeCompatibility;
    public boolean setP3EdgeCompatibility(boolean on) {
        if (p3EdgeCompatibility == on) return false;
        p3EdgeCompatibility = on;
        if (optics != null) optics.setP3EdgeCompatibility(on);
        invalidateSelf();
        return true;
    }
    public boolean p3EdgeCompatibility() { return p3EdgeCompatibility; }
    /** Temporary telemetry attached by the controller; no change to how the drawable renders. */
    public void setRenderProbe(String surface) { renderSurface = surface; renderProbe = new LiveRenderProbe(); }
    private final float[] lastRadii = new float[8];

    public LiveGlassDrawable(Drawable nativeDrawable, float[] radii, Integer nativeColor, Spec spec, float density) {
        this.nativeDrawable = nativeDrawable;
        System.arraycopy(radii, 0, this.radii, 0, 8);
        this.nativeColor = nativeColor;
        this.spec = spec;
        this.density = density > 0 ? density : 1f;
        rim.setStyle(Paint.Style.STROKE);
        neutralSigma = Math.max(GlassSpec.hairPx(new GlassSpec().hairDp, this.density) * 0.75f, 1.1f);
        neutralPaint.setStyle(Paint.Style.STROKE);
        neutralPaint.setBlendMode(android.graphics.BlendMode.SRC_ATOP);
    }

    // ---- owner API -------------------------------------------------------------------------

    public Drawable nativeDrawable() { return nativeDrawable; }
    /**
     * Samsung wrote a new background: it becomes the wrapped native drawable (geometry and
     * fallback). Call after View.setBackground(this): replacing a background clears the old
     * drawable's callback and hides it, which would leave the wrapped one detached.
     */
    public void setNative(Drawable d) {
        if (d == this) return;
        if (nativeDrawable != null && nativeDrawable != d && nativeDrawable.getCallback() == this) nativeDrawable.setCallback(null);
        nativeDrawable = d;
        if (d != null) {
            d.setCallback(this);
            d.setVisible(isVisible(), false);
            if (tintList != null) d.setTintList(tintList);
            if (tintMode != null) d.setTintMode(tintMode);
            d.setState(getState());
            d.setBounds(getBounds());
        }
        invalidateSelf();
    }
    /** The colour of the native drawable Samsung just wrote (a recolour without a tint list). */
    public void setNativeColor(Integer c) {
        // A fully transparent value is what the glass itself left on a CardView, not a native colour.
        if (c != null && (c >>> 24) != 0 && !c.equals(nativeColor)) { nativeColor = c; invalidateSelf(); }
    }
    /** The ongoing CardView clips all corners equally. Keep raw radii until draw-time clamping. */
    public void syncNowBarRadius(float radius) {
        if (!Float.isFinite(radius) || radius < 0f) return;
        for (float current : radii) {
            if (current == radius) continue;
            java.util.Arrays.fill(radii, radius);
            lastRimBounds.setEmpty();
            invalidateSelf();
            return;
        }
    }

    public void setRadii(float[] r) {
        if (java.util.Arrays.equals(r, radii)) return;
        System.arraycopy(r, 0, radii, 0, 8);
        lastRimBounds.setEmpty();
        invalidateSelf();
    }
    /** The blur region, or null: without one the native drawable is drawn. */
    public void setBlur(BackgroundBlurBridge b) {
        if (blur == b) return;
        if (blur != null) blur.release();
        blur = b;
        drawnHidden = false;
        optics = null;
        lastPx = -1;
        if (b != null) {
            if ("NOWBAR".equals(renderSurface)) b.drawable.setCallback(this);
            b.setRegionFade(regionFade);
        }
        traceMaterial(b == null ? "BLUR_RELEASED" : "BLUR_ASSIGNED", null);
        invalidateSelf();
    }
    public BackgroundBlurBridge blur() { return blur; }
    /** false: draw the native drawable even with a blur (policy gate, e.g. doze). */
    public void setGlass(boolean on) {
        boolean changed = glass != on;
        glass = on;
        if (changed) {
            traceMaterial(on ? "GLASS_ENABLED" : "GLASS_DISABLED", null);
            invalidateSelf();
        }
    }
    /**
     * The blur comes from a native layer behind this host (Samsung's own BackgroundBlurDrawable on
     * an ancestor, L2): no region of ours, the native fill is drawn translucent over it, RGB intact.
     */
    private boolean regionless;
    private java.util.function.BooleanSupplier nativeRegionActive = () -> true;
    public void setNativeRegionActive(java.util.function.BooleanSupplier active) { nativeRegionActive = active; }
    public void setRegionless(boolean on) {
        if (regionless != on) {
            regionless = on;
            if (on) setBlur(null);
            traceMaterial(on ? "REGIONLESS_ENABLED" : "REGIONLESS_DISABLED", null);
            invalidateSelf();
        }
    }
    public boolean regionless() { return regionless; }
    /** Last successfully submitted blur radius; purely observational. */
    public int blurRadiusForTrace() { return lastPx; }
    /** Effective compositor-region fade, exposed read-only to the optional draw probe. */
    public float regionFadeForTrace() { return regionFade; }
    /** Whether the glass is what would be drawn now. */
    public boolean showsGlass() { return glass && (blur != null || regionless); }

    public boolean showsGlassBehindMedia() {
        return showsGlass() && (!regionless || nativeRegionActive.getAsBoolean());
    }
    /** Ancestor alpha, which fades the view but not the compositor region. True if it changed. */
    public boolean setRegionFade(float f) {
        f = Math.max(0f, Math.min(1f, f));
        if ("NOWBAR".equals(renderSurface) ? regionAlpha(f) == regionAlpha(regionFade)
                : Math.abs(f - regionFade) < 0.004f) return false;
        boolean revealingNowBar = "NOWBAR".equals(renderSurface)
                && regionAlpha(regionFade) == 0 && regionAlpha(f) > 0;
        regionFade = f;
        boolean changed = blur != null && blur.setRegionFade(f);
        traceMaterial("REGION_FADE", null);
        // Re-record once when a region last drawn invisible becomes visible; never on other fades.
        if (changed && (drawnHidden || revealingNowBar) && regionAlpha(f) > 0) {
            drawnHidden = false;
            traceMaterial("REGION_REVEAL_REDRAW", null);
            invalidateSelf();
        }
        return changed;
    }
    /** The alpha BackgroundBlurBridge sends for a fade (its base alpha is 255). */
    private static int regionAlpha(float fade) { return Math.round(255f * fade); }
    /** Read-only, for tests and the material trace. */
    public boolean drawnHiddenForTrace() { return drawnHidden; }
    /** Drops the region and unlinks the native drawable, which the host is about to take back. */
    public void release() {
        setBlur(null);
        Drawable d = nativeDrawable;
        nativeDrawable = null;
        if (d != null && d.getCallback() == this) d.setCallback(null);
    }

    /** Colour of the region: native RGB, alpha scaled. Pure, for tests. */
    public static int glassTint(Integer base, float fraction, int neutral) {
        if (base == null) return neutral;
        int a = Math.round(((base >>> 24) & 0xff) * Math.max(0f, Math.min(1f, fraction)));
        return (a << 24) | (base & 0x00ffffff);
    }
    /** Radii clamped to half the short side, as Skia does for a round rect. Pure, for tests. */
    public static void clampRadii(float[] in, float w, float h, float[] out) {
        float max = Math.max(0f, Math.min(w, h) / 2f);
        for (int i = 0; i < 8; i++) out[i] = Math.max(0f, Math.min(in[i], max));
    }
    public int currentTint() {
        Integer base = nativeColor;
        if (tintList != null) base = tintList.getColorForState(getState(), tintList.getDefaultColor());
        return glassTint(base, spec.tintAlpha, spec.neutral);
    }

    // ---- drawing ---------------------------------------------------------------------------

    public void applyMediaRim(android.view.View ancestor, android.view.View host,
            android.view.View art, io.github.igorcv88.oneuiliquidglass.hooks.ongoing.MediaArtRim rim) {
        rim.apply(ancestor, host, art, getBounds(), radii, neutralSigma);
    }

    /** Publish resized ongoing-card corners before ViewRoot collects the frame.
     * draw() remains authoritative for late attachment, tint or shape changes. */
    public void prepareNowBarLayout(int width, int height) {
        if (!"NOWBAR".equals(renderSurface) || !showsGlass() || regionless || blur == null
                || width <= 0 || height <= 0) return;
        clampRadii(radii, width, height, clamped);
        try {
            updateRegion(width, height, contrastVeil != 0 ? contrastVeil : currentTint(), null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // Retry in draw, where the existing failure path can restore native rendering.
            lastPx = -1;
        }
    }

    private void updateRegion(int width, int height, int tint, Canvas canvas) throws ReflectiveOperationException {
        boolean newTagGeometry = "NOWBAR".equals(renderSurface)
                && blur.setNowBarProfileBounds(width, height);
        if (newTagGeometry || tint != lastTint || spec.blurPx != lastPx || !java.util.Arrays.equals(clamped, lastRadii)) {
            blur.update(spec.blurPx, tint, clamped);
            lastTint = tint;
            lastPx = spec.blurPx;
            System.arraycopy(clamped, 0, lastRadii, 0, 8);
            traceMaterial("BLUR_UPDATED", canvas);
        }
    }

    @Override public void draw(Canvas canvas) {
        long token = Perf.start(Perf.LIVE_DRAW);
        try {
        Rect b = getBounds();
        // BackgroundBlurDrawable needs drawRenderNode. A software layer/capture cannot submit a
        // region; drawing only its transparent colour and the rim would look like missing glass.
        if (showsGlass() && !canvas.isHardwareAccelerated()) {
            setBlur(null);
            setGlass(false);
            drawReport("SOFTWARE_FALLBACK", canvas, b, "noHardwareCanvas");
            if (onRegionFailed != null) onRegionFailed.run();
        }
        if (!showsGlass() || b.isEmpty()
                || (regionless && !nativeRegionActive.getAsBoolean())) {
            drawReport(b.isEmpty() ? "EMPTY" : regionless && showsGlass() ? "ANCESTOR_MISSING" : "NATIVE", canvas, b, "fallback");
            if (nativeDrawable != null) { nativeDrawable.setBounds(b); nativeDrawable.draw(canvas); }
            return;
        }
        clampRadii(radii, b.width(), b.height(), clamped);
        if (regionless) {
            drawTranslucentNative(canvas, b);
            drawRimNeutral(canvas, b, currentTint());
            drawRim(canvas, b);
            drawReport("REGIONLESS", canvas, b, "nativeBlurAncestor");
            return;
        }
        int tint = contrastVeil != 0 ? contrastVeil : currentTint();
        try {
            updateRegion(b.width(), b.height(), tint, canvas);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // The region cannot be built on this firmware: native from now on, never a bare pane.
            setBlur(null);
            Runnable r = onRegionFailed;
            if (r != null) r.run();
            drawReport("REGION_UPDATE_FAILED", canvas, b, e.getClass().getSimpleName());
            if (nativeDrawable != null) { nativeDrawable.setBounds(b); nativeDrawable.draw(canvas); }
            return;
        }
        drawnHidden = regionAlpha(regionFade) == 0;
        try { blur.draw(canvas, b); }
        catch (RuntimeException | LinkageError e) {
            setBlur(null);
            if (onRegionFailed != null) onRegionFailed.run();
            drawReport("REGION_DRAW_FAILED", canvas, b, e.getClass().getSimpleName());
            if (nativeDrawable != null) { nativeDrawable.setBounds(b); nativeDrawable.draw(canvas); }
            return;
        }
        drawRimNeutral(canvas, b, tint);
        // The same shader/optical model as the approved notification material; no extra fill.
        if (optics == null) {
            optics = new GlassDrawable(blur, density, new GlassSpec());
            optics.setNotificationLineGain(edgeLineGain);
            optics.setNotificationLineBase(edgeLineBase);
            optics.setCardContour(cardContour);
            optics.setP3EdgeCompatibility(p3EdgeCompatibility);
            applyContrastEdge();
        }
        // Keep the same optical shader even when a transformed compositor region can
        // no longer carry the profile tag. The Java edge follows the card's display list.
        if (!optics.drawOptics(canvas, b, clamped, alpha)) drawRim(canvas, b);
        drawToastSeparation(canvas, b);
        drawReport("OWN_REGION", canvas, b, "blurDrawReturned");
        } finally { Perf.end(Perf.LIVE_DRAW, token); }
    }
    private String lastNowBarSubmission;
    private boolean lastNowBarRegionVisible;
    private int lastNowBarWidth = -1, lastNowBarHeight = -1;
    private int lastNowBarRegion;

    private void drawReport(String mode, Canvas canvas, Rect b, String reason) {
        // Unlike LIVE_RENDER_DRAW's change-only mode, this samples successive draw submissions
        // during a bounded stackprobe window; never changes a drawable or the rendering path.
        if ("CARD".equals(renderSurface) && LiveMaterialTrace.isArmed())
            traceMaterial("DRAW_" + mode, canvas);
        if ("NOWBAR".equals(renderSurface) && Probe.trace) {
            boolean regionVisible = blur != null && regionAlpha(regionFade) > 0;
            int region = blur == null ? 0 : System.identityHashCode(blur.drawable);
            boolean geometryChanged = lastNowBarWidth != b.width() || lastNowBarHeight != b.height();
            if (!mode.equals(lastNowBarSubmission) || regionVisible != lastNowBarRegionVisible
                    || region != lastNowBarRegion || geometryChanged) {
                lastNowBarRegion = region;
                lastNowBarWidth = b.width();
                lastNowBarHeight = b.height();
                lastNowBarSubmission = mode;
                lastNowBarRegionVisible = regionVisible;
                View host = materialTraceHost.get();
                android.graphics.Rect screen = new android.graphics.Rect(b);
                if (host != null) {
                    android.graphics.Matrix transform = new android.graphics.Matrix();
                    host.transformMatrixToGlobal(transform);
                    android.graphics.RectF mapped = new android.graphics.RectF(b);
                    transform.mapRect(mapped);
                    mapped.roundOut(screen);
                }
                Probe.log("NOWBAR_DRAW_SUBMISSION", "lens=" + traceId(this)
                        + " host=" + traceId(host) + " parent=" + traceId(host == null ? null : host.getParent())
                        + " screen=" + screen.toShortString() + " shown=" + (host != null && host.isShown())
                        + " region=" + traceId(blur == null ? null : blur.drawable)
                        + " mode=" + mode + " bounds=" + b.width() + "x" + b.height()
                        + " fade=" + regionFade + " drawableAlpha=" + alpha
                        + ("OWN_REGION".equals(mode) ? " submittedRadius=" + clamped[0] : ""));
                if ("OWN_REGION".equals(mode) && regionVisible) traceNowBarCommit(region);
            }
        }
        if (renderProbe == null || !renderProbe.changed(mode)) return;
        try {
            Probe.log("LIVE_RENDER_DRAW", "surface=" + renderSurface + " mode=" + mode + " reason=" + reason
                    + " hwCanvas=" + canvas.isHardwareAccelerated() + " bounds=" + b.width() + "x" + b.height()
                    + " native=" + (nativeDrawable == null ? "none" : nativeDrawable.getClass().getSimpleName())
                    + " nativeAlpha=" + (nativeDrawable == null ? -1 : nativeDrawable.getAlpha())
                    + " ownRegion=" + (blur != null) + " regionless=" + regionless);
        } catch (RuntimeException | LinkageError ignored) {
            // Telemetry must never turn a working live surface into a SystemUI draw crash.
        }
    }
    private void traceNowBarCommit(int region) {
        View host = materialTraceHost.get();
        if (host == null || !host.isAttachedToWindow()) return;
        android.view.ViewTreeObserver observer = host.getViewTreeObserver();
        if (!observer.isAlive()) return;
        String lensId = traceId(this);
        observer.registerFrameCommitCallback(() -> Probe.log("NOWBAR_FRAME_COMMIT",
                "lens=" + lensId + " region=" + Integer.toHexString(region)));
    }
    private static String traceId(Object value) {
        return value == null ? "null" : Integer.toHexString(System.identityHashCode(value));
    }

    /**
     * The native drawable at the glass alpha over the native blur layer. Its alpha is changed only
     * for this draw with its callback detached, so the change cannot invalidate (no redraw loop).
     */
    private void drawTranslucentNative(Canvas canvas, Rect b) {
        Drawable d = nativeDrawable;
        if (d == null) return;
        Callback cb = d.getCallback();
        int before = d.getAlpha();
        d.setCallback(null);
        try {
            d.setAlpha(Math.round(before * Math.max(0f, Math.min(1f, spec.tintAlpha))));
            d.setBounds(b);
            d.draw(canvas);
        } finally {
            d.setAlpha(before);
            d.setCallback(cb);
        }
    }
    /**
     * Neutral outer line over a saturated body (laudo 17/11 section 5). Under the line, this window
     * holds only the region colour (the app's colour at a fraction of its alpha, a uniform fill;
     * SurfaceFlinger puts the blurred backdrop, and with sfrefract its own rim light, beneath it).
     * Every light term of the edge is added on top of that colour, and added light keeps the
     * difference between channels: over red the line was a lighter red, never white. Here the colour
     * is mixed toward its own grey (Rec. 709 luma of the same sRGB values) with SRC_ATOP, which keeps
     * the window's alpha: over a uniform fill this is a luma-preserving desaturation, nothing is added
     * or darkened, and the light drawn afterwards (angle, glint, Fresnel, thickness) is unchanged.
     * Weight: {@code rimNeutral} over the line's core (outline to 2 sigma of the edge contour), half of
     * it to 4 sigma; the body inside keeps its colour. Paths are rebuilt only on a new shape; no
     * allocation per frame.
     */
    private void drawRimNeutral(Canvas canvas, Rect b, int tint) {
        float k = spec.rimNeutral;
        if (k <= 0f || (tint >>> 24) == 0) return;
        float core = 2f * neutralSigma, soft = 4f * neutralSigma;
        if (!b.equals(lastNeutralBounds) || !java.util.Arrays.equals(clamped, lastNeutralRadii)) {
            lastNeutralBounds.set(b);
            System.arraycopy(clamped, 0, lastNeutralRadii, 0, 8);
            ringPath(neutralCore, b, core);
            ringPath(neutralSoft, b, soft);
        }
        neutralPaint.setColor(neutralGrey(tint));
        neutralPaint.setStrokeWidth(soft);
        neutralPaint.setAlpha(Math.round(255f * k * 0.5f * alpha / 255f));
        canvas.drawPath(neutralSoft, neutralPaint);
        neutralPaint.setStrokeWidth(core);
        neutralPaint.setAlpha(Math.round(255f * k * alpha / 255f));
        canvas.drawPath(neutralCore, neutralPaint);
    }
    /** A stroke of width w whose outer edge is the outline (centre inset w / 2). */
    private void ringPath(Path out, Rect b, float w) {
        neutralRect.set(b.left + w / 2f, b.top + w / 2f, b.right - w / 2f, b.bottom - w / 2f);
        for (int i = 0; i < 8; i++) neutralInner[i] = Math.max(0f, clamped[i] - w / 2f);
        out.reset();
        out.addRoundRect(neutralRect, neutralInner, Path.Direction.CW);
    }
    /** The opaque grey of a colour's Rec. 709 luma (sRGB values, alpha dropped). Pure, for tests. */
    public static int neutralGrey(int color) {
        int r = (color >> 16) & 0xff, g = (color >> 8) & 0xff, bl = color & 0xff;
        int y = Math.round(0.2126f * r + 0.7152f * g + 0.0722f * bl);
        return 0xff000000 | (y << 16) | (y << 8) | y;
    }
    /**
     * What SRC_ATOP leaves over a uniform premultiplied fill {@code dst} (straight ARGB) for one weight:
     * the fill's alpha, its colour mixed toward its grey by {@code k}. Pure model of the two strokes.
     */
    public static int neutralised(int dst, float k) {
        int a = dst >>> 24, grey = neutralGrey(dst) & 0xff;
        int r = Math.round(((dst >> 16) & 0xff) * (1 - k) + grey * k);
        int g = Math.round(((dst >> 8) & 0xff) * (1 - k) + grey * k);
        int bl = Math.round((dst & 0xff) * (1 - k) + grey * k);
        return (a << 24) | (r << 16) | (g << 8) | bl;
    }
    /** A narrow neutral absorbing contour, after the additive optical light.
     * No change to the compositor, refraction or shared notification shader. */
    private void drawToastSeparation(Canvas canvas, Rect b) {
        if (toastSeparationAlpha == 0) return;
        float w = GlassSpec.hairPx(spec.rimDp, density);
        if (b.width() <= w || b.height() <= w) return;
        if (!b.equals(toastSeparationBounds) || !java.util.Arrays.equals(clamped, toastSeparationRadii)) {
            toastSeparationBounds.set(b);
            System.arraycopy(clamped, 0, toastSeparationRadii, 0, 8);
            ringPath(toastSeparationPath, b, w);
        }
        toastSeparationPaint.setStyle(Paint.Style.STROKE);
        toastSeparationPaint.setStrokeWidth(w);
        toastSeparationPaint.setColor(android.graphics.Color.BLACK);
        toastSeparationPaint.setAlpha(Math.round(toastSeparationAlpha * alpha / 255f));
        canvas.drawPath(toastSeparationPath, toastSeparationPaint);
    }

    private void drawRim(Canvas canvas, Rect b) {
        float w = GlassSpec.hairPx(spec.rimDp, density);
        if (!b.equals(lastRimBounds)) {
            lastRimBounds.set(b);
            rimRect.set(b.left + w / 2f, b.top + w / 2f, b.right - w / 2f, b.bottom - w / 2f);
            float[] inner = new float[8];
            for (int i = 0; i < 8; i++) inner[i] = Math.max(0f, clamped[i] - w / 2f);
            rimPath.reset();
            rimPath.addRoundRect(rimRect, inner, Path.Direction.CW);
            rim.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom, spec.rimHi, spec.rimLo, Shader.TileMode.CLAMP));
        }
        rim.setStrokeWidth(w);
        rim.setAlpha(alpha);
        canvas.drawPath(rimPath, rim);
    }

    // ---- geometry and state, delegated to the native drawable ------------------------------

    @Override public boolean getPadding(Rect padding) {
        return nativeDrawable != null ? nativeDrawable.getPadding(padding) : super.getPadding(padding);
    }
    @Override public int getIntrinsicWidth() { return nativeDrawable != null ? nativeDrawable.getIntrinsicWidth() : -1; }
    @Override public int getIntrinsicHeight() { return nativeDrawable != null ? nativeDrawable.getIntrinsicHeight() : -1; }
    @Override public int getMinimumWidth() { return nativeDrawable != null ? nativeDrawable.getMinimumWidth() : 0; }
    @Override public int getMinimumHeight() { return nativeDrawable != null ? nativeDrawable.getMinimumHeight() : 0; }
    @Override protected void onBoundsChange(Rect bounds) { if (nativeDrawable != null) nativeDrawable.setBounds(bounds); }
    @Override public boolean isStateful() {
        return (nativeDrawable != null && nativeDrawable.isStateful()) || (tintList != null && tintList.isStateful());
    }
    @Override protected boolean onStateChange(int[] state) {
        boolean changed = nativeDrawable != null && nativeDrawable.setState(state);
        if (tintList != null && tintList.isStateful()) { invalidateSelf(); changed = true; }
        return changed;
    }
    @Override public boolean setVisible(boolean visible, boolean restart) {
        if (nativeDrawable != null) nativeDrawable.setVisible(visible, restart);
        return super.setVisible(visible, restart);
    }
    @Override public void setTintList(ColorStateList tint) {
        tintList = tint;
        if (nativeDrawable != null) nativeDrawable.setTintList(tint);
        invalidateSelf();
    }
    @Override public void setTintMode(PorterDuff.Mode mode) {
        tintMode = mode;
        if (nativeDrawable != null && mode != null) nativeDrawable.setTintMode(mode);
    }
    @Override public void getOutline(Outline outline) {
        Rect b = getBounds();
        if (!showsGlass() || b.isEmpty()) {
            if (nativeDrawable != null) nativeDrawable.getOutline(outline);
            return;
        }
        clampRadii(radii, b.width(), b.height(), clamped);
        boolean uniform = true;
        for (int i = 1; i < 8; i++) if (clamped[i] != clamped[0]) { uniform = false; break; }
        if (uniform) outline.setRoundRect(b, clamped[0]);
        else {
            Path p = new Path();
            p.addRoundRect(new RectF(b), clamped, Path.Direction.CW);
            outline.setPath(p);
        }
        // An elevation shadow seen through a translucent pane reads as a grey halo.
        outline.setAlpha(0f);
    }
    @Override public void setAlpha(int a) {
        alpha = a;
        if (nativeDrawable != null) nativeDrawable.setAlpha(a);
        invalidateSelf();
    }
    @Override public int getAlpha() { return alpha; }
    @Override public void setColorFilter(ColorFilter cf) { if (nativeDrawable != null) nativeDrawable.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    /** Shared constant state would leak the wrapper across views: none. */
    @Override public ConstantState getConstantState() { return null; }
    @Override public Drawable mutate() { return this; }

    // ---- callback of the native drawable ---------------------------------------------------

    @Override public void invalidateDrawable(Drawable who) { invalidateSelf(); }
    @Override public void scheduleDrawable(Drawable who, Runnable what, long when) { scheduleSelf(what, when); }
    @Override public void unscheduleDrawable(Drawable who, Runnable what) { unscheduleSelf(what); }
}


