package io.github.igorcv88.oneuiliquidglass.glass;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import java.lang.reflect.Method;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;
import io.github.igorcv88.oneuiliquidglass.hooks.Reflect;

/** Compositor blur is not a texture and cannot be passed to an AGSL sampler. */
public final class BackgroundBlurBridge implements Backdrop {
    public final Drawable drawable;
    private final Method radius;
    private final Method color;
    private final Method corners;
    /** Samsung's color curve on the drawable, if this firmware's class has one (s, c, x0, x1, y0, y1). */
    private final Method curve;
    /**
     * Lens mode (debug.oulg.kgblurpath=1): the radius and the corner tag follow the compositor lens
     * like SemBlurBridge does, so the blur region is drawn with the glass's own bounds in the same
     * pass as the glass.
     */
    private final boolean lensMode;
    private boolean lens = true;
    /** The last unlocked-shade refraction decision; SHADE_REFRACT_ROUTE is logged when it changes. */
    private String shadeRefract = "off", loggedShadeRefract;
    /** Whether the card is a row of the expanded shade of an unlocked device (the refraction's only surface). */
    private boolean unlockedShade;
    /** Whether the last build admitted the refraction, the level its tag carried (-1: none) and the panel state it saw. */
    private boolean refractShown;
    private int shadeLevelSent = -1, panelGeneration = -1, refractPx = -1;
    /** Whether a pre-draw has reported the ancestor scale yet (a row's first build precedes it). */
    private boolean scaleKnown;
    /** A card the shade refraction could take: rebuilt on scale, size and panel changes. */
    private boolean shadeCandidate() {
        return lensMode && unlockedShade && !lens && !keyguard && !pill && !nowBar && Tuning.get().shadeRefract;
    }
    /**
     * The shade panel's blur settled, unsettled or changed its dim, or the diagnostic level changed: a
     * candidate card rebuilds so its admission and level follow. Returns whether it did (the caller
     * redraws the view).
     */
    public boolean refreshShadePanel() throws ReflectiveOperationException {
        if (!built || wakeParked || !shadeCandidate()) return false;
        Tuning t = Tuning.get();
        if (panelGeneration == ShadePanelState.SHADE.generation() && (!refractShown
                || (shadeLevelSent == SemBlurBridge.shadeLevel(t, ShadePanelState.SHADE.dimmed())
                    && refractPx == SemBlurBridge.shadeRegionRadius(t, ShadePanelState.SHADE.regionRadius())))) return false;
        update(lastPx, lastTint, lastRadii);
        return true;
    }
    /** The refraction decision, level and cap of the last build, for the frame trace. */
    public String shadeRefractState() {
        return "reason=" + shadeRefract + " level=" + shadeLevelSent + " capped=" + tagCapped + " scaleKnown=" + scaleKnown
                + " departHeld=" + departHeld;
    }
    /** R4: the last build kept an admitted card's refraction through the panel's departure. */
    private boolean departHeld;
    /** R5g: the radius a held card was admitted with (its settled panel's), the ceiling while it departs. */
    private int heldPx = -1;
    public boolean departHeld() { return departHeld; }
    /**
     * R4: whether this region's alpha follows the card continuously (CardExit.regionFade) instead of
     * the unlocked shade's cut: only a refracting card (its region has the panel's radius on the native
     * path, never under RenderEngine's 10 px crossfade) with debug.oulg.shaderegionfade on.
     */
    public boolean continuousFade() { return refractShown && Tuning.get().shadeRegionFade; }
    /**
     * R5g: while the refraction is held through the panel's departure, the region's blur radius follows
     * the radius applied to the panel this frame (never above the one it was admitted with), so card and
     * panel keep sampling the same blurred image. Up to R5f the card kept its settled radius: 63 frames
     * of the R5f EXIT trace drew a visible card (shown >= .02) at 45 px over a panel below 90 % of it,
     * 18 of them below half (45 against 24). Nothing else of the build changes (tag, level, corners).
     * Returns whether the radius changed (the caller redraws).
     */
    public boolean followDeparture(int panelPx) throws ReflectiveOperationException {
        if (!departHeld || wakeParked || heldPx <= 0 || panelPx <= 0) return false;
        int px = ShadeExitDim.departureRadius(heldPx, panelPx);
        if (px == shownPx) return false;
        applyRadius(px, true);
        lastRequestedPx = px;
        return true;
    }
    /** R4: the share of the panel's blur left while the refraction is held through its departure, else 1. */
    public float regionDeparture() { return departHeld ? ShadePanelState.SHADE.departure() : 1f; }
    public void setUnlockedShade(boolean on) throws ReflectiveOperationException {
        if (unlockedShade == on) return;
        unlockedShade = on;
        if (built && Tuning.get().shadeRefract) update(lastPx, lastTint, lastRadii);
    }
    /** Why this region does or does not carry the unlocked-shade refraction ("on" when it does). */
    public String shadeRefractReason() { return shadeRefract; }
    /** Whether the last build tagged this region for the unlocked-shade refraction. */
    public boolean shadeRefracting() { return "on".equals(shadeRefract); }
    /** The shade is pulled or open over the lock screen: the region makes up for the panel's blur (LockedPullBlur). */
    private boolean lockedPull;
    private int panelFullPx;
    /** The region radius the pull asks for under the panel's blur of now; 0 outside a pull. */
    private int lockedPullPx() {
        Tuning t = Tuning.get();
        if (!lockedPull || !lensMode || lens || keyguard || pill || nowBar || t.live) return 0;
        double lock = LockedPullBlur.lockSigma(lensPx(t.kgBlurRadius, t.semRadiusLens, false), t.kgDisc);
        return LockedPullBlur.regionPx(lock, ShadePanelState.SHADE.appliedRadius(), panelFullPx);
    }
    /**
     * Taken by the next setOptics, in the one rebuild that also swaps the lock screen's lens: a
     * rebuild of its own passed through radius 0 on the way back. fullPx: the radius the panel opens to.
     */
    public void setLockedPull(boolean on, int fullPx) {
        pullChanged |= lockedPull != on;
        lockedPull = on; panelFullPx = fullPx;
    }
    private boolean pullChanged;
    /** The card keeps the lock screen's lens through the pull and the open shade (LockedShadeTone.holdsLock). */
    private boolean lockHeld;
    public void setLockHeld(boolean on) { lockHeld = on; }
    public boolean lockHeld() { return lockHeld; }
    /** The panel's blur moved during a pull: the region follows in the same frame. Returns whether it changed. */
    public boolean followLockedPull(int fullPx) throws ReflectiveOperationException {
        panelFullPx = fullPx;
        if (!built || wakeParked || !lockedPull) return false;
        int before = shownPx;
        if (lockedPullPx() == pullPx) return false;
        update(lastPx, lastTint, lastRadii);
        return shownPx != before;
    }
    /** Whether this card is a shade card over the lock screen, lit like the lock screen's (LockedPullBody). */
    public boolean lockedBody() {
        return lockedPull && lensMode && !lens && !keyguard && !pill && !nowBar && !Tuning.get().live;
    }
    /** The region colour a lock-screen card carries: the native tint at semalpha, never the shade's measured veil. */
    int lockTint() {
        int alpha = Tuning.get().semAlpha;
        return alpha >= 0 ? (lastTint & 0x00ffffff) | (alpha << 24) : lastTint;
    }
    /** What the last build took from {@link #lockedPullPx()}. */
    private int pullPx;
    private int lastPx, lastTint;
    private final float[] lastRadii = new float[8];
    private float regionalGain = 1f;
    private boolean built;
    private boolean wakeParked;

