# Native Clock Depth Effect — feasibility audit (DZIF)

Status: implemented in the seventh round (see "Implementation" at the end); the audit below is kept as written.

Goal: the native clock may overlap the wallpaper subject, and only the clock pixels that should sit behind the subject are hidden. Three behaviours are preserved: Samsung's own adaptation (stretch_ui avoidance), adaptation with partial overlap, and manual expansion.

## Contracts confirmed in the DZIF APKs (decompiled here)

| Contract | Where | What it gives |
| --- | --- | --- |
| `WallpaperManager.semGetWallpaperBackgroundRegion(int which, int userId, String sceneId, int rotation)` → `Bundle` | AOD `aod.d26.C` (reflection wrapper; `FLAG_DISPLAY_PHONE=4`, `FLAG_DISPLAY_SUB=16`, `FLAG_MODE_MASK=60`) | `bundle.getParcelable("background_region")` → `android.graphics.Region` (read in `aod.w06.B`). The same call is used in `aod.t68` for `expand_offset_x` / `expand_offset_y` (`WallpaperExpandInfo`: Left/Right/Top/None). |
| `WallpaperManager.semGetWallpaperSceneId(int which, int userId)` → `String` | AOD `aod.vu2` (`GetWallpaperSceneIdUseCase[stretch_ui]`), also present in SystemUI and Dressroom | Scene key for region caches and stale-scene checks (`runStretchMeasureProcess: skip stale scene before save`). |
| `WallpaperBgRegionProvider[clock_position]` | AOD `aod.k49` (+ cache clear in `aod.w49`) | Region cache keyed by `sceneId:rotation:which:WxH`; evicts a cached Region whose bounds no longer match the display `SizeF`, so the region lives in display-size space. |
| `WallpaperRegionRepositoryImpl_<category>[stretch_ui]` | AOD `aod.g59` | Holds the `WallpaperManager` used by the region/expand calls per clock category. |
| `GetClockMovableAreaRegionUseCase[clock_position]` | AOD `aod.bt2` | Movable area, shortcut area and widget container exclusions for the clock: the lock-screen constraints the effect must respect. |
| `RunStretchMeasureProcessUseCase` / `runStretchMeasureProcess` | AOD `aod.fa6`, `aod.rt2` | Feeds `background_region` and the expand info into `PositionSuggestionConfig` (region, movable area, size constraints, stretch data); the suggester resizes/moves the clock to avoid the subject. |
| `ObjectCaptureProvider.getInstance(Context)` → `ObjectCapture` | Dressroom `com.samsung.android.app.sdk.deepsky.objectcapture` (deepsky SDK 8.5.13; SRIB or ArcSoft backend) | `MaskedObjectResult(isCaptured, maskedObject: Bitmap, mask: int[], boundingBox: Rect, ...)`, `ObjectInfo(objBitmap, boundRect)`. Runs in the Dressroom process, not SystemUI. |

Not confirmed here: the Region's granularity on device (rectangle runs per row or coarse blocks); whether `background_region` is the subject's complement at pixel or block resolution; the exact display/crop transform for non-default crops. The AOD logs `[PRINT_REGION]` from `WallpaperBgRegionProvider`, which gives that evidence on device without new code.

## Reference: BlueOutside/Dressroom-Advanced (external, read, not imported)

`docs/research/ONE_UI_DEPTH_DEEP_DIVE.md` and `DEPTH_RESEARCH.md` reach the same conclusion: One UI uses the region for stretch_ui avoidance, not z-depth. They describe their subject mask as a union of non-zero runs of the ObjectCapture bitmap, in wallpaper-source space, which still needs crop/scale mapping. Their claim that the Region is "coarse" and "too jagged" for hairline edges is plausible but unverified on this firmware.

## Proposed architecture (separated)

