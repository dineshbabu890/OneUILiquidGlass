# Unlocked Notification Shade: refractive material (stages A and A2)

Status: experimental. Off by default and off in the compositor. Not approved physically: round A was
rejected (refraction barely perceptible, shade lighting instability back). Stage A2 (section 7) fixes
the causes found and adds an unambiguous execution proof; stage B is not started. Stacked on
PR #230 (`diag/qs-detail-system-dialogs` at `bbc49d6`). It does not change any global control, preset,
`panelblurcap` (reference 40) or `paneldim` (0.08).

## 1. Route actually used today (audit)

The audit covered `SemBlurBridge`, `BackgroundBlurBridge`, `GlassDrawable`, `HeadsUpHooks`, `Tuning`,
`ShadePerceptualPolicy`, `sfhook/refract.h` and `sfhook/oulg_sf.c`.

- **Card material.** With the compositor present, a Shade notification card on the unlocked Shade is a
  Samsung `SemBlurInfo` background-blur region. SystemUI submits it and `SemBlurBridge` drives it. The
  module's `GlassDrawable` draws illumination (body, hairline, diffusion) above it in the app layer.
  Lens profiles 0/1/3 tag only heads-up, keyguard and pill surfaces. A Shade card is untagged unless
  `shadetone=1` (profile 2 tone map, no lens).
- **Composition order** (one SurfaceFlinger/RenderEngine frame):
  1. app layers under the Shade
  2. the panel background-blur region (`panelblurcap` 40), filled with `paneldim` color 0x14000000
  3. each card region
  4. SystemUI's card content and the module's illumination
- **Backdrop source.** Card regions and the panel region sample the *same* input: the composited
  layers below the Shade window, which is the live app. A card region does **not** read the panel
  blur's output. Blur therefore does not accumulate between panel and cards. The panel's 0x14000000
  fill is absent inside a card region; `srdim` (below) carries it over.
- **Radius 0 and small radii.** Below a 10 px region radius, RenderEngine's Kawase path cross-fades
  the blurred texture with the unblurred input. That makes two image reads with a mix, so a rewritten
  sampler would refract only one of the two images. A region at 0 px contributes its shape and fill,
  not filtering. **The requested radius is not the effective filtering**, which is why the refractive
  route forces a radius of at least 10 (default 12).
- **Live, no capture.** The route reads the RenderEngine input every frame. It uses no wallpaper and
  no static capture.

## 2. What this PR adds

### Compositor (`sfhook/refract.h`, `oulg_sf.c`, optics 26)

`debug.oulg.sf.shaderefract=1` recompiles profile 2 (tag band 0.05–0.20) as a refractive material.
With `shaderefract=0` the generated GLSL is byte-identical to optics 25. `inactive_identity_check.sh`
checks this for every `sr*` key, the debug modes 0–4, the synthetic dumps and the dzif dumps.

- **Field.** This is the Clear Glass slab field (`OULG_FS_CLEAR_FIELD_FMT`) instantiated as
  `oulg_clear2`. It combines a paraxial body dome (`srbody`) with a stronger peripheral band
  (`srband` × corner radius, amplitude `sramp`). The amplitude is capped at
  `A = min(sramp, (0.75 − srbody)/1.5)`, so the radial Jacobian stays ≥ 0.25: no fold, and
  magnification is at most 4×. At the defaults the field has σ ∈ [0.25, 1], det > 0 and a peak
  magnification of 1.92×. `shade_field_check.py` verifies this on the drawn domain with a CPU twin.
- **Filtering.** `oulg_shade()` is a 32-tap B-spline. It mixes into the original disc by the field's
  blur weight: `sredge` px at the rim and `srcore` px after the band. This filtering exists because
  the region radius is forced down to 12 px, and at 12 px a card body would otherwise be visibly
  sharper than the 40 px panel around it. It is not intended as blur on top of the panel. The 44 px
  default is derived from σ ≈ 0.577·r + 0.5 (Kawase ↔ Gaussian). That equivalence is an
  **unverified estimate**: it needs the physical comparison in stage 01 vs 02.
- **Color.** Optics 26: `rgb × (1 − srdim)` on every card. **Superseded in optics 27** (section 7.3):
  the gain applies only while the panel itself is dimmed.
