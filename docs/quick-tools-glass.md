# Quick Tools — implementation plan and device evidence

## Scope
Add Liquid Glass to One Hand Operation+ Quick Tools only, initially the outer panel. Use the approved Now Bar material as a visual reference, not the Now Bar-specific geometry/tag protocol. Keep native controls, icons, slider gestures, media actions, panel placement, opening/closing animations and Theme Park behavior. Consider the inner media container independently only if its ownership and visual result justify it. No glass on individual control buttons by default.

## Device evidence
Source: OULG_QuickTools_20261205_181627.tar.gz; all 47 manifest hashes verified. Captured with Quick Tools opened over Termux on S25 Ultra DZIF / Android 17.
- Package/process: com.samsung.android.sidegesturepad, versionName 9.4.23.0, versionCode 942300000, PID 6170, UID 10470.
- Window title: ThumbsUpControlPanel, type 2280, translucent, full-screen 1440 x 3120. Gesture handles are separate ThumbsUpHandler_L/R windows (type 2601).
- WindowManagerGlobal#addView reports com.samsung.android.sidegesturepad.controlpanel.SGPControlPanelView, caller w5.f.c / w5.f.V. The same view identity d132993 is removed and reattached with different ViewRootImpl/layer instances.
- SurfaceFlinger reports a single native panel blur region, 852 x 1186 px, radius 128, four corner radii 81, identity color curve, no BGCA or gradient. Samples 0003–0009: [124,686,976,1872]; 0010–0011: [124,420,976,1606]; 0012: [124,410,976,1596]. The region is absent with the panel closed. The full-window bounds are NOT the panel bounds.
- PID 6170 logs BackgroundBlurDrawable#getBlurRegionsCopyForRT, size 1, including opening and closing frames. SF shows actual blur on VRI-ThumbsUpControlPanel, so live compositor blur is feasible in this process. These observations do not identify the exact child view, setter or ownership of the drawable; do not infer it from full-screen root size.
- Native app binary was NOT included: pm/cmd package failed with Failed transaction (2147483646), apk_paths.txt empty. dumpsys package succeeded and identifies codePath /data/app/~~_keHDYy2Ezy6wh7He2uAFg==/com.samsung.android.sidegesturepad-SCGqNMiArGARCKLj_FkTOQ==, splits=[base]. Obtain base.apk directly from that path for local ABI/layout inspection, without repeating the dynamic collection.

## Implementation
1. Inspect the actual APK and resources with JADX/apktool. Identify SGPControlPanelView construction, the panel background host, native blur creation and setters, and the real animation/attach lifecycle. Identify whether the media group is a separate drawable/container. Use exact class/resource identities where possible; fail closed if unsupported.
2. Add an isolated LSPosed scope/entry for the exact One Hand Operation+ package/process. SystemUIEntry currently admits only SystemUI and the Dressroom clock path. Do not initialize the SystemUI notification/clock hooks or energy governor in this app. Ensure configuration respects the module master switch and any new setting using an appropriately restricted read path; do not expose a general provider snapshot to arbitrary callers. Consider an explicit per-surface flag consistent with existing settings architecture.
3. Prefer reusing the native region and replacing only its material if the real ABI permits; otherwise use BackgroundBlurBridge and existing optical rendering infrastructure on the exact panel host. Do not apply blur to the entire SGPControlPanelView or the gesture handle windows. Preserve native background and restore it on disable/failure/detach. Avoid double blur and duplicate contour; don't remove the native background before the replacement is ready. Keep child views and interaction unchanged.
4. Preserve the validated Optics 17 behavior and isolate new tagging/admission if needed. This panel's aspect and radius differ from Now Bar. Do not reuse the Now Bar-specific carrier blindly. Evaluate the appropriate existing profile or a dedicated route based on the optical objective. Validate actual submitted geometry through animations, including independent bounds and radius changes, to avoid the previous Now Bar defect. No new global changes without demonstrated necessity.
5. Tests: scoped admission, unsupported ABI fallback, lifecycle and restoration, geometry/alpha/region continuity, master switch, no impact on existing surfaces. Run complete CI and produce signed APK with 24h retention. If scope changes, document enabling OHO+ in LSPosed and restarting that process.