1. **Segmentation** (`DepthMask`): primary source `semGetWallpaperBackgroundRegion` for the current `sceneId` (native, no model). Subject = display bounds minus background region. Optional second source: the deepsky SDK mask, which needs a Dressroom-side producer and IPC; out of scope until the native Region is measured. No mask, or a stale sceneId, means native fallback.
2. **Expansion**: unchanged native paths. *Samsung adaptation* keeps stretch_ui. *Partial overlap* lets the native stretch run without the subject region, and the occlusion hides what overlaps. *Manual* keeps the editor heights. Selection is a module setting; Samsung's persisted values are not edited.
3. **Composition** (occlusion, no overlay, no wallpaper copy):
   - For each digit slot, `canvas.clipOutPath(subject)` around the whole `NonePaddingTextView.onDraw` transaction (the begin/end hooks already wrap every pass). Shadow pass, body (fill, glass refraction and bevel), outline and the stroked path are all clipped together.
   - The Samsung blur host (`SemBlurInfo` path from `tx0`/`cq0`) gets the same subject subtracted from its glyph-path union, so no blur residue remains on the subject.
   - The subject path is mapped with the same placement the GlyphGlass backdrop uses (`surfaceOrigin`, display ← window ← glyph-local, crop/fit from the native engine). It follows burn-in SelfMove and keyguard zoom by being re-applied per draw.
   - Legibility guard: if more than a set fraction of a digit would be hidden, or notifications or other lock-screen components overlap, fall back to the native avoidance.

## Next steps (after glass is confirmed on device)

1. Log the native Region once per sceneId (bounds, rect count, display size) to measure granularity. Bounded, no pixels.
2. Implement the `DepthMask` cache keyed by sceneId and display size, plus the clipOut composition with host tests on synthetic regions: the clip affects fill, glass, shadow and outline together, and fallback is native.
3. Wire the blur-host subtraction and the three behaviour modes on the Clock page.

## Implementation (seventh round)

Flag `surface.clock.depth.enabled` (opt-in, keyguard energy bit). Toggle on the Clock page. It works with Samsung fonts and with the adaptive font, with or without Liquid Glass.

