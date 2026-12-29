package io.github.igorcv88.oneuiliquidglass.glass;

import android.os.SystemClock;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Perf;
import io.github.igorcv88.oneuiliquidglass.diagnostics.Probe;

/**
 * Live material knobs read from debug.oulg.* system properties (settable as root with setprop),
 * refreshed at most once a second so a change shows on the next frame without a rebuild.
 * Defaults are the physical model; each value is clamped to a safe range.
 */
public final class Tuning {
    /**
     * auto: without the compositor lens, LSPosed-only mode ({@link #live}); with it, the compositor
     * refracts and nothing is sampled. hybrid: heads-up rows get the live compositor blur in the
     * body and a captured, refracted lens band at the rim; lockscreen rows refract the still
     * wallpaper (or a slow capture over a live wallpaper), the earlier auto. capture:
     * full-surface capture (laggy behind motion); grid: synthetic numbered texture; off: no sampling.
     */
    public final String backdrop;
    /** lens (default): bounded-slope lens, strength {@link #lens}; snell: physical model x {@link #refract}. */
    public final String profile;
    /** Lens shift at the outline as a fraction of the bevel (0.30 = 21 px on a 70 px bevel), max 0.45. */
    public final float lens;
    /** Multiplier on the physical Snell shift: 1 = physical (~16 px peak at a 70 px bevel). */
    public final float refract;
    /** Heads-up lens band: capture rate and Gaussian radius of the captured rim. */
    public final int rimHz;
    public final float rimBlur;
    public final float ior;
    /** Gaussian blur radius in screen px (RenderEffect); 0 samples the backdrop sharp. */
    public final float blur;
    public final float saturation;
    /** Relative shift difference between red and blue; physical glass is ~0.01 (invisible). */
    public final float dispersion;
    public final int hz, keyguardHz;
    /** Veil alpha override (0-255), -1 for the spec default. */
    public final int tintAlpha;
    /** Samsung compositor blur: radius (-1 = GlassSpec.samsungRadius), color curve (spatial|dim|ultra|none|"s,c,x0,x1,y0,y1"), veil alpha. */
    public final int semRadius;
    /**
     * Compositor blur radius of cards that carry the lens tag (sfrefract, outside the expanded
     * shade): a light blur leaves the backdrop detail the lens bends; at 180 px nothing visible is
     * left to refract. -1 falls back to semradius.
     */
    public final int semRadiusLens;
    /**
     * Compositor lens strength: shift at the outline as a fraction of the bevel (0.1-1.2). It
     * travels in the corner-radius tag, so a change shows without restarting SurfaceFlinger.
     * Default 0.45 (v0.19; was 0.7): above 0.5 the heads-up profile's quadratic field folds over
     * the outer bevel (sfhook/tools/field_check.c), a mirrored band of the content at the rim.
     */
    public final float sfLens;
    public final String semCurve;
    public final int semAlpha;
    /** Samsung blur region shape: auto|single|path|four|none (see SemBlurBridge.applyShape). */
    public final String semShape;
    /** Expanded-shade rows get their own Samsung blur instead of sharing the shade backdrop. */
    public final boolean shadeBlur;
    /**
     * Compositor refraction (sfhook module): heads-up and lockscreen cards use the Samsung blur
     * with a magic corner radius that tags them for the SurfaceFlinger shader rewrite, and the
     * captured lens band is not drawn (debug.oulg.sfrefract).
     */
    public final boolean sfRefract;
    /**
     * LSPosed-only mode: no SurfaceFlinger module (sfrefract=0), debug.oulg.liveblur=1 (default)
     * and backdrop=auto. Every card, heads-up included, takes its blur from a BackgroundBlurDrawable
     * drawn with the glass, the path already stable on the lockscreen and in the shade: its region
     * is submitted with the frame that draws the card and follows its bounds and fade. Nothing is
     * captured per frame, so nothing trails motion behind the card, and a heads-up that becomes a
     * shade card keeps the same blur instead of swapping material. No lens: the edge optics are the
     * module's own. liveblur=0 or backdrop=hybrid restore the captured lens band and the wallpaper.
     */
    public final boolean live;
    /**
     * Blur radius in px of pop-ups and lockscreen cards in LSPosed-only mode (debug.oulg.liveradius,
     * default 80). At 180, the first live build, the device showed every card as a uniformly frosted
     * plate: the backdrop kept no structure for the eye to read as glass.
     */
    public final int liveRadius;
    /**
     * Blur radius in px of expanded-shade cards in LSPosed-only mode (debug.oulg.liveshaderadius,
     * default 60). The shade window blurs the whole backdrop already, so a card needs less of its own.
     */
    public final int liveShadeRadius;
    /** Gain of the LSPosed-only edge optics (debug.oulg.liveoptics, default 1, 0 to 2). */
    public final float liveOptics;
    /** Sheen at the top of LSPosed-only cards, fading to none at the bottom (debug.oulg.livesheen, 0.02). */
    public final float liveSheen;
    /**
     * Gain of the glint inside the lit (upper-left) corner of LSPosed-only pop-ups
     * (debug.oulg.liveglint, default 0.10, the value approved on the device on 25/10; 0 to 1). At 1
     * it drew a short second arc inside the outline that gave the pop-up a bubble's relief; the
     * contour and Fresnel are not affected. Lockscreen cards keep the full glint.
     */
    public final float liveGlint;
    /** Gain on expanded-shade cards (debug.oulg.shadeglint, default 0.22): they showed the second arc too. */
    public final float shadeGlint;
    /**
     * Captured lens band on LSPosed-only pop-ups (debug.oulg.livelens, default 1). It shows only while
     * BackdropMotion knows the backdrop is still, from a capture taken after it settled and at most
     * lensmaxage ms old (default 40); a touch outside the pop-up hides it until lenssettle ms
     * (default 100, the value chosen on the device on 25/10; was 600) after the finger lifts.
     * 0: the live material alone.
     */
    public final boolean liveLens;
    public final int lensMaxAge, lensSettle;
    /**
     * Which touches hide the lens band (debug.oulg.lensgate): directional (default since 25/10, the
     * policy preferred on the device) only a horizontal move or a second pointer, plus the settle
     * after a tap or a horizontal gesture (BackdropMotion.blockDirectional); conservative any touch
     * outside the pop-up.
     */
    public final String lensGate;
    public boolean lensDirectional() { return lensGate.equals("directional"); }
    /**
     * Directional gate: how much longer than lenssettle the band stays cut after a tap or a system
     * gesture (home, back), for the app transition it may start (debug.oulg.lenstransition, default
     * 350 ms, 0 to 1500).
     */
    public final long lensTransition;
    /**
     * Lockscreen blur source with the compositor lens (debug.oulg.kgblurpath): 1 (default) draws
     * a BackgroundBlurDrawable inside the glass with the glass's own bounds; 0 installs the Samsung
     * blur on the view, whose region lagged the card and showed a stale texture during pull-downs.
     */
    public final int kgBlurPath;
    /**
     * Expanded-shade blur source (debug.oulg.shadeblurpath): 1 (default) draws a BackgroundBlurDrawable
     * inside the glass, as kgblurpath does on the lockscreen; 0 installs the Samsung blur on the
     * view. The Samsung region ignored the card's fade: closing the shade left a ghost of each card.
     */
    public final int shadeBlurPath;
    /**
     * Heads-up blur source with the compositor lens, unlocked (debug.oulg.hublurpath): 0 (default)
     * keeps the Samsung blur installed on the view, whose region ignores the drawable's alpha (the
     * region the module cannot attest); 1 draws a BackgroundBlurDrawable inside the glass, as
     * kgblurpath does on the lockscreen, with the region's alpha owned by the module (255 at rest).
     * A comparison route for the residual sharp backdrop under the pop-up
     * (docs/clear-glass/HU_RESIDUAL.md); applies to pop-ups created after the change.
     */
    public final int huBlurPath;
    /**
     * Expanded-shade cards: below this accumulated alpha the blur region is removed, above it it
     * stays whole (debug.oulg.shadefadecut, default 0.5, live; 0 fades the region alpha instead).
     * A partly transparent region in the shade turned whiter, not fainter: a white pill was left as
     * the card faded out.
     */
    public final float shadeFadeCut;
    /**
     * Unlocked heads-up only (debug.oulg.hufadecut): the accumulated alpha below which its blur
     * region is cut, as shadefadecut for shade cards. -1 (default) follows shadefadecut. A heads-up
     * fades in while it slides (device trace 17/11: alpha 0 -> 0.53 over most of a 248 px slide),
     * so with the shade's 0.5 its region, and the lens, arrive when it is already at rest.
     */
    public final float huFadeCut;
    /**
     * Panel blur on the shade window while the lockscreen sits idle (debug.oulg.kgwinblur): 0
     * (default) drops the radius 1-4 ramps a touch starts there; 1 lets them through.
     */
    public final boolean kgWinBlur;
    /** Blur radius in px for the drawable path (debug.oulg.kgblurradius); -1 = semradiuslens. */
    public final int kgBlurRadius;
    /**
     * The lockscreen's overflow pill (the shelf's icons of notifications that do not fit) as light
     * glass (debug.oulg.pillglass, default 1; 0 leaves SystemUI's grey pill): an untagged, plain
     * compositor blur of debug.oulg.pillblur px (default 40) under the glass veil and edge.
     */
    public final boolean pillGlass;
    public final int pillBlur;
    /**
     * Compositor optics profile of lockscreen cards (debug.oulg.kgoptics): 1 (default) the lockscreen
     * material of sfhook/refract.h (wider body blur, more taps, vibrancy); 0 the established heads-up
     * material. Heads-up cards carry profile 0 except on the idle lockscreen. It travels in the corner tag: a change shows
     * live, without restarting SurfaceFlinger.
     */
    public final int kgOptics;
    /**
     * Experimental KG edge hand-off: the Java optics shared with Now Bar may draw even when the
     * SurfaceFlinger profile is active. It is opt-in to avoid duplicating the existing KG rim.
     */
    public final boolean kgSharedOptics;
    /**
     * Opt-in preview of the lockscreen material on heads-up cards (debug.oulg.huoptics=1), for A/B
     * on the device. Default 0: heads-up cards keep the established material.
     */
    public final int huOptics;
    /**
     * Lens strength of profile-1 (lockscreen material) cards, as sflens is for the others
     * (debug.oulg.kglens, live). Its S-curve profile never folds, so it takes more than sflens can:
     * 0.40 shifts the outline by 0.4 bevel with a radial stretch of at least 0.4, mid-band. -1
     * follows sflens.
     */
    public final float kgLens;
    /**
     * Shade legibility (debug.oulg.shadetone, default 1): expanded-shade cards carry sfhook profile
     * 2, which tone-maps their blur against the text colour (a white app behind them turned them
     * white under white dark-mode text). 0 leaves them untagged, as before. 2 leaves them untagged
     * and gives them the shadescaleveil veil instead: nothing for the compositor to recognise, so
     * nothing that a fractional size or a program change can switch on and off.
     */
    public final boolean shadeTone;
    /** debug.oulg.shadetone=2: shade cards carry the veil, never the tag. */
    public final boolean shadeVeil;
    /**
     * debug.oulg.shadetone=3 (default): shade cards never carry the tag; their veil is measured once
     * from a capture of the backdrop when the shade opens and kept until it closes (ShadeTone).
     */
    public final boolean shadeAdaptive;
    /** Brightest mean backdrop luminance a light-text shade card shows (debug.oulg.shadecap, 0.55). */
    public final float shadeCap;
    /** Darkest mean backdrop luminance a dark-text shade card shows (debug.oulg.shadelift, 0.45). */
    public final float shadeLift;
    /**
     * Highest alpha of the measured veil on the theme's own side, shade cards and pop-ups
     * (debug.oulg.veilmax, default 0.25, the strength preferred on the device; 0.75 is the cap before
     * round 36). Over a white app the full veil turned shade cards lead grey.
     */
    public final float veilMax;
    /**
     * PR 236 R5j (debug.oulg.shadeveilshare, live): the share of the notification stack's area (the
     * {@link ShadeSpatialContrast} risk quantile) that the common decision makes legible; text over the
     * rest gets the card's own plate. 0.50 (default): the stack's typical area decides, so a colourful
     * backdrop with bright patches no longer veils every card. 0.80: R5i (the brightest fifth decided).
     */
    public final float shadeVeilShare;
    /**
     * Material style thresholds on the backdrop's mean luma (debug.oulg.stylelo / stylehi, defaults
     * 0.48 / 0.62): a card reads the backdrop as light from stylehi up and as dark again from stylelo
     * down. On the theme's far side it takes light (or dark) glass with swapped text instead of a veil.
     */
    public final float styleLo, styleHi;
    /**
     * Light glass, shade and pop-up: alpha (debug.oulg.lightglass, default 0.75) of the region
     * colour debug.oulg.lighttone (hex RGB, default ffffff): the light theme's own card, brighter
     * than the white app behind it (~250 over ~236). Round 41's grey b8c2ce at 0.32 sat darker than
     * the backdrop (~220 over ~235) and read as a dark shade on a white app (device screenshots,
     * light vs dark theme, 26/10). The card's end is marked by a bright edge (debug.oulg.lightoutline).
     */
    public final float lightGlass;
    public final int lightTone;
    /** RGBA opacity of the user-selected hue, multiplied into the material strength. */
    public final float lightToneOpacity;
    /** Bright contour and edge Fresnel on light glass, shade and pop-up (debug.oulg.lightoutline). */
    public final float lightOutline;
    /**
     * The shade's light glass alpha (debug.oulg.shadelightglass, colour lighttone): the light theme's
     * own shade card, white at ~0.27 over the live blur. A card's blur samples the app itself, not
     * the panel's blur, so over a white app it reads ~251 at either alpha; at the pop-up's 0.75 it
     * hid what is behind it (a colour under the card at ~140 read 226, the light theme's 171: device
     * screenshots, light vs dark theme, 26/10).
     */
    public final float shadeLightGlass;
    /** Independent shade-card dark glass opacity; 0.14 preserves the two prior native alphas. */
    public final float shadeDarkGlass;
    /** Thickness-shadow gain on light glass (debug.oulg.lightedge, default 1 = as on other cards, max 4). */
    public final float lightEdge;
    /**
     * Pop-ups in the dark theme, LSPosed-only mode (lockscreen cards keep liveDarkColor and no fill,
     * their look approved before round 39): white alpha of the region
     * colour (debug.oulg.livedarkalpha, 0-255, default 20) and black alpha of the fill
     * (debug.oulg.livedarkfill, default 0). These control a clearer,
     * deeper body. 28 and 0 restore the lift.
     */
    public final int liveDarkAlpha, liveDarkFill;
    /**
     * Gain of the outer contour line on pop-ups (debug.oulg.liverim, default 2,
     * 0 to 4), on top of liveoptics. liveoptics 0.5 (chosen on 25/10) halved the contour with the
     * Fresnel and inner terms; 2 brings the thin outer line back to its liveoptics-1 brightness
     * without bringing back the rest. Shade and lockscreen cards keep 1 (at 2 the lockscreen showed
     * a second arc inside the outline again, 25/10).
     */
    public final float liveRim;
    /** Notification-only outer line: preserves the geometry and independent Fresnel/specular light. */
    public final float popupLineGain, lockscreenLineGain, shadeLineGain;
    /**
     * Basal light of the same notification outer line (debug.oulg.popuplinebase, kglinebase,
     * shadelinebase; 0-0.40, default 0): a level that ignores the light direction, the lit runs and
     * the backdrop, screened over the directional line in LiquidGlassShader. Live.
     */
    public final float popupLineBase, lockscreenLineBase, shadeLineBase;
    /**
     * Edge diffusion of shade cards drawn by the Java edge alone (debug.oulg.shadediffuse, 0-0.30,
     * default 0.10; shadediffreach, 4-48 px, default 48; physically approved). Live. Cards the compositor tags (sfrefract
     * with shadetone 1) take sf.shadediffuse instead.
     */
    public final float shadeDiffuse, shadeDiffReach;
    /**
     * Body brightness of shade cards, locked and unlocked (debug.oulg.shadebodylift, 0-2 in 0.05,
     * approved default 0.25; 0 turns it off): sf.kclift's curve 1 - (1 - c)^(1 + lift) applied to the
     * card's measured mean body and added as light without alpha (BodyLift). Live. Needs the
     * measured backdrop of shadetone 3 (and lockedshadetone over the lock screen).
     */
    public final float shadeBodyLift;
    /**
     * The expanded shade over the lock screen takes the unlocked shade's measured tone (veil, light
     * glass, outline, text) from its own capture of the wallpaper (debug.oulg.lockedshadetone,
     * default on). Off restores the native locked shade. Live.
     */
    public final boolean lockedShadeTone;
    /**
     * Lockscreen cards, dark theme, LSPosed-only mode: region white alpha (debug.oulg.kgdarkalpha,
     * 0-255, default 20), black fill alpha (kgdarkfill, default 5), outer-line gain (kgrim, default
     * 2) and corner glint (kgglint, default 0.10). 28 / 0 / 1 / 1 is the look before 25/10 evening.
     */
    public final int kgDarkAlpha, kgDarkFill;
    public final float kgRim, kgGlint;
    /** Light or dark glass with swapped text on the theme's far side (debug.oulg.textswap, default 1; 0: veil only). */
    public final boolean textSwap;
    /** Shade header labels (clock, date, carrier) follow the backdrop's tone (debug.oulg.headertone). */
    public final boolean headerTone;
    /** A notification's monochrome small icon follows the text's swapped tone (debug.oulg.icontone). */
    public final boolean iconTone;
    /** Notification app icon source: off, system, verified originals, all. */
    public final int iconMode;
    /** Glyph scaling is independent of the status-bar slot geometry. */
    public final float notificationIconScale, statusIconScale;
    /** Zero preserves Samsung's static-icon overflow limit. */
    public final int statusMaxIcons;
    /** 0 = native/adaptive, 1 = fixed custom color, 2 = colors by backdrop. */
    public final int notificationIconInkMode, statusIconInkMode;
    public final int notificationIconFixedInk, notificationIconLightInk, notificationIconDarkInk;
    public final int statusIconFixedInk, statusIconLightInk, statusIconDarkInk;
    /**
     * LSPosed-only pop-ups take a veil measured from the backdrop under them, as shade cards do
     * (debug.oulg.popuptone, default 1; 0: the plain tint, white text over a white app).
     */
    public final boolean popupTone;
    /**
     * The pop-up's tone is decided once, when it arrives, and kept while it is shown, whatever
     * moves behind it (debug.oulg.popuplock, default 1, 26/10); 0 measures again every second and
     * after touches, as before.
     */
    public final boolean popupLock;
    /**
     * Calibration round, stage 1 (debug.oulg.shadelightadapt, default 1, live): an in-session
     * revision of the unlocked shade re-weighs Body brightness from the revision's own sample
     * (ShadePerceptualPolicy.reweighOnRevision). 0: the opening's weight is kept (PR 233).
     */
    public final boolean shadeLightAdapt;
    /** Round R3: ShadePerceptualPolicy.preferInk on the unlocked shade (debug.oulg.shadeinkprefer, default on, live). */
    public final boolean shadeInkPrefer;
    /**
     * Round R4 (debug.oulg.shaderegionfade, default on, live): a refracting unlocked-shade card's region
     * fades with the card's shown alpha instead of being whole or gone at shadefadecut, and an admitted
     * card keeps its region while the panel's blur departs from its settle, at the share of that blur
     * left (ShadePanelState.departure). Off: the cut and the one-frame drop to the panel, as before.
     * Non-refracting regions and every other surface keep the cut.
     */
    public final boolean shadeRegionFade;
    /**
     * Calibration round, stage 2 (debug.oulg.hupolicy, default 0, live): a heads-up that already has
     * its look revises it on the shade's perceptual rules (HeadsUpPerceptualPolicy) instead of the
     * side gate. 0: the gate, as before. Needs popuplock=1.
     */
    public final boolean huPolicy;
    /**
     * Round R2 (debug.oulg.shadesample, ms, default 250, live): how often the open unlocked shade
     * looks at its backdrop while nothing is pending (the detection cadence). Confirmation times
     * are separate (ShadePerceptualPolicy.SHADE) and unchanged; 900 restores the PR 233 cadence.
     * An experiment, not an approved constant.
     */
    public final long shadeSampleMs;
    /**
     * Round R3: unlocked-shade gains by the backdrop's colourfulness (ShadeChroma), 0-2, default 1 (the R2
     * look, exactly). Body: multiply Body brightness's lift (shadebodylift x weight) over a neutral /
     * colourful backdrop, in the renderer and in the perceptual policy's model alike. Edge: multiply the
     * Java edge (outer line, basal line, diffusion, the dark boundary on bright bodies), never the
     * compositor's rim (sf.srrim). Live; the lock screen, the pop-up and the Now Bar keep 1.
     */
    public final float shadeBodyNeutralGain, shadeBodyChromaGain, shadeEdgeNeutralGain, shadeEdgeChromaGain;
    /**
     * A row with no card of its own in the open shade (a minimised group's) takes the scene's text
     * tone at its own pre-draw (debug.oulg.orphandraw, default 1, 26/10); 0 waits for the passes at
     * the capture and 300 ms / 1 s after, which left it white for a few frames.
     */
    public final boolean orphanDraw;
    /**
     * Veil alpha (0-255) a shade card carries while scaled, when its tag cannot survive
     * (debug.oulg.shadescaleveil, default 115): black under light text, white under dark text,
     * standing in for the tone map so the card does not jump to the plain blur. 0 keeps the tint.
     */
    public final int shadeScaleVeil;
    /** Each shade card measures its own band (debug.oulg.shadelocal=1) instead of the whole screen. */
    public final boolean shadeLocal;
    /** Fixed minimum of black over the shade window's blur (debug.oulg.paneldim, alpha 0-0.4); ShadeNeedDim adds what light text needs. */
    public final float panelDim;
    /**
     * PR 235 R5 (debug.oulg.paneldimramp, ms, default 240, live): the panel dim's onset after the
     * opening's decision (glass/DimRamp). 0 restores the R4 step.
     */
    public final int panelDimRampMs;
    /**
     * PR 235 R5 (debug.oulg.shadehdr, default on, live): while the display shows HDR content, the
     * shade's contrast model judges the card body as dimmed by 1 / hdrSdrRatio (ShadePerceptualPolicy
     * Model.displayDim). Off: the SDR capture as it is (R5 before this change).
     */
    public final boolean shadeHdr;
    /** Upper bound of Samsung's shade window blur (-1 follows native). */
    public final int panelBlurCap;
    /**
     * Album-art opacity over the glass in the shade player and the Live Updates media card
     * (hooks.ongoing.MediaArtGlass): 0.05-1, or {@link #MEDIA_ART_NATIVE} for the native art.
     */
    public final float mediaArt;
    /** QS keeps its existing property-only setting and default independently of the app control. */
    public final float qsMediaArt;
    public static final float MEDIA_ART_NATIVE = -1f, MEDIA_ART_DEFAULT = 0.50f, MEDIA_ART_MIN = 0.05f;
    /** Keep Samsung's gray BGColorAdjustment over the blur. */
    public final boolean panelNativeGray;
    /** Optional RGBA overlay on the shade window blur, unrelated to card tint. */
    public final int panelColor;
    public final float qsGlint;
    /**
     * The sfhook version whose optics are confirmed live (debug.oulg.sf.optics). The library sets it
     * when a rewrite compiles, and the module's boot script sets it; with a live swap set it by hand.
     * Below 9 the compositor's profile-1 lighting is not assumed: the edge shader keeps its own.
     */
    public final int sfOptics;
    /** The compositor lens' blur disc on a resting lock-screen card, px (LockedPullBlur). */
    public final float kgDisc;
    /** The light the compositor's lock-screen material puts on a card's body (LockedPullBody). */
    public final LockedPullBody kgBody;
    /**
     * Unlocked-shade refraction, experimental (debug.oulg.shaderefract, default off): unlocked Notification
     * Shade cards carry profile 2 with a blur region of {@link #shadeRefractRadius} px, which a
     * compositor compiled with debug.oulg.sf.shaderefract=1 draws as the refractive shade material
     * (sfhook/refract.h, optics 27). Applied only while {@link #sfShadeRefract} confirms that build.
     */
    public final boolean shadeRefract;
    /**
     * Region blur radius of a refracted shade card (debug.oulg.shaderefractradius, 0 or 10-40, live).
     * 0 (default, optics 28): automatic, see {@link SemBlurBridge#shadeRegionRadius}: the native path
     * (sf.srfilter 0) takes 10 px over the already blurred panel, the disc path (sf.srfilter 1) 12 px. 1-9 is
     * raised to 10: at 10 px or more RenderEngine draws one blurred texture, which the rewrite refracts,
     * instead of its crossfade with the sharp input.
     */
    public final int shadeRefractRadius;
    /**
     * PR 236 follow-up (debug.oulg.shadecardradius, live): a refracting card's own region radius while
     * the structure operator is compiled (st:1, native filter). Negative: the panel's settled radius,
     * as R5e (the default until 28/12/2026). 0-60: that radius, never below 10 (10, the default). The card's region blurs an image that already holds the panel's blur
     * (A3: sigma_eff^2 = sigma_panel^2 + sigma_card^2), so the matched radius gives the card about 1.4x
     * the panel's sigma; 10 is the radius closest to the panel's own blur.
     */
    public final int shadeCardRadius;
    /**
     * The compositor's shade filter as compiled (rf:<n> in debug.oulg.sf.clear): 0 native (one sample
     * of RenderEngine's own blurred texture, optics 28), 1 the optics-27 B-spline + 32-tap disc. A
     * library that publishes no rf (optics 27) has only the disc: 1.
     */
    public final int sfShadeFilter;
    /**
     * Optics 29: whether the compositor draws the shade rim (sf.clear rm:1: srrim > 0 on the native
     * path). A refracting card then hands its edge diffusion to it (selectDiffusion), so the light the
     * glass takes from the colour behind it is not drawn twice.
     */
    public final boolean sfShadeRim;
    /** Optics 30: whether the compositor compiles the regional tonal operator (sf.clear tm:1 or tm:2). */
    public final boolean sfShadeTonemap;
    /** Legacy capability for diagnostics only. The field path never sends a fine gain. */
    public final boolean sfShadeTonemapFine;
    public final boolean sfShadeField;

