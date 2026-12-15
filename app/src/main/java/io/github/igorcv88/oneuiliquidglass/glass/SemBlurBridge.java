package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Samsung realtime window blur (View.semSetBlurInfo). One UI renders it in the compositor under the
 * view, in the same frame as the app behind, so motion behind stays fluid; the material adds edge
 * optics, and an optional color curve (debug.oulg.semcurve) restores saturation. All members are resolved reflectively; a missing required
 * member keeps native rendering.
 */
public final class SemBlurBridge implements Backdrop {
    static final String INFO = "android.view.SemBlurInfo";
    private final View host;
    private final Method set;
    // Builder(int mode) or Builder() + setBlurMode(int); the firmware's variant is logged.
    private final Constructor<?> builderWithMode, builderPlain;
    private final Method setMode;
    private final int mode;
    private final Method radius, color, corner, corners, build;
    // Color curve (saturation/contrast of the blurred backdrop): preset or explicit, both optional.
    private final Method curvePreset, curve;
    private final Method clipPath;
    private final Class<?> infoClass;
    private Object pending;
    private boolean posted, released;
    private final Runnable apply = this::applyPending;
    /** Last info this bridge applied; {@link #reassert()} applies it again. */
    private Object lastInfo;
    private int swallowed;
    // Inputs of the last build: a clip path is sized to the view and is rebuilt when the view resizes.
    private int lastPx, lastTint;
    private final float[] lastRadii = new float[8];
    private boolean built;
    /** Whether the corner radius carries the compositor-lens tag (with sfrefract); see {@link #setOptics}. */
    private boolean lens = true;
    /** Event-driven: a layout that resizes the view rebuilds a clip-path blur, nothing polls. */
    private final View.OnLayoutChangeListener resize = (v, l, t, r, b, ol, ot, or, ob) -> {
        if (released || !"path".equals(this.lastShape) || (r - l == or - ol && b - t == ob - ot)) return;
        try { update(lastPx, lastTint, lastRadii); }
        catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SEM_BLUR_RESIZE_FAILED", e); }
    };

