package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Drawn only in the native notification background draw call. Over a compositor or shade blur it
 * adds a veil and edge optics; over a {@link SampledBackdrop} it draws the whole opaque material
 * (refracted backdrop, veil, edge) with {@link LiquidGlassShader#REFRACT_SOURCE}.
 */
public final class GlassDrawable extends Drawable {
    private final Backdrop backdrop;
    private final float density;
    private final GlassSpec spec;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint brightBoundary = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float brightEdgeCap;
    /**
     * The unlocked shade's edge over a bright backdrop: shadecap turns it on, 0 off (every other
     * surface). How much of it applies follows this card's eased backdrop at each draw (brightEdge), on
     * every edge route, not only PLUS.
     */
    public void setShadeBrightEdge(float cap) {
        if (brightEdgeCap == cap) return;
        brightEdgeCap = cap;
        invalidateSelf();
    }
    private final float[] brightUnder = new float[3];
    /** This draw's share of the bright-backdrop edge (0-1); fills brightUnder with the body it adds to. */
    private float brightEdge() {
        if (!(brightEdgeCap > 0f)) return 0f;
        if (bodyRamp.known()) bodyRamp.backdrop(android.os.SystemClock.uptimeMillis(), brightUnder);
        else if (hasMeasuredUnder) System.arraycopy(measuredUnder, 0, brightUnder, 0, 3);
        else return 0f;
        float share = ShadePerceptualPolicy.brightEdge(BodyLift.luma(brightUnder[0], brightUnder[1], brightUnder[2]), brightEdgeCap);
        BodyLift.body(brightUnder, bodyLayers, brightUnder);
        return share;
    }

    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final float[] radii = new float[8];
    private RuntimeShader shader;
    private RuntimeShader refract;
    private RenderNode node;
    private RenderEffect blur;
    private float blurRadius = -1f;
    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.Matrix imageMatrix = new android.graphics.Matrix();
    private CaptureHub.Frame boundFrame;
    private final int[] screen = new int[2];
    private int tintColor;
    private Drawable nativeDrawable;
    private int alpha = 255;
    private boolean failed;
    private boolean configured;
    private int lastTint, fillColor, tuningGeneration;
    /** Touch feedback in place of the native pressed background: a light wash over the material. */
    private static final int PRESSED_WASH = 0x24ffffff;
    private boolean pressed;
    public GlassDrawable(Backdrop backdrop, float density, GlassSpec spec) {
        this.backdrop = backdrop; this.density = density; this.spec = spec;
        if (backdrop instanceof SampledBackdrop) ensureRefract();
        try { shader = EdgePrograms.source(); paint.setShader(shader); }
        catch (RuntimeException e) { Probe.error("SHADER_UNAVAILABLE", e); }
    }
    private void ensureRefract() {
        if (refract != null || refractBroken) return;
        try { refract = new RuntimeShader(LiquidGlassShader.REFRACT_SOURCE); }
        catch (RuntimeException e) {
            // Compiled on the device only: keep the compiler message, and stop choosing capture.
            refractBroken = true;
            Probe.log("REFRACT_SHADER_FAILED", "error=" + e.getClass().getSimpleName() + " message=" + e.getMessage());
        }
    }
    public boolean failed() { return failed; }
    /**
     * LSPosed-only pop-ups: a captured, refracted lens band drawn over the live body, at a weight
     * that BackdropMotion gates. The body stays the live compositor blur; the band is gone in the
     * first frame the backdrop may move and comes back over LENS_IN_MS from a fresh capture.
     */
    private CaptureBackdrop lens;
    private float lensWeight;
    private long lensDrawnAt;
    private static final float LENS_IN_MS = 180f;
    /** Set once a band failed to draw: no card gets one again until SystemUI restarts. */
    private static boolean lensBroken;
    public static boolean lensAvailable() { return !lensBroken && !refractBroken; }
    private final Runnable lensWake = this::invalidateSelf;
    private final int[] lensXy = new int[2];
    private final Rect lensRect = new Rect();
    public boolean hasLens() { return lens != null; }
    public void setLens(CaptureBackdrop band) {
        dropLens();
        ensureRefract();
        if (refract == null) { band.release(); return; }
        lens = band; lensWeight = 0f; lensDrawnAt = 0;
        BackdropMotion.listen(lensWake);
    }
    public void dropLens() {
        if (lens == null) return;
        LensStats.flush("dropped");
        BackdropMotion.unlisten(lensWake);
        if (backdrop instanceof SampledBackdrop) { lens.release(); lens = null; return; }
        unbind(lens.view());
        lens.release(); lens = null; lensWeight = 0f;
    }
    /** Whether the band can no longer sample (secure content, capture failures). */
    public boolean lensUnavailable() { return lens != null && lens.unavailable(); }
    private void drawLens(Canvas canvas, Rect bounds) {
        if (lens == null || !(canvas instanceof RecordingCanvas)) return;
        CaptureHub.Frame frame = lens.frame();
        android.view.View view = lens.view();
        long now = android.os.SystemClock.uptimeMillis();
        String block;
        if (frame == null || view == null || frame.bitmap.isRecycled()) block = "noFrame";
        else {
            view.getLocationOnScreen(lensXy);
            lensRect.set(lensXy[0] + bounds.left, lensXy[1] + bounds.top, lensXy[0] + bounds.right, lensXy[1] + bounds.bottom);
            Tuning t = Tuning.get();
            block = BackdropMotion.block(frame.capturedAt, now, lensRect, t.lensMaxAge, t.lensSettle, t.lensDirectional());
        }
        float dt = lensDrawnAt == 0 ? 16f : Math.max(1f, Math.min(100f, now - lensDrawnAt));
        lensDrawnAt = now;
        lensWeight = BackdropMotion.nextWeight(lensWeight, block == null, dt, LENS_IN_MS);
        if (block == null && lensWeight < 1f) invalidateSelf();
        boolean draw = block == null && lensWeight > 0.004f;
        LensStats.note(block, frame == null ? -1 : now - frame.capturedAt, draw);
        if (!draw) return;
        drawRefraction(canvas, bounds, frame, view, true, true, lensWeight);
    }
    /** Gain of the lit-corner glint in the LSPosed-only edge model (1: unchanged); see liveEdge(). */
    private float glint = 1f;
    private boolean edgeEnabled = true;
    public void setEdgeEnabled(boolean enabled) { if (edgeEnabled != enabled) { edgeEnabled = enabled; invalidateSelf(); } }
    /** Only the outer notification contour; Fresnel, glint, inner reflections and blur keep their gain. */
    private float notificationLineGain = 1f;
    public void setNotificationLineGain(float gain) {
        if (notificationLineGain != gain) { notificationLineGain = gain; invalidateSelf(); }
    }
    /** Basal light of that outer line, independent of direction and backdrop (0: none; notifications only). */
    private float notificationLineBase;
    public void setNotificationLineBase(float base) {
        if (notificationLineBase != base) { notificationLineBase = base; invalidateSelf(); }
    }
    /**
     * The contour of notification cards: the hairline thin and on the outline itself (off: ~5 px
     * inside) and continuous corners ({@link CornerCurve}).
     */
    private boolean cardContour;
    public void setCardContour(boolean outer) {
        if (cardContour != outer) { cardContour = outer; invalidateSelf(); }
    }
    boolean cardContourForTest() { return cardContour; }
    float notificationLineBaseForTest() { return notificationLineBase; }
    /** Edge diffusion of the Java edge (gain 0: none): only untagged shade cards use it. */
    private float diffuseGain, diffuseReach = 16f;
    public void setEdgeDiffusion(float gain, float reach) {
        if (diffuseGain != gain || diffuseReach != reach) { diffuseGain = gain; diffuseReach = reach; invalidateSelf(); }
    }
    float diffuseGainForTest() { return diffuseGain; }
    /**
     * Round R3: the unlocked shade's edge gains over a neutral / colourful backdrop (ShadeChroma). The
     * factor multiplies the Java edge only (outer line, basal line, diffusion, the dark boundary on bright
     * bodies) and is read at draw time from the eased body backdrop, so it moves with the body instead of
     * jumping. 1/1 (defaults, and every other surface): exactly 1, the R2 uniforms.
     */
    private float edgeNeutralGain = 1f, edgeChromaGain = 1f;
    private final float[] edgeRgb = new float[3];
    public void setEdgeChromaGains(float neutral, float chroma) {
        if (edgeNeutralGain == neutral && edgeChromaGain == chroma) return;
        edgeNeutralGain = neutral; edgeChromaGain = chroma;
        invalidateSelf();
        if (bodyInvalidator != null) bodyInvalidator.run();
    }
    /** This draw's edge factor (1 at defaults; unknown backdrop: the neutral gain). */
    float edgeChromaFactor() {
        if (edgeNeutralGain == 1f && edgeChromaGain == 1f) return 1f;
        float[] rgb = null;
        if (bodyRamp.known()) { bodyRamp.backdrop(android.os.SystemClock.uptimeMillis(), edgeRgb); rgb = edgeRgb; }
        else if (hasMeasuredUnder) rgb = measuredUnder;
        return ShadeChroma.gain(rgb, edgeNeutralGain, edgeChromaGain);
    }
    /**
     * Body brightness (BodyLift; lift 0: none). backdrop is the measured mean colour behind the
     * card (null: unknown, nothing is added); lightText holds the lifted body under cap.
     */
    private float bodyCap = 1f;
    /**
     * Body brightness (BodyLift). Two kinds of change reach the light:
     * <ul>
     *   <li>the measured inputs (backdrop colour, effective lift, the band's p90), set by the owner;
     *       BodyRamp eases them: at once while the card is being prepared or makes its first
     *       measured appearance of an opening (the card's own native fade carries it: the edge
     *       pass is drawn with the drawable's alpha), over BodyRamp.OPENING_MS when a measurement
     *       is replaced during the opening, and over BodyRamp.LATER_MS on a settled surface;</li>
     *   <li>the layers drawn over the blur (the region's veil, the fill), read every draw: their
     *       own native animation is followed frame by frame, never eased again. Easing the output
     *       instead restarted a 360 ms ramp on every frame of the veil's ramp, so the light lagged
     *       the opening (device, gen 46-53).</li>
     * </ul>
     * The owner's View is the drawable's callback but not a verified host (composeGlass draws it by
     * hand), so invalidateSelf() is dropped there: changes and the ramp go through bodyInvalidator.
     */
    private final BodyRamp bodyRamp = new BodyRamp();
    private boolean bodyLightText;
    private final float[] bodyLight = new float[3];
    private long bodyDrawnAt;
    private Runnable bodyInvalidator;
    private static final float[] NO_LIGHT = new float[3];
    /** drawOptics (live surfaces, Quick Tools): their caller owns the body; no body light. */
    private boolean opticsOnly;
    /** The owner's redraw (View.postInvalidateOnAnimation): invalidateSelf() does not reach it. */
    public void setBodyInvalidator(Runnable r) { bodyInvalidator = r; }
    private void bodyInvalidate() {
        invalidateSelf();
        if (bodyInvalidator != null) bodyInvalidator.run();
    }
    public void setBodyLift(float lift, float[] backdrop, boolean lightText, float cap) {
        setBodyLift(lift, backdrop, Float.NaN, lightText, cap, false);
    }
    /**
     * @param opening the owner's opening animation is running (BodyRamp.OPENING_MS for a
     *                replaced measurement instead of LATER_MS)
     * @return the ramp's duration for this change in ms (0: applied at once), -1 when nothing changed, or
     *         {@link #TEXT_ONLY} when only the ink or the cap changed
     */
    /** {@link #setBodyLift}'s answer when only the ink or the cap changed: the measured inputs and their ramp are kept. */
    public static final float TEXT_ONLY = -2f;
    public float setBodyLift(float lift, float[] backdrop, float bright, boolean lightText, float cap, boolean opening) {
        return setBodyLift(lift, backdrop, bright, lightText, cap, opening, null);
    }
    /**
     * @param ownerVisible the owner's view is really on screen (BodyRamp.hiddenReason); null: unknown,
     *                     the drawable's last draw decides as before
     */
    public float setBodyLift(float lift, float[] backdrop, float bright, boolean lightText, float cap, boolean opening,
                             Boolean ownerVisible) {
        boolean known = BodyRamp.known(backdrop != null, lift, bodyRamp.known());
        long now = android.os.SystemClock.uptimeMillis();
        boolean visible = BodyRamp.visible(ownerVisible, bodyDrawnAt, now);
        boolean textChanged = bodyLightText != lightText || bodyCap != cap;
        float ms = bodyRamp.set(known, backdrop, lift, bright, visible, opening, now);
        if (ms < 0f && !textChanged) return -1f;
        bodyLightText = lightText; bodyCap = cap;
        bodyReported = false;
        bodyInvalidate();
        // Round R3: the ink (or cap) alone changed; the ramp in flight is untouched (BodyRamp.set returned
        // -1 for the same inputs). Reported apart so the trace does not read it as a cancelled ease.
        return ms < 0f ? TEXT_ONLY : ms;
    }
    float[] bodyLightForTest() { return bodyLight.clone(); }
    /** The veil/region tint and fill the last draw put over the backdrop (bottom first); MATERIAL_BASIS. */
    public int[] bodyLayers() { return bodyLayers.clone(); }
    /** The light this card's last draw added (sRGB, per channel). */
    public float bodyLightLuma() { return BodyLift.luma(bodyLight[0], bodyLight[1], bodyLight[2]); }
    private final float[] bodyMean = new float[3];
    private final int[] bodyLayers = new int[2];
    private final float[] bodyNext = new float[3], bodyGrey = new float[3], bodyIn = new float[3];
    private final float[] bodyUnder = new float[3];
    /** The colour the compensation sees under the edge paint: backdrop, and after veil and fill. */
    private final float[] underBackdrop = new float[3], underBody = new float[3];
    /** The owner's measured backdrop for this card (shade measurement); null: DEFAULT_UNDER. */
    private final float[] measuredUnder = new float[3];
    private boolean hasMeasuredUnder;
    /**
     * The owner's measured mean colour behind this card (the shade opening's capture), used by the
     * premultiplied routes' compensation. null keeps MaterialResolver.DEFAULT_UNDER, the colour the
     * physical P3 calibration assumed. Set once per measurement, never per frame.
     */
    public void setMeasuredUnder(float[] rgb) {
        boolean has = rgb != null && Float.isFinite(rgb[0]) && Float.isFinite(rgb[1]) && Float.isFinite(rgb[2]);
        if (has == hasMeasuredUnder && (!has || (rgb[0] == measuredUnder[0] && rgb[1] == measuredUnder[1]
                && rgb[2] == measuredUnder[2]))) return;
        hasMeasuredUnder = has;
        if (has) System.arraycopy(rgb, 0, measuredUnder, 0, 3);
        invalidateSelf();
    }
    /** The lock screen: the shared premultiplied program in every colour mode (MaterialResolver). */
    private boolean keyguardSurface;
    public boolean setKeyguardSurface(boolean keyguard) {
        if (keyguardSurface == keyguard) return false;
        keyguardSurface = keyguard;
        reportedEdgeDraw = false; hdrEdgeReported = false; p3DrawStateReported = false;
        invalidateSelf();
        return true;
    }
    /** The shared program's exposure for this card now (0: the SOURCE edge). */
    private float programGain() {
        if (!LiquidGlassShader.hdrBackdrop(backdrop)) return 0f;
        return MaterialResolver.programGain(Tuning.get().edgePremulMode, p3EdgeCompatibility, keyguardSurface, hdrLightGain);
    }
    /**
     * The material this card draws with now, for the wake frame trace (KG_WAKE_FRAME): the shared
     * program's exposure, the chroma flag, the surface, the body light and the under colour of the
     * last draw. Trace only; allocates.
     */
    public String materialState() {
        return String.format(java.util.Locale.ROOT, "gain=%.2f p3Compat=%b keyguard=%b bodyLight=%.3f under=%.3f/%.3f/%.3f measuredUnder=%b",
                programGain(), p3EdgeCompatibility, keyguardSurface, bodyLightLuma(),
                bodyUnder[0], bodyUnder[1], bodyUnder[2], hasMeasuredUnder);
    }
    /** This card's edge route as MaterialResolver resolves it; program: the shared program draws. */
    MaterialResolver.Edge edgeRoute(boolean program) {
        return MaterialResolver.edge(Tuning.get().edgePremulMode, p3EdgeCompatibility, program ? programGain() : 0f);
    }
    /** This draw's under colour: the eased measurement, the owner's, or DEFAULT_UNDER; then layers. */
    private void updateUnder(int bodyFill, boolean lifted) {
        if (lifted) System.arraycopy(bodyIn, 0, underBackdrop, 0, 3);
        else if (hasMeasuredUnder) System.arraycopy(measuredUnder, 0, underBackdrop, 0, 3);
        else underBackdrop[0] = underBackdrop[1] = underBackdrop[2] = MaterialResolver.DEFAULT_UNDER;
        bodyLayers[0] = backdrop instanceof BackgroundBlurBridge ? ((BackgroundBlurBridge) backdrop).requestedTint()
                : backdrop instanceof SemBlurBridge ? ((SemBlurBridge) backdrop).requestedTint() : 0;
        bodyLayers[1] = bodyFill;
        BodyLift.body(underBackdrop, bodyLayers, underBody);
    }
    private long lockBodyAt = -1;
    private final int[] lockLayers = new int[2];
    /** The fill a lock-screen card draws in this theme; the shade's refractive cards draw none of their own. */
    private int lockFill;
    public void setLockFill(int fill) { if (lockFill != fill) { lockFill = fill; invalidateSelf(); } }
    /**
     * The shade over the lock screen: its cards carry the lock screen's body light (LockedPullBody), and
     * lose it over BodyRamp.LATER_MS when the phone unlocks under the open shade. Returns whether that
     * fade is running.
     */
    private boolean lockedBodyLight(long now, float[] next) {
        if (!(backdrop instanceof BackgroundBlurBridge)) return false;
        BackgroundBlurBridge bridge = (BackgroundBlurBridge) backdrop;
        // The held lens lights the card itself; the light is only due when an unlock takes that lens away.
        if (bridge.lockHeld()) { lockBodyAt = now; return false; }
        boolean locked = bridge.lockedBody();
        if (locked) lockBodyAt = now;
        // Back on the lock screen the compositor lights the card: nothing is left here.
        else if (lockBodyAt < 0 || keyguardSurface || bridge.lens()) { lockBodyAt = -1; return false; }
        float weight = locked ? 1f : LockedPullBody.fade(now - lockBodyAt, BodyRamp.LATER_MS);
        if (weight <= 0f) { lockBodyAt = -1; return false; }
        lockLayers[0] = bridge.lockTint(); lockLayers[1] = lockFill;
        Tuning.get().kgBody.blend(underBackdrop, lockLayers, underBody, weight, next);
        return !locked;
    }
    private boolean bodyReported;
    /** This draw's body light: the eased measured inputs under the colours drawn now (veil, fill). */
    private void updateBodyLight(int bodyFill) {
        float[] next = bodyNext;
        next[0] = next[1] = next[2] = 0f;
        long now = android.os.SystemClock.uptimeMillis();
        bodyDrawnAt = now;
        boolean easing = bodyRamp.easing(now);
        float lift = bodyRamp.lift(now);
        boolean lifted = bodyRamp.known() && lift > 0f;
        if (lifted) bodyRamp.backdrop(now, bodyIn);
        updateUnder(bodyFill, lifted);
        if (lifted) {
            System.arraycopy(underBody, 0, bodyMean, 0, 3);
            BodyLift.delta(bodyMean, lift, bodyLightText, bodyCap, next);
            float bright = bodyRamp.bright(now);
            if (Float.isFinite(bright)) {
                bodyGrey[0] = bodyGrey[1] = bodyGrey[2] = bright;
                BodyLift.body(bodyGrey, bodyLayers, bodyGrey);
                BodyLift.limitHighlights(next, BodyLift.luma(bodyGrey[0], bodyGrey[1], bodyGrey[2]));
            }
        }
        if (lockedBodyLight(now, next)) easing = true;
        System.arraycopy(next, 0, bodyLight, 0, 3);
        if (easing) { if (bodyInvalidator != null) bodyInvalidator.run(); else invalidateSelf(); }
        else if (!bodyReported && Probe.trace) {
            // One line when a change has fully reached the screen (state change, not per frame).
            bodyReported = true;
            Probe.log("BODY_LIGHT_DRAWN", "glass=" + Integer.toHexString(System.identityHashCode(this))
                    + " lift=" + String.format(java.util.Locale.ROOT, "%.3f", lift)
                    + " light=" + String.format(java.util.Locale.ROOT, "%.4f", bodyLightLuma())
                    + " sinceSet=" + (now - bodyRamp.setAt()) + " fill=" + Integer.toHexString(bodyFill)
                    + " veil=" + Integer.toHexString(bodyLayers[0]));
        }
        if (easing) bodyReported = false;
    }
    /** Cached once on card creation / shade-state change. No SurfaceFlinger query in draw(). */
    private boolean p3EdgeCompatibility;
    /** True until the selection changes: one draw-state line per change, none per frame. */
    private boolean p3DrawStateReported = true;
    /**
     * Returns whether the selection changed. invalidateSelf() alone is not enough for an owner
     * that draws this drawable by hand (the heads-up's composeGlass): its View is the callback but
     * not a verified drawable host, so View.invalidateDrawable drops the request. Such owners
     * invalidate their own View when this returns true.
     */
    public boolean setP3EdgeCompatibility(boolean enabled) {
        if (p3EdgeCompatibility == enabled) return false;
        p3EdgeCompatibility = enabled;
        // A reused pop-up drawable needs a fresh GLASS_EDGE_DRAWN trace for the new mode, and
        // one P3_EDGE_DRAW_STATE per change (either direction) confirms the draw that applied it.
        reportedEdgeDraw = false;
        p3DrawStateReported = false;
        invalidateSelf();
        return true;
    }
    public boolean p3EdgeCompatibility() { return p3EdgeCompatibility; }
    public void setGlint(float g) { if (glint != g) { glint = g; invalidateSelf(); } }
    /** Gain of the outer contour line in the LSPosed-only edge model (1: unchanged). */
    private float rimGain = 1f;
    public void setRimGain(float g) { if (rimGain != g) { rimGain = g; invalidateSelf(); } }
    /** Light glass (ShadeTone light style): the thickness shadow is scaled by {@code edge} (debug.oulg.lightedge, shadeedge). */
    private boolean lightStyle;
    private float lightEdge = 1f;
    /** Light-glass colour for shared-shade cards, which have no compositor blur bridge. */
    private int sharedVeil;
    private boolean sharedVeilRamping;
    private boolean sharedDarkFrost;
    private int sharedReportedGeneration = -1;
    public void setSharedDarkFrost(boolean on) {
        if (sharedDarkFrost == on) return;
        sharedDarkFrost = on;
        invalidateSelf();
    }
    public void setSharedVeil(int veil, boolean ramping) {
        if (sharedVeil != veil || sharedVeilRamping != ramping) {
            sharedVeil = veil;
            sharedVeilRamping = ramping;
            invalidateSelf();
        }
    }
    /** Bright contour on light glass (debug.oulg.lightoutline); 0 on any other card. */
    private float outline;
    public void setOutline(float o) { if (outline != o) { outline = o; invalidateSelf(); } }
    public void setLightStyle(boolean on, float edge) {
        if (lightStyle != on || lightEdge != edge) { lightStyle = on; lightEdge = edge; invalidateSelf(); }
    }
    public void setPressed(boolean on) { if (pressed != on) { pressed = on; invalidateSelf(); } }
    /**
     * The compositor lights this card (sfhook profile 1: rim reflectance, specular and contour from
     * the real backdrop): the edge shader is not drawn. Its lit runs and thickness shadow were already
     * off; its hairline, kept at half gain until v0.19, peaked ~6 px inside the compositor's contour,
     * a double outline on the device (bottom edge, blue backdrop). The compositor's contour is wider
     * to take its place.
     */
    private boolean compositorLit;
    /** At most one trace per card, to distinguish an eligible shader from one actually drawn. */
    private boolean reportedEdgeDraw;
    public void setCompositorLit(boolean on) { if (compositorLit != on) { compositorLit = on; invalidateSelf(); } }
    /** See {@link Backdrop#reassert()}. */
    public void reassertBackdrop() { if (!failed) backdrop.reassert(); }
    /** See {@link Backdrop#reassertIfLost()}. */
    public void reassertBackdropIfLost() { if (!failed) backdrop.reassertIfLost(); }
    /** Compositor-blur body with a captured lens band (see {@link HybridBackdrop}). */
    public boolean hybrid() { return backdrop instanceof HybridBackdrop; }
    /** A sampled backdrop that can no longer be used: the owner swaps to another backdrop kind. */
    public boolean stale() {
        return backdrop instanceof SampledBackdrop && (refract == null || ((SampledBackdrop) backdrop).unavailable());
    }
    private static boolean refractBroken;
    /** False once the refraction program failed to compile on this device. */
    public static boolean refractionAvailable() { return !refractBroken; }
    /** fillColor is drawn by the material; blurColor is handed to the backdrop. */
    public void configure(Drawable original, float[] shape, int fillColor, int tint, float sharedExitAlpha) throws ReflectiveOperationException {
        nativeDrawable = original;
        boolean changed = !configured || lastTint != tint || !java.util.Arrays.equals(shape, radii)
                || tuningGeneration != Tuning.generation;
        this.fillColor = fillColor;
        this.tintColor = tint;
        // Over a capture the native alpha is Samsung's translucency, not a fade (row fades use view
        // alpha): honoring it would let the unrefracted app show through the refracted one.
        // Theme Park changes the native shade drawable's *resting* alpha (77 without it,
        // 255 with it). For SharedBackdrop, that is not the row's visibility: using it makes
        // the same glass 70% fainter with Theme Park disabled. The row/ancestors supply normal
        // visibility; an explicit disappear animation supplies its own content fade.
        setAlpha(backdrop instanceof SampledBackdrop ? 255
                : backdrop instanceof SharedBackdrop ? SharedShadeAlpha.resolve(original.getAlpha(), sharedExitAlpha)
                : original.getAlpha());
        if (changed) {
            System.arraycopy(shape, 0, radii, 0, 8);
            backdrop.update(Math.round(spec.blurDp * density), tint, radii);
            configured = true; lastTint = tint; tuningGeneration = Tuning.generation;
        }
    }
    public void applyMediaRim(android.view.View ancestor, android.view.View host,
            android.view.View art, io.github.igorcv88.oneuiliquidglass.hooks.ongoing.MediaArtRim rim) {
        rim.apply(ancestor, host, art, getBounds(), radii, Math.max(0.75f * GlassSpec.hairPx(spec.hairDp, density), 1.1f));
    }

    @Override public void draw(Canvas canvas) {
        long started = Perf.start(Perf.GLASS_DRAW);
        try { drawGlass(canvas); } finally { Perf.end(Perf.GLASS_DRAW, started); }
    }
    private void drawGlass(Canvas canvas) {
        if (failed) { if (nativeDrawable != null) { nativeDrawable.setBounds(getBounds()); nativeDrawable.draw(canvas); } return; }
        reportP3Draw(canvas, "glass");
        int save = canvas.save();
        try {
            Rect bounds = getBounds(); rect.set(bounds);
            clip.reset(); clip.addRoundRect(rect, clipRadii(), Path.Direction.CW);
            canvas.clipPath(clip);
            if (refract != null && backdrop instanceof SampledBackdrop && drawSampled(canvas, bounds)) {
                if (backdrop instanceof HybridBackdrop) {
                    // The lens band is drawn; the body is the compositor blur: veil both alike.
                    fill.setColor(fillColor);
                    fill.setAlpha(android.graphics.Color.alpha(fillColor) * alpha / 255);
                    canvas.drawRect(rect, fill);
                }
                drawPressed(canvas);
                return;
            }
            backdrop.draw(canvas, bounds);
            if (lens != null) {
                // The band is optional: its failure must not take the live body with it.
                int lensSave = canvas.getSaveCount();
                try { drawLens(canvas, bounds); }
                catch (RuntimeException e) {
                    canvas.restoreToCount(lensSave);
                    lensBroken = true;
                    Probe.error("LENS_BAND_FAILED", e);
                    try { dropLens(); } catch (RuntimeException ignored) { lens = null; lensWeight = 0f; }
                }
            }
            int body = backdrop instanceof SharedBackdrop
                    ? SharedGlassFill.resolve(fillColor, sharedVeil, lightStyle, sharedVeilRamping, sharedDarkFrost) : fillColor;
            fill.setColor(body);
            fill.setAlpha(android.graphics.Color.alpha(body) * alpha / 255);
            canvas.drawRect(rect, fill);
            updateBodyLight(body);
            if (backdrop instanceof SharedBackdrop && lightStyle && sharedReportedGeneration != Tuning.generation) {
                sharedReportedGeneration = Tuning.generation;
                Probe.log("SHADE_SHARED_DRAW", "generation=" + sharedReportedGeneration
                        + " source=panel-blur blurRegion=none fill=" + Integer.toHexString(body)
                        + " nativeAlpha=" + alpha);
            }
            drawPressed(canvas);
            if (!drawHdrEdge(canvas, bounds) && shader != null && !compositorLit) {
                edgeUniforms(shader, bounds);
                canvas.drawRect(rect, paint);
                // Only over a near-white body, where an added line has almost nothing left to show with.
                float white = Math.min(1f, Math.max(0f, (BodyLift.luma(underBody[0], underBody[1], underBody[2]) - .70f) / .15f));
                float shadeBrightEdge = brightEdge();
                if (shadeBrightEdge * white > 0f && edgeRoute(false).plus) {
                    brightBoundary.setStyle(Paint.Style.STROKE);
                    brightBoundary.setStrokeWidth(GlassSpec.hairPx(spec.hairDp, density));
                    brightBoundary.setColor(0xff202020);
                    brightBoundary.setAlpha(Math.min(255, Math.round(alpha * shadeBrightEdge * white * .085f * edgeChromaFactor())));
                    canvas.drawPath(clip, brightBoundary);
                }
                if (!reportedEdgeDraw && Probe.trace) {
                    reportedEdgeDraw = true;
                    MaterialResolver.Edge route = edgeRoute(false);
                    Probe.log("GLASS_EDGE_DRAWN", "mode=" + route.mode
                            + " p3Compat=" + p3EdgeCompatibility
                            + " composition=" + route.composition
                            + " notificationLineGain=" + notificationLineGain
                            + " notificationLineBase=" + notificationLineBase
                            + " diffuseGain=" + diffuseGain + " diffuseReach=" + diffuseReach
                            + " blend=" + route.blendName()
                            + " source=" + backdrop.name() + " hardware=" + canvas.isHardwareAccelerated());
                }
            }
        } catch (RuntimeException e) {
            failed = true; backdrop.release(); Probe.error("GLASS_DRAW_FAILED", e);
        } finally { canvas.restoreToCount(save); }
        if (failed && nativeDrawable != null) {
            nativeDrawable.setBounds(getBounds()); nativeDrawable.draw(canvas);
        }
    }
    private float hdrLightGain;
    private RuntimeShader hdrShader;
    private boolean hdrShaderFailed, hdrEdgeReported;

    public boolean setHdrEdgeRatio(float ratio) {
        float gain = LiquidGlassShader.hdrBackdrop(backdrop) ? LiquidGlassShader.hdrEdgeGain(ratio) : 0f;
        if (hdrLightGain == gain) return false;
        if (hdrLightGain == 0f || gain == 0f) {
            hdrEdgeReported = false;
            reportedEdgeDraw = false;
        }
        hdrLightGain = gain;
        invalidateSelf();
        return true;
    }

    /** Whether the shared premultiplied program draws this card's edge (and so takes its route). */
    private boolean hdrDrawable() {
        // A card whose edge the compositor lights draws no app edge, HDR or not: no doubled light.
        return programGain() > 0f && edgeEnabled && !hdrShaderFailed && !compositorLit;
    }
    private float reportedProgramGain = -1f;
    /** The route the next draw takes, for the MATERIAL_ROUTE line. */
    public MaterialResolver.Edge edgeRouteForLog() { return edgeRoute(hdrDrawable()); }

    private boolean drawHdrEdge(Canvas canvas, Rect bounds) {
        if (!hdrDrawable()) return false;
        try {
            if (hdrShader == null) hdrShader = EdgePrograms.hdr();
            float gain = programGain();
            edgeUniforms(hdrShader, bounds);
            hdrShader.setFloatUniform("hdrLightGain", gain);
            paint.setShader(hdrShader);
            paint.setBlendMode(android.graphics.BlendMode.SRC_OVER);
            canvas.drawRect(rect, paint);
            if (Probe.trace && (!hdrEdgeReported || reportedProgramGain != gain)) {
                hdrEdgeReported = true;
                reportedProgramGain = gain;
                Probe.log(gain > 1f ? "HDR_EDGE_DRAWN" : "PREMUL_EDGE_DRAWN", "source=" + backdrop.name()
                        + " path=linearLighting gain=" + gain + " keyguard=" + keyguardSurface
                        + " p3Compat=" + p3EdgeCompatibility
                        + " under=" + String.format(java.util.Locale.ROOT, "%.3f/%.3f/%.3f", bodyUnder[0], bodyUnder[1], bodyUnder[2])
                        + " measuredUnder=" + hasMeasuredUnder + " hardware=" + canvas.isHardwareAccelerated());
            }
            return true;
        } catch (RuntimeException | LinkageError e) {
            hdrShaderFailed = true;
            Probe.error("HDR_EDGE_SHADER_FAILED", e);
            return false;
        } finally {
            paint.setShader(shader);
        }
    }

    private void reportP3Draw(Canvas canvas, String path) {
        if (p3DrawStateReported) return;
        p3DrawStateReported = true;
        Probe.log("P3_EDGE_DRAW_STATE", "path=" + path + " p3Compat=" + p3EdgeCompatibility + " source=" + backdrop.name()
                + " edgeMode=" + edgeRoute(false).mode
                + " shader=" + (shader != null) + " compositorLit=" + compositorLit
                + " sampled=" + (backdrop instanceof SampledBackdrop)
                + " hardware=" + canvas.isHardwareAccelerated());
    }

    /** Shared edge material for a live surface which owns and draws its blur separately. */
    public boolean drawOptics(Canvas canvas, Rect bounds, float[] shape, int opacity) {
        return drawOptics(canvas, bounds, shape, opacity, false);
    }

    /** Opt-in to the Control Center's curved directional rim for the Quick Tools overlay.
     * The blur and refraction remain the responsibility of the caller's compositor region.
     */
    public boolean drawOptics(Canvas canvas, Rect bounds, float[] shape, int opacity,
            boolean directionalCornerWrap) {
        reportP3Draw(canvas, "optics");
        if (shader == null) return false;
        System.arraycopy(shape, 0, radii, 0, 8);
        paint.setAlpha(opacity);
        int save = canvas.save();
        try {
            rect.set(bounds);
            clip.reset();
            clip.addRoundRect(rect, clipRadii(), Path.Direction.CW);
            canvas.clipPath(clip);
            opticsOnly = true;
            try { edgeUniforms(shader, bounds, directionalCornerWrap); }
            finally { opticsOnly = false; }
            canvas.drawRect(rect, paint);
            return true;
        } catch (RuntimeException e) {
            // Optional optics must not release the caller's working compositor region.
            shader = null;
            paint.setShader(null);
            return false;
        } finally { canvas.restoreToCount(save); }
    }

    private final float[] smoothExtent = new float[4], smoothExponent = new float[4], smoothClip = new float[8];
    /** The clip stays a plain round rect (cheap in Skia); the shader's own coverage draws the curve inside it. */
    private float[] clipRadii() {
        if (!cardContour) return radii;
        for (int i = 0; i < 8; i++) smoothClip[i] = radii[i] * CornerCurve.CLIP;
        return smoothClip;
    }

    private void drawPressed(Canvas canvas) {
        if (!pressed) return;
        fill.setColor(PRESSED_WASH);
        fill.setAlpha(android.graphics.Color.alpha(PRESSED_WASH) * alpha / 255);
        canvas.drawRect(rect, fill);
    }
    private void edgeUniforms(RuntimeShader s, Rect bounds) {
        edgeUniforms(s, bounds, false);
    }

    // The opt-in belongs to this draw only, not to the shared material or another caller.
    static float directionalWrapUniform(boolean requested) { return requested ? 1f : 0f; }
    static float edgeModelUniform(boolean live, boolean directionalCornerWrap) {
        return live || directionalCornerWrap ? 1f : 0f;
    }

    /** Sets every uniform of the program: the instance is shared by all the cards ({@link EdgePrograms}). */
    private void edgeUniforms(RuntimeShader s, Rect bounds, boolean directionalCornerWrap) {
        s.setFloatUniform("size", (float) bounds.width(), (float) bounds.height());
        s.setFloatUniform("origin", (float) bounds.left, (float) bounds.top);
        s.setFloatUniform("corners", radii[0], radii[2], radii[4], radii[6]);
        float half = Math.min(bounds.width(), bounds.height()) / 2f;
        for (int i = 0; i < 4; i++) {
            float r = Math.min(radii[2 * i], half);
            smoothExtent[i] = cardContour ? CornerCurve.extent(r, half) : 0f;
            smoothExponent[i] = CornerCurve.exponent(r, smoothExtent[i]);
        }
        s.setFloatUniform("smoothExtent", smoothExtent);
        s.setFloatUniform("smoothExponent", smoothExponent);
        s.setFloatUniform("bevel", GlassSpec.bevelPx(spec.rimDp, density, bounds.width(), bounds.height()));
        s.setFloatUniform("hair", GlassSpec.hairPx(spec.hairDp, density));
        s.setFloatUniform("fringe", spec.fringe);
        s.setFloatUniform("light", spec.lightX, spec.lightY);
        s.setFloatUniform("specular", spec.specular);
        // On light glass over a white app the additive light edge is invisible; a stronger
        // thickness shadow on the far side is what separates the card (debug.oulg.lightedge).
        s.setFloatUniform("shadow", spec.innerShadow * (lightStyle && Tuning.get().live ? lightEdge : 1f));
        // LSPosed-only cards over the live drawable blur take the light-only edge model.
        Tuning t = Tuning.get();
        // This uniform exists only in SOURCE; REFRACT_SOURCE remains unchanged.
        // The route (mode, premultiplied alpha, gain, blend) comes from MaterialResolver only.
        MaterialResolver.Edge route = edgeRoute(s == hdrShader);
        if (s == shader) {
            s.setFloatUniform("edgePremulSafe", route.premulSafe ? 1f : 0f);
            s.setFloatUniform("edgeBrightness", route.brightness);
            // Mode 2 preserves additive highlights without relying on invalid RGB/alpha.
            // This affects only the edge paint, not the whole display or blur layers.
            paint.setBlendMode(route.plus
                    ? android.graphics.BlendMode.PLUS : android.graphics.BlendMode.SRC_OVER);
        }
        boolean live = t.live && backdrop instanceof BackgroundBlurBridge;
        s.setFloatUniform("hairGain", edgeEnabled ? 1f : 0f);
        float edgeGain = edgeChromaFactor();
        s.setFloatUniform("notificationLineGain", notificationLineGain * edgeGain);
        s.setFloatUniform("notificationLineBase", notificationLineBase * edgeGain);
        s.setFloatUniform("edgeLineOuter", cardContour ? 1f : 0f);
        float bright = s == shader || s == hdrShader ? brightEdge() : 0f;
        if (s == shader || s == hdrShader) {
            s.setFloatUniform("brightShade", bright);
            s.setFloatUniform("brightShadeUnder", brightUnder[0], brightUnder[1], brightUnder[2]);
        }
        s.setFloatUniform("diffuseGain", diffuseGain * (1f - .75f * bright) * edgeGain);
        s.setFloatUniform("diffuseReach", diffuseReach * (1f - .5f * bright));
        // The angular band beside the line thickened it over the top left third on a bright backdrop.
        s.setFloatUniform("decor", edgeEnabled ? (live ? t.liveOptics : 1f - .8f * bright) : 0f);
        s.setFloatUniform("live", edgeModelUniform(live, directionalCornerWrap));
        s.setFloatUniform("sheen", edgeEnabled && live ? t.liveSheen : 0f);
        // Match the approved Control Center rim: no duplicate opposed arc.
        s.setFloatUniform("glintGain", directionalCornerWrap ? t.qsGlint : (live ? glint : 1f));
        s.setFloatUniform("innerGain", directionalCornerWrap ? 0f : 1f);
        s.setFloatUniform("qsDirectionalWrap", directionalWrapUniform(directionalCornerWrap));
        s.setFloatUniform("rimGain", live ? rimGain : 1f);
        s.setFloatUniform("outline", edgeEnabled && live ? outline : 0f);
        // Only SOURCE and HDR_EDGE_SOURCE declare it; REFRACT_SOURCE (captured backdrop) does not.
        if (s == shader || s == hdrShader) {
            float[] body = opticsOnly ? NO_LIGHT : bodyLight;
            s.setFloatUniform("bodyLight", body[0], body[1], body[2]);
            // What the premultiplied routes' alpha takes from: the backdrop behind the window (PLUS)
            // or the whole body under the edge paint (SRC_OVER); nothing on the additive route.
            MaterialResolver.bodyUnder(route, underBackdrop, underBody, bodyUnder);
            s.setFloatUniform("bodyUnder", bodyUnder[0], bodyUnder[1], bodyUnder[2]);
        }
    }
    /**
     * False until the first frame arrives; the caller then draws veil and edge alone.
     *
     * <p>The frame is drawn into a RenderNode covering the bounds plus a blur margin, mapped so node
     * pixels line up with the screen. The node's effect chain blurs it (Skia Gaussian, on the GPU at
     * render time) and then runs the refraction program with the blurred image as its input, so the
     * shader displaces frosted pixels instead of approximating a blur with a few taps.</p>
     */
    private boolean drawSampled(Canvas canvas, Rect bounds) {
        if (!(canvas instanceof RecordingCanvas)) return false;
        SampledBackdrop sampled = (SampledBackdrop) backdrop;
        CaptureHub.Frame frame = sampled.frame();
        android.view.View view = sampled.view();
        if (frame == null || view == null || frame.bitmap.isRecycled()) return false;
        drawRefraction(canvas, bounds, frame, view, backdrop instanceof HybridBackdrop, false, 1f);
        return true;
    }
    /**
     * Draws {@code frame} refracted. rim: only the lens band, as the hybrid does. lensBand: the band
     * over an LSPosed-only body, without its own edge lighting (the card's edge shader draws that once,
     * on top) and at {@code weight}.
     */
    private void drawRefraction(Canvas canvas, Rect bounds, CaptureHub.Frame frame, android.view.View view, boolean rim, boolean lensBand, float weight) {
        if (frame != boundFrame) {
            BitmapShader image = new BitmapShader(frame.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            image.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            imagePaint.setShader(image);
            frame.retain();
            unbind(view);
            boundFrame = frame;
        }
        Tuning t = Tuning.get();
        boolean hybrid = rim;
        float radius = hybrid ? t.rimBlur : t.blur;
        view.getLocationOnScreen(screen);
        int margin = (int) Math.ceil(radius * 2f) + 2;
        int w = bounds.width() + 2 * margin, h = bounds.height() + 2 * margin;
        if (node == null) node = new RenderNode("oulg-glass");
        node.setPosition(0, 0, w, h);
        RecordingCanvas content = node.beginRecording(w, h);
        try {
            // node (0,0) is view-local (bounds.left - margin, bounds.top - margin); bitmap px = (screen - crop) * scale.
            // CLAMP extends the edge pixels where the crop stops short of the node (top of the screen).
            imageMatrix.setScale(1f / frame.scale, 1f / frame.scale);
            imageMatrix.postTranslate(frame.crop.left - (screen[0] + bounds.left - margin), frame.crop.top - (screen[1] + bounds.top - margin));
            imagePaint.getShader().setLocalMatrix(imageMatrix);
            content.drawRect(0f, 0f, w, h, imagePaint);
        } finally { node.endRecording(); }

        edgeUniforms(refract, bounds);
        if (lensBand) { refract.setFloatUniform("hairGain", 0f); refract.setFloatUniform("decor", 0f); }
        refract.setFloatUniform("origin", (float) margin, (float) margin);
        refract.setFloatUniform("refractScale", t.refract);
        refract.setFloatUniform("lensRatio", t.lens);
        refract.setFloatUniform("profile", t.profile.equals("snell") ? 1f : 0f);
        refract.setFloatUniform("rimOnly", hybrid ? 1f : 0f);
        refract.setFloatUniform("ior", t.ior);
        // The hybrid rim must match the compositor body's colour, which has no saturation boost.
        refract.setFloatUniform("saturation", hybrid ? 1f : t.saturation);
        refract.setFloatUniform("dispersion", t.dispersion);
        int override = hybrid ? t.semAlpha : t.tintAlpha;
        int veil = override >= 0 ? (tintColor & 0x00ffffff) | (override << 24) : tintColor;
        // The band over a live body takes the colour the body's region was given (the measured veil
        // or material style included), so rim and body read as one glass: with the plain tint the
        // band stayed light around a darkened body (device video, 25/10).
        if (lensBand && backdrop instanceof BackgroundBlurBridge) veil = ((BackgroundBlurBridge) backdrop).requestedTint();
        premultiplied(refract, "tint", veil);
        premultiplied(refract, "fillColor", hybrid ? 0 : fillColor);
        RenderEffect optics = RenderEffect.createRuntimeShaderEffect(refract, "backdrop");
        if (radius >= 0.5f) {
            if (blur == null || blurRadius != radius) { blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP); blurRadius = radius; }
            optics = RenderEffect.createChainEffect(optics, blur);
        }
        node.setRenderEffect(optics);
        node.setAlpha(weight);
        int save = canvas.save();
        canvas.translate(bounds.left - margin, bounds.top - margin);
        ((RecordingCanvas) canvas).drawRenderNode(node);
        canvas.restoreToCount(save);
    }
    /**
     * The previous frame stays in the display list being replaced until this recording is committed;
     * release it from the commit callback. A detached view gets a delay of several frames instead.
     */
    private void unbind(android.view.View view) {
        CaptureHub.Frame old = boundFrame;
        boundFrame = null;
        if (old == null) return;
        if (view != null && view.isAttachedToWindow()) view.getViewTreeObserver().registerFrameCommitCallback(old::release);
        else MAIN.postDelayed(old::release, 250);
    }
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static void premultiplied(RuntimeShader s, String name, int color) {
        float a = Color.alpha(color) / 255f;
        s.setFloatUniform(name, Color.red(color) / 255f * a, Color.green(color) / 255f * a, Color.blue(color) / 255f * a, a);
    }
    @Override public void setAlpha(int value) {
        alpha = value; backdrop.setAlpha(value); paint.setAlpha(value);
    }
    @Override public int getAlpha() { return alpha; }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    public void release() {
        dropLens();
        if (backdrop instanceof SampledBackdrop) unbind(((SampledBackdrop) backdrop).view());
        backdrop.release(); nativeDrawable = null; setCallback(null);
        if (node != null) { node.discardDisplayList(); node = null; }
    }
}