- **Light ownership.** `srlight` defaults to 0, and profile 2's diffusion is 0. Illumination stays with
  `GlassDrawable`, so no compositor light is added twice. Stage B recalibrates light.
- **Published state.** `debug.oulg.sf.clear` gains `,sr:<mode>`. A `SHADE_REFRACT_OPTICS` log line
  carries the effective parameters.

### Module (`SemBlurBridge`, `BackgroundBlurBridge`, `HeadsUpHooks`, `Tuning`)

`debug.oulg.shaderefract=1` tags a card with profile 2 only when **every** one of these holds. The
first unmet condition is logged as the reason in `SHADE_REFRACT_ROUTE`, with path, tag, radius and
profile.

| reason | condition |
|---|---|
| `off` | module switch 0 |
| `noCompositor` | `sfrefract` not active |
| `notCompiled` | `debug.oulg.sf.clear` has no `sr:1` (older library or `sf.shaderefract=0`) |
| `live` | module live-blur fallback active (`live`; not reachable with `sfrefract`) |
| `lens` / `keyguard` | heads-up/keyguard/pill lens surface |
| `surface` | not the expanded **unlocked** Shade (the expanded locked Shade reports keyguard=false, so it is excluded explicitly), or a heads-up is showing |
| `scaled` | card stack scaled (expansion animation) |
| `shape` | corners not one radius (inner rows of a group) |
| `radius` | the corner radius cannot carry a reliable tag |
| `untaggable` | Samsung path only: `semshape` is path/four/none, or auto without the single-radius setter, so the tag cannot be sent; the existing blur radius is kept |
| `on` | tag profile 2, region radius `shaderefractradius` (10–40, default 12) |

When the compositor has compiled `sr:1`, the `shadetone` profile-2 tag is withheld everywhere. A
tone-tagged surface (including protected ones) therefore cannot pick up refraction by accident.
`ShadePerceptualPolicy` is untouched: the reference per opening, the hysteresis and the
no-update-on-touch/scroll rule are unchanged. Refraction follows the backdrop live because it samples
the live input.

Protected surfaces are excluded structurally where the code can see them. The heads-up, lock screen
and expanded Shade over lock screen are excluded by the surface/keyguard conditions, and Now Bar and
pill surfaces by the pill/lens conditions. Quick Settings, Quick Tools, Package Installer and
clock/Depth never pass through the card bridges. One case is **not proven on host**: whether a Live
Notification or charging-progress card in the unlocked Shade list reaches `SemBlurBridge` as an
ordinary card. If it does, it would be admitted, and round A must check it visually.

## 3. Activation (manual, reversible)

1. Install this PR's APK (signed by the PR workflow) and activate its compositor bundle (v0.48.0/49,
   optics 27; the module refuses an optics-26 library: `notCompiled`).
2. `su -c 'setprop debug.oulg.sf.shaderefract 1'`, then the usual userspace restart, done by you. The
   module never restarts SurfaceFlinger.
3. Check `getprop debug.oulg.sf.clear` reports `o:27` and ends with `sr:1`.
4. `su -c 'setprop debug.oulg.shaderefract 1'` (live, no restart). Set it back to 0 to return to the
   current route immediately; `sf.shaderefract=0` plus a restart returns the compositor to optics-25 GLSL.

## 4. Physical round A

`tools/collect-shade-refract-a.sh` (copy to `/storage/emulated/0/Download/`; run from Termux). It stops
unless the state is `sr:1`, and touches only `debug.oulg.shaderefract` and the trace, restoring both on
exit. There are four stages, each started and ended with Enter, with optional segmented video and
`gfxinfo` per stage:

1. `01_off_bright`: switch 0, light app behind; this is the reference with the panelblurcap 40 look.
2. `02_on_bright`: switch 1, same backdrop. Checks rim refraction, no sharp band, body blur matched to
   the panel, no white halo or black border.
3. `03_on_dynamic`: switch 1 over moving content (video/scroll behind). Checks live tracking, opening
   and expansion animation, grouping, clipping and jank.
4. `04_on_dark`: switch 1, dark backdrop.

The output is a tar in Download.

## 5. Open hypotheses and limits

- During the opening animation the panel blur ramps up while a card region is drawn at full radius.
  A brief mismatch at the card edge is possible. It is unmeasured.