    static boolean compiledField(String state) {
        if (state == null) return false;
        boolean supported = false;
        for (String token : state.split(",")) {
            String t = token.trim();
            if (!t.startsWith("tm:")) continue;
            if (supported || !t.equals("tm:6")) return false;
            supported = true;
        }
        return supported;
    }
    /** Global foreground policy is fixed. The field kill switch selects optical identity. */
    public final boolean shadeInkOnly;
    public final boolean shadeExceptional;
    /**
     * PR 235 R5 (sfhook/struct.h): whether the running compositor compiled the shade structure operator
     * (sf.clear st:1: srstruct > 0 with shaderefract 1 and the native filter). Only then does the module
     * tag the shade panel's own blur for it (HeadsUpHooks / PanelStructTag).
     */
    public final boolean sfShadeStruct;
    /** Optics 30: whether the compositor compiles QS structural suppression (sf.clear qsst:1). */
    public final boolean sfQsStruct;
    /**
     * PR 235 R5 (debug.oulg.shadestructpanel, default on, live): with sf.clear st:1, the panel's blur in
     * the unlocked notification shade (Quick Settings collapsed) carries the operator's tag too, so the
     * panel between and around the cards gets the same structure suppression as the cards. Off: cards
     * only. Nothing changes while st:1 is absent.
     */
    public final boolean shadeStructPanel;
    /**
     * Diagnostic view of the unlocked-shade refraction (debug.oulg.shaderefractdiag, default off, live):
     * admitted cards ask the compositor (optics 27) for the diagnostic level of profile 2's strength
     * channel, which overlays the band, a grid of the sampled texture and the displacement. Reversible.
     */
    public final boolean shadeRefractDiag;
    /**
     * The compositor's profile-2 dim as configured (debug.oulg.sf.srdim, default 0.08): read only to
     * report when it differs from paneldim, the dim it continues. The library compiles the value it saw
     * at its start, so a later change shows here before it takes effect.
     */
    public final float sfShadeDim;
    /** Whether the compositor's last compiled program has the shade refraction (sr:1 in debug.oulg.sf.clear). */
    public final boolean sfShadeRefract;
    /** Compiled Clear Glass mode for heads-up (hu:&lt;n&gt; in debug.oulg.sf.clear; 0 when off or absent). */
    public final int sfHuClearMode;
    /** Compiled Clear Glass mode for keyguard (kg:&lt;n&gt; in debug.oulg.sf.clear; 0 when off or absent). */
    public final int sfKgClearMode;
    /** Compiled Clear Glass body lift for heads-up (hl:&lt;f&gt; in debug.oulg.sf.clear; 0 when off or absent). */
    public final float sfHuLift;
    /** Compiled Clear Glass body lift for keyguard (kl:&lt;f&gt; in debug.oulg.sf.clear; 0 when off or absent). */
    public final float sfKgLift;
    /** System properties for Clear Glass heads-up scrim (not yet emitted in sf.clear). */
    public final float sfHuScrim;
    public final float sfHuScrimMax;
    /** System properties for Clear Glass keyguard veil/level/dim/knee (not yet emitted in sf.clear). */
    public final float sfKgVeil;
    public final float sfKgLevel;
    public final float sfKgDim;
    public final float sfKgKnee;
    /**
     * Extra gap in dp between the header row and the title of expanded notifications
     * (debug.oulg.headergap, default 7, 0 turns it off, at most 8). Layout only: it does not touch
     * the glass. A change shows at the next measure of each notification.
     */
    public final float headerGap;
    /**
     * Minimum height in dp of a notification card (debug.oulg.cardminheight, default 80, 0 native, at
     * most 120), so single-row cards are not capsules;
     * above 0 the collapsed text may also take three lines. Layout only, applied at the next measure.
     */
    public final float cardMinHeight;
    /**
     * Corner radius in dp of notification cards (debug.oulg.cardradius, default 28.5, 0 native). The
     * hook uses at least 16 dp: a radius of 42 px or less carries no compositor tag, so no lens.
     */
    public final float cardRadius;
    /** Energy policy (docs/OULG_UI_PLAN/ENERGY_POLICY.md): 0 never pauses the glass, 1 pauses it below the limit. */
    public final int energyMode;
    /** Battery percent at or below which the glass pauses, 5-50. */
    public final int energyThreshold;
    /** Points above the limit at which the glass resumes, 2-15. */
    public final int energyHysteresis;
    /** Surface bit mask (1 pop-up, 2 lock, 4 shade, 8 quick settings, 16 live, 32 Now Bar, 64 toasts), 1-127. */
    public final int energySurfaces;
    public final boolean energyCharging;
    public final boolean energySaver;
    /** Logs main-thread time spent in the module's hooks (see {@link Perf}). */
    public final boolean perf;
    /** Enables the view-tree and window diagnostic dumps (see {@link Probe#trace}). */
    public final boolean trace;
    /** Experimental edge modes: 0 legacy, 1 premultiplied SRC_OVER, 2 PLUS x1, 3 PLUS x1.5, 4 PLUS x1.40. */
    public final int edgePremulMode;
    public final boolean edgePremulSafe;
    /** Bumped whenever any knob changes, so cached backdrop parameters are rebuilt. */
    public static volatile int generation;