    /** Only the two explicit field commands may change a Shade radius. */
    public boolean setRegionalGain(float gain) throws ReflectiveOperationException {
        float clamped = Tuning.get().sfShadeField && RegionalTone.field(gain) ? gain : 1f;
        if (clamped == regionalGain) {
            regionalGain = clamped;
            return false;
        }
        regionalGain = clamped;
        if (built && shadeRefracting()) {
            update(lastPx, lastTint, lastRadii);
            return true;
        }
        return false;
    }

    public int encodedSlot() {
        Tuning t = Tuning.get();
        if (!built || !shadeRefracting()) return -1;
        if (RegionalTone.field(regionalGain)) return !t.sfShadeField ? -1 : regionalGain == RegionalTone.FIELD_DIM ? 1 : 0;
        return -1;
    }

    public float regionalGain() { return regionalGain; }

    public String encodedName() {
        int k = encodedSlot();
        if (k < 0) return "-";
        return k == 0 ? "fieldLift" : "fieldDim";
    }

    private BackgroundBlurBridge(Drawable d, boolean lensMode) throws ReflectiveOperationException {
        drawable = d;
        this.lensMode = lensMode;
        radius = d.getClass().getMethod("setBlurRadius", int.class);
        color = d.getClass().getMethod("setColor", int.class);
        corners = d.getClass().getMethod("setCornerRadius", float.class, float.class, float.class, float.class);
        Method c;
        try { c = d.getClass().getMethod("setColorCurve", float.class, float.class, float.class, float.class, float.class, float.class); }
        catch (NoSuchMethodException e) { c = null; }
        curve = c;
        describe(d.getClass());
    }
    private static boolean described;
    /**
     * Once per process: the drawable's class and setters. The Samsung path can carry a color curve
     * (SemBlurBridge); this logs whether the firmware's drawable can too, so the two paths are
     * compared on what they actually send to the compositor.
     */
    private static void describe(Class<?> c) {
        if (described) return;
        described = true;
        StringBuilder sb = new StringBuilder();
        for (Method m : c.getMethods()) {
            if (!m.getName().startsWith("set") || m.getDeclaringClass() == Drawable.class || m.getDeclaringClass() == Object.class) continue;
            sb.append(' ').append(m.getName()).append('(');
            Class<?>[] types = m.getParameterTypes();
            for (int i = 0; i < types.length; i++) sb.append(i == 0 ? "" : ",").append(types[i].getSimpleName());
            sb.append(')');
        }
        Probe.log("BLUR_DRAWABLE_API", "class=" + c.getName() + " setters=" + sb.toString().trim());
    }
    public static BackgroundBlurBridge create(View host) throws ReflectiveOperationException { return create(host, false); }
    public static BackgroundBlurBridge create(View host, boolean lensMode) throws ReflectiveOperationException {
        Object root = Reflect.call(host, "getViewRootImpl");
        if (root == null) throw new IllegalStateException("No attached ViewRootImpl");
        Object d = Reflect.call(root, "createBackgroundBlurDrawable");
        if (!(d instanceof Drawable)) throw new IllegalStateException("No background blur drawable");
        return new BackgroundBlurBridge((Drawable) d, lensMode);
    }
    /** A bridge over an existing blur drawable (one ViewRootImpl made, or a test double). */
    public static BackgroundBlurBridge of(Drawable d) throws ReflectiveOperationException { return new BackgroundBlurBridge(d, false); }
    @Override public String name() { return "compositor"; }
    public boolean lens() { return lens; }
    /**
     * Lockscreen card (lens mode is used there, in the unlocked shade, and on every surface in
     * LSPosed-only mode); a heads-up on top keeps the heads-up profile.
     */
    private boolean keyguard = true;
    /**
     * The lockscreen's overflow pill: a plain blur of debug.oulg.pillblur px, never tagged (no lens,
     * no compositor material) and no shade veil; the region colour stays the glass tone.
     */
    private boolean pill;
    public void setPill(boolean on) throws ReflectiveOperationException {
        if (pill == on) return;
        pill = on;
        if (built) update(lastPx, lastTint, lastRadii);
    }
    /** Surface and lens together; a change rebuilds the drawable's state once. */
    public void setOptics(boolean keyguard, boolean lens) throws ReflectiveOperationException {
        if (this.keyguard == keyguard && this.lens == lens && !pullChanged) return;
        pullChanged = false;
        if (this.lens != lens) Probe.log("BLUR_DRAWABLE_LENS", "on=" + lens);
        this.keyguard = keyguard; this.lens = lens;
        if (built) update(lastPx, lastTint, lastRadii);
    }
    /**
     * The heads-up comparison route (debug.oulg.hublurpath): the region takes semradiuslens, the
     * radius the Samsung path gives a lens card, not the lockscreen's kgblurradius.
     */
    private boolean headsUpLensRoute;
    public boolean isHeadsUpLensRoute() { return headsUpLensRoute; }
    public void useLensRadius() throws ReflectiveOperationException {
        if (headsUpLensRoute) return;
        headsUpLensRoute = true;
        if (built) update(lastPx, lastTint, lastRadii);
    }
    /** Region radius of a lens card: kgblurradius when set, unless the heads-up route asks for semradiuslens. */
    public static int lensPx(int kgBlurRadius, int semRadiusLens, boolean headsUpRoute) {
        return !headsUpRoute && kgBlurRadius >= 0 ? kgBlurRadius : semRadiusLens;
    }
    private boolean nowBar, nowBarProfileEncoded;
    private int nowBarWidth, nowBarHeight;