## Physical acceptance
One short manual validation: open Quick Tools on light and dark underlying content, move/adjust a control, close/reopen. Check that the outer panel has live blur, refraction and illumination consistent with the approved module appearance, no flashes/ghosts, no full-screen blur, and all native interactions still work. Media container only if changed. No repeat tests of already approved Now Bar, HDR, clock or lock shortcuts unless shared code is changed and a concrete regression risk needs a targeted check.

Status: evidence and plan; native background ownership verified in the APK (see below). This is a draft PR. No merge before physical approval.

## APK ABI verified — 2026-12-05
User supplied OneHandOperationPlus.apk, SHA-256 80afae1bceaf4016bb95e07bd7c56464a5c647619ac9682a1e7d8cd1fd9910a2. ZIP integrity passed. Inspected actual DEX instruction stream, binary resource table and binary layout (JADX unavailable in inspection environment).
- Exact class com.samsung.android.sidegesturepad.controlpanel.SGPControlPanelView extends FrameLayout.
- e()V logs "updateBlurBackground() bg=0x". When s6.d.g is true, finds R.id.controller_container (0x7f0900ef), creates SemBlurInfo.Builder(0), calls setBackgroundColor(J), setBackgroundCornerRadius(resources.getDimensionPixelSize(0x7f070071, control_panel_radius)), build(), then ViewGroup.semSetBlurInfo(info). No explicit setRadius in this method; native default measured 128 px. Then calls ((GradientDrawable)n.getBackground()).setStroke(F,E). n.setVisibility(2) follows conditional block; do not infer visibility semantics without actual Android build.
- a(Context,z5.i) initializes I/J/E/H and binds n = findViewById(background_stroke 0x7f090081), then calls e(). c(int,Point,Point) binds m=controller_container, q=brightness_container, r=media_volume_container, s=volume_container; recomputes J/E/H and calls e() on color changes. c() explicitly casts m.getBackground() AND r.getBackground() to GradientDrawable and mutates color/stroke, so replacing either background with GlassDrawable/LiveGlassDrawable would risk ClassCastException.
- Binary layout res/fT.xml confirms full-screen SGPControlPanelView with one FrameLayout controller_container (background drawable 0x7f0800a9); nested vertical LinearLayout with brightness_container, media_volume_container (own drawable 0x7f0800ac), GridView, and background_stroke FrameLayout (drawable 0x7f0800aa) above them. Native foreground/buttons remain untouched.
- c() sets m.x/y, alpha=0, scaleX/Y, requests layout, then ViewPropertyAnimator scaleX/Y, alpha=1, duration 200 ms via w5.e.e(animator,200). Thus blur region geometry/alpha is transformed. Verify the physical blur during these frames using actual transaction data, not only ideal proportional geometry. Avoid assuming the Now Bar absolute tag can encode this panel (different shape/aspect).
- onAttachedToWindow/onDraw only delegate to super. Hook actual e()/c() or the exact native builder/setter scope; prefer native region ownership and non-destructive background adjustments. Do not replace GradientDrawable types. Native border suppression, if necessary, must be coordinated with successful optical drawing and preserve native fallback.
- SystemUIEntry currently rejects OHO+; arrays.xml xposed_scope contains only SystemUI and Dressroom. ConfigProvider authorizes SystemUI/app UID and a clock-only system-image Dressroom snapshot. OHO+ is a separate user-installed APK; use a narrowly authorized read path for master/Quick Tools config or LSPosed preferences, fail native if unreadable, no full SystemUI config/energy worker in OHO+. User must enable OHO+ in LSPosed and restart its process for tests.
- The attached APK and prior dynamic collection are not committed (private installed app binary/logs). No runtime code yet. Proceed with isolated implementation in this draft, using these confirmed owners and the supplied APK.

## Optics 19 · physical failure and correction

The Optics 18 capture verifies the PR APK, compositor marker and library mapping. The final region
was 852 × 1186 px with blur radius 128, alpha 1 and eight corners at 80.802307 px. In the native
builder the 24.5 dp resource resolves to 74 local px. The logged presentation scale of 1.0919231
explains the complete transaction. Comparing the local builder argument to 81 skipped the tag.