- **Segmentation** (`DepthSource`). A worker calls `semGetWallpaperSceneId(FLAG_LOCK, user)`, then `semGetWallpaperBackgroundRegion(which, user, sceneId, rotation)`. `which` is tried as `FLAG_LOCK`, then `FLAG_LOCK|FLAG_DISPLAY_PHONE`. The work runs once per identity (scene, display size, rotation), checked at most once per second from a draw, and is reused until that identity changes. A region whose bounds are not the display is rejected (`regionSize`), as are a missing region (`noRegion`) and an empty subject (`noSubject`). Rejection means native drawing. The log holds geometry only: scene hash, rectangle count, subject bounds, and whether ObjectCapture is present. ObjectCapture is only probed, because the deepsky SDK runs in the Dressroom process and this build has no IPC producer.
- **Solver** (`DepthMask.relax`, hook on the same framework method, SystemUI callers only, module's own query excluded). The top 30 % of the subject becomes background, so the stretch solver can grow the figures over the top of the subject, and the rest of the subject remains an obstacle. That bounds the overlap. Region bounds stay the display, so the AOD's cache size check passes. The AOD caches regions per scene, so a toggle reaches the solver at the next scene measurement (wallpaper change or SystemUI restart). Off: the native bundle is returned untouched.
- **Occlusion**:
  - `clipOutPath(subject)` wraps `ClockNonePaddingTextView.onDraw`, the whole slot transaction. Shadow pass, body pass, fill, glass refraction and rim, and the outline are clipped together.
  - The subject (display px) is mapped into the slot with the slot's view-to-display transform: `transformMatrixToGlobal`, then the window position. That is the transform the glass backdrop uses.
  - The pre-draw listener re-records a depth slot when that transform moves, so the clip follows translations, scales and expansion.
- **Blur**: `getPathForBlur()` returns a new path minus the subject, so Samsung's SemBlur host leaves no blur on it. The native path object is not mutated. Samsung decides when to re-apply its blur, so a mask that arrives after the blur was built takes effect at Samsung's next blur pass.
- **Legibility**: a slot whose box would be more than 55 % hidden is drawn whole and logged `CLOCK_DEPTH_LEGIBILITY`.
- **Off**: there is no clip, no path change and no solver change. Tracking state is cleared on the next invalidation.

Not done:
- Wallpaper zoom during unlock is not applied to the mask. Glass is also rejected while zooming.
- The Region's on-device granularity is still unmeasured. `CLOCK_DEPTH_MASK` logs the rectangle count.

Tests: `DepthMaskTest` (subject complement, solver band and bounds, legibility fraction, alignment through translation/scale/singular transforms, partial occlusion of fill and shadow, blur path subtraction without mutation), `ClockContractTest` (opt-in, energy), `ControlMatrixTest`.

## Eighth round correction

The seventh-round device log showed `background_region` as 8 rectangles, whose complement covered almost the whole display. It is a placement region, not a subject silhouette. Using it as the mask hid every glyph, and the legibility guard drew them whole. The mask now comes from Samsung ObjectCapture in the Dressroom process (`DepthProducer`, `DepthSource`), and the solver change is limited to `aod.k49`. Details are in `physical-retest.md`, eighth round.

## Round 17 — height with Depth, and the landscape layer

Read in AOD 8.9.67.3 / Dressroom 3.0.10.38, decompiled with JADX 1.5.7 (owner's permission; output kept outside the repo). "Confirmed" = read in the decompiled code; "inferred" = not yet seen on the device.

### Solver contract (confirmed)

| Step | Class / method | What it does |
| --- | --- | --- |
| Region | `aod.bt2.b(sceneId, category, rt0, Region bg, float scale)` (GetClockMovableAreaRegionUseCase) | `bg − exclusive`, exclusive = display − [movable area from `defaultRects[0].top·scale` down to `bottom − (rt0.c + rt0.e)·scale − widgetContainer`] ∪ shortcut area (inset). Called only from stretch measurement (`ws3`/`ys3` lock, `rt2`/`lp7` sub-launcher, `vr3`/`fu3`). |
| Solve | `aod.fa6.a` → `aod.o97.a(region, min/max/default)` | Column of `maxRects` fully free (`vi1.E` = height of the first run of `rect ∩ region`) → `FULL_STRETCHED` = `maxRects`; else per digit `min(free, max)` or the min rect; any digit at min → default rects (`DEFAULT_NO_SPACE` / `PARTIALLY_NO_SPACE_PARTIALLY_STRETCHED`). |
| Heights | `aod.ee5.calculateStretchHeightList` | `(result.h − pad·scale) / (min.h − pad·scale)`; then `qn1.X` per clock type. |
| Ceiling | `StretchMeasureData.maxRects` via `ee5.getStretchMeasureData(offset, scale, gravity)` | The clock's own max-height rects, placed at the clock position. |
| Editor | Dressroom `p8.h0` (EditorStretchAreaMediatorImpl), `mb.d` / `mb.c` pipelines of `ql.c` stages, `mb.b` case 4 = same algorithm | Result → `vo.t` (ApplyStretchResultUseCase): `ClockStretchData.setFontHeight/FontHeightRects`, and the region into `PositionSuggestionData.regionValue`. Requires `ClockData.stretchEnabled`. |

Answers to the round-17 questions: (1) heights are result/min height ratios; the ceiling is `maxRects`, then the region (confirmed). (2) The Depth layout capped at the envelope of `bt2`'s output (confirmed in code; device log pending). (3) The editor measures in Dressroom's own pipeline, from the editor's object region (source inferred: its own object detection) or Samsung's `BgRegion`, cropped, minus its exclusive region (confirmed). (4) Manual vertical expansion: not found as a separate control in the code read; the editor's heights come from this solver (inferred: no vertical drag exists that Depth disables).

Implemented: see `physical-retest.md`, rounds 17 and 17b.

Correction (17b), confirmed in code:
- The `bt2` region is not stretch-only. `vr3` also passes it to `PositionSuggestionConfig.setRegion`.
- In the editor, the StretchMeasure input is stored as `regionValue` (`vo.t`).
- Round 17 changed both semantics.
- 17b changes only the solver's input and keeps both regions as Samsung made them.

### ObjectCapture engine (17b, confirmed in code)

| Element | Contract |
| --- | --- |
| `SribObjectCaptureImpl` | Static `CLASS_LOCK` and static `AtomicBoolean IS_INIT_STATE`. `init()` holds `CLASS_LOCK`, and if the flag is set it returns ("already init state"). `release()` holds `CLASS_LOCK` and does `if (IS_INIT_STATE.getAndSet(false)) native release`. `capture()` checks the flag outside the lock, then runs `Execute` under `CLASS_LOCK`. |
| `ObjectCaptureProvider.getInstance` | A new implementation object per call; the state above is shared by the whole process. |
| Samsung `GetObjectProcess` (`d7.g.k`, `d7.d`) | Its own `l.f` "initialized" flag; it skips `init()` when set, and `release()` clears it. |
| `objectRegion` (`d7.m.n`) | Run-length Region of the cut-out's non-zero pixels plus `boundRect` origin. Binary; capture-image space. |
| `setObjectRegion` (`p8.h0.j`) | Receives that same Region object (`q7.i0`, MultiplePreviewController). |

### Landscape layer (item 3, P0 local part)

- No segmentation model in SpriteWallpaper (wallpaper.live), AOD, clockpackage or SystemUI APKs (entry names only).
- Dressroom: `V-1.0.15_0015.tflite`, `object_detection_model.tflite`, `saliency_detection_model.tflite`, `nanodet/*.ort`, DVS (`srib.vizinsight.dvs`, touch/object segmentation). No sky/landscape segmenter.
- Candidate for route S (confirmed as an API, semantics inferred): the system Vision Extension framework client `com.samsung.android.vexfwk.sdk` inside Dressroom. `VexFwkPortraitBokehEffect` accepts `VexFwkBokehEffectFeature.SEGMENTATION_MAP_OUTPUT` and returns a segmentation map with `VexFwkMetadataKey.SEGMENT_CATEGORY_MAP` (`Map<Integer,String>`). Which categories exist (sky? background? person only?) must be read on the device. `VexFwkHumanSegmentor` gives a person mask only.
- The weather effect's segmenter is in another component; `find_scene_segmentation_termux.sh` lists candidates on the device.


## Round 17b — notifications: where the keyguard stack is placed (read only, not implemented)

Read in the decompiled SystemUI of the same firmware.
- Confirmed in code:
  - The keyguard stack's top is a real layout input: `NotificationStackScrollLayout.updateStackPosition` sets `AmbientState.mStackY` from `getTopPadding()`.
  - `NotificationPanelViewController` computes that padding from `KeyguardClockPositionAlgorithm.getLockscreenNotifPadding()`, falling back to `Result.stackScrollerPadding`.
  - On Samsung, `getLockscreenNotifPadding()` is `FaceWidgetPositionAlgorithmWrapper.getLockscreenNotifPadding()`, which returns `PluginSecKeyguardClockPositionAlgorithm.getMinStackScrollerPadding()` (the face-widget plugin's clock bottom).
  - The stack's own height for N rows comes from `NotificationStackSizeCalculator.computeHeight(stack, maxNotifs, shelfHeight)`.
- Inferred plan for the "Inferior" mode:
  - Return `max(native, bottomLimit − computeHeight(shown))` from that padding. `bottomLimit` would be the space Samsung already reserves above the bottom area and shortcuts.
  - The stack would then lay out at the bottom through SystemUI's own position. No `translationY` per card; the wallpaper crop is untouched.
- Constraints to verify before any code:
  - Heads-up and pulsing use `mHeadsUpInset` (bypass and pulse branches), not this padding.
  - The expanded shade uses `stackScrollerPaddingExpanded`.
  - Calls, alarms, auth and Live Activities each have their own containers.
  - `KEYGUARD_DCM_LIVE_UX` adds a mascot offset.
- Next step: a device log of `getLockscreenNotifPadding`, `computeHeight` and the space values with 0, 1, 3 and 6 notifications. Then implement Samsung / Inferior; Adaptativo only after that.

## Round 17b — landscape layer

No change since round 17: the VexFwk route (`VexFwkPortraitBokehEffect`, `SEGMENTATION_MAP_OUTPUT`, `SEGMENT_CATEGORY_MAP`) waits for the device P0 (`find_scene_segmentation_termux.sh`). SegFormer B0 and Depth Anything V2 Small are not evaluated yet (license, size and latency first). The same engine-ownership rule applies to any Dressroom engine reused.