    public void useNowBarProfileTag() { nowBar = true; }

    /** Profile identity depends on layout, independent of the RenderThread transform. */
    public boolean setNowBarProfileBounds(int width, int height) {
        if (!nowBar || (width == nowBarWidth && height == nowBarHeight)) return false;
        nowBarWidth = width;
        nowBarHeight = height;
        return true;
    }

    static float nowBarProfileRadius(int width, int height, float radius, float strength) {
        if (height <= 0) return 0f;
        float aspect = width / (float) height;
        float half = height * .5f;
        if (aspect <= 2.7f || aspect >= 5f || half < 42f || half > 170f
                || radius < .98f * half || radius > half) return 0f;
        float key = 1.7f * aspect;
        float k = Math.max(0f, Math.min(1f, (strength - .1f) / 1.1f));
        return half * (.978f + .004f * (key - (float) Math.floor(key)) + .006f * k);
    }

    // Optics 17+: RenderThread can change the rectangle without scaling the corner
    // radius. Use the reserved absolute phase [.22, .28] accepted by OULG_NOWBAR_FIXED_MATCH
    // so expand/collapse animations never drop out to the integer-pixel profile-1 carrier and flash.
    // Optics 31+: OULG_NOWBAR_FIXED_MATCH covers the full Now Bar lifecycle (compact capsule,
    // mid-collapse, and expanded card: half in [41, 650], aspect in (1.25, 5.5), r in [40, half)).
    /** Same admission as the drawable submission, after Skia's short-side clamp. */
    public static boolean supportsMediaTransition(int width, int height, float radius) {
        return Tuning.get().sfOptics >= 31 && nowBarFixedProfileRadius(width, height,
                Math.min(radius, Math.min(width, height) * .5f), SemBlurBridge.strength(1)) > 0f;
    }

    static float nowBarFixedProfileRadius(int width, int height, float radius, float strength) {
        return nowBarFixedProfileRadius(width, height, radius, strength, true);
    }

    static float nowBarFixedProfileRadius(int width, int height, float radius, float strength, boolean fullRange) {
        if (height <= 0 || width <= 0) return 0f;
        float aspect = width / (float) height;
        float half = height * .5f;
        float minAspect = fullRange ? 1.25f : 2.7f;
        float maxAspect = fullRange ? 5.5f : 5f;
        float maxHalf = fullRange ? 650f : 185f;
        float minRadius = fullRange ? 40f : .90f * half;
        if (aspect <= minAspect || aspect >= maxAspect || half < 41f || half > maxHalf
                || radius < minRadius || radius > half) return 0f;
        float strengthFraction = Math.max(0f, Math.min(1f, (strength - .1f) / 1.1f));
        boolean capsule = radius >= .90f * half;
        float minBase = capsule ? Math.max(40f, (float) Math.ceil(.905f * half)) : 40f;
        float maxBase = (float) Math.floor(half - (capsule ? 2.5f : 1.5f));
        if (maxBase < minBase) maxBase = (float) Math.floor(half - 1.5f);
        if (maxBase < minBase) return 0f;
        float desired = (float) Math.floor(radius - .5f);
        float base = Math.max(minBase, Math.min(maxBase, desired));
        float encoded = base + .22f + .06f * strengthFraction;
        if (capsule && encoded < .90f * half) return 0f;
        return encoded > 39.5f && encoded < half ? encoded : 0f;
    }