    private SemBlurBridge(View host) throws ReflectiveOperationException {
        this.host = host;
        Class<?> info = Class.forName(INFO);
        infoClass = info;
        Class<?> builderClass = Class.forName(INFO + "$Builder");
        set = View.class.getMethod("semSetBlurInfo", info);
        // Recon on One UI 9 confirmed BLUR_MODE_WINDOW exists; it must be an int constant for this bridge.
        mode = info.getField("BLUR_MODE_WINDOW").getInt(null);
        builderWithMode = optionalCtor(builderClass, int.class);
        builderPlain = builderWithMode == null ? builderClass.getConstructor() : null;
        setMode = builderWithMode == null ? builderClass.getMethod("setBlurMode", int.class) : null;
        Method r = optional(builderClass, "setRadius", int.class);
        radius = r != null ? r : builderClass.getMethod("setBlurRadius", int.class);
        build = builderClass.getMethod("build");
        color = optional(builderClass, "setBackgroundColor", int.class);
        corner = optional(builderClass, "setBackgroundCornerRadius", float.class);
        Method four;
        try { four = builderClass.getMethod("setBackgroundCornerRadius", float.class, float.class, float.class, float.class); }
        catch (NoSuchMethodException e) { four = null; }
        corners = four;
        curvePreset = optional(builderClass, "setColorCurvePreset", int.class);
        clipPath = optional(builderClass, "setBackgroundClipPath", android.graphics.Path.class);
        Method six;
        try { six = builderClass.getMethod("setColorCurve", float.class, float.class, float.class, float.class, float.class, float.class); }
        catch (NoSuchMethodException e) { six = null; }
        curve = six;
    }
    private static Constructor<?> optionalCtor(Class<?> c, Class<?> arg) {
        try { return c.getConstructor(arg); } catch (NoSuchMethodException e) { return null; }
    }
    private static Method optional(Class<?> c, String name, Class<?> arg) {
        try { return c.getMethod(name, arg); } catch (NoSuchMethodException e) { return null; }
    }
    /**
     * The blur SystemUI itself last set on each notification view (it does this once, e.g. under
     * lockscreen notifications), recorded by the blur guard. Releasing a bridge restores it: clearing
     * to null erased that native blur for the row's lifetime.
     */
    private static final java.util.Map<View, Object> NATIVE = new java.util.WeakHashMap<>();
    /** Main thread only; called by the blur guard for every semSetBlurInfo call not made by a bridge. */
    public static void recordNative(View view, Object info) { NATIVE.put(view, info); }
    /**
     * Re-applies the recorded SystemUI blur on a view no bridge hosts (a notification row whose
     * blur calls were blocked while its background's material was managed). No-op if none recorded.
     */
    public static void restoreNative(View view) {
        if (!NATIVE.containsKey(view)) return;
        try {
            Class<?> info = Class.forName(INFO);
            applying = true;
            View.class.getMethod("semSetBlurInfo", info).invoke(view, NATIVE.get(view));
            Probe.log("SEM_BLUR_NATIVE_RESTORED", "viewId=" + Integer.toHexString(System.identityHashCode(view)) + " row=true");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("SEM_BLUR_NATIVE_RESTORE_FAILED", e); }
        finally { applying = false; }
    }
    /** Removes the Samsung blur from a view whose blur the module now draws another way. */
    public static void clearNative(View view) {
        try {
            Class<?> info = Class.forName(INFO);
            applying = true;
            View.class.getMethod("semSetBlurInfo", info).invoke(view, (Object) null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("SEM_BLUR_CLEAR_FAILED", e); }
        finally { applying = false; }
    }
    /**
     * The SemBlurInfo a view holds now (Samsung's own blur on a live update card), or null if none or
     * the firmware has no such field. Read-only.
     */
    public static Object heldInfo(View view) {
        Class<?> type = infoType();
        if (type == null) return null;
        try {
            java.lang.reflect.Field f = infoField(type);
            return f == null ? null : f.get(view);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return null; }
    }
    private static volatile Class<?> infoType;
    private static volatile boolean infoTypeResolved;
    /** SemBlurInfo, resolved once per process (null where the firmware has none). */
    private static Class<?> infoType() {
        if (!infoTypeResolved) {
            try { infoType = Class.forName(INFO); } catch (ReflectiveOperationException | LinkageError e) { infoType = null; }
            infoTypeResolved = true;
        }
        return infoType;
    }
    /** Re-installs a SemBlurInfo read by {@link #heldInfo} (restoring a native blur). */
    public static void setInfo(View view, Object info) {
        try {
            Class<?> type = Class.forName(INFO);
            applying = true;
            View.class.getMethod("semSetBlurInfo", type).invoke(view, info);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { Probe.error("SEM_BLUR_SET_FAILED", e); }
        finally { applying = false; }
    }
    /** Main thread only: true while this bridge itself calls semSetBlurInfo (see the blur guard). */
    private static boolean applying;
    public static boolean applying() { return applying; }
    /**
     * The view a bridge is applying its blur to, only for the duration of that call. Samsung's
     * semSetBlurInfo installs a BackgroundBlurDrawable through setBackground(), and SystemUI's
     * NotificationBackgroundView answers that with a nested semSetBlurInfo(null) that erased the
     * blur we had just set (device log: every apply followed in the same ms by a null on that view).
     */
    private static View applyingHost;
    public static View applyingHost() { return applyingHost; }
    public static boolean available() {
        try {
            Class<?> info = Class.forName(INFO);
            View.class.getMethod("semSetBlurInfo", info);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) { return false; }
    }
    /** Shapes the Samsung blur can reproduce without guessing a corner order. */
    public static boolean supports(Object shape) {
        // A clip path reproduces any circular-corner shape; the native fallback for other shapes
        // drew Samsung's dark background mid-animation and could stay recorded.
        if (clipPathAvailable()) return CornerGeometry.supported(shape);
        return fourRadii() ? CornerGeometry.symmetric(shape) : CornerGeometry.uniform(shape);
    }
    private static Boolean clipPathAvailable;
    private static boolean clipPathAvailable() {
        if (clipPathAvailable == null) {
            try {
                Class.forName(INFO + "$Builder").getMethod("setBackgroundClipPath", android.graphics.Path.class);
                clipPathAvailable = true;
            } catch (ReflectiveOperationException | LinkageError e) { clipPathAvailable = false; }
        }
        return clipPathAvailable;
    }
    private static java.lang.reflect.Field infoField;
    private static boolean infoFieldResolved;
    /** The View field holding the applied SemBlurInfo, found by type; null if the firmware has none. */
    private static java.lang.reflect.Field infoField(Class<?> info) {
        if (infoFieldResolved) return infoField;
        infoFieldResolved = true;
        try {
            for (java.lang.reflect.Field f : View.class.getDeclaredFields()) {
                if (f.getType() == info && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    f.setAccessible(true); infoField = f; break;
                }
            }
        } catch (RuntimeException | LinkageError e) { infoField = null; }
        Probe.log("SEM_BLUR_FIELD", "field=" + (infoField == null ? "none" : infoField.getName()));
        return infoField;
    }
    private static Boolean fourRadii;
    private static boolean fourRadii() {
        if (fourRadii == null) {
            try {
                Class.forName(INFO + "$Builder").getMethod("setBackgroundCornerRadius", float.class, float.class, float.class, float.class);
                fourRadii = true;
            } catch (ReflectiveOperationException | LinkageError e) { fourRadii = false; }
        }
        return fourRadii;
    }
    public static SemBlurBridge create(View host) throws ReflectiveOperationException {
        SemBlurBridge bridge = new SemBlurBridge(host);
        host.addOnLayoutChangeListener(bridge.resize);
        Probe.log("SEM_BLUR_BRIDGE", "mode=" + bridge.mode + " builder=" + (bridge.builderWithMode != null ? "Builder(int)" : "Builder()+setBlurMode")
                + " radius=" + bridge.radius.getName() + " color=" + (bridge.color != null) + " corner=" + (bridge.corner != null) + " corners4=" + (bridge.corners != null)
                + " curvePreset=" + (bridge.curvePreset != null) + " curve=" + (bridge.curve != null));
        return bridge;
    }
    @Override public String name() { return "samsung"; }
    @Override public void update(int px, int tint, float[] radii) throws ReflectiveOperationException {
        Object b;
        if (builderWithMode != null) b = builderWithMode.newInstance(mode);
        else { b = builderPlain.newInstance(); setMode.invoke(b, mode); }
        Tuning t = Tuning.get();
        int blur = t.semRadius >= 0 ? t.semRadius : GlassSpec.SAMSUNG_RADIUS;
        if (t.sfRefract && lens && t.semRadiusLens >= 0) blur = t.semRadiusLens;
        shadeRefract = samsungAdmission(shadeRefractReason(lens, keyguard, unlockedShade, scaled, radii), tagsShape(radii));
        if (shadeRefract.equals("on")) blur = shadeRegionRadius(t, ShadePanelState.SHADE.regionRadius());
        radius.invoke(b, blur);
        String shape = applyShape(b, t.semShape, radii);
        if (Probe.trace && geometryReports < 8 && (geometryReports == 0
                || !shape.equals(lastShape) || !java.util.Arrays.equals(radii, lastRadii))) {
            geometryReports++;
            Probe.log("SEM_REGION_GEOMETRY", "view=" + Integer.toHexString(System.identityHashCode(host))
                    + " class=" + host.getClass().getSimpleName()
                    + " host=" + host.getWidth() + "x" + host.getHeight()
                    + " shape=" + shape + " requested=" + java.util.Arrays.toString(radii)
                    + " profile=" + tagSent
                    + " singleCorner=" + (shape.equals("single") ? Float.toString(geometrySingleCorner) : "n/a")
                    + " scale=" + host.getScaleX() + "," + host.getScaleY()
                    + " elevation=" + host.getElevation());
        }
        lastPx = px; lastTint = tint; System.arraycopy(radii, 0, lastRadii, 0, 8); built = true;
        int level = shadeRefract.equals("on") ? shadeLevel(t, ShadePanelState.SHADE.dimmed()) : -1;
        String routeKey = shadeRefract + "/" + level + "/" + (shadeRefract.equals("on") ? blur : -1);
        if (!routeKey.equals(loggedShadeRefract) && (!shadeRefract.equals("off") || loggedShadeRefract != null)) {
            loggedShadeRefract = routeKey;
            Probe.log("SHADE_REFRACT_ROUTE", "path=samsung view=" + Integer.toHexString(System.identityHashCode(host))
                    + " requested=" + t.shadeRefract + " compiled=" + t.sfShadeRefract + " optics=" + t.sfOptics
                    + " admitted=" + shadeRefract.equals("on")
                    + " reason=" + shadeRefract + " profile=" + tagSent + " level=" + level + " diag=" + t.shadeRefractDiag + " filter=" + t.sfShadeFilter
                    + " regionPx=" + blur + " radius=" + radii[0]
                    + " tag=" + (shadeRefract.equals("on") ? geometrySingleCorner : radii[0])
                    + " " + ShadePanelState.SHADE.describe() + " srdim=" + t.sfShadeDim + " paneldim=" + t.panelDim
                    + " shape=" + shape + " size=" + host.getWidth() + "x" + host.getHeight()
                    + " scale=" + host.getScaleX() + "," + host.getScaleY());
        }
        if (!shape.equals(lastShape)) { lastShape = shape; Probe.log("SEM_BLUR_SHAPE", "mode=" + shape + " radius=" + radii[0] + " size=" + host.getWidth() + "x" + host.getHeight()); }
        int veil = shadeVeil(lens, keyguard, scaled, toneVeil);
        if (veil == 0) veil = t.semAlpha >= 0 ? (tint & 0x00ffffff) | (t.semAlpha << 24) : tint;
        lastRequestedTint = veil;
        if (color != null) color.invoke(b, veil);
        // "auto": lens cards carry an explicit neutral curve. A blur without one takes whatever curve
        // the compositor last had, and the panel blur leaves its dark one behind after a pull-down
        // (the lockscreen cards turned gray until the next lock). Shade cards keep the inherited look.
        applyCurve(b, t.semCurve.equals("auto") ? (t.sfRefract && lens ? NEUTRAL_CURVE : "none") : t.semCurve);
        pending = build.invoke(b);
        // Updates arrive from the hooked onDraw; apply after the current traversal, not mid-draw.
        if (!posted) { posted = true; host.post(apply); }
    }
    private int geometryReports;
    private String lastShape;
    /** The last shade refraction decision (SHADE_REFRACT_ROUTE is logged when it changes). */
    private String shadeRefract = "off", loggedShadeRefract;
    /** Whether the last build tagged this region for the unlocked-shade refraction. */
    public boolean shadeRefracting() { return "on".equals(shadeRefract); }
    /** Saturation, curve, x and y ranges that leave colors as they are (found on device). */
    static final String NEUTRAL_CURVE = "0,0,0,255,0,255";
    /**
     * How the blur region is shaped. On device the four-radius setter left the blur only in a band
     * in the middle of the card, so a uniform shape now uses the single-radius setter; "path" clips
     * to the exact rounded rect, "four" is the old behaviour, "none" leaves the region rectangular
     * (debug.oulg.semshape).
     */
    private float geometrySingleCorner;
    private String applyShape(Object b, String mode, float[] radii) throws ReflectiveOperationException {
        boolean uniform = radii[0] == radii[2] && radii[2] == radii[4] && radii[4] == radii[6];
        if (mode.equals("auto")) mode = uniform && corner != null ? "single" : clipPath != null ? "path" : "four";
        switch (mode) {
            case "none": return mode;
            case "single":
                if (corner == null) break;
                tagSent = shadeRefract.equals("on") ? 2 : scaled && !lens ? -1 : tagProfile(lens, keyguard);
                geometrySingleCorner = cornerTag(radii[0], tagSent);
                corner.invoke(b, geometrySingleCorner);
                return mode;
            case "path":
                if (clipPath == null || host.getWidth() <= 0 || host.getHeight() <= 0) break;
                android.graphics.Path path = new android.graphics.Path();
                path.addRoundRect(new android.graphics.RectF(0, 0, host.getWidth(), host.getHeight()), radii, android.graphics.Path.Direction.CW);
                clipPath.invoke(b, path);
                return mode;
            default: break;
        }
        // Four-radius setter assumed top-first (TL, TR, BL, BR as in AOSP); callers pass only shapes
        // with equal top and bottom pairs, so the bottom-pair order cannot matter.
        if (corners != null) { corners.invoke(b, radii[0], radii[2], radii[6], radii[4]); return "four"; }
        if (corner != null) { geometrySingleCorner = radii[0]; corner.invoke(b, geometrySingleCorner); return "single"; }
        return "none";
    }
    /**
     * Corner radius carrying the tag the sfhook shader rewrite looks for (sfhook/refract.h): a
     * fraction in a 0.15-wide band that encodes the lens strength k = 0.1 + 1.1 * (fraction - base)
     * / 0.15. The band is the optical profile: [0.55, 0.70] the established (heads-up) material,
     * [0.30, 0.45] the lockscreen material. floor(r) - 1 + fraction is never above r, so Skia keeps
     * it on a pill whose radius is half its height (a larger radius is clamped and loses the tag).
     * Off by at most 1.45 px (heads-up band, kept as it was) or 1.15 px (lockscreen band); radii the
     * shader ignores (40 px or less) stay untagged.
     */
    static float sfTag(float radius, float strength) { return sfTag(radius, strength, 0); }
    static float sfTag(float radius, float strength, int profile) {
        if (radius <= 42f) return radius;
        float s = Math.max(0f, Math.min(1f, (strength - 0.1f) / 1.1f));
        if (profile != 1 && profile != 2) return (float) Math.floor(radius) - 1f + 0.55f + 0.15f * s;
        // The lockscreen and shade bands take the largest tagged radius not above r (at most 1.15 px off).
        float tag = (float) Math.floor(radius) + (profile == 1 ? 0.30f : 0.05f) + 0.15f * s;
        return tag <= radius ? tag : tag - 1f;
    }
    /**
     * Whether a corner radius carries a tag the compositor reads on every program: above the 42 px
     * floor, and below 127.5, where an fp16 radius uniform (the clip program's) can still tell the
     * bands apart (sfhook/tools/field_check.c).
     */
    public static boolean reliableTag(float radius) { return radius > 42f && radius < 127.5f; }
    /**
     * The corner radius the approved pop-ups (heads-up, BackgroundBlurBridge lens route) send for a
     * card of this radius: the same profile and strength, so another surface tagged with it takes the
     * heads-up material (and Clear Glass, lift and edge light, when compiled) exactly as a pop-up does.
     * -1 where the compositor refraction is off or the radius cannot carry a reliable tag.
     */
    public static float popupTag(float radius) {
        if (!Tuning.get().sfRefract || !reliableTag(radius)) return -1f;
        return cornerTag(radius, profile(false));
    }
    /** The blur radius (px) of the pop-ups' compositor region (the heads-up lens route), or -1. */
    public static int popupBlurPx() {
        Tuning t = Tuning.get();
        return BackgroundBlurBridge.lensPx(t.kgBlurRadius, t.semRadiusLens, true);
    }
    /**
     * The profile a card's tag carries, or -1 for none: lens cards take their optics profile, other
     * cards the shade legibility profile 2 (debug.oulg.shadetone), all only with the compositor hook.
     */
    public static int tagProfile(boolean lens, boolean keyguard) {
        Tuning t = Tuning.get();
        if (!t.sfRefract) return -1;
        if (lens) return profile(keyguard);
        return toneProfile(t, keyguard);
    }
    /**
     * Profile 2 as the legibility tone map (debug.oulg.shadetone), or -1. A compositor that compiled
     * profile 2 as the refractive shade material (sr:1) would refract a tone-tagged card instead, so
     * the tone tag is then withheld everywhere: no surface takes the refraction by accident.
     */
    static int toneProfile(boolean keyguard) { return toneProfile(Tuning.get(), keyguard); }
    static int toneProfile(Tuning t, boolean keyguard) {
        return t.sfRefract && t.shadeTone && !t.sfShadeRefract ? 2 : -1;
    }
    /**
     * Why an unlocked-shade card does or does not take the refractive material (debug.oulg.shaderefract):
     * "on" admits it; otherwise the first unmet condition. Only a non-lens card of the unlocked shade whose
     * four corners are one reliable tag radius qualifies (the field assumes one radius; a group's inner
     * rows keep the untagged route), and only while the shade panel's blur is settled (ShadePanelState):
     * during its ramp the card's fallback, the panel itself, is the matching filter. This overload reads
     * the live panel state; scaled is the Samsung path's motion untag.
     */
    public static String shadeRefractReason(boolean lens, boolean keyguard, boolean unlockedShade, boolean scaled, float[] radii) {
        return shadeRefractReason(Tuning.get(), lens, keyguard, unlockedShade, false, ShadePanelState.SHADE.settled(),
                scaled, Float.POSITIVE_INFINITY, radii);
    }
    /** As above with the panel taken as settled and no pending scale (the decision's static part). */
    static String shadeRefractReason(Tuning t, boolean lens, boolean keyguard, boolean unlockedShade, boolean scaled, float[] radii) {
        return shadeRefractReason(t, lens, keyguard, unlockedShade, false, true, scaled, Float.POSITIVE_INFINITY, radii);
    }
    /**
     * The whole decision. pending: the card's ancestor scale, or the size the cap needs, is not known yet
     * (a row's first frame is built before its first pre-draw: the A1 on, scaled, on flips). panelSettled:
     * ShadePanelState.settled(). scaled: an untag the caller requires (the Samsung path's motion). cap: the
     * largest radius the scaled region keeps whole (BackgroundBlurBridge.tagCap; +inf unscaled): under a
     * scale the drawable path rides the tag on min(radius, cap) and gives it up ("scaled") only when that
     * falls to the 42 px floor the decoder ignores.
     */
    static String shadeRefractReason(Tuning t, boolean lens, boolean keyguard, boolean unlockedShade, boolean pending,
                                     boolean panelSettled, boolean scaled, float cap, float[] radii) {
        if (!t.shadeRefract) return "off";
        if (!t.sfRefract) return "noCompositor";
        if (!t.sfShadeRefract) return "notCompiled";
        if (t.live) return "live";
        if (lens) return "lens";
        if (keyguard) return "keyguard";
        if (!unlockedShade) return "surface";
        if (pending) return "pending";
        if (!panelSettled) return "panel";
        if (scaled) return "scaled";
        if (radii == null || radii.length < 8 || radii[0] != radii[2] || radii[2] != radii[4] || radii[4] != radii[6]) return "shape";
        float r = Math.min(radii[0], cap);
        if (radii[0] > 42f && r <= 42f) return "scaled";
        if (!reliableTag(r)) return "radius";
        return "on";
    }
    /**
     * Profile 2's strength channel at optics 27: 0 the body as sampled (panel not dimmed), 1 the panel's
     * dim continued (1 - srdim), 2 the diagnostic view (debug.oulg.shaderefractdiag).
     */
    public static final int SHADE_LEVEL_PLAIN = 0, SHADE_LEVEL_DIM = 1, SHADE_LEVEL_DIAG = 2;
    public static int shadeLevel(Tuning t, boolean panelDimmed) {
        return t.shadeRefractDiag ? SHADE_LEVEL_DIAG : panelDimmed ? SHADE_LEVEL_DIM : SHADE_LEVEL_PLAIN;
    }
    /**
     * Radius fractions of the three levels: inside profile 2's band [0.05, 0.20] (decoded with a 0.01
     * margin), s = (f - 0.05) / 0.15 = 0.083 / 0.5 / 0.917 against the shader's splits at 0.3 and 0.7.
     * Each is a multiple of 1/16, so an fp16 radius (ulp 1/32 from 32 to 64 px, 1/16 from 64 to 128)
     * holds it exactly: the level survives every program the tag reaches.
     */
    static final float[] SHADE_LEVEL_FRACTION = {0.0625f, 0.125f, 0.1875f};
    /** The disc path's region radius when shaderefractradius is automatic (optics 27's default). */
    static final int SHADE_DISC_REGION = 12;
    /**
     * The blur-region radius of a refracting card. shaderefractradius > 0: that value (10-40). Automatic
     * (0): on the native path (sf.srfilter 0) the panel's settled radius, so the card samples the same
     * blurred image as the panel around it (equal filtering by construction, and RenderEngine can draw
     * both from one blur of the layer), never below 10 (RenderEngine's crossfade); the disc path keeps
     * 12 px plus its compositor disc. panelRadius -1 (no settled panel; the card is then not admitted
     * anyway) falls back to 12.
     */
    static int shadeRegionRadius(Tuning t, int panelRadius) {
        // PR 235 R5e: with the structure operator compiled (sf.clear st:1, native path) the panel and the
        // cards run one operator on one image, so a card's region takes the settled panel's radius. The
        // saved manual radius is kept, not rewritten; it applies again once the operator is not compiled.
        // shadecardradius > 0 sets the card's own radius instead (the card blurs the panel's image again).
        if (structureMatches(t, panelRadius)) return t.shadeCardRadius > 0 ? t.shadeCardRadius : Math.max(10, panelRadius);
        if (t.shadeRefractRadius > 0) return t.shadeRefractRadius;
        if (t.sfShadeFilter != 0 || panelRadius <= 0) return SHADE_DISC_REGION;
        return Math.max(10, panelRadius);
    }
    /**
     * PR 235 R5d: whether a refracting card samples the panel's own blurred image. The R5c collection ran
     * the app's saved panelblurcap 50 with shaderefractradius 20 (TUNING, and the SurfaceFlinger dump's
     * 50 / 20 regions) while the collector announced 40 / auto: the card read a 20 px image inside a
     * 50 px panel (shade_card_struct_sim.py: card middle 0.09 off the panel, clock 1.5x as readable as on
     * the panel, colour patches 1.5x sharper). Returns "matched" (same radius as the settled panel on the
     * native path), "manual" (a manual radius that differs: reported, never overridden), "card"
     * (shadecardradius under the structure operator, chosen on purpose), "disc"
     * (sf.srfilter 1: the compositor's disc, a different filter by design) or "unsettled" (no settled panel).
     */
    static String radiiState(Tuning t, int regionPx, int panelRadius) {
        if (t.sfShadeFilter != 0) return "disc";
        if (panelRadius <= 0) return "unsettled";
        // shadecardradius: the card's own radius under the structure operator ("card" unless it equals the panel's).
        if (structureMatches(t, panelRadius) && t.shadeCardRadius > 0)
            return regionPx == Math.max(10, panelRadius) ? "matched" : "card";
        if (regionPx == Math.max(10, panelRadius))
            return structureMatches(t, panelRadius) && t.shadeRefractRadius > 0 && t.shadeRefractRadius != regionPx
                    ? "matched-structure" : "matched";
        return t.shadeRefractRadius > 0 ? "manual" : "unsettled";
    }

    /**
     * PR 235 R5e: the R5d device again ran cards at 20 px inside a 50 px panel. The collector asked for the
     * automatic radius; the raw property debug.oulg.shaderefractradius read 0, but the app's saved value
     * (20, from the R5b instructions) is served by its config provider, which Tuning reads first. Under the
     * structure operator the radii are matched by rule ("matched-structure" when a saved manual value is
     * set aside), so the configuration no longer depends on that saved value.
     */
    /**
     * The card's blur relative to the panel's, as A3 measured it on the device: the card's region blurs
     * the panel's image again, sigma_eff^2 = sigma_panel^2 + sigma_card^2, with AOSP's sigma = 0.57735 r + 0.5.
     * Matched radii give sqrt(2) (1.41); 10 px against a 50 px panel 1.02.
     */
    static double cascadeSigmaRatio(int panelPx, int cardPx) {
        if (panelPx <= 0) return Double.NaN;
        double p = 0.57735 * panelPx + 0.5, c = cardPx > 0 ? 0.57735 * cardPx + 0.5 : 0;
        return Math.sqrt(p * p + c * c) / p;
    }

    static boolean structureMatches(Tuning t, int panelRadius) {
        return t.sfShadeStruct && t.sfShadeFilter == 0 && panelRadius > 0;
    }

    /** The tagged radius of a level: the largest floor(r) + fraction not above r (at most 1 px off). */
    static float shadeTag(float radius, int level) {
        if (radius <= 42f) return radius;
        float tag = (float) Math.floor(radius) + SHADE_LEVEL_FRACTION[Math.max(0, Math.min(2, level))];
        return tag <= radius ? tag : tag - 1f;
    }
    /**
     * The Samsung region carries the profile-2 tag only through its single-radius setter (applyShape);
     * with semshape path/four/none, or auto without that setter, the radius is not lowered and the card
     * keeps its existing blur ("untaggable") instead of becoming a lightly blurred untagged region.
     */
    static String samsungAdmission(String reason, boolean tagsShape) {
        return reason.equals("on") && !tagsShape ? "untaggable" : reason;
    }
    /** Whether the unlocked-shade refraction may be compiled in at all for this card's surface. */
    static boolean shadeRefractSurface(boolean lens, boolean keyguard) {
        Tuning t = Tuning.get();
        return t.shadeRefract && t.sfRefract && t.sfShadeRefract && !t.live && !lens && !keyguard;
    }
    /**
     * Profile 2's strength channel carries the text colour: light text (dark theme) 0.3, dark text
     * (light theme) 1.0; the shader splits them at 0.65.
     */
    static float shadeStrength() {
        int night = android.content.res.Resources.getSystem().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_NO ? 1.0f : 0.3f;
    }
    /** The radius to send for a card carrying profile p (-1: the radius itself). */
    static float cornerTag(float radius, int p) {
        if (p < 0) return radius;
        if (p == 2) {
            Tuning t = Tuning.get();
            // Profile 2 is the refractive material once compiled (sr:1, optics 27): its channel is the level.
            if (t.sfShadeRefract) return shadeTag(radius, shadeLevel(t, ShadePanelState.SHADE.dimmed()));
            return sfTag(radius, shadeStrength(), p);
        }
        return sfTag(radius, strength(p), p);
    }
    private static java.lang.reflect.Field[] foreignCorners;
    private static java.lang.reflect.Field foreignPath;
    /**
     * Tags a blur SystemUI sets itself on a view the module does not draw (the notification shelf's
     * background, under the "N more notifications" stack) with the shade legibility profile: its
     * corner radius fields, found by name and type, are rewritten in place before the call goes
     * through. A blur clipped to a path cannot carry the tag and is left alone. Returns what was
     * done, for the log.
     */
    public static String tagForeign(Object info) {
        if (info == null || toneProfile(false) != 2) return "off";
        try {
            if (foreignCorners == null) {
                java.util.List<java.lang.reflect.Field> found = new java.util.ArrayList<>();
                for (Class<?> c = info.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                        if (n.contains("corner") && (f.getType() == float.class || f.getType() == float[].class)) { f.setAccessible(true); found.add(f); }
                        if (f.getType() == android.graphics.Path.class && foreignPath == null) { f.setAccessible(true); foreignPath = f; }
                    }
                }
                foreignCorners = found.toArray(new java.lang.reflect.Field[0]);
            }
            if (foreignCorners.length == 0) return "noCornerField";
            if (foreignPath != null && foreignPath.get(info) != null) return "clipPath";
            StringBuilder out = new StringBuilder();
            for (java.lang.reflect.Field f : foreignCorners) {
                if (f.getType() == float.class) {
                    float r = f.getFloat(info), t = cornerTag(r, 2);
                    f.setFloat(info, t);
                    out.append(f.getName()).append('=').append(r).append("->").append(t).append(' ');
                } else {
                    float[] radii = (float[]) f.get(info);
                    if (radii == null) continue;
                    for (int i = 0; i < radii.length; i++) radii[i] = cornerTag(radii[i], 2);
                    out.append(f.getName()).append("[]").append(' ');
                }
            }
            return out.toString().trim();
        } catch (ReflectiveOperationException | RuntimeException e) { return "failed:" + e.getClass().getSimpleName(); }
    }
    /** Whether this bridge's shape setting sends the tag (only the single-radius shape can carry it). */
    public boolean tagsShape(float[] radii) {
        String mode = Tuning.get().semShape;
        boolean uniform = radii[0] == radii[2] && radii[2] == radii[4] && radii[4] == radii[6];
        if (mode.equals("auto")) return uniform && corner != null;
        return mode.equals("single") && corner != null;
    }
    /**
     * The optics profile of a lens card: 1 (lockscreen material) for lockscreen cards unless
     * debug.oulg.kgoptics=0, and for heads-up cards only with debug.oulg.huoptics=1.
     */
    public static int profile(boolean keyguard) {
        Tuning t = Tuning.get();
        return (keyguard ? t.kgOptics : t.huOptics) == 1 ? 1 : 0;
    }
    /** Lens strength carried by a profile's tag: kglens for profile 1 (unless -1), sflens otherwise. */
    public static float strength(int profile) {
        Tuning t = Tuning.get();
        return profile == 1 && t.kgLens >= 0f ? t.kgLens : t.sfLens;
    }
    /** Whether this card sits on the lockscreen (or the shade over it) rather than in a heads-up. */
    private boolean keyguard;
    /** Whether the card is a row of the expanded shade of an unlocked device (the refraction's only surface). */
    private boolean unlockedShade;
    public void setUnlockedShade(boolean on) throws ReflectiveOperationException {
        if (unlockedShade == on) return;
        unlockedShade = on;
        if (built && !released && Tuning.get().shadeRefract) update(lastPx, lastTint, lastRadii);
    }
    /**
     * The shade panel's blur settled, unsettled or changed its dim (ShadePanelState): an unlocked-shade
     * card rebuilds so its admission and level follow. Returns whether it did.
     */
    public boolean refreshShadePanel() throws ReflectiveOperationException {
        if (!built || released || !unlockedShade || lens || keyguard || !Tuning.get().shadeRefract) return false;
        update(lastPx, lastTint, lastRadii);
        return true;
    }
    /**
     * Sets the surface (picks the optics profile) and the lens together; a change rebuilds the blur
     * once with the last inputs.
     */
    public void setOptics(boolean keyguard, boolean lens) throws ReflectiveOperationException {
        if (this.keyguard == keyguard && this.lens == lens) return;
        if (this.lens != lens) Probe.log("SEM_BLUR_LENS", "on=" + lens + " view=" + Integer.toHexString(System.identityHashCode(host)));
        this.keyguard = keyguard; this.lens = lens;
        if (built && !released) update(lastPx, lastTint, lastRadii);
    }
    /** "s,c,x0,x1,y0,y1" as six floats; null for anything else (presets, none, malformed). */
    static float[] explicitCurve(String spec) {
        if (spec == null || spec.indexOf(',') < 0) return null;
        String[] p = spec.split(",");
        if (p.length != 6) return null;
        float[] v = new float[6];
        try { for (int i = 0; i < 6; i++) v[i] = Float.parseFloat(p[i].trim()); }
        catch (NumberFormatException e) { return null; }
        return v;
    }
    /** spatial|dim|ultra pick Samsung's presets for the current theme; "s,c,x0,x1,y0,y1" is explicit. */
    private void applyCurve(Object builder, String spec) {
        if (spec == null || spec.isEmpty() || spec.equals("none")) return;
        try {
            if (spec.indexOf(',') >= 0) {
                float[] f = explicitCurve(spec);
                if (curve == null || f == null) return;
                curve.invoke(builder, f[0], f[1], f[2], f[3], f[4], f[5]);
                return;
            }
            if (curvePreset == null) return;
            boolean dark = (host.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            String field = "COLOR_CURVE_TYPE_" + spec.toUpperCase(java.util.Locale.ROOT) + "_BACKGROUND_" + (dark ? "DARK" : "LIGHT");
            curvePreset.invoke(builder, infoClass.getField(field).getInt(null));
        } catch (ReflectiveOperationException | RuntimeException e) {
            Probe.log("SEM_BLUR_CURVE_FAILED", "spec=" + spec + " error=" + e.getClass().getSimpleName());
        }
    }
    private void applyPending() {
        posted = false;
        if (released || pending == null) return;
        try {
            applying = true;
            if (suspended) {
                // The card is drawn as a stacked sliver: no region (see setSuspended). No applying
                // host: the blur guard blocks a clear nested inside an apply on that host.
                set.invoke(host, (Object) null);
                lastInfo = pending;
                appliedHeld = null;
                if (Probe.trace) Probe.log("SEM_BLUR_APPLY", "viewId=" + Integer.toHexString(System.identityHashCode(host)) + " info=null " + regionState());
                return;
            }
            applyingHost = host;
            java.lang.reflect.Field f = infoField(infoClass);
            Object before = f != null ? f.get(host) : null;
            set.invoke(host, pending);
            lastInfo = pending;
            if (Probe.trace) Probe.log("SEM_BLUR_APPLY", "viewId=" + Integer.toHexString(System.identityHashCode(host)) + " info=set");
            // Each apply installs a fresh blur drawable at full alpha.
            fadeRegion(true);
            // The view holds our info or a fresh copy of it. If another hook swallowed the call, the
            // field keeps the old or foreign value; that is logged, and the next row event retries.
            Object after = f != null ? f.get(host) : pending;
            // Only an apply that took counts as intact later: a swallowed one is repaired by the next event.
            appliedHeld = after != pending && (after == null || after == before) ? null : after;
            if (after != pending && (after == null || after == before) && (++swallowed <= 10 || swallowed % 100 == 0)) {
                Probe.log("SEM_BLUR_SWALLOWED", "viewId=" + Integer.toHexString(System.identityHashCode(host))
                        + " held=" + (after == null ? "null" : "foreign") + " count=" + swallowed);
            }
        }
        catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SEM_BLUR_APPLY_FAILED", e); }
        finally { applying = false; applyingHost = null; }
    }
    /**
     * Applies a pending blur or suspension now instead of after the traversal. Only from pre-draw,
     * which runs before the frame's draw: a leaving card's region goes in the same frame as the
     * content crosses the cut instead of the next one. Updates built in onDraw stay posted.
     */
    public void flush() {
        if (!posted || released) return;
        host.removeCallbacks(apply);
        applyPending();
    }
    /** Whether the view carries no region of this bridge now (suspended or never applied). */
    public boolean regionOff() { return released || suspended || lastInfo == null; }
    /** The region's state for the exit trace: off, pending (a post not applied yet) or on. */
    public String regionState() {
        return (regionOff() ? "off" : "on") + (posted ? "+pending" : "") + (suspended ? " suspended=" + (stackSuspended ? "stack" : "") + (fadeSuspended ? "fade" : "") + (cutSuspended ? "cut" : "") : "");
    }
    private boolean suspended, stackSuspended, fadeSuspended;
    /**
     * A row drawn as the stacked sliver under a collapsed group (scaled horizontally, mostly clipped)
     * gets its region at a fractional, elliptical size: the corner tag does not survive, and the full
     * untagged region showed white behind the group over a white app. While suspended the view
     * carries no blur; the glass still draws the sliver. Resuming applies the last blur again.
     */
    public void setSuspended(boolean on) { stackSuspended = on; refreshSuspended(); }
    private void refreshSuspended() {
        boolean on = stackSuspended || fadeSuspended || cutSuspended;
        if (suspended == on) return;
        suspended = on;
        if (released || lastInfo == null) return;
        pending = lastInfo;
        if (!posted) { posted = true; host.post(apply); }
    }
    /** The tag profile the last build sent (-1: none), for the trace. */
    public int tagSent = -1;
    /** The veil ShadeTone measured for this card (0: none yet); see {@link #shadeVeil}. */
    private int toneVeil;
    private int lastRequestedTint;
    /** The colour last requested for the region (veil, or the tint at semalpha): what the body shows over the blur. */
    public int requestedTint() { return lastRequestedTint; }
    public void setToneVeil(int veil) throws ReflectiveOperationException {
        if (toneVeil == veil) return;
        toneVeil = veil;
        if (built && !released) update(lastPx, lastTint, lastRadii);
    }
    public boolean scaled() { return scaled; }
    /**
     * The veil a shade (non-lens) card carries instead of its tint, or 0: always with
     * debug.oulg.shadetone=2, otherwise while it is untagged because it is scaled. Black under light
     * text, white under dark text, at debug.oulg.shadescaleveil alpha; it stands in for the tone map.
     */
    static int shadeVeil(boolean lens, boolean keyguard, boolean scaled, int toneVeil) {
        Tuning t = Tuning.get();
        if (lens) return 0;
        // Measured once when the shade opened (shadetone=3); no veil needed keeps the normal tint.
        if (t.shadeAdaptive) return (toneVeil >>> 24) > 0 ? toneVeil : 0;
        if (t.shadeScaleVeil <= 0) return 0;
        boolean on = t.shadeVeil || (scaled && toneProfile(keyguard) == 2);
        return on ? (shadeStrength() < 0.65f ? 0x000000 : 0xffffff) | (t.shadeScaleVeil << 24) : 0;
    }
    /** The card has faded below debug.oulg.shadefadecut: no region (the Samsung region ignores alpha). */
    private boolean cutSuspended;
    public void setFadeCut(boolean on) {
        if (cutSuspended == on) return;
        cutSuspended = on;
        refreshSuspended();
    }
    /** Whether an ancestor scales the card on screen (see {@link #setScaled}). */
    private boolean scaled;
    /**
     * A shade card scaled by an ancestor (the stack shrinks while the shade collapses) reaches the
     * compositor with a fractional size and radius: the shade tag matched on some frames and not on
     * others, so the legibility tone map switched on and off frame by frame (the card flashed light
     * and dark on a slow pull up). While scaled, a non-lens card carries no tag; one rebuild at each
     * edge. A shade card's veil then stands in for the tone map (debug.oulg.shadescaleveil), so it
     * does not jump to the plain blur, white over a white app. Lens cards are left as they are.
     */
    public void setScaled(boolean on) throws ReflectiveOperationException {
        if (scaled == on) return;
        scaled = on;
        if (lens || (tagProfile(false, keyguard) < 0 && !shadeRefractSurface(lens, keyguard))) return;
        Probe.log("SEM_BLUR_SCALED", "on=" + on + " view=" + Integer.toHexString(System.identityHashCode(host)));
        if (built && !released) update(lastPx, lastTint, lastRadii);
    }
    private float regionFade = 1f;
    /** Whether the view's blur region can be faded through its BackgroundBlurDrawable; null until known. */
    private Boolean drawableFade;
    /**
     * Ancestor view alpha fades what the view draws, the glass included, but not the compositor's
     * blur region: on a pull up that closes the shade the cards faded and their blur stayed (a
     * ghost). In window mode semSetBlurInfo installs a BackgroundBlurDrawable as the view's
     * background; its alpha is the region's alpha, so it takes the accumulated ancestor alpha. If
     * the firmware does not expose one, the region is dropped below half alpha instead. Returns
     * whether the view must be redrawn.
     */
    public boolean setRegionFade(float f) {
        f = Math.max(0f, Math.min(1f, f));
        if (Math.abs(f - regionFade) < 0.004f) return false;
        regionFade = f;
        if (Boolean.FALSE.equals(drawableFade)) {
            fadeSuspended = f < 0.5f;
            refreshSuspended();
            return false;
        }
        return fadeRegion(false);
    }
    /**
     * Applies the region fade to the view's blur drawable; true if one took it. Right after an
     * apply (applied) the drawable found decides how this bridge fades from then on.
     */
    private boolean fadeRegion(boolean applied) {
        android.graphics.drawable.Drawable d = host.getBackground();
        boolean blur = d != null && d.getClass().getName().contains("BlurDrawable");
        if (applied && drawableFade == null) {
            drawableFade = blur;
            Probe.log("SEM_BLUR_FADE", "drawable=" + (d == null ? "null" : d.getClass().getName()) + " fade=" + (blur ? "alpha" : "suspend"));
            // A fade already under way when the fallback is chosen applies at once.
            if (!blur) { fadeSuspended = regionFade < 0.5f; refreshSuspended(); }
        }
        if (!blur) return false;
        d.setAlpha(Math.round(255 * regionFade));
        return true;
    }
    /**
     * Applies the last blur again. Called on events that can drop it (shade opened or closed, row
     * state change, a framework blur method touching the view), never on a timer or per frame.
     */
    @Override public void reassert() {
        Perf.count(Perf.REASSERT_ASKED);
        if (released || lastInfo == null || posted) { Perf.count(Perf.REASSERT_SKIPPED); return; }
        pending = lastInfo; posted = true; host.post(apply);
        Perf.count(Perf.REASSERT_APPLIED);
    }
    /**
     * Row lifecycle events (setHeadsUp, setPinned, BACKGROUND_UPDATE, attach...) asked for the blur
     * again on every call, and each apply installs a new blur drawable on the view: SystemUI fires
     * several per card per transition. Now the blur is applied again only when the view no longer
     * holds what the last apply left on it (a foreign or nested call replaced it, or its blur
     * drawable is gone); without the info field the check cannot be made and it applies as before.
     */
    @Override public void reassertIfLost() {
        if (!released && lastInfo != null && !posted && intact()) { Perf.count(Perf.REASSERT_ASKED); Perf.count(Perf.REASSERT_SKIPPED); return; }
        reassert();
    }
    /** What the view held right after this bridge's last apply (null after a suspension). */
    private Object appliedHeld;
    /** Whether the view still carries this bridge's last apply. */
    private boolean intact() {
        java.lang.reflect.Field f = infoField(infoClass);
        if (f == null) return false;
        Object now;
        try { now = f.get(host); } catch (IllegalAccessException | RuntimeException e) { return false; }
        if (suspended) return now == null;
        if (now == null || now != appliedHeld) return false;
        // A blur drawable replaced on the view drops the region while the info field still holds it.
        if (Boolean.TRUE.equals(drawableFade)) {
            android.graphics.drawable.Drawable d = host.getBackground();
            return d != null && d.getClass().getName().contains("BlurDrawable");
        }
        return true;
    }
    @Override public void draw(Canvas canvas, Rect bounds) { }
    @Override public void setAlpha(int alpha) { }
    private boolean clearOnRelease;
    /** The next release clears the blur instead of restoring SystemUI's (the card is being hidden). */
    public void clearOnRelease() { clearOnRelease = true; }
    @Override public void release() {
        released = true; pending = null;
        host.removeCallbacks(apply);
        host.removeOnLayoutChangeListener(resize);
        Object restore = clearOnRelease ? null : NATIVE.get(host);
        try { applying = true; set.invoke(host, restore); }
        catch (ReflectiveOperationException | RuntimeException e) { Probe.error("SEM_BLUR_CLEAR_FAILED", e); }
        finally { applying = false; }
        if (restore != null) Probe.log("SEM_BLUR_NATIVE_RESTORED", "viewId=" + Integer.toHexString(System.identityHashCode(host)));
    }
}