    private static volatile Tuning cached;
    private static volatile long readAt;
    private static String lastLogged;
    private static volatile long configRevision = -1;
    /** Only process-lifetime listeners (SystemUI hook owners), never one listener per draw. */
    private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> changeListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    public static void onChanged(Runnable listener) {
        if (listener != null) changeListeners.addIfAbsent(listener);
    }
    /** A refresh is queued on the worker (at most one at a time). */
    private static final java.util.concurrent.atomic.AtomicBoolean refreshing = new java.util.concurrent.atomic.AtomicBoolean();
    /**
     * The refresh worker: one daemon thread, created on the first refresh after the initial read.
     * Creating an executor does not wait for its thread to start (a HandlerThread's getLooper()
     * blocks the caller until it has), so a caller on the draw path never waits for it.
     */
    private static final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "oulg-tuning");
        t.setDaemon(true);
        return t;
    });

    private Tuning() {
        String b = prop("backdrop", "auto");
        backdrop = b.equals("grid") || b.equals("off") || b.equals("capture") || b.equals("hybrid") ? b : "auto";
        profile = prop("profile", "lens").equals("snell") ? "snell" : "lens";
        // 0.24: chosen on the device on 25/10 (was 0.30); a smaller shift makes a late capture less visible.
        lens = clamp(number("lens", 0.24f), 0f, 0.45f);
        refract = clamp(number("refract", 1f), 0f, 6f);
        // 80 Hz: the rate chosen on the device with the lens band (25/10); was 60.
        rimHz = Math.round(clamp(number("rimhz", 80f), 1f, 120f));
        rimBlur = clamp(number("rimblur", 24f), 0f, 32f);
        ior = clamp(number("ior", 1.5f), 1.0f, 2.4f);
        // The node margin (2 x radius + 2) must stay inside CaptureHub's 80 px capture margin.
        blur = clamp(number("blur", 8f), 0f, 32f);
        saturation = clamp(number("sat", 1.2f), 0f, 2.5f);
        dispersion = clamp(number("disp", 0.10f), 0f, 0.5f);
        hz = Math.round(clamp(number("hz", 15f), 1f, 120f));
        keyguardHz = Math.round(clamp(number("hzkg", 5f), 1f, 120f));
        tintAlpha = Math.round(clamp(number("tint", -1f), -1f, 255f));
        semRadius = Math.round(clamp(number("semradius", 0f), -1f, 400f));
        semRadiusLens = Math.round(clamp(number("semradiuslens", 14f), -1f, 400f));
        sfLens = clamp(number("sflens", 0.55f), 0.1f, 1.2f);
        // "spatial" stopped the blur rendering on S938BXXUCZZIC (sharp backdrop in screenshots): off by default.
        semCurve = prop("semcurve", "auto");
        semAlpha = Math.round(clamp(number("semalpha", 0f), -1f, 255f));
        String shape = prop("semshape", "auto");
        shadeBlur = number("shadeblur", 1f) >= 1f;
        sfRefract = number("sfrefract", 0f) >= 1f;
        live = live(sfRefract, number("liveblur", 1f) >= 1f, backdrop);
        liveRadius = Math.round(clamp(number("liveradius", LIVE_RADIUS), 0f, 400f));
        liveShadeRadius = Math.round(clamp(number("liveshaderadius", LIVE_SHADE_RADIUS), 0f, 400f));
        liveOptics = clamp(number("liveoptics", 1f), 0f, 2f);
        liveSheen = clamp(number("livesheen", 0.02f), 0f, 0.15f);
        liveGlint = clamp(number("liveglint", 0.10f), 0f, 1f);
        shadeGlint = clamp(number("shadeglint", 0.22f), 0f, 1f);
        liveLens = number("livelens", 1f) >= 1f;
        // 40 ms: chosen on the device on 25/10 (was 50).
        lensMaxAge = Math.round(clamp(number("lensmaxage", 40f), 8f, 500f));
        lensSettle = Math.round(clamp(number("lenssettle", 100f), 0f, 3000f));
        lensTransition = Math.round(clamp(number("lenstransition", 350f), 0f, 1500f));
        lensGate = prop("lensgate", "directional").equals("conservative") ? "conservative" : "directional";
        kgBlurPath = Math.round(clamp(number("kgblurpath", 1f), 0f, 1f));
        shadeBlurPath = Math.round(clamp(number("shadeblurpath", 1f), 0f, 1f));
        huBlurPath = Math.round(clamp(number("hublurpath", 0f), 0f, 1f));
        shadeFadeCut = clamp(number("shadefadecut", 0.5f), 0f, 1f);
        huFadeCut = clamp(number("hufadecut", -1f), -1f, 1f);
        kgWinBlur = number("kgwinblur", 0f) >= 1f;
        kgBlurRadius = Math.round(clamp(number("kgblurradius", 12f), -1f, 400f));
        pillGlass = number("pillglass", 1f) >= 1f;
        pillBlur = Math.round(clamp(number("pillblur", 40f), 0f, 400f));
        kgOptics = Math.round(clamp(number("kgoptics", 1f), 0f, 1f));
        kgSharedOptics = number("kgsharedoptics", 1f) >= 1f;
        huOptics = Math.round(clamp(number("huoptics", 0f), 0f, 1f));
        float kl = number("kglens", 0.40f);
        kgLens = kl < 0f ? -1f : clamp(kl, 0.1f, 1.2f);
        int tone = Math.round(number("shadetone", 3f));
        shadeTone = tone == 1;
        shadeVeil = tone == 2;
        shadeAdaptive = tone == 3;
        shadeCap = clamp(number("shadecap", 0.55f), 0.2f, 1f);
        shadeLift = clamp(number("shadelift", 0.45f), 0f, 0.8f);
        veilMax = clamp(number("veilmax", 0.25f), 0f, 0.75f);
        shadeVeilShare = veilShare(number("shadeveilshare", 0.50f));
        styleHi = clamp(number("stylehi", 0.62f), 0.3f, 1f);
        styleLo = Math.min(styleHi, clamp(number("stylelo", 0.48f), 0.2f, 1f));
        lightGlass = clamp(number("lightglass", 0.75f), 0f, 0.95f);
        int selectedLightTone;
        try { selectedLightTone=io.github.igorcv88.oneuiliquidglass.config.Rgba.argb(prop("lighttone", "ffffff")); }
        catch(IllegalArgumentException e) { selectedLightTone=0xffffffff; }
        lightTone = selectedLightTone & 0xffffff;
        lightToneOpacity = (selectedLightTone >>> 24) / 255f;
        shadeLightGlass = clamp(number("shadelightglass", 0.18f), 0f, 0.95f);
        shadeDarkGlass = clamp(number("shadedarkglass", 0.14f), 0f, 0.95f);
        lightOutline = clamp(number("lightoutline", 0.8f), 0f, 2f);
        lightEdge = clamp(number("lightedge", 1f), 0f, 4f);
        liveDarkAlpha = Math.round(clamp(number("livedarkalpha", 20f), 0f, 255f));
        liveDarkFill = Math.round(clamp(number("livedarkfill", 0f), 0f, 255f));
        liveRim = clamp(number("liverim", 2f), 0f, 4f);
        popupLineGain = clamp(number("popuplinegain", 1.30f), 0.50f, 1.50f);
        lockscreenLineGain = clamp(number("kglinegain", 0.80f), 0.50f, 1.50f);
        shadeLineGain = clamp(number("shadelinegain", 1.30f), 0.50f, 1.50f);
        popupLineBase = lineBase(number("popuplinebase", 0f));
        lockscreenLineBase = lineBase(number("kglinebase", 0f));
        shadeLineBase = lineBase(number("shadelinebase", 0f));
        lockedShadeTone = number("lockedshadetone", 1f) >= 1f;
        shadeDiffuse = finiteClamp(number("shadediffuse", 0.10f), 0f, 0.30f, 0.10f);
        shadeDiffReach = finiteClamp(number("shadediffreach", 48f), 4f, 48f, 48f);
        shadeBodyLift = finiteClamp(number("shadebodylift", 0.25f), 0f, 2f, 0.25f);
        kgDarkAlpha = Math.round(clamp(number("kgdarkalpha", 20f), 0f, 255f));
        kgDarkFill = Math.round(clamp(number("kgdarkfill", 5f), 0f, 255f));
        kgRim = clamp(number("kgrim", 2f), 0f, 4f);
        kgGlint = clamp(number("kgglint", 0.10f), 0f, 1f);
        textSwap = number("textswap", 1f) >= 1f;
        headerTone = number("headertone", 1f) >= 1f;
        iconTone = number("icontone", 1f) >= 1f;
        iconMode = io.github.igorcv88.oneuiliquidglass.config.NotificationIconPolicy.mode(number("iconmode", 1f));
        notificationIconScale = clamp(number("iconcardsize", .76f), .40f, 1f);
        statusIconScale = clamp(number("statusiconsize", .88f), .55f, 1f);
        statusMaxIcons = Math.round(clamp(number("statusmaxicons", 0f), 0f, 10f));
        notificationIconInkMode = Math.round(clamp(number("iconinkmode", 0f), 0f, 2f));
        statusIconInkMode = Math.round(clamp(number("statusinkmode", 0f), 0f, 2f));
        notificationIconFixedInk = iconColor("iconfixedink", "ffffff");
        notificationIconLightInk = iconColor("iconlightink", "000000");
        notificationIconDarkInk = iconColor("icondarkink", "ffffff");
        statusIconFixedInk = iconColor("statusfixedink", "ffffff");
        statusIconLightInk = iconColor("statuslightink", "000000");
        statusIconDarkInk = iconColor("statusdarkink", "ffffff");
        popupTone = number("popuptone", 1f) >= 1f;
        popupLock = number("popuplock", 1f) >= 1f;
        shadeLightAdapt = number("shadelightadapt", 1f) >= 1f;
        shadeInkPrefer = number("shadeinkprefer", 1f) >= 1f;
        shadeRegionFade = number("shaderegionfade", 1f) >= 1f;
        huPolicy = number("hupolicy", 0f) >= 1f;
        shadeBodyNeutralGain = finiteClamp(number("shadebodyneutralgain", 1f), 0f, 2f, 1f);
        shadeBodyChromaGain = finiteClamp(number("shadebodychromagain", 1f), 0f, 2f, 1f);
        shadeEdgeNeutralGain = finiteClamp(number("shadeedgeneutralgain", 1f), 0f, 2f, 1f);
        shadeEdgeChromaGain = finiteClamp(number("shadeedgechromagain", 1f), 0f, 2f, 1f);
        shadeSampleMs = Math.round(Math.max(100f, Math.min(900f, number("shadesample", 250f))));
        orphanDraw = number("orphandraw", 1f) >= 1f;
        shadeLocal = number("shadelocal", 0f) >= 1f;
        panelDim = clamp(number("paneldim", 0f), 0f, 0.4f);
        shadeHdr = number("shadehdr", 1f) >= 1f;
        panelDimRampMs = Math.round(finiteClamp(number("paneldimramp", DimRamp.DEFAULT_MS), 0f, DimRamp.MAX_MS, DimRamp.DEFAULT_MS));
        panelBlurCap = Math.round(clamp(number("panelblurcap", 70f), -1f, 400f));
        mediaArt = mediaArtOpacity(prop("mediaart", ""));
        qsMediaArt = qsMediaArtOpacity(systemProp("mediaart", ""));
        panelNativeGray = number("panelnativegray", 0f) >= 1f;
        int selectedPanelColor;
        try {
            selectedPanelColor = io.github.igorcv88.oneuiliquidglass.config.Rgba.argb(prop("panelcolor", "00000000"));
        } catch (IllegalArgumentException e) { selectedPanelColor = 0; }
        panelColor = selectedPanelColor;
        qsGlint = clamp(number("qs.glint", 0f), 0f, 1f);
        shadeScaleVeil = Math.round(Math.max(0f, Math.min(255f, number("shadescaleveil", 115f))));
        sfOptics = Math.round(clamp(number("sf.optics", 0f), 0f, 1000f));
        boolean kgClear = LockedPullBlur.clear((int) number("sf.kgclear", 0f), kgLens >= 0f ? kgLens : sfLens);
        kgBody = !sfRefract || sfOptics <= 0 ? LockedPullBody.none() : kgClear
                ? LockedPullBody.clear(finiteClamp(number("sf.kcveil", 0.04f), 0f, 0.2f, 0.04f), finiteClamp(number("sf.kclevel", 0.85f), 0.1f, 0.85f, 0.85f),
                        finiteClamp(number("sf.kcknee", 0f), 0f, 0.6f, 0f), finiteClamp(number("sf.kcdim", 0f), 0f, 0.3f, 0f),
                        finiteClamp(number("sf.kclift", 0f), 0f, 2f, 0f))
                : LockedPullBody.base(finiteClamp(number("sf.kgflat", 0.50f), 0f, 1f, 0.50f), finiteClamp(number("sf.kgflatcap", 0.22f), 0f, 1f, 0.22f),
                        finiteClamp(number("sf.kglevel", 0.85f), 0f, 1f, 0.85f), finiteClamp(number("sf.kgtone", 0f), 0f, 1f, 0f),
                        finiteClamp(number("sf.kgcoredim", 0f), 0f, 1f, 0f));
        kgDisc = LockedPullBlur.disc(sfRefract && sfOptics > 0, kgClear,
                finiteClamp(number("sf.kccore", 24f), 0f, 48f, 24f), finiteClamp(number("sf.kgcore", 80f), 0f, 128f, 80f),
                finiteClamp(number("sf.kgcorecap", 48f), 0f, 128f, 48f), finiteClamp(number("sf.kgblur", 1f), 0f, 2f, 1f));
        shadeRefract = number("shaderefract", 0f) >= 1f;
        shadeRefractRadius = refractRadius(number("shaderefractradius", 0f));
        shadeCardRadius = cardRadius(number("shadecardradius", 10f));
        shadeRefractDiag = number("shaderefractdiag", 0f) >= 1f;
        sfShadeDim = finiteClamp(number("sf.srdim", 0.08f), 0f, 0.3f, 0.08f);
        String sfClearState = prop("sf.clear", "");
        sfShadeRefract = compiledShadeRefract(sfClearState);
        sfShadeFilter = compiledShadeFilter(sfClearState);
        sfShadeRim = compiledShadeRim(sfClearState);
        sfShadeTonemap = compiledShadeTonemap(sfClearState);
        sfShadeTonemapFine = compiledShadeTonemapFine(sfClearState);
        sfShadeField = compiledField(sfClearState);
        sfHuClearMode = compiledClearMode(sfClearState, "hu");
        sfKgClearMode = compiledClearMode(sfClearState, "kg");
        sfHuLift = compiledClearLift(sfClearState, "hl");
        sfKgLift = compiledClearLift(sfClearState, "kl");
        sfHuScrim = finiteClamp(sfPropertyFloat("sf.hcscrim", 0f), 0f, 0.6f, 0f);
        sfHuScrimMax = finiteClamp(sfPropertyFloat("sf.hcscrimmax", 0f), 0f, 0.8f, 0f);
        sfKgVeil = finiteClamp(sfPropertyFloat("sf.kcveil", 0.04f), 0f, 0.2f, 0.04f);
        sfKgLevel = finiteClamp(sfPropertyFloat("sf.kclevel", 0.85f), 0.1f, 0.85f, 0.85f);
        sfKgDim = finiteClamp(sfPropertyFloat("sf.kcdim", 0f), 0f, 0.3f, 0f);
        sfKgKnee = finiteClamp(sfPropertyFloat("sf.kcknee", 0f), 0f, 0.6f, 0f);
        shadeInkOnly = true;
        shadeExceptional = number("shadeexcept", KILL_SWITCH_ON) >= 1f;
        sfShadeStruct = compiledShadeStruct(sfClearState);
        sfQsStruct = compiledQsStruct(sfClearState);
        shadeStructPanel = number("shadestructpanel", 1f) >= 1f;
        headerGap = clamp(number("headergap", 7f), 0f, 8f);
        cardRadius = clamp(number("cardradius", 28.5f), 0f, 36f);
        cardMinHeight = clamp(number("cardminheight", 80f), 0f, 120f);
        energyMode = Math.round(clamp(number("energymode", 0f), 0f, 1f));
        energyThreshold = Math.round(clamp(number("energythreshold", 20f), 5f, 50f));
        energyHysteresis = Math.round(clamp(number("energyhysteresis", 5f), 2f, 15f));
        energySurfaces = Math.round(clamp(number("energysurfaces", 127f), 1f, 127f));
        energyCharging = number("energycharging", 1f) >= 1f;
        energySaver = number("energysaver", 0f) >= 1f;
        perf = number("perf", 0f) >= 1f;
        Perf.enabled = perf;
        // A persisted UI preference of trace=0 must not mask an explicit temporary root
        // diagnostic (`setprop debug.oulg.trace 1`). The snapshot provider takes precedence
        // for normal controls, but tracing is opt-in through either independent switch.
        trace = traceEnabled(number("trace", 0f) >= 1f, systemProp("trace", "0"));
        Probe.trace = trace;
        edgePremulMode = Math.max(0, Math.min(4, Math.round(number("edgepremul", 0f))));
        edgePremulSafe = edgePremulMode > 0;
        semShape = shape.equals("single") || shape.equals("path") || shape.equals("four") || shape.equals("none") ? shape : "auto";
    }

    /** clamp(value, lo, hi), or the fallback when the value is not finite. */
    static float finiteClamp(float value, float lo, float hi, float fallback) {
        return Float.isFinite(value) ? clamp(value, lo, hi) : fallback;
    }

    /** Basal outer-line light: 0-0.40, anything not finite is the default 0. */
    static float lineBase(float value) {
        return Float.isFinite(value) ? clamp(value, 0f, 0.40f) : 0f;
    }

    /** See {@link #live}. */
    static boolean live(boolean sfRefract, boolean liveBlur, String backdrop) {
        return !sfRefract && liveBlur && "auto".equals(backdrop);
    }

    static final int LIVE_RADIUS = 80, LIVE_SHADE_RADIUS = 60;
    /**
     * Blur radius of a card in LSPosed-only mode. Pop-up, shade and lockscreen overrides are
     * independent; the shade window also blurs the backdrop behind its cards.
     * A card that moves between the two (a pop-up opening the shade) ramps between the radii
     * (BackgroundBlurBridge). kgblurradius, when set, still applies to lockscreen cards.
     */
    static int livePx(int liveRadius, int liveShadeRadius, int kgBlurRadius, boolean lens, boolean keyguard) {
        if (keyguard && kgBlurRadius >= 0) return kgBlurRadius;
        return lens ? liveRadius : liveShadeRadius;
    }
    public int livePx(boolean lens, boolean keyguard) { return livePx(liveRadius, liveShadeRadius, kgBlurRadius, lens, keyguard); }

    /** Density-proportional APK blur radius using {@link DeviceProfile}; null returns baseline px. */
    public int livePx(boolean lens, boolean keyguard, DeviceProfile profile) {
        int raw = livePx(lens, keyguard);
        return profile == null ? raw : profile.scalePx(raw);
    }

    /**
     * The knobs, read again at most once a second or when the app's config changes. Reading them
     * builds a new Tuning from about a hundred properties and compares its whole description; that
     * ran on whichever thread asked first after the second elapsed, usually SystemUI's main thread
     * inside a card's pre-draw or draw. Only the first read is synchronous now: later ones are
     * queued on a worker thread and this returns the current values meanwhile, so a change applies
     * a few milliseconds later than before (generation bumps then, and cards rebuild on their next
     * pre-draw). Nothing polls while nothing asks.
     */
    public static Tuning get() {
        Tuning c = cached;
        if (c == null) {
            synchronized (Tuning.class) { if (cached == null) refresh(); }
            return cached;
        }
        long now = SystemClock.uptimeMillis();
        if ((now - readAt > 1000 || configRevision != io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision())
                && refreshing.compareAndSet(false, true)) {
            try {
                worker.execute(() -> { try { refresh(); } finally { refreshing.set(false); } });
            } catch (RuntimeException e) {
                // Rejected (never expected for an unbounded queue): no refresh is pending, so the
                // next call may queue one; the current values stay meanwhile.
                refreshing.set(false);
                Probe.log("TUNING_REFRESH_REJECTED", "error=" + e.getClass().getSimpleName());
            }
        }
        return c;
    }
    private static synchronized void refresh() {
        long started = Perf.start(Perf.TUNING);
        try {
            long revision = io.github.igorcv88.oneuiliquidglass.config.ConfigClient.revision();
            Tuning next = new Tuning();
            String line = next.toString();
            readAt = SystemClock.uptimeMillis(); configRevision = revision;
            // Unchanged values keep the published instance; a change publishes and bumps generation.
            if (!line.equals(lastLogged)) {
                lastLogged = line; cached = next; generation++;
                Probe.log("TUNING", line);
                String sources = sources();
                if (!sources.equals(lastSources)) { lastSources = sources; Probe.log("TUNING_SOURCE", sources); }
                if (!changeListeners.isEmpty()) {
                    final int publishedGeneration = generation;
                    final long publishedRevision = revision;
                    try {
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                            Probe.log("TUNING_DISPATCH", "generation=" + publishedGeneration
                                    + " revision=" + publishedRevision + " listeners=" + changeListeners.size());
                            for (Runnable listener : changeListeners) try { listener.run(); }
                            catch (RuntimeException | LinkageError e) { Probe.error("TUNING_DISPATCH_FAILED", e); }
                        });
                    } catch (RuntimeException | LinkageError e) {
                        Probe.error("TUNING_DISPATCH_FAILED", e);
                    }
                }
            }
            else if (cached == null) cached = next;
        } finally { Perf.end(Perf.TUNING, started); }
    }

    @Override public String toString() {
        return "backdrop=" + backdrop + " profile=" + profile + " lens=" + lens + " rimhz=" + rimHz + " rimblur=" + rimBlur
                + " refract=" + refract + " ior=" + ior + " blur=" + blur + " sat=" + saturation
                + " disp=" + dispersion + " hz=" + hz + " hzkg=" + keyguardHz + " tint=" + tintAlpha
                + " semradius=" + semRadius + " semradiuslens=" + semRadiusLens + " sflens=" + sfLens + " semcurve=" + semCurve + " semalpha=" + semAlpha + " semshape=" + semShape + " shadeblur=" + shadeBlur + " sfrefract=" + sfRefract + " live=" + live + " liveradius=" + liveRadius + " liveshaderadius=" + liveShadeRadius + " liveoptics=" + liveOptics + " livesheen=" + liveSheen + " liveglint=" + liveGlint + " shadeglint=" + shadeGlint + " livelens=" + liveLens + " lensmaxage=" + lensMaxAge + " lenssettle=" + lensSettle + " lensgate=" + lensGate + " lenstransition=" + lensTransition + " kgblurpath=" + kgBlurPath + " shadeblurpath=" + shadeBlurPath + " hublurpath=" + huBlurPath + " shadefadecut=" + shadeFadeCut + " hufadecut=" + huFadeCut + " kgblurradius=" + kgBlurRadius + " pillglass=" + pillGlass + " pillblur=" + pillBlur + " kgoptics=" + kgOptics + " huoptics=" + huOptics + " kglens=" + kgLens + " shadetone=" + shadeTone + " shadeveil=" + shadeVeil + " shadeadaptive=" + shadeAdaptive + " shadecap=" + shadeCap + " shadelift=" + shadeLift + " veilmax=" + veilMax + " shadeveilshare=" + shadeVeilShare + " stylelo=" + styleLo + " stylehi=" + styleHi + " lightglass=" + lightGlass + " lighttone=" + Integer.toHexString(lightTone) + " lightedge=" + lightEdge + " lightoutline=" + lightOutline + " shadelightglass=" + shadeLightGlass + " shadedarkglass=" + shadeDarkGlass + " livedarkalpha=" + liveDarkAlpha + " livedarkfill=" + liveDarkFill + " liverim=" + liveRim + " kgdarkalpha=" + kgDarkAlpha + " kgdarkfill=" + kgDarkFill + " kgrim=" + kgRim + " kgglint=" + kgGlint + " textswap=" + textSwap + " headertone=" + headerTone + " icontone=" + iconTone + " popuptone=" + popupTone + " popuplock=" + popupLock + " orphandraw=" + orphanDraw + " shadescaleveil=" + shadeScaleVeil + " shadelocal=" + shadeLocal + " paneldim=" + panelDim + " paneldimramp=" + panelDimRampMs + " shadehdr=" + shadeHdr + " panelblurcap=" + panelBlurCap + " panelnativegray=" + panelNativeGray + " panelcolor=" + Integer.toHexString(panelColor) + " sfoptics=" + sfOptics + " kgdisc=" + kgDisc + " shaderefract=" + shadeRefract + " shaderefractradius=" + shadeRefractRadius + " shadecardradius=" + shadeCardRadius + " sfshadefilter=" + sfShadeFilter + " sfshaderim=" + sfShadeRim + " shaderefractdiag=" + shadeRefractDiag + " sfshaderefract=" + sfShadeRefract + " kgwinblur=" + kgWinBlur + " headergap=" + headerGap + " cardminheight=" + cardMinHeight + " cardradius=" + cardRadius + " perf=" + perf + " trace=" + trace + " mediaart=" + mediaArt + " qsmediaart=" + qsMediaArt + " edgepremul=" + edgePremulMode
                + " iconmode=" + iconMode + " iconcardsize=" + notificationIconScale
                + " statusiconsize=" + statusIconScale + " statusmaxicons=" + statusMaxIcons
                + " iconinkmode=" + notificationIconInkMode + " statusinkmode=" + statusIconInkMode
                + " iconfixedink=" + Integer.toHexString(notificationIconFixedInk)
                + " iconlightink=" + Integer.toHexString(notificationIconLightInk)
                + " icondarkink=" + Integer.toHexString(notificationIconDarkInk)
                + " statusfixedink=" + Integer.toHexString(statusIconFixedInk)
                + " statuslightink=" + Integer.toHexString(statusIconLightInk)
                + " statusdarkink=" + Integer.toHexString(statusIconDarkInk)
                + " kgsharedoptics=" + kgSharedOptics + " popuplinegain=" + popupLineGain
                + " kglinegain=" + lockscreenLineGain + " shadelinegain=" + shadeLineGain
                + " popuplinebase=" + popupLineBase + " kglinebase=" + lockscreenLineBase + " shadelinebase=" + shadeLineBase
                + " lockedshadetone=" + lockedShadeTone + " shadediffuse=" + shadeDiffuse + " shadediffreach=" + shadeDiffReach + " shadebodylift=" + shadeBodyLift + " shadeinkonly=" + shadeInkOnly + " shadeexcept=" + shadeExceptional + " tmfine=" + sfShadeTonemapFine + " field=" + sfShadeField
                + " shadelightadapt=" + shadeLightAdapt + " shaderegionfade=" + shadeRegionFade + " shadestructpanel=" + shadeStructPanel + " sfShadeStruct=" + sfShadeStruct + " hupolicy=" + huPolicy + " shadesample=" + shadeSampleMs + " shadeinkprefer=" + shadeInkPrefer
                + " shadebodyneutralgain=" + shadeBodyNeutralGain + " shadebodychromagain=" + shadeBodyChromaGain
                + " shadeedgeneutralgain=" + shadeEdgeNeutralGain + " shadeedgechromagain=" + shadeEdgeChromaGain
                + " energymode=" + energyMode + " energythreshold=" + energyThreshold + " energyhysteresis=" + energyHysteresis
                + " energysurfaces=" + energySurfaces + " energycharging=" + energyCharging + " energysaver=" + energySaver;
    }

    /** A hex RGB value (with or without #), or the fallback. */
    static int rgb(String v, int fallback) {
        String h = v.startsWith("#") ? v.substring(1) : v;
        try { return io.github.igorcv88.oneuiliquidglass.config.Rgba.rgb(h); }
        catch (IllegalArgumentException e) { return fallback; }
    }
    private static float clamp(float v, float lo, float hi) { return Float.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo; }

    /**
     * debug.oulg.mediaart / app setting: empty or unreadable = 0.50; "0", "off", "false" or any
     * value not above 0 = native art; otherwise clamped to [0.05, 1].
     */
    public static float mediaArtOpacity(String raw) {
        return mediaArtOpacity(raw, MEDIA_ART_DEFAULT);
    }

    /** Preserve the original QS default when no debug property is set. */
    public static float qsMediaArtOpacity(String raw) {
        return mediaArtOpacity(raw, 0.25f);
    }

    private static float mediaArtOpacity(String raw, float fallback) {
        if (raw == null) return fallback;
        String s = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (s.isEmpty()) return fallback;
        if (s.equals("off") || s.equals("false")) return MEDIA_ART_NATIVE;
        float f;
        try { f = Float.parseFloat(s); } catch (NumberFormatException e) { return fallback; }
        if (Float.isNaN(f)) return fallback;
        if (f <= 0f) return MEDIA_ART_NATIVE;
        return Math.max(MEDIA_ART_MIN, Math.min(1f, f));
    }

    /**
     * Whether a debug.oulg.sf.clear state ("hu:0,kg:0,...,sr:1") reports the unlocked-shade refraction
     * compiled with the optics the module encodes for. A library before optics 26 has no sr field; one at
     * optics 26 applied a fixed srdim to every card and ignored the strength channel that selects no dim,
     * the panel's dim or the diagnostic view (optics 27): false for both, as for an absent or other value.
     */
    static boolean compiledShadeRefract(String state) {
        if (state == null) return false;
        boolean sr = false;
        int optics = -1;
        for (String raw : state.split(",")) {
            String part = raw.trim();
            if (part.equals("sr:1")) sr = true;
            else if (part.startsWith("o:")) {
                try { optics = Integer.parseInt(part.substring(2).trim()); } catch (NumberFormatException e) { optics = -1; }
            }
        }
        return sr && optics >= SHADE_REFRACT_OPTICS;
    }

    /** shaderefractradius: 0 (or invalid) automatic, 1-9 raised to 10, at most 40. */
    static int refractRadius(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v) || v < 0.5f) return 0;
        return Math.round(Math.max(10f, Math.min(40f, v)));
    }

    /** shadecardradius: negative (or invalid) the panel's radius (0 here), 0-9 raised to 10, at most 60. */
    static int cardRadius(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v) || v < 0f) return 0;
        return Math.round(Math.max(10f, Math.min(60f, v)));
    }

    /** shadeveilshare: 0.50-0.90; invalid values keep the default 0.50. */
    static float veilShare(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return 0.50f;
        return Math.max(0.50f, Math.min(0.90f, v));
    }

    /** The shade filter in a debug.oulg.sf.clear state: rf:0 native, anything else (or none) the disc, 1. */
    static int compiledShadeFilter(String state) {
        if (state == null) return 1;
        for (String raw : state.split(",")) {
            String part = raw.trim();
            if (part.equals("rf:0")) return 0;
        }
        return 1;
    }

    /** sf.clear's st:1 (PR 235 R5); absent: no structure operator compiled. */
    static boolean compiledShadeStruct(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) if (raw.trim().equals("st:1")) return true;
        return false;
    }

    /** sf.clear's qsst:1 (optics 30); absent: QS structural tag not compiled. */
    static boolean compiledQsStruct(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) if (raw.trim().equals("qsst:1")) return true;
        return false;
    }

    /** sf.clear's rm:1 (optics 29); absent (older binaries) or rm:0: no compositor rim. */
    static boolean compiledShadeRim(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) if (raw.trim().equals("rm:1")) return true;
        return false;
    }

    /** Default of a technical kill-switch read with number() but not registered as a setting. */
    private static final float KILL_SWITCH_ON = 1f;

    /** sf.clear's tm:1/tm:2 (optics 30); absent (older binaries) or tm:0: no compositor regional tone. */
    static boolean compiledShadeTonemap(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) {
            String v = raw.trim();
            if (v.equals("tm:1") || v.equals("tm:2") || v.equals("tm:3") || v.equals("tm:4") || v.equals("tm:5") || v.equals("tm:6")) return true;
        }
        return false;
    }

    /** Parses an integer Clear Glass mode token (e.g. {@code hu:1}, {@code kg:2}) from {@code sf.clear}. */
    static int compiledClearMode(String state, String key) {
        if (state == null || key == null) return 0;
        String prefix = key + ":";
        for (String raw : state.split(",")) {
            String part = raw.trim();
            if (part.startsWith(prefix)) {
                try { return Math.max(0, Integer.parseInt(part.substring(prefix.length()).trim())); }
                catch (NumberFormatException e) { return 0; }
            }
        }
        return 0;
    }

    /** Parses a compiled Clear Glass lift token (e.g. {@code hl:0.400}, {@code kl:0.040}) from {@code sf.clear}. */
    static float compiledClearLift(String state, String key) {
        if (state == null || key == null) return 0f;
        String prefix = key + ":";
        for (String raw : state.split(",")) {
            String part = raw.trim();
            if (part.startsWith(prefix)) {
                try {
                    float v = Float.parseFloat(part.substring(prefix.length()).trim());
                    return Float.isFinite(v) && v > 0f ? Math.min(BodyLift.MAX, v) : 0f;
                } catch (NumberFormatException e) { return 0f; }
            }
        }
        return 0f;
    }

    /** Effective heads-up glass luma for ink rules after compiled Clear Glass scrim and lift. */
    public float headsUpInkLuma(float rawLuma) {
        return sfRefract && sfHuClearMode > 0
                ? BodyLift.headsUpLuma(rawLuma, sfHuScrim, sfHuScrimMax, sfHuLift) : rawLuma;
    }

    /** Effective heads-up glass RGB for ink rules after compiled Clear Glass scrim and lift. */
    public void headsUpInkRgb(float[] rawRgb, float[] out) {
        if (sfRefract && sfHuClearMode > 0) BodyLift.headsUpRgb(rawRgb, sfHuScrim, sfHuScrimMax, sfHuLift, out);
        else { out[0] = rawRgb[0]; out[1] = rawRgb[1]; out[2] = rawRgb[2]; }
    }

    /** Effective keyguard glass luma for ink rules after compiled Clear Glass knee/veil/dim/lift. */
    public float keyguardInkLuma(float rawLuma) {
        return sfRefract && sfKgClearMode > 0
                ? BodyLift.keyguardLuma(rawLuma, sfKgVeil, sfKgLevel, sfKgDim, sfKgKnee, sfKgLift) : rawLuma;
    }

    private static float sfPropertyFloat(String key, float fallback) {
        String v = systemProp(key, "");
        if (v.isEmpty()) return fallback;
        try { return Float.parseFloat(v); } catch (NumberFormatException e) { return fallback; }
    }

    /**
     * sf.clear's tm:2 (PR239) or tm:3 (PR240 R3, whose slots 5..10 are tm:2's): the fine gain decode;
     * tm:1 (optics 30's coarse scale) is never sent a gain, nor is tm:4 (another semantics).
     */
    static boolean compiledShadeTonemapFine(String state) {
        if (state == null) return false;
        for (String raw : state.split(",")) {
            String v = raw.trim();
            if (v.equals("tm:2") || v.equals("tm:3")) return true;
        }
        return false;
    }


    /** The compositor optics whose profile-2 strength channel the module encodes (sfhook/refract.h). */
    public static final int SHADE_REFRACT_OPTICS = 27;

    /** PR 235 R5e: keys whose provenance the physical rounds verify (TUNING_SOURCE). */
    static final String[] SOURCED = {"panelblurcap", "shaderefractradius", "shadecardradius", "shaderefract", "shadeveilshare", "shadestructpanel",
            "paneldim", "paneldimramp", "shadehdr", "textswap"};
    private static String lastSources;

    /**
     * Where a key's effective value comes from: "app" (the app's config provider, which wins), "prop"
     * (debug.oulg.KEY, read only when the app sends no value) or "default". The R5d preflight saw
     * debug.oulg.shaderefractradius = 0 while the effective value was the app's saved 20.
     */
    public static String source(String key) {
        if (io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(key) != null) return "app";
        return systemProp(key, "").isEmpty() ? "default" : "prop";
    }

    /** key=value@source for SOURCED; an app value that hides a different raw property adds /prop=raw. */
    static String sources() {
        StringBuilder b = new StringBuilder();
        for (String key : SOURCED) {
            String app = io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(key);
            String raw = systemProp(key, "");
            if (b.length() > 0) b.append(' ');
            b.append(key).append('=').append(app != null ? app : raw.isEmpty() ? "-" : raw).append('@').append(source(key));
            if (app != null && !raw.isEmpty() && !raw.equals(app)) b.append("/prop=").append(raw);
        }
        return b.toString();
    }

    private static float number(String key, float fallback) {
        String v = prop(key, "");
        if (v.isEmpty()) return fallback;
        try { return Float.parseFloat(v); } catch (NumberFormatException e) { return fallback; }
    }

    static boolean traceEnabled(boolean configEnabled, String debugProperty) {
        return configEnabled || "1".equals(debugProperty);
    }

    private static int iconColor(String key, String fallback) {
        try {
            return io.github.igorcv88.oneuiliquidglass.config.Rgba.argb(prop(key, fallback)) | 0xff000000;
        } catch (IllegalArgumentException e) {
            return io.github.igorcv88.oneuiliquidglass.config.Rgba.argb(fallback);
        }
    }

    private static String prop(String key, String fallback) {
        String override = io.github.igorcv88.oneuiliquidglass.config.ConfigClient.override(key);
        if (override != null) return override;
        return systemProp(key, fallback);
    }

    /** Read the helper's current status directly in the isolated Quick Tools process. */
    public static boolean quickToolsCompositorReady() {
        try {
            return "1".equals(systemProp("sfrefract", ""))
                    && Integer.parseInt(systemProp("sf.optics", "0")) >= 20;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String systemProp(String key, String fallback) {
        try {
            java.lang.reflect.Method get = sysGet;
            if (get == null) sysGet = get = Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class);
            Object v = get.invoke(null, "debug.oulg." + key, fallback);
            return v == null ? fallback : ((String) v).trim();
        } catch (ReflectiveOperationException | RuntimeException e) { return fallback; }
    }
    /** SystemProperties.get(String, String), looked up once instead of once per property per read. */
    private static volatile java.lang.reflect.Method sysGet;
}