    @Override public void update(int px, int tint, float[] radii) throws ReflectiveOperationException {
        lastPx = px; lastTint = tint; System.arraycopy(radii, 0, lastRadii, 0, 8); built = true;
        if (wakeParked) return; // setters may run while the display is off; never reactivate the region
        float tl = radii[0], tr = radii[2], bl = radii[6], br = radii[4];
        boolean refractSwitch = false, pullStep = false;
        if (lensMode) {
            Tuning t = Tuning.get();
            int lensPx = lensPx(t.kgBlurRadius, t.semRadiusLens, headsUpLensRoute);
            // LSPosed-only: no lens to leave backdrop detail for, so one full blur everywhere.
            px = t.live ? t.livePx(lens, keyguard, DeviceProfile.fromSystem()) : lens && lensPx >= 0 ? lensPx : t.semRadius >= 0 ? t.semRadius : GlassSpec.SAMSUNG_RADIUS;
            // Unlocked-shade refraction (debug.oulg.shaderefract): a region the compositor can refract,
            // tagged profile 2; anything else keeps the untagged region as before. Stage A2: a fade no
            // longer untags (the shade's region is whole or gone, shadefadecut), a scale rides the tag on
            // a radius that fits the scaled rectangle, a card whose scale is not known yet waits
            // ("pending"), and the panel's blur must be settled ("panel", ShadePanelState).
            float shadeCap = tagCap(boundsShort, ancestorScale);
            boolean shadePending = shadeCandidate() && (!scaleKnown || (ancestorScale < 0.9995f && boundsShort <= 0));
            panelGeneration = ShadePanelState.SHADE.generation();
            // R4: an admitted card keeps its region, radius and level while the panel's blur departs from
            // its settle (the shade closing, a reversal); its alpha takes the share of the panel's blur
            // left (regionDeparture, pre-draw). The A2 admission still waits for a settle on the way in.
            boolean settledPanel = ShadePanelState.SHADE.settled();
            boolean hold = !settledPanel && refractShown && refractPx > 0 && t.shadeRegionFade
                    && ShadePanelState.SHADE.departing();
            shadeRefract = pill || nowBar ? "pill" : SemBlurBridge.shadeRefractReason(t, lens, keyguard, unlockedShade,
                    shadePending, settledPanel || hold, false, shadeCap, radii);
            boolean refract = shadeRefract.equals("on");
            departHeld = refract && hold;
            if (refract && departHeld) {
                // R5g: the held region follows the panel's applied radius (followDeparture), from the
                // radius it was admitted with; a rebuild in the middle of the departure keeps that.
                if (heldPx <= 0) heldPx = refractPx;
                px = ShadeExitDim.departureRadius(heldPx, ShadePanelState.SHADE.appliedRadius());
            } else if (refract) {
                px = SemBlurBridge.shadeRegionRadius(t, ShadePanelState.SHADE.regionRadius());
                heldPx = px;
            } else heldPx = -1;
            refractPx = refract ? px : -1;
            // The card leaves or takes the refraction in one step: the region radius goes straight between
            // semradius and shaderefractradius. A 200 ms ramp from 0 passed through 1-9 px, where
            // RenderEngine crossfades in the sharp backdrop (the flash of A1).
            refractSwitch = refract != refractShown;
            refractShown = refract;
            // The same veil as the Samsung path (semalpha over the Samsung tone).
            if (t.semAlpha >= 0) tint = (tint & 0x00ffffff) | (t.semAlpha << 24);
            if (pill) px = t.pillBlur;
            int pull = lockedPullPx();
            if (pull > 0) px = Math.max(px, pull);
            // Stepped, never eased: the panel's own blur is the ramp, and an ease would cross 1-9 px.
            pullStep = pull > 0 || pullPx > 0;
            pullPx = pull;
            int profile = refract ? 2 : pill || (scaled && !lens) ? -1 : SemBlurBridge.tagProfile(lens, keyguard);
            tagSent = profile;
            shadeLevelSent = !refract ? -1 : departHeld && shadeLevelSent >= 0 ? shadeLevelSent
                    : SemBlurBridge.shadeLevel(t, ShadePanelState.SHADE.dimmed());
            // Live draws the measured pop-up veil. The SF lens route keeps Samsung's native tint.
            int veil = pill ? 0 : lens ? (!keyguard && t.live && t.popupTone && (popupVeil >>> 24) > 0 ? popupVeil : 0)
                    : SemBlurBridge.shadeVeil(lens, keyguard, scaled, toneVeil);
            if (veil != 0) tint = veil;
            // A lens card under an ancestor scale (the lock screen's wake zoom 0.95 -> 1) reaches the
            // compositor as the transformed, whole-pixel rectangle with the radius as set: once half
            // its short side fell under the tagged radius, Skia clamped it and the profile was lost,
            // so for ~110 ms the card drew its edge and text over a plain blur (round 8, wake video).
            // The tag is taken from a radius that fits the scaled rectangle, as the view draws it.
            tagCapped = false;
            // Lock screen profile 1, and the refracting shade card (stage A2): the approved pop-ups
            // (profile 0) and the Now Bar's own encoding are left as they were.
            if (((profile == 1 && keyguard) || refract) && !pill && !nowBar) {
                float cap = shadeCap;
                if (cap < Math.max(Math.max(tl, tr), Math.max(bl, br))) {
                    tl = Math.min(tl, cap); tr = Math.min(tr, cap); bl = Math.min(bl, cap); br = Math.min(br, cap);
                    tagCapped = true;
                }
            }
            tl = SemBlurBridge.cornerTag(tl, profile); tr = SemBlurBridge.cornerTag(tr, profile);
            bl = SemBlurBridge.cornerTag(bl, profile); br = SemBlurBridge.cornerTag(br, profile);
            if (refract && t.sfShadeField && !pill && !nowBar && RegionalTone.field(regionalGain)) {
                tr = RegionalTone.encodeField(tl, regionalGain, true);
            }
            if (useScaleStableProfile1(t, profile, refract, pill, nowBar, radii, boundsWidth, boundsShort)
                    && tl > 42f && tl < 127.5f) {
                float ratio = profile1ScaleRatio(SemBlurBridge.strength(1));
                tr = tl * ratio;
                br = tr;
                bl = tl;
                scaleStableTag = true;
            } else {
                scaleStableTag = false;
            }
            boolean profileEncoded = false;
            if (nowBar && profile == 1 && t.sfOptics >= 15
                    && radii[0] == radii[2] && radii[0] == radii[4] && radii[0] == radii[6]) {
                float strength = SemBlurBridge.strength(1);
                float encoded = t.sfOptics >= 17
                        ? nowBarFixedProfileRadius(nowBarWidth, nowBarHeight, radii[0], strength, t.sfOptics >= 31)
                        : nowBarProfileRadius(nowBarWidth, nowBarHeight, radii[0], strength);
                if (encoded > 0f) {
                    tl = tr = bl = br = encoded;
                    profileEncoded = true;
                }
            }
            if (profileEncoded != nowBarProfileEncoded) {
                nowBarProfileEncoded = profileEncoded;
                if (Probe.trace) Probe.log("NOWBAR_PROFILE_ENCODING", "stable=" + profileEncoded
                        + " region=" + Integer.toHexString(System.identityHashCode(drawable))
                        + " radius=" + tl);
            }
            // A whole-pixel radius cannot fall in a tag band by accident.
            if (pill) { tl = (float) Math.floor(tl); tr = (float) Math.floor(tr); bl = (float) Math.floor(bl); br = (float) Math.floor(br); }
            // R5g: in matched mode the card's radius is the panel's by rule; its settled steps (45-50 px, every
            // opening and close) are not route changes and logged 11 lines each, also with the trace off.
            String radiiNow = refract ? SemBlurBridge.radiiState(t, px, ShadePanelState.SHADE.regionRadius()) : "none";
            String pxKey = !refract ? "-1" : departHeld ? "held" + heldPx : radiiNow.startsWith("matched") ? radiiNow : String.valueOf(px);
            String routeKey = shadeRefract + "/" + shadeLevelSent + "/" + tagCapped + "/" + pxKey + "/" + departHeld;
            if (!routeKey.equals(loggedShadeRefract) && (!shadeRefract.equals("off") || loggedShadeRefract != null)) {
                loggedShadeRefract = routeKey;
                Probe.log("SHADE_REFRACT_ROUTE", "path=drawable region=" + Integer.toHexString(System.identityHashCode(drawable))
                        + " requested=" + t.shadeRefract + " compiled=" + t.sfShadeRefract + " optics=" + t.sfOptics
                        + " admitted=" + refract + " reason=" + shadeRefract + " profile=" + profile
                        + " level=" + shadeLevelSent + " diag=" + t.shadeRefractDiag + " filter=" + t.sfShadeFilter
                        + " regionPx=" + px + " radii=" + (refract ? SemBlurBridge.radiiState(t, px, ShadePanelState.SHADE.regionRadius()) : "none")
                        + " shownPx=" + shownPx + " rampSkipped=" + (refractSwitch && shownPx != px)
                        + " radius=" + radii[0] + " tag=" + tl
                        + " cap=" + (Float.isInfinite(shadeCap) ? "none" : String.format(java.util.Locale.ROOT, "%.1f", shadeCap))
                        + " capped=" + tagCapped + " scale=" + String.format(java.util.Locale.ROOT, "%.4f", ancestorScale)
                        + " scaleKnown=" + scaleKnown + " short=" + boundsShort
                        + " " + ShadePanelState.SHADE.describe() + " srdim=" + t.sfShadeDim + " paneldim=" + t.panelDim
                        + " departHeld=" + departHeld + " regionFade=" + t.shadeRegionFade);
                if (refract && "matched-structure".equals(SemBlurBridge.radiiState(t, px, ShadePanelState.SHADE.regionRadius())))
                    Probe.log("SHADE_RADII_MATCHED", "panelPx=" + ShadePanelState.SHADE.regionRadius() + " cardPx=" + px
                            + " savedManual=" + t.shadeRefractRadius + " source=" + Tuning.source("shaderefractradius")
                            + " (structure operator compiled: the cards take the panel's radius; the saved value is kept)");
                if (refract && "card".equals(SemBlurBridge.radiiState(t, px, ShadePanelState.SHADE.regionRadius()))) {
                    int panel = ShadePanelState.SHADE.regionRadius();
                    Probe.log("SHADE_RADII_CARD", "panelPx=" + panel + " cardPx=" + px + " shadecardradius=" + t.shadeCardRadius
                            + " source=" + Tuning.source("shadecardradius") + " sigmaRatio=" + String.format(java.util.Locale.ROOT, "%.3f",
                            SemBlurBridge.cascadeSigmaRatio(panel, px)) + " (card radius chosen; the card blurs the panel's image again)");
                }
                if (refract && "manual".equals(SemBlurBridge.radiiState(t, px, ShadePanelState.SHADE.regionRadius())))
                    Probe.log("SHADE_RADII_MISMATCH", "panelPx=" + ShadePanelState.SHADE.regionRadius() + " cardPx=" + px
                            + " shaderefractradius=" + t.shadeRefractRadius + " source=" + Tuning.source("shaderefractradius")
                            + " panelblurcap=" + t.panelBlurCap
                            + " (the card samples another blurred image than the panel; automatic follows the panel)");
                if (refract && shadeLevelSent == SemBlurBridge.SHADE_LEVEL_DIM && Math.abs(t.sfShadeDim - ShadePanelState.SHADE.dimAlpha()) > 0.005f)
                    Probe.log("SHADE_REFRACT_DIM_MISMATCH", "srdim=" + t.sfShadeDim + " panelDim=" + ShadePanelState.SHADE.dimAlpha()
                            + " (the card's body gain 1 - srdim differs from the panel's dim)");
            }
        }
        drawable.setVisible(true, false);
        lastRequestedPx = px;
        // A refracting card also steps (never eases) between region radii: on the native path it follows
        // the panel's own radius, and a 200 ms ease would hold it off the panel's blurred image.
        applyRadius(px, lensMode && (refractSwitch || refractShown || pullStep));
        // R5g: a setter whose value did not change is not called again. A shade card is rebuilt on every
        // half-pixel step of its scale (R5f) and every settled step of the panel's radius, 11 cards at a
        // time; each call crossed reflection into the drawable and its RenderNode for the same value.
        // The drawable keeps what it was given; parkForWake forgets it so a resume sends everything.
        if (!shapeSent || lastRequestedTint != tint) color.invoke(drawable, tint);
        lastRequestedTint = tint;
        // API order: top-left, top-right, bottom-left, bottom-right.
        if (!shapeSent || geometrySent[0] != tl || geometrySent[1] != tr || geometrySent[2] != bl || geometrySent[3] != br)
            corners.invoke(drawable, tl, tr, bl, br);
        geometrySent[0] = tl; geometrySent[1] = tr; geometrySent[2] = bl; geometrySent[3] = br;
        shapeSent = true;
        if (lensMode && curve != null && (lens || keyguard || curveSent)) applyCurve();
        else if (neutral && !curveApplied) curveApplied = sendNeutralCurve();
    }
    /** Redraws the host; the drawable has no callback of its own (it is drawn by the glass). */
    private Runnable invalidator;
    public void setInvalidator(Runnable r) { invalidator = r; }
    /** The radius the region has now (-1 before the first build) and the ramp moving it. */
    private int shownPx = -1;
    /** R5g: whether the drawable holds the colour and corners last sent (false until the first build and after a park). */
    private boolean shapeSent;
    private android.animation.ValueAnimator radiusRamp;
    private int rampTarget = -1;
    private static final long RADIUS_RAMP_MS = 200;
    /**
     * A built card whose radius changes (a pop-up turning into a shade card, a tuning change) moves
     * to the new radius over RADIUS_RAMP_MS instead of in one frame, which read as a jump in blur.
     */
    private void applyRadius(int px, boolean immediate) throws ReflectiveOperationException {
        // Corner and tint updates arrive every frame of a transition: a ramp already heading for this
        // radius keeps running, or the restarts would hold the radius at its start.
        if (!immediate && radiusRamp != null && radiusRamp.isRunning() && rampTarget == px) return;
        if (radiusRamp != null) { radiusRamp.cancel(); radiusRamp = null; }
        if (immediate || shownPx < 0 || shownPx == px || invalidator == null
                || android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            if (shownPx != px) radius.invoke(drawable, px);
            shownPx = px; return;
        }
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(shownPx, px);
        a.setDuration(RADIUS_RAMP_MS);
        a.addUpdateListener(an -> {
            int v = (Integer) an.getAnimatedValue();
            if (v == shownPx) return;
            try { radius.invoke(drawable, v); shownPx = v; }
            catch (ReflectiveOperationException | RuntimeException e) { an.cancel(); return; }
            invalidator.run();
        });
        radiusRamp = a;
        rampTarget = px;
        a.start();
    }
    /** The radius last requested from the compositor, for the LIVE_STATE snapshot. */
    public int requestedPx() { return lastRequestedPx; }
    private int lastRequestedPx = -1;
    /** The region colour last requested, for the same snapshot. */
    public int requestedTint() { return lastRequestedTint; }
    private int lastRequestedTint;
    /**
     * Live surfaces (hooks/ongoing): always send Samsung's neutral colour curve, as the approved
     * lens cards do. A region sent without one takes whatever curve the compositor last had (the
     * panel's dark one after a pull-down), which reads as a grey, dim pane instead of glass.
     */
    private boolean neutral;
    /** True only once a curve setter of this firmware actually ran (never for a missing API). */
    private boolean curveApplied;
    public void setNeutralCurve(boolean on) { neutral = on; if (!on) curveApplied = false; }
    /** Requested, not proof: see {@link #curveApplied()}. */
    public boolean neutralCurve() { return neutral; }
    public boolean curveApplied() { return curveApplied; }
    /**
     * Through the firmware's real setter (BlurCurve: DZIF has setBlurColorCurve/1, not the
     * six-float setColorCurve the lens path looks for). The curve is constant and kept by the
     * drawable, so it is sent once per region; a missing setter leaves curveApplied false.
     */
    private boolean sendNeutralCurve() {
        BlurCurve.Sender sender = BlurCurve.forClass(drawable.getClass());
        try {
            boolean sent = sender.send(drawable, SemBlurBridge.explicitCurve(SemBlurBridge.NEUTRAL_CURVE));
            if (!curveLogged) { curveLogged = true; Probe.log("BLUR_CURVE", "api=" + sender.describe() + " applied=" + sent); }
            return sent;
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!curveLogged) { curveLogged = true; Probe.error("BLUR_CURVE_FAILED", sender.describe(), e); }
            return false;
        }
    }
    private static boolean curveLogged;
    /** Whether a curve was ever sent: the drawable keeps it, so from then on one is always sent. */
    private boolean curveSent;
    private boolean scaled;
    /** The tag profile the last build sent (-1: none), for the trace. */
    public int tagSent = -1;
    /** The veil measured for this card as a pop-up over an app (0: none); see ShadeTone. */
    private int popupVeil;
    public void setPopupVeil(int veil) throws ReflectiveOperationException {
        if (popupVeil == veil) return;
        popupVeil = veil;
        if (built) update(lastPx, lastTint, lastRadii);
    }
    /** The veil ShadeTone measured for this card as a shade card (0: none yet). */
    private int toneVeil;
    public void setToneVeil(int veil) throws ReflectiveOperationException {
        if (toneVeil == veil) return;
        toneVeil = veil;
        if (built) update(lastPx, lastTint, lastRadii);
    }
    public boolean scaled() { return scaled; }
    /** Local short side of the drawn bounds (0: not drawn yet) and the product of the ancestors' scales. */
    static final int MIN_SCALE_STABLE_OPTICS = 34;
    static float profile1ScaleRatio(float strength) {
        float s = Math.max(0f, Math.min(1f, (strength - 0.1f) / 1.1f));
        return 0.992f - 0.006f * s;
    }
    static boolean useScaleStableProfile1(Tuning t, int profile, boolean refract, boolean pill,
                                          boolean nowBar, float[] radii, int width, int height) {
        return t != null && t.sfOptics >= MIN_SCALE_STABLE_OPTICS
                && profile == 1 && !refract && !pill && !nowBar
                && radii != null && radii.length >= 7
                && radii[0] == radii[2] && radii[2] == radii[4] && radii[4] == radii[6]
                && width > 200 && height > 80;
    }
    private boolean scaleStableTag;
    public boolean scaleStableTag() { return scaleStableTag; }
    private int boundsShort;
    private int boundsWidth;
    private float ancestorScale = 1f;
    /** Whether the last build lowered the radius to keep the tag inside the scaled rectangle. */
    private boolean tagCapped;
    /**
     * The largest radius the compositor keeps whole on a rectangle whose short side is short * scale
     * once rounded to whole pixels (either edge may round inward: one pixel off), or +inf when the
     * rectangle is not scaled down. Skia clamps a radius above half the short side, and the clamped
     * value carries no tag.
     */
    static float tagCap(int shortSide, float scale) {
        if (shortSide <= 0 || scale >= 0.9995f || scale <= 0f) return Float.POSITIVE_INFINITY;
        return (float) (Math.floor(shortSide * scale) - 1.0) * 0.5f;
    }
    /**
     * Whether the tag sent fits the region as the compositor receives it, for the wake trace: no
     * profile, or every tagged corner within half the scaled short side.
     */
    public boolean tagSafe() {
        if (tagSent < 0) return true;
        for (float c : geometrySent) if (!tagFits(c, boundsShort, ancestorScale)) return false;
        return true;
    }
    /** Whether a tagged corner sent at {@code corner} stays whole on the rectangle the compositor receives. */
    static boolean tagFits(float corner, int shortSide, float scale) {
        if (shortSide <= 0) return true;
        float half = (float) Math.floor(shortSide * Math.min(1f, scale) - (scale < 0.9995f ? 1 : 0)) * 0.5f;
        return corner <= half;
    }
    /**
     * R5f: whether a scale change moves the cap the tag rides on. The cap moves in half-pixel steps
     * (tagCap); comparing whole pixels (floor) missed every half step, so a corner encoded under a
     * cap of 102.5 (102.125) was kept when the cap fell to 102.0 and the compositor clamped it: the
     * tag was lost on 30 of 35 closing cards at row alpha .5 (R5e EXIT, tagSafe=false), and the
     * region fell back to the untagged composition while the content faded.
     */
    static boolean capMoved(float before, float after) {
        return Float.compare(Math.min(before, 1e4f), Math.min(after, 1e4f)) != 0;
    }
    /**
     * The scale every ancestor applies to the card (min of x and y). Rebuilds only a tagged lens
     * card, and only when the whole-pixel radius the tag rides on changes (a few times per wake).
     */
    public boolean setAncestorScale(float scale) throws ReflectiveOperationException {
        if (!(scale > 0f) || scale > 1f) scale = 1f;
        float before = tagCap(boundsShort, ancestorScale), after = tagCap(boundsShort, scale);
        ancestorScale = scale;
        boolean first = !scaleKnown;
        scaleKnown = true;
        // A shade card: its first scale ends "pending"; afterwards the same whole-pixel cap rule.
        if (shadeCandidate() && built && !wakeParked) {
            if (!first && !capMoved(before, after)) return false;
            update(lastPx, lastTint, lastRadii);
            return true;
        }
        if (!lens || !keyguard || nowBar || !lensMode || pill || !built || wakeParked) return false;
        if (Math.floor(Math.min(before, 1e4f)) == Math.floor(Math.min(after, 1e4f))) return false;
        update(lastPx, lastTint, lastRadii);
        return true;
    }
    /**
     * An ancestor scales the card (the shade closing): its region reaches the compositor at a
     * fractional size and radius, where the tag matched on some frames only. While scaled a
     * non-lens card carries no tag, and a shade card's veil stands in for the tone map
     * (SemBlurBridge.setScaled). One rebuild at each edge.
     */
    public void setScaled(boolean on) throws ReflectiveOperationException {
        if (scaled == on) return;
        scaled = on;
        if (lens || !lensMode || (SemBlurBridge.tagProfile(false, keyguard) < 0 && !SemBlurBridge.shadeRefractSurface(lens, keyguard))) return;
        if (built) update(lastPx, lastTint, lastRadii);
    }
    /**
     * The same curve policy as SemBlurBridge (semcurve=auto: neutral on lens cards). The drawable keeps
     * a curve once set, so every other policy sends the neutral curve, which leaves colours as they
     * are, instead of sending nothing: a lens card turned shade card must not keep an old curve.
     * An unlocked shade card that never carried one sends none, as on the Samsung path.
     */
    private void applyCurve() throws ReflectiveOperationException {
        Tuning t = Tuning.get();
        String spec = t.semCurve.equals("auto") ? SemBlurBridge.NEUTRAL_CURVE : t.semCurve;
        float[] v = SemBlurBridge.explicitCurve(spec);
        if (v == null) v = SemBlurBridge.explicitCurve(SemBlurBridge.NEUTRAL_CURVE);
        curve.invoke(drawable, v[0], v[1], v[2], v[3], v[4], v[5]);
        curveSent = true;
    }
    // Bounded, opt-in geometry attestation. No drawable state changes, no per-frame allocations
    // when trace is off. Bounds are local; this is not a measurement of SF pixel coverage.
    private final Rect geometryBounds = new Rect();
    private final float[] geometrySent = new float[4], geometryLogged = new float[4];
    private int geometryReports;
    @Override public void draw(Canvas canvas, Rect bounds) {
        if (wakeParked) return;
        // R5f: a shade card whose region fade is exactly 0 does not record its blur at all, so the
        // compositor drops the region on this frame whatever it does with a zero alpha (R5e: the
        // region looked whole until it was released). Drawn again as soon as the fade rises (a
        // reversal); nothing else is changed, so nothing has to be rebuilt.
        if (regionFade == 0f && shadeCandidate()) return;
        // R5g: the frame (animation time) whose display list last recorded this region, for the exit trace.
        drawnFrame = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
        if (Probe.trace && geometryReports < 8 && (!geometryBounds.equals(bounds)
                || !java.util.Arrays.equals(geometrySent, geometryLogged) || geometryReports == 0)) {
            geometryBounds.set(bounds);
            System.arraycopy(geometrySent, 0, geometryLogged, 0, 4);
            geometryReports++;
            Probe.log("BLUR_REGION_GEOMETRY", "drawable=" + Integer.toHexString(System.identityHashCode(drawable))
                    + " lensMode=" + lensMode + " profile=" + tagSent + " bounds=" + bounds.toShortString()
                    + " requested=" + java.util.Arrays.toString(lastRadii)
                    + " sentTLTRBLBR=" + java.util.Arrays.toString(geometrySent)
                    + " shortHalf=" + Math.min(bounds.width(), bounds.height()) * .5f);
        }
        int width = bounds.width();
        int shortSide = Math.min(width, bounds.height());
        boolean sizeChanged = shortSide != boundsShort || width != boundsWidth;
        if (sizeChanged) {
            boolean gainedWide = (boundsWidth <= 200 || boundsShort <= 80) && width > 200 && shortSide > 80;
            boundsShort = shortSide;
            boundsWidth = width;
            // The first draw of a card already scaled (the wake, a shade row opening at 0.73) learns its
            // size here; a wide profile-1 card also upgrades to the scale-invariant carrier on frame 1.
            if (built && !wakeParked && (
                    (((lens && keyguard && !nowBar && lensMode) || shadeCandidate()) && ancestorScale < 0.9995f)
                    || (gainedWide && lensMode && !nowBar && !pill && !scaleStableTag && Tuning.get().sfOptics >= MIN_SCALE_STABLE_OPTICS))) {
                try { update(lastPx, lastTint, lastRadii); }
                catch (ReflectiveOperationException e) { Probe.error("BLUR_TAG_CAP_FAILED", e); }
            }
        }
        drawable.setBounds(bounds);
        drawable.draw(canvas);
    }
    /**
     * The native drawable's alpha is Samsung's translucency (204 on lockscreen cards), not a fade:
     * passed to the region it left it at 80 %, and a partly transparent region mixes the sharp
     * backdrop into the blur (the blotchy, smeared lockscreen body). The region takes only the fade;
     * the glass still honours the native alpha.
     */
    private int baseAlpha = 255;
    private float regionFade = 1f;
    @Override public void setAlpha(int alpha) { drawable.setAlpha(wakeParked ? 0 : Math.round(baseAlpha * regionFade)); }
    /**
     * Ancestor view alpha fades what the view draws, the glass included, but not the compositor's
     * blur region: on a pull up from the lockscreen the cards faded and their blur stayed (a ghost).
     * The region takes the accumulated alpha of the view's ancestors. Returns whether it changed.
     */
    public boolean setRegionFade(float f) {
        f = Math.max(0f, Math.min(1f, f));
        // The endpoints are always written: a residue under the step (a fade left at .003) must not
        // keep a region whose card is gone, nor a whole card at .997.
        if (f == regionFade || (!nowBar && Math.abs(f - regionFade) < 0.004f && f > 0f && f < 1f)) return false;
        regionFade = f;
        drawable.setAlpha(wakeParked ? 0 : Math.round(baseAlpha * regionFade));
        return true;
    }
    /**
     * The region as last sent, for the wake frame trace: parked, the alpha it carries (base x fade),
     * the radius shown and requested, the profile tag and the motion untag. Trace only; allocates.
     */
    /** The alpha the drawable carries now (what the next frame submits), for the exit trace. */
    public int submittedAlpha() { return drawable.getAlpha(); }
    /**
     * R5g: the frame that last recorded the region, relative to the frame being prepared (0: this one,
     * a positive value: that many ms before; -1: never). Unlike {@link #recorded()} (a predicate on the
     * coming draw), this is set by draw() itself as the display list is recorded.
     */
    public long recordedAgo() {
        return drawnFrame < 0 ? -1 : android.view.animation.AnimationUtils.currentAnimationTimeMillis() - drawnFrame;
    }
    private long drawnFrame = -1;
    /** Whether the next draw records the region (not parked, not withdrawn at a zero fade). */
    public boolean recorded() { return !wakeParked && !(regionFade == 0f && shadeCandidate()); }
    public String regionState() {
        return "parked=" + wakeParked + " regionAlpha=" + (wakeParked ? 0 : Math.round(baseAlpha * regionFade))
                + " px=" + shownPx + "/" + lastRequestedPx + " tag=" + tagSent + " scaled=" + scaled
                + " ancestorScale=" + String.format(java.util.Locale.ROOT, "%.4f", ancestorScale) + " short=" + boundsShort
                + " sent=" + String.format(java.util.Locale.ROOT, "%.3f", geometrySent[0]) + " tagCapped=" + tagCapped + " tagSafe=" + tagSafe();
    }
    /** Keep the Java drawable/geometry, but withdraw its compositor region and stop any ramp. */
    public void parkForWake() throws ReflectiveOperationException {
        if (wakeParked) return;
        wakeParked = true;
        if (radiusRamp != null) { radiusRamp.cancel(); radiusRamp = null; }
        drawable.setAlpha(0);
        drawable.setVisible(false, false);
        radius.invoke(drawable, 0);
        shownPx = -1; // resume at the requested radius, not a 200 ms ramp from zero
        shapeSent = false;
    }
    public void resumeFromWake(float fade) throws ReflectiveOperationException {
        if (!wakeParked) return;
        wakeParked = false;
        regionFade = Math.max(0f, Math.min(1f, fade));
        if (built) update(lastPx, lastTint, lastRadii);
        drawable.setAlpha(Math.round(baseAlpha * regionFade));
    }
    @Override public void release() {
        wakeParked = false;
        if (radiusRamp != null) { radiusRamp.cancel(); radiusRamp = null; }
        invalidator = null;
        try { radius.invoke(drawable, 0); } catch (ReflectiveOperationException | RuntimeException ignored) { }
        shownPx = -1; shapeSent = false;
        drawable.setVisible(false, false);
        drawable.setAlpha(0);
        drawable.setCallback(null);
    }
}