- `srcore` 44 is a computed Kawase-equivalent, not a measured one. If stage 02 shows the card body
  sharper or softer than the panel, `srcore` is the knob.
- The color continuity of `srdim` assumes the panel fill is the only difference. It is unverified on
  white backgrounds.
- Cost: 32 taps per covered card pixel. GPU, SF and UI cost is measured only by the physical
  `gfxinfo` per stage. There is no host measurement of device GPU time.
- Group inner rows (non-uniform corners) and scaled stacks keep the current route by design. A
  mixed look inside an expanded group is possible.
- Stages B (light recalibration), C (initial contrast acquisition) and D (optional dimming/reveal)
  are not started. They depend on round A.

## 6. Checks run on host

- `sfhook/tools/check.sh`: rewrite, identity I1–I4, `inactive_identity_check` (mode 0 byte-identical),
  `shade_field_check.py` (field and fallback), and `glslangValidator` link of every program in mode 1
  (36 fragments, including Clear Glass and dzif combinations).
- `live_check.sh` with the extended `setprops` allowlist.
- Unit tests, including `ShadeRefractRouteTest`, the registry/domain contracts and `ControlMatrixTest`
  (matrix regenerated).
- `lintDebug`: 0 errors.
- `assembleRelease` (unsigned locally; the PR workflow signs).

## 7. Stage A2: execution proof and optical continuity

Base: round A's archive `OULG_SHADE_REFRACT_A_20261208_154036` (four stages, 08/12), commit 045f040,
compositor v0.47.0, optics 26. Kept for comparability: `shadelightglass=0.06`, `shadebodylift=0.10`,
`panelblurcap=40`, `paneldim=0.08`; `sramp`, `srcore` and the other `sr*` values are unchanged.

### 7.1 What round A showed (logs)