The window dump calls the layer `DEVICE (hybrid)` and also lists its blur region separately.
Termux and the IME are client layers. CircularRRectClip rewrites 308 and 311 compiled in the same
SurfaceFlinger generation. These lines describe layer composition and shader compilation, and
cannot attribute a shader draw to the Quick Tools region.

The e() hook now checks the dimension resolved in the panel's current resources. The 9/8
multiplier produces a local carrier of 83.25 px in the captured configuration and a submitted
radius of about 90.90 px at rest. The native transform applies to both the radius and bounds.
FillRRect, circular clip and elliptical clip recover the profile-1 field radius by multiplying
the carrier by 8/9. The geometry guard uses the radius relative to the half-width and allows
small independent dimension changes while the radius stays fixed. The mask uses the slightly
larger carrier corners. The alpha, tint, blur radius, placement, and lifecycle remain native.

The APK remains scoped to the verified version and exact Quick Tools window. Logcat reports
`QUICK_TOOLS_INSTALL` when the hooks are registered and `QUICK_TOOLS_REGION` when the panel's
eligibility or emitted carrier changes. That line includes gate, local sizes, outer/media
drawable fill and stroke visibility. The supplied capture reported native tint 0x00234b60
(alpha 0) and stroke 0x80489bc6 (alpha 128), with Theme Park off. The stroke can cover part of
the rim. The independent media fill can cover the material locally. Both are kept for
the first physical comparison with a verified carrier.

For a physical comparison, load Optics 19 and confirm `tagged=true radiusLocal=74
carrierLocal=83.25` at the captured density. Check the submitted radius and record the panel
opening and closing over a high-contrast background. If attribution is still needed,
the existing compile-time `sf.debug=1` colors tagged FillRRect magenta, circular clip cyan
and the Quick Tools elliptical clip yellow. A visible debug color confirms a draw selected
that branch. Shader compilation logs and HWC classification alone cannot do so.

Headless GLES replays resource rounding, the captured scale and bounds, additional densities
and scales, independent bounds rounding, paint alpha where supplied, and return to rest.
It verifies the Quick Tools field against an explicit profile-1 reference and checks stock
inputs against the same shaders with the Quick Tools branch disabled.

## Optics 20 · body and edge

The Optics 19 physical image shows the outer and media backgrounds as dark panes with cyan
outlines. The native 128 px blur predates the module. The image contains no shader attribution
marker, so it cannot establish whether the shader did not run or whether it sampled a texture
whose contrast had already been blurred away. The previous `DEVICE (hybrid)` dump is consistent
with the panel buffer being device-composited while the underlying blur is handled separately.
It does not establish which program supplies its pixels.

The verified native builder now requests a 32 px input blur only for the tagged region. The
Quick Tools branch keeps the Now Bar's profile-1 bevel and light, uses 0.50 refraction strength,
adds a 7% body lens, and ramps its own blur from 4 px at the rim to 27 px inside. The decoder
still uses the scaled carrier/width ratio. No global HWC or compositor property changes.

A drawable overlay on `controller_container` draws the same AGSL optical edge as the Now Bar.
It follows the host bounds, transform and fade without affecting input. The original stroke
drawable is set to alpha zero. The outer and media fills retain their GradientDrawables,
with alpha capped at 46/255 and 109/255 respectively. Samsung's `c()` also writes strokes
into the fill drawables. For those two exact drawable instances the draw hook zeroes their
stroke paint alpha and restores it afterward; the native style setters remain in control. The
media group shares the outer region, so it keeps a subdued grouping fill and does not get a second blur. Original
drawable opacity is restored when the lease is dropped or the view detaches.

Device validation: capture the same high-contrast scene in motion with Optics 20. Look for
`QUICK_TOOLS_REGION` (tag and requested radius), `QUICK_TOOLS_FILLS` (native to effective
alpha), `QUICK_TOOLS_EDGE_DRAW` (app-side optical draw), and actual submitted SF radius 32.
These signals are independent of the compositor's debug color. If refraction is still absent,
use `sf.debug=1` to identify the RenderEngine program and compare the same scene with hardware
overlays enabled and temporarily disabled. A tint present only with overlays disabled would
isolate a composition-routing difference. The app-side edge alone is not evidence of backdrop
displacement.