| finding | evidence | consequence |
|---|---|---|
| The compositor log was empty | `00_compositor.log` 0 lines: the library logs build, optics and compiled programs once, at SF start, and the ring buffer had rotated; the per-bind trace runs only if `debug.oulg.trace=1` when the library loads | Execution could not be proven from round A. A2 reads the whole buffer (`logcat -b all`), marks shade programs in the bind trace (bit 4, trace version 3) and adds an on-screen diagnostic |
| Fade untagged | `Eligibility.untagMotion` untags on scale **or** fade; the shade's region is whole-or-gone (`shadefadecut`), so a fade never needed it | as many `scaled` as `on` route decisions on the drawable path (100 each) |
| First frame admitted before its scale | rows open at scale 0.73, alpha 0; the bridge is built inside draw, before the first pre-draw calls `setScaled` | `on`, `scaled`, `on` flips at every opening |
| Radius ramp through the crossfade | `applyRadius` eased 0↔12 over 200 ms, through 1–9 px where RenderEngine mixes in the sharp backdrop | a sharp flash at each admission change |
| Panel ramp vs card | the panel blur ramps 1→40 px in ~80 ms (opening) and 40→0 (collapse); a refracting card is region 12 + compositor disc (≈ 40) from its first frame | cards stood out against the panel during both ramps |
| Dim mismatch | panel `appliedColor` 0x14000000 over bright backdrops, 0 over dynamic and dark ones (luminance-gated `PANEL_DIM`); `srdim` 0.08 fixed | over dynamic/dark backdrops the cards were dimmed and the panel was not |
| Provisional body lift | generation 13: `heldPalette` weight 1.0 (lift 0.10, `weightFor`'s whole lift for swapped light glass), then the policy's grid weight 0 about 25 ms later; generation 15: 0.803 on the mean alone, then 0.320 | an up-then-down step of the body light at opening |
| Controller sensitivity | generations 14 and 15 (stage 03, dynamic): `reason=legibility` while the backdrop got **darker** (0.4586→0.4282, contrast 4.92→6.26; 0.4613→0.4502), veil 0→0x15 and 0x15→0→0x22 | visible veil steps without a relevant legibility deficit |
| Collapse lens flip | some rows change `surface`→`lens` (profile 0, region 12) during the collapse via `Eligibility.lens` | pre-existing heads-up behaviour, independent of `shaderefract`; documented, not changed |

The controller's samples come from a capture that excludes the shade's layers (`CaptureApi`,
`setExcludeLayers`), so the refractive route cannot change them; both legibility revisions happened in
stage 03 with refraction on, but stage 01 (off) had only a static bright backdrop, so round A has no
off/on comparison on the same dynamic content. A2's stages 02/03 are that comparison.

### 7.2 Execution proof

- **Diagnostic mode** `debug.oulg.shaderefractdiag=1` (live, technical control "Diagnóstico da
  refração"): admitted cards ask for strength level 2. The compositor then overlays, at 65 %, red = the
  outer band (1 − band weight), green = a grid every 16 texels **of the texture actually sampled, at the
  refracted coordinate** (straight in the body, bent where the field displaces; its on-screen spacing is
  16 texels / texels-per-pixel, i.e. the sampled texture's resolution), blue = displacement / 24 px. A
  card shows this only if the tag was submitted, decoded as profile 2 by that draw's program, the shade
  program was selected and the field ran. Off: no trace of it in the image.
- **Route log** `SHADE_REFRACT_ROUTE` (both paths): reason, level, diag, optics, tag sent, cap and
  whether it was applied, ancestor scale, whether it is known, short side, region px requested and
  shown, whether the radius ramp was skipped, the panel's radius/cap/settled/dim, `srdim` vs
  `paneldim`. `SHADE_REFRACT_DIM_MISMATCH` when the card's gain would differ from the panel's dim.
  `SHADE_PANEL_STATE` at each panel settle/unsettle/dim change.
- **Compositor**: `SF_LIFT_COMPILED`/`SF_LIFT_BIND` carry `bits=4` for programs with the shade
  material (trace version 3). A bit-4 bind proves RenderEngine chose a program that can refract a
  profile-2 draw; which draw decoded it is decided on the GPU, hence the diagnostic view.
- **HWC**: the collector saves `dumpsys SurfaceFlinger` while the shade is open (diag, on, off), which
  lists each layer's composition type.

### 7.3 Changes

- **Admission (drawable path)**, reasons in order: `off`, `noCompositor`, `notCompiled` (now also an
  optics-26 library), `live`, `pill`, `lens`, `keyguard`, `surface`, **`pending`** (no pre-draw has
  reported the card's ancestor scale yet, or the scaled card's size is unknown), **`panel`** (the
  panel's blur is not settled: ≥ 90 % of `panelblurcap`, or unchanged for 120 ms below it; the
  fallback is then the panel itself, equivalent filtering by construction), `scaled` (only when
  `min(radius, cap)` falls to the 42 px floor), `shape`, `radius`, `on`.
- **Scale**: the decoder's restriction is kept. Under a scale the tag rides on
  `min(radius, tagCap(short, scale))`, the largest radius Skia keeps whole on the scaled whole-pixel
  rectangle (the lock screen's profile-1 rule). For the device's 1340×216 pill this holds down to
  scale 0.40; the opening starts at 0.73. The region's corner can then be rounder than the scaled
  card's by up to (1 − s)·r: a corner sliver shows the panel during the scale.
- **Fade** no longer untags the drawable path. The Samsung path keeps its motion untag.
- **Radius**: entering or leaving the refraction switches the region radius in one step
  (`semradius` ↔ `shaderefractradius`), never through the 1–9 px crossfade.
- **Dim (optics 27)**: the tag's strength channel, decoded per draw, selects the body: plain (panel
  not dimmed), `1 − srdim` (panel dimmed by the module: `appliedColor` 0x14000000), or the diagnostic.
  The three levels are radius fractions 1/16, 2/16, 3/16, exact in an fp16 radius
  (`shade_field_check.py` checks 10 128 radius/level/precision cases through both decoders). `srdim`'s
  default equals `paneldim`; a difference is logged. No dimming is added where the panel has none.
- **Body lift**: before the policy's decision the unlocked shade takes `BodyLift.provisionalWeight`:
  the weight the policy itself starts from (`adaptiveWeight(mean, p90)`), 0 when the p90 is unknown;
  the held palette now keeps its p90. A lift that falls to 0 on a measured card eases (`BodyRamp`)
  instead of disappearing in one frame. Generation 13 replays as 0 → 0; generation 15 as 0.40 → 0.32
  (lift difference 0.008, eased) instead of 0.803 → 0.320.
- **Policy**: `start` records the deficit the first material is accepted with (the device's
  generation 14 sample: 0.064 against `shadecap` 0.55). A revision needs the deficit to exceed that
  baseline by `RELEVANT` = 0.03 luma; after a revision the remaining deficit becomes the baseline.
  Generations 14 (0.064 → 0.040) and 15 (0.063 → 0.057) no longer repair; a brighter backdrop
  (mean 0.62) still does. Whether an opening's *first* material is short of the target is the initial
  acquisition's question (stage C), not a revision's.

Unchanged: lighting globally, every other profile, `panelblurcap`, `paneldim`, the presets.

### 7.4 Physical round A2

`tools/collect-shade-refract-a2.sh` (copy to Download, run from Termux). It stops unless
`debug.oulg.sf.clear` reports `o:27` and `sr:1`, writes only `shaderefract`, `shaderefractdiag` and
`trace`, and restores them. Where captures must match across conditions it opens and closes the shade
itself (`cmd statusbar expand-notifications` / `collapse`) with fixed settle waits; it never touches the
screen and never restarts anything. For the compositor's own bind trace set `debug.oulg.trace=1`
before the userspace restart.

1. `01_proof` (trace on): same still, detailed, bright app; diag, on and off snapshots (screenshot and
   `dumpsys SurfaceFlinger` each), then manual exploration with the diagnostic on, optional video.
2. `02_off_ctrl` (trace off): eight scripted openings, refraction off: SystemUI `gfxinfo framestats`
   (UI thread and GPU percentiles) and SurfaceFlinger `--timestats`.
3. `03_on_ctrl` (trace off): the same workload and backdrop, refraction on. Stages 02/03 are the
   controlled comparison; round A's `gfxinfo` was taken with the trace on and is not one.
4. `04_on_trace` (trace on): dark or moving backdrop, scroll, group expansion, collapse; optional video.

### 7.5 Hypotheses to settle with round A2

- **Perceptibility.** At the defaults the field displaces by at most `sramp` × band ≈ 0.30 × 65 ≈ 19
  px at the outline, and it displaces a texture that is already blurred (region 12 px Kawase, which
  RenderEngine computes at reduced resolution) before the 24 px (rim) to 44 px (core) disc. Refracting
  smooth content by ≤ 20 px under a ≥ 24 px blur produces little visible structure. The diagnostic's
  grid shows how far the sampled coordinates actually bend and at which resolution; only after that is
  it meaningful to discuss `sramp`/`srcore` (stage B).
- **Corner sliver under scale**, `pending` frames (one per row per opening at most) and the `panel`
  wait (~80 ms) are the price of never showing a mismatched card; round A2's video checks they read as
  continuous.
- The collapse's `surface`→`lens` flip (section 7.1) remains; if it is visible it belongs to the
  heads-up route, not to this PR.
- A panel whose blur never rises above 0 (`panelblurcap` 0, or a firmware without the shade-window
  blur) never settles: its cards keep the current route (`panel`), since a refracting card would then
  be the only blurred surface.

### 7.6 Checks run on host (A2)

- `sfhook/tools/check.sh`: identity I1–I4 and `inactive_identity_check` (mode 0 byte-identical to
  optics 25), `shade_field_check.py` (optics-27 text, field, and the level decode), every rewrite
  compiled and linked. Mode 1 separately: 39 shade fragments (synthetic and dzif dumps, with and without
  `srlight`) compile and link with `glslangValidator`.
- `live_check.sh`; `sfhook/build.sh` with NDK r29 (v0.48.0/49).
- Unit tests: 1727, 0 failures, including `ShadeRefractA2Test` (admission order, scale/cap, levels
  through fp16, panel state, dim correspondence, generations 13–15 replays, policy relevance) and
  `ShadeRefractContinuityTest` (Robolectric: the bridge through opening at 0.73, panel ramp, scale,
  fade, collapse, dim and diagnostic switches, protected surfaces, route off).
- `ControlMatrixTest` with the regenerated matrix; `lintDebug` 0 errors; `assembleRelease` (unsigned
  locally; the PR workflow signs).
- Not measurable on host: device GPU/SF/UI cost. Stages 02/03 of the collector measure it.
