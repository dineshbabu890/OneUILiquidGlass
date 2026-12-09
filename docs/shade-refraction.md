# Unlocked Notification Shade: refractive material (stages A, A2, A3 and B1)

Status: experimental. Off by default and off in the compositor. Not approved physically: round A was
rejected (refraction barely perceptible, shade lighting instability back). Stage A2 (section 7) fixes
the causes found and adds an unambiguous execution proof. A2's round was not approved (no perceptible
refraction without the diagnostic, loss of fluidity); stage A3 (section 8) replaces the filter with
RenderEngine's own. A3's round (section 8.6) chose the automatic radius and found the refraction
perceptible mainly at the ends; stage B1 (section 9) redistributes the field along the outline and adds
an edge light taken from the sampled colour. Not approved physically. Stacked on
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
- **Backdrop source.** *Corrected by A3's archive (section 8.6):* on this device a card region blurs an
  input that already contains the panel region's blurred output, so the two blurs **accumulate**
  (σ_eff² ≈ σ_panel² + σ_card²). The statement made here before A3, that cards and panel sample the
  same unblurred input, was an assumption from AOSP's per-layer region order and is wrong for this
  build. The panel's 0x14000000 fill is absent inside a card region; `srdim` (below) carries it over.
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

## 8. Stage A3: filtering architecture

Base: round A2's archive `OULG_SHADE_REFRACT_A2_20261208_165727` (commit 3565cd8, v0.48.0, optics 27).
Physical result: the diagnostic proved execution; without it no refraction was perceptible, and
fluidity fell. A2 is not approved; stage B is not started. Kept unchanged: A2's admission
(`pending`, `panel`, scale cap, fade, one-step radius switch), the dim level, the provisional body
lift, the policy's relevance baseline, protected-surface exclusion, `shadelightglass=0.06`,
`shadebodylift=0.10`, `panelblurcap`, `paneldim`, every `sr*` field value. Not started: the spatial
animation, amplitude/width/depth recalibration.

### 8.1 What A2's archive shows

| finding | evidence |
|---|---|
| The card regions and the panel are blur regions of **one layer** | `dumpsys SurfaceFlinger` (01_proof_on): `VRI-NotificationShade` carries `blurRegions` {radius 40, full screen} + 8 × {radius 12, 1340×216, corners 107.125}; refraction off: only the radius-40 region |
| The sampled texture is 1/4 of the screen | diag grid: 16 texels every 64–64.5 px horizontally (≈ 67 px vertically) |
| The body is not displaced visibly; the bend is at the ends | diag grid straight across the body (`srbody` 0.03), curved only at the pill's end caps |
| The B-spline is computed and thrown away | `oulg_br = mix(24, 44, bw)` ≥ 24, so `mix(c, disc, clamp(br / 6))` takes the disc at weight 1 on every pixel |
| Every covered pixel runs the full disc | 32 `textureLod` in a loop with a per-pixel rotated Vogel pattern, `sqrt` and `exp` per tap, highp; plus the 4 discarded B-spline reads: **36 reads/pixel**. 8 cards × 1340×216 ≈ 2.3 Mpx ≈ 52 % of the screen ≈ 83 M texel reads per frame |
| A second full-layer blur | AOSP SkiaRenderEngine generates one blurred image per (layer, radius): the panel's 40 and the cards' 12 are two Kawase passes over the whole 1440×3120 layer (if Samsung's RenderEngine keeps that cache; not visible on host) |
| Cost (02 off / 03 on, A2's controlled stages) | SF `averageRenderEngineTiming` 2.85 → 7.18 ms, `averageFrameDuration` 1.32 → 4.80 ms, missed 4/2559 → 1494/2722; SystemUI GPU p90 5 → 12 ms (the SF composition competes for the same GPU). The openings were not equal in count (frames 497 vs 638), so the comparison is indicative, not exact |

Why refraction was not perceptible: the field moves the sampled coordinate by at most `A × band`
≈ 0.30 × 65 ≈ 19 px, at the outline only; it moves a 12 px-Kawase image stored at 1/4 resolution
(19 px ≈ 5 texels), and the 24–44 px disc (σ ≈ 12–22 px, `exp(-2ρ²)` weights cut at 2σ) then low-passes
the result again. A displacement smaller than the blur's σ, over content that has no structure finer
than that σ, produces a difference of a few percent in luma along a ~60 px band. The hypothesis of
the request is confirmed by construction: the post-filter erases what the field moves.

### 8.2 Changes (optics 28, compositor v0.49.0/50)

- **`debug.oulg.sf.srfilter`** (read at compile: userspace restart), published as `rf:<n>` in
  `debug.oulg.sf.clear`:
  - `0` (default) **native**: `oulg_shade` reads the region texture **once**, `textureLod(s, uv, 0.0)`
    at the refracted coordinate (hardware bilinear, the sampler RenderEngine itself uses). No B-spline,
    no disc; `oulg_disc2` is not emitted. Same diagnostic and dim gain as optics 27.
  - `1` **disc**: optics 27's `oulg_shade` byte for byte (B-spline + 32-tap disc), for comparison.
  - `sf.shaderefract=0`: still the GLSL of optics 25 (identity check includes `srfilter`).
- **Region radius**: `shaderefractradius` default **0 = automatic** (range 0–40, 1–9 → 10):
  - native: the panel's own **settled** radius (`ShadePanelState.regionRadius`). Panel and card then
    sample the same blurred image at the same coordinate through the same filter: at zero
    displacement the card *is* the panel's pixel, and with RenderEngine's per-radius cache the cards
    add no blur pass of their own. *A3's archive disproved this (section 8.6): the card's 40 px blur is
    applied over the panel's, σ_eff ≈ 33 px against the panel's ≈ 24.* A settled panel whose radius still moves inside the settled share
    (0.9 cap → cap at opening, the reverse at collapse) bumps the panel generation, so the cards
    follow it; below the share they hand back to the panel exactly as in A2.
  - disc: 12 px, as A2.
  - an explicit value (10–40) wins on both paths; live.
- **Logs**: `SHADE_REFRACT_ROUTE` gains `filter=` and logs a region-radius change;
  `SHADE_REFRACT_OPTICS` gains `filter=native|disc` and `reads=1|36`.
- **Control** `sf.srfilter` ("Filtragem da refração", technical/diagnostic group).

### 8.3 Alternatives evaluated

| alternative | what it needs | estimated cost per frame (8 cards, 2.3 Mpx) | status |
|---|---|---|---|
| A2 (disc) | region 12 + B-spline + 32-tap disc | 1 extra full-layer Kawase (r12) + 36 reads/px ≈ 83 M reads + 32 × (sqrt, exp, rotation) ALU per px | measured: RE 2.85 → 7.18 ms |
| **A. native** (implemented, default) | region = panel radius, 1 bilinear read | 1 read/px ≈ 2.3 M reads + field ALU (~60 flops/px); 0 extra Kawase if the per-radius cache holds, else 1 | to measure (stage 02) |
| B. spatially selective filter | extra filtering only in the band | ≥ 1 read/px in the body + N taps in the band (~25 % of the card) | **not implemented**: only if A cannot make refraction perceptible. Under A the body already has the panel's filtering, so B would only matter for a band *sharper* than the panel, which is a look decision for stage B |
| C. shared filtered backdrop | one blur for panel and cards | — | **obtained by A for free** when the radii are equal (same layer, same radius → RenderEngine's cached image). No new composition infrastructure, no capture, no readback, no latency |

Limits found, not solved here:
- Under A the content is filtered at the panel's 40 px everywhere (σ ≈ 0.577·40 + 0.5 ≈ 23.6 px),
  also in the rim, where A2's disc used 24 px (σ ≈ 12) over a 12 px region. A 19 px displacement under
  σ ≈ 24 px is still small: **A by itself is not expected to make the refraction clearly perceptible**;
  it makes it cheap and exactly continuous with the panel. Perceptibility then depends on the field
  (amplitude, band width, profile), which the request reserves for after the filtering is settled.
  Stage 01 shows the same field over 40, 24 and 12 px of native filtering: if it is perceptible at 12–24
  and not at 40, the limit is the field's amplitude relative to the panel blur, not the filter.
- The per-radius blur cache is AOSP behaviour; whether Samsung's RenderEngine keeps it is decided only
  by stage 02 (`plain40` vs `off`).
- 1/4-resolution texture magnified up to 1.92× by the field: bilinear interpolation of a 40 px Kawase
  image has no visible facets at that scale (RenderEngine draws the panel the same way at 4×); at 12 px
  it might. Stage 01 shows it.
- A3 does not change the field: anti-fold (σ ∈ [0.25, 1], det > 0) and the amplitude cap hold
  (`shade_field_check.py`).

### 8.4 Physical round A3

`tools/collect-shade-refract-a3.sh` (copy to Download, run from Termux). It refuses to run unless
`debug.oulg.sf.clear` reports `o:28`, `sr:1` and the `rf` the run expects. It writes only
`shaderefract`, `shaderefractradius`, `shaderefractdiag`, `trace` and, in stage 02 only, `semradius`,
and restores all of them. The diagnostic grid proof is not repeated: one automatic diag screenshot at
the automatic radius measures the texture's resolution at 40 px (resolution only).

1. `01_paths` (native, still backdrop with large structures, colour transitions, lines, objects):
   automatic snapshots off / auto (panel radius) / 24 / 12 + the resolution snapshot (screenshot and
   `dumpsys SurfaceFlinger` each, which shows the regions' radii), then a manual comparison where each
   Enter steps off → auto → 24 → 12 (f + Enter ends; optional video).
2. `02_cost` (no trace, same still app): blocks of five scripted openings, interleaved twice:
   `off`, `plain40` (card regions at 40 px with no field: region draw + cache), `auto` (native field),
   `r12` (native at 12: the extra Kawase). Each block resets and dumps `gfxinfo` and `--timestats`;
   `summary.txt` lists frames, GPU percentiles, SF missed frames, frame duration and RenderEngine time.
   Decomposition: plain40 − off = card region draws (≈ 0 extra blur if the cache holds); auto − plain40
   = field + one read; r12 − auto = a second blur pass.
3. `03_moving` (native, video or scrolling feed behind): manual opening, scroll, group, collapse;
   optional video; gfxinfo/timestats for the whole stage. Stability over moving content and the
   adaptive contrast's behaviour.
4. `04_disc` (optional, a second run: `... a3.sh disc` after `setprop debug.oulg.sf.srfilter 1` and a
   userspace restart): snapshots and two interleaved off/disc blocks on the same app, so the disc's
   cost and look are measured in the same round. Set `srfilter` back to 0 and restart afterwards.

### 8.5 Checks run on host (A3)

- `sfhook/tools/check.sh` (identity, `inactive_identity_check` with `srfilter` in the off list and as
  an ACTIVE key under `shaderefract=1`, field/edge/tag checks); `shade_field_check.py` also checks that
  native `oulg_shade` has exactly one texture read, no B-spline or disc, and that `srfilter=1` emits
  optics 27's `oulg_shade` verbatim (from A2's device dump).
- Mode 1: 117 shade fragments (synthetic and dzif dumps; native, disc, `srlight`) compile and link with
  `glslangValidator`.
- `live_check.sh`; `sfhook/build.sh` with NDK r29 (v0.49.0/50).
- Unit tests including the new native-path continuity cases (panel radius, follow inside the settled
  share, hand-back, explicit radius, live switch to disc) and the filter parsing; `ControlMatrixTest`
  with the regenerated matrix; `lintDebug`; `assembleRelease`.
- Not measurable on host: device GPU/SF cost, the RenderEngine cache, perceptibility.

### 8.6 Result of round A3

Archive `OULG_SHADE_REFRACT_A3_20261208_181619` (cf00939, v0.49.0, optics 28).

- **Preferred configuration**: AUTO (card region at the panel's radius), `panelblurcap=40`,
  `sf.srfilter=0`, `paneldim=0.08`, `shadelightglass=0.06`, `shadebodylift=0.10`. The disc (32 taps) is
  not to come back.
- **Perception**: refraction visible mainly at the lateral edges and the rounded ends; little at the
  long top and bottom edges. Not yet the desired material.
- **Cost** (user's numbers, two interleaved blocks): RenderEngine OFF 2.175/1.630, plain40 2.431/1.489,
  AUTO 3.206/2.875, R12 3.496/3.084 ms; GPU p95 OFF 6/5, plain40 7/5, AUTO 6/7, R12 7/7 ms; missed
  frames AUTO 34/687 (A2: 1494/2722). Not definitively approved.
- **Stability**: A2's fixes held (170/890/42 admissions, no scale rejection). Not definitively
  validated.
- **Blur accumulates.** Row standard deviation of the red channel at y = 800, inside a card against the
  panel beside it: OFF 59.4, AUTO 40.9, r24 48.9. With the dim gain 0.92 taken out, the card/panel
  ratios are AUTO 0.75, r24 0.895, r12 ≈ 0.97. They fit σ_eff² = σ_40² + σ_r² with σ = 0.577 r + 0.5:
  AUTO σ_eff ≈ 33 px against the panel's 23.6, r12 ≈ 24.7, r10 ≈ 24.4. The automatic radius is
  therefore **not** the panel's filtering: it is about 1.4× its σ. The user's preference is AUTO, so
  AUTO stays the default. `shaderefractradius=10` (live, no restart) is the radius whose result is
  closest to the panel's own blur; it is offered only as an explicit comparison (section 9.4).
- plain40 (card regions at 40 px, no field) against OFF costs little (+0.26 / −0.14 ms RenderEngine),
  although plain40 already carries the cards' second 40 px blur. AUTO − plain40 (≈ +0.8 / +1.4 ms) is
  then the tagged program itself: tag decode, field, one read, over ~2.3 Mpx.

## 9. Stage B1: field distribution and edge light from the sampled colour (optics 29)

Base: A3's result (section 8.6). Kept: AUTO, panel 40 px, native filter (one read per pixel), admission,
`paneldim`, `shadelightglass`, `shadebodylift`, the other surfaces' profiles, the adaptive policy. Not
started: the shade's spatial animation, contrast calibration.

### 9.1 Audit of the field (`OULG_FS_CLEAR_FIELD_FMT`, profile 2)

Instance at the defaults: `band = clamp(0.60 r, bevel, r)`, `bevel = clamp(0.42 r, 16, 56)`,
`depth = r − |max(w, 0)| − min(max(w.x, w.y), 0)`, `s = −0.03 R q/hs − n · 0.30 · band · G(t)`,
`G(t) = t²(3 − 2t)`, `t = 1 − depth/band`, `n = sign(q) · max(w,0)/|max(w,0)|`. Texture coordinate:
`inverse(J) · s/hs` with `J` from the vertex position's screen derivatives: isotropic in px.

Measured on the CPU twin (`sfhook/tools/shade_field_check.py`, and the analysis behind it), cards of
A3's logs (r ≈ 107, tag 107.1–108):

| card | long edge, outline | end apex, outline | reach | dome at the middle of a side |
|---|---|---|---|---|
| 1340×216 (pill) | 22.5 px | 22.5 px | 64 px band | 3.2 px |
| 1340×387 (group) | 25.0 px | 25.1 px | 64 px band | 5.8 px |

- **Normal**: correct on every segment (the straight edges' normal is the short axis, the arcs' is
  radial). **Signed distance**: identical at equal depth on every segment. **Band**: 64 px on all of
  them. **Amplitude**: 0.30 everywhere. **Aspect ratio** enters only through the dome (`R = min(hs)`).
  **Local → texture**: isotropic. **Texture resolution**: 1/4 of the screen in both axes (A2's grid).
  Straight/arc **junction**: C1 (the existing U4 check).
- So the field does **not** treat the long edges differently. No error of normal or coordinates.
- Synthetic gratings (period 96 px, contrast 1, blurred to σ_eff 33 px), mean |ΔI| in the 64 px band:

  | backdrop | long edges | ends |
  |---|---|---|
  | horizontal lines | 0.030 | 0.007 |
  | vertical lines | 0.004 | 0.032 |
  | diagonal | 0.021 | 0.021 |

  Each edge answers only to the structures that run along it, with the same strength. A3's captures
  agree: over the same backdrop the deviation from OFF is 0.054 in the top band and 0.053 at the left
  end, with the top band's change entirely in ∂I/∂y and the end's in ∂I/∂x.
- **Why the long edges read as weak.** On an arc the displacement turns with the normal and bends every
  structure that crosses the outline: a lens cue. On a straight edge it is normal to the edge, so it is
  parallel to every structure that crosses it (those stay straight) and only compresses those that run
  along it. Under σ_eff ≈ 33 px that compression is a smooth band parallel to the edge, indistinguishable
  from shading. A uniform slab cannot do otherwise on a straight edge. Perceptibility there comes only
  from a stronger and wider compression, and from the light and colour at the rim.

### 9.2 Changes (compositor v0.50.0/51, optics 29)

Both read at compile time: **userspace restart**. `srlong=1` plus `srrim=0` generate optics 28's GLSL
byte for byte (checked). `sf.shaderefract=0` still generates optics 25's.

- **`debug.oulg.sf.srlong`** (default **2.0**, range 1–2.5): the long straight edges of an elongated card
  take G× the displacement of its ends.
  - The band widens first (up to r), then the amplitude rises (up to the fold cap
    `(0.75 − srbody)/1.5`).
  - Weight `m = n_s² · smoothstep(1.25, 2.0, aspect)`, where `n_s` is the normal's component along the
    short axis. m is 1 on the long straight edges and 0 at the ends' apex and on a group card's short
    straight sides. It turns with the normal on the arcs and meets the straight edges with zero slope,
    so the field stays continuous and C1.
  - A card with aspect < 1.25 is unchanged.
  - The ends and short sides keep optics 28's field exactly (checked).
  - Outline displacement at G = 2:
    - long edges 22.5 → 41.7 px (1340×216) and 25.0 → 44.3 px (1340×387);
    - ends unchanged at 22.5 / 25.1 px.
  - Horizontal-grating |ΔI| on the long edges 0.030 → 0.065. Ends unchanged.
- **`debug.oulg.sf.srrim`** (default **0.5**, range 0–1.5, native filter only): light the glass
  collects from what it shows.
  - Three lines after the single read: `c.rgb *= max(min(1 + srrim·w·(a − L), a / max(c.rgb)), 1)`.
  - `w = (1 − depth/(bevel/2))²` concentrates it in the outer ~22 px. `L` is luma.
  - One factor for every channel, so hue and channel ratios are kept: no RGB contour, no added white,
    no dispersion.
  - Nothing is added on black (`c = 0`), and little on light backdrops (`a − L → 0`). White 0.95 at
    the outline gains +0.024.
  - The cap stops any channel from passing alpha, so nothing clips toward white.
  - Still **one texture read**.
  - Published as `rm:1` in `debug.oulg.sf.clear`.
- **No double light**:
  - With `rm:1`, a card that the refraction admitted (`shadeRefracting()` on its bridge) gets edge
    diffusion 0 from the module. That diffusion is `shadediffuse` 0.10, a cool added light reaching
    48 px, which A3's cards still drew because `shadetone=3`.
  - A card that was not admitted keeps the module's diffusion, so the edge is never lit twice and never
    left unlit.
  - The decision is read after the same draw's admission (`refreshLens`).
  - The module's hairline and glint (`shadeglint`) are unchanged; they are part of the approved look,
    not a duplicate of the rim.
- **Not changed**: `srband`, `sramp`, `srbody`, `paneldim`, `panelblurcap`, AUTO, admission and
  dimming. Chromatic dispersion is not added: true dispersion needs three reads, and a fake one is an
  artificial RGB contour. The colour influence at the rim comes from the real local colour.

### 9.3 Limits

- The long edges get stronger compression, not bending: physics on a straight edge. If that still
  reads as shading, the next lever is the rim, not more displacement.
- Fold check (CPU twin, every drawn pixel):
  - at the defaults: det > 0, magnification ≤ 2.6×, tangential stretch ≤ 8 %;
  - with A3's band and amplitude and G ≤ 2.5: ≤ 3.8× and ≤ 11 %;
  - at the range's extremes (`sramp` 0.5 or `srbody` 0.15 with G 2–2.5): the arcs' shear on top of a
    compression already at the cap gives up to 5.4× locally. det stays > 0, so nothing folds or
    duplicates.
- AUTO's σ_eff ≈ 33 px is 1.4× the panel's (section 8.6). At G = 2 the long edges' outline displacement
  is ≈ 1.3 σ_eff. The ends stay at ≈ 0.6 σ_eff, which A3 already found perceptible.
- Cost: about 15 ALU operations per pixel more for the weight and 6 for the rim, no extra read. Not
  measured on the device.
- `srrim` has no effect on the disc filter (`srfilter=1`), whose text stays A2's.

### 9.4 Physical validation (manual)

Install the APK of this PR, let the module install the v0.50.0 compositor, then restart the
userspace once (as for A3). The module properties stay as in A3:
`debug.oulg.shaderefract=1`, `shaderefractradius` 0 (AUTO), `panelblurcap=40`, `paneldim=0.08`.

Check the active configuration at any time:

    su -c 'getprop debug.oulg.sf.clear; getprop debug.oulg.sf.srlong; getprop debug.oulg.sf.srrim'

Expected for B1: `...o:29,...,sr:1,rf:0,rm:1` with both properties empty (defaults 2.0 and 0.5).

Configurations, each followed by the usual userspace restart. Each is reversible: clearing the
property with `setprop ... ''` returns to the default.

| configuration | commands | sf.clear |
|---|---|---|
| **B1** (default) | `su -c "setprop debug.oulg.sf.srlong ''; setprop debug.oulg.sf.srrim ''"` | `o:29 … rf:0,rm:1` |
| A3 reference (optics 28's look) | `su -c 'setprop debug.oulg.sf.srlong 1; setprop debug.oulg.sf.srrim 0'` | `o:29 … rf:0,rm:0` |
| field only | `su -c "setprop debug.oulg.sf.srlong ''; setprop debug.oulg.sf.srrim 0"` | `… rm:0` |
| rim only | `su -c "setprop debug.oulg.sf.srlong 1; setprop debug.oulg.sf.srrim ''"` | `… rm:1` |

Live, no restart (module):
- `su -c 'setprop debug.oulg.shaderefractradius 10'` compares with the card blur closest to the
  panel's (section 8.6).
- `su -c 'setprop debug.oulg.shaderefractradius 0'` returns to AUTO.

Stay in the app you choose; nothing is opened or switched for you. Optional collector, three manual
stages (still / moving / free), each started and ended with Enter, read-only:

    bash /storage/emulated/0/Download/collect-shade-refract-b1.sh

It names its archive after the active configuration (`OULG_SHADE_B1_o29_long2.0_rim0.5_r0_...`) and
saves it in Download. Stage 2 resets and dumps SystemUI's `gfxinfo` and SurfaceFlinger's `timestats`
(passive). No automated benchmark this round.

### 9.5 Checks run on host (B1)

- `sfhook/tools/check.sh`:
  - identity checks, plus `inactive_identity_check` with `srlong`/`srrim` in the off list, as ACTIVE
    keys under `shaderefract=1`, and `srrim` inert under the disc;
  - `shade_field_check.py`: `srlong=1 srrim=0` equals optics 28's field (literal from cf00939) and
    body; default text; one read with the rim; per-edge displacement against 28; continuity along the
    outline at depths 1–48 px; the Jacobian bounds above; the rim's hue, alpha, black and white
    properties.
- glslang: the shade fragments of both dumps under default, field only, rim only, extremes, disc,
  `srlight` and the maximum-field configuration compile and link.
- `live_check.sh`; `sfhook/build.sh` with NDK r29 (v0.50.0/51).
- Unit tests: rim parsing, per-card diffusion handoff, registry domains, regenerated `CONTROL_MATRIX`;
  `lintDebug`; `assembleRelease`.
- Not measurable on host: perceptibility, device cost, stability over moving content.

## 10. PR 233 final round: contrast while the shade is open, and the grid on app launch

Base: B1 as approved on the device (compositor v0.50.0/51, optics 29). The validated values stay:
`panelblurcap=36`, `paneldim=0.17`, `shadelightglass=0.05`, `shadebodylift=0.15`,
`shadelinegain=1.23`, `shadediffuse=0.10`, `shadediffreach=48`, `shaderefract=true`,
`shaderefractradius=0`, `sfshadefilter=0`, `sfshaderim=true`, `shaderefractdiag=false`; compositor
defaults `srlong=2.0`, `srrim=0.5`. Optics stays 29. The compositor build moves to v0.50.1/52 only
because the generated GLSL of the diagnostic changes (10.3).

### 10.1 What the archive shows (`OULG_SHADE_B1_FINAL_20261208_200153`)

- Gen 93 opened at luma 0.140, native, swap=false (4123 ms). Gen 94 opened at luma 0.640, light,
  swap=true (7793 ms). Each logged only its opening `SHADE_OPTICAL_REVISION reason=shared-commit`.
  The log has no in-session revision, no `SHADE_RESAMPLE` and no `PANEL_SCENE_COMMIT`.
- `03_contrast.mp4` at 5 fps (whole-frame luma): in gen 94 the backdrop stays at 0.64 for 2.6 s,
  goes dark for about 1.2 s, light for 1.2 s, dark for 0.6 s, then light. The cards keep light
  glass with dark text throughout, so the text is illegible during the dark phases. Gen 93 shows
  the mirror case.
- `BACKDROP_EVENT` (task moved / focus changed) precedes each switch. `CAPTURE_STATS` (120 captures,
  0 failures, 4.8 Hz) is cumulative and does not show delivery to the shade controller.
- The grid: with `shaderefractdiag=false`, the tapped card's region during the gen-94 collapse
  (20:03:00.24, region 5169cfd, scale 0.9187) goes `reason=panel profile=-1`, then
  `reason=surface profile=-1 regionPx=0`, then `reason=lens profile=0 regionPx=12`, tag 107.611.

### 10.2 Contrast: causes and changes

The log cannot say which gate refused each sample, because nothing was traced per sample. The
replay below uses the device's tuning and the timeline from the video. It shows that the earlier
design could not have reacted even if every sample had arrived:

- **Confirmation longer than the phases.** `offer()` needed two consecutive samples with a deficit
  at least SAMPLE_MS (900 ms) apart, on a 900 ms cadence: 0.9–1.8 s after the change. Any recovered
  sample in between reset it. The dark phases lasted 1.2 s and 0.6 s.
- **Task changes ignored.** `backdropChanged()` resampled at once only for a locked opening. The
  unlocked shade waited for its next 900 ms tick.
- **The ink proposal carried the opening's hysteresis.** The other-ink candidate came from
  `materialFor(luma, current.lightBackdrop)`, inside stylelo/stylehi. Back on 0.61 after the native
  switch, the hysteresis kept native light ink, and the repair laid a 0x30 black veil (darkening)
  instead of returning to light glass.
- No relief path. A correction (a veil added to repair a deficit) was never removed once the
  backdrop no longer needed it.

Changes (`ShadePerceptualPolicy`, `HeadsUpHooks`, `ShadeTone`, `VeilMath`). DEAD_BAND 0.01,
RELEVANT 0.03 and SAMPLE_MS 900 are unchanged.

| change in the backdrop | behaviour |
|---|---|
| small oscillation (within DEAD_BAND, or deficit within RELEVANT of the baseline) | no intervention; any pending change is cancelled |
| transient (a contrary sample before the confirmation ends) | seen (`decision=pending`), then cancelled (`confirm=cancelled`) |
| relevant and persistent (severity ≤ PERSISTENT 0.05) | confirmed after SAMPLE_MS, as before |
| extreme, loss of legibility (severity ≥ EXTREME 0.12) | confirmed after EXTREME_CONFIRM_MS 300 ms; linear between the two |
| correction no longer needed | removed after RELAX_CONFIRM_MS (1800 ms) without need, if the opening's own choice for the sample is legible with at least RELAX_VEIL_STEP (8/255) less veil |

- Severity is the deficit above the baseline, in predicted body luma. On the validated tuning, light
  ink on native glass over 0.64 predicts 0.137 above shadecap, and dark ink on light glass over 0.07
  predicts 0.239 below shadelift. Both are extreme.
- Confirmation runs on capture timestamps, never on the number of samples. Extra samples cannot
  shorten it.
- Sampling: SAMPLE_MS while nothing is pending. While a change is pending, a third of its
  confirmation (at least 100 ms). After a task change, BURST_RESAMPLE_MS (100 ms) for
  BackdropEvents.BURST_MS (600 ms), now for the unlocked shade too. Most of these reads are the
  8 Hz preview already running (`ShadeTone.live()`), otherwise a 1/8-scale one-shot capture.
  Nothing is added to the per-frame drawing.
- A worsening that a veil step of at most 24/255 cannot repair takes the other ink when it is
  legible. The other ink comes from `ShadeTone.oppositeFor`, which bypasses the style hysteresis.
  Dark↔light changes the material both ways while the shade stays open, and the ink follows the
  backdrop, not the first capture.
- Per-sample trace (with `debug.oulg.trace`), one line per offered sample and never per frame:

      SHADE_POLICY_SAMPLE generation=… source=shared-resample age=… captured=… luma=… p90=… ref=…
        deficit=… baseline=… decision=hold|pending|accept reason=nearReference|deadBand|
        belowBaseline|worse|relax|noGain|stale|invalid confirm=none|start|restart|waiting|cancelled|
        confirmed pendingMs=… confirmMs=… from=<style/veil> to=<proposal or accepted>

Transition (decision separated from application):

- The policy decides. The card applies the decision in one ramp of REVISION_RAMP_MS (360 ms,
  `BodyRamp.LATER_MS`), so the veil, the body lift's ease and the text swap stay together. The
  opening's own ramp stays at 180 ms.
- The text and icon swap and the glass's light style (outline, edge) change at the veil's midpoint,
  as for any shade decision since #80. The light style is still a step at that point, not a ramp.
- Light glass stays at `shadelightglass` 0.05 (`initial()` lowers its frost when the backdrop is
  already light enough). A switch to native over a dark backdrop removes the light glass rather than
  adding white. Nothing raises the white intensity.
- The panel dim (`paneldim` 0.17, the window's blur colour) is decided with the opening's first
  material and held for the whole opening. Switching it mid-session would be an unanimated jump of
  the whole panel: `panelDim()` sets the blur info once, and turning it off never took effect before
  SystemUI set its blur again.
- The compositor side (field, rim, chromatic influence, outline) is untouched.

### 10.3 The grid on app launch

- Every normal shade program contained the `oulg_sk >= 0.7` block: green lines every 16 texels,
  blue = displacement, red = band. It was selected only by the tag's fraction (level 2 = 0.1875).
- While a tapped card collapses into its app, its blur region is scaled with it (0.9187 in the log),
  and the corner radius loses its fraction. `shade_field_check.py` counts 649 of 12,100
  non-diagnostic tags (radii 43–127, scale 0.85–1.0) that decode as profile 2 at the diagnostic
  level. A stale level or an uninitialised `oulg_sk` could do the same.
- Fix: the block is compiled in only with `debug.oulg.sf.srdiag=1`, read at compile time (default 0,
  restart required). Without it, no program contains the grid, so no tag can draw one. A tag that
  decodes to level 2 then falls into the gain branch (1 − srdim).
- `oulg_sk` and `oulg_sv` are now initialised (0), so a program whose `oulg_shift` did not run for
  profile 2 reads the plain body.
- `shaderefractdiag` stays the per-card selector. It now needs `sf.srdiag=1` as well.
- The approved refraction and the native animations are unchanged. The `panel → surface → lens`
  route change during the collapse is not altered.
- Residual: a scaled region can still decode as another profile's refraction or light for the frames
  of the collapse, as it could before. No such artefact was reported.

### 10.4 `srdim` vs `paneldim` (documented, not changed)

- `paneldim` (module) is the alpha of the colour SystemUI's blur draws over the panel (`panelcolor`
  0 = black), applied by `panelBlur()`. With 0.17 the panel is the blur × 0.83.
- `srdim` (compositor, default 0.08) is a gain on the refracting card's body (× (1 − srdim)), applied
  only when the tag asks for the dim level, that is while the panel carries the module's dim.
- The two were equal when `paneldim` was 0.08 (A3). At the validated 0.17 the card's body is about
  11 % brighter than the panel around it (0.92 / 0.83). `SHADE_REFRACT_DIM_MISMATCH` reports it.
- The physical result was approved as is, so neither value changes. Matching them would be
  `setprop debug.oulg.sf.srdim 0.17` plus a restart.

### 10.5 Precedence of ConfigClient over debug properties

- Module properties (`Tuning.prop`): a ConfigClient value wins. `debug.oulg.<key>` is read only when
  ConfigClient has none.
- Compositor properties (`debug.oulg.sf.*`) are read by SurfaceFlinger at compile time, never from
  ConfigClient. The app writes them only through the helper (`SfLive.setprops`, an explicit apply
  followed by a restart). A later manual `setprop` is what the next compile reads.
- The validated values above are therefore the module's ConfigClient values plus the compositor's
  defaults. This round sets none of them.

### 10.6 Physical validation (short, manual)

1. Install the APK of this PR and let the module install compositor v0.50.1. Restart the userspace
   once, as in earlier rounds. Expect `sf.clear` `…o:29,…,sr:1,rf:0,rm:1` and
   `debug.oulg.sf.srdiag` empty.
2. Keep `debug.oulg.trace=1` so the per-sample trace is logged.
3. Optional collector, two manual stages (contrast, opening a notification), read-only:

       bash /storage/emulated/0/Download/collect-shade-final.sh

   - Contrast: with the shade open, make the backdrop go dark→light, light→dark, a short flash and
     back, by hand.
   - Opening: tap a notification and let its app open, two or three times.

### 10.7 Checks run on host

- `sfhook/tools/check.sh`, which includes:
  - `shade_field_check.py`: no diagnostic text in any normal program (8 configurations); `srdiag=1`
    adds only its block; scaled-tag count; optics-27/28 identities with the block separated;
  - `inactive_identity_check.sh`: `srdiag` inert without `shaderefract`, ACTIVE with it, invalid
    value falls back.
- glslang: default, `srdiag=1`, disc and rimless variants compile and link.
- `live_check.sh`; `sfhook/build.sh` with NDK r29 (v0.50.1/52).
- Unit tests:
  - `ShadeAdaptationReplayTest`: stable dark, stable light, dark→light, light→dark, gen 94's
    alternation at 12 sampling phases, extreme vs relevant latency, transients, oscillations at
    stylelo/stylehi/shadecap/shadelift, removal of a correction no longer needed, a brief darkening
    that removes nothing, the per-sample trace, idle cadence and unchanged constants;
  - `ShadeRevisionTransitionTest`: ramp length, midpoint swap, cadence, task changes, trace, panel dim
    held;
  - `ShadeRefractRouteTest`: the diagnostic level is never sent with the diagnostic off, and the sent
    levels stay below 0.7 at every radius;
  - existing `ShadePerceptualPolicyTest` unchanged;
  - `CONTROL_MATRIX` regenerated; `lintDebug`; `assembleRelease`.

### 10.8 Integration after physical approval (not before)

- PR 233 is stacked on PR 230 (head `bbc49d6`). Merging 233 merges into 230's branch, not into
  main.
- After approval: merge 230's branch into main preserving ancestry (no squash of the approved
  history), with 233 included.
- In conflicts, the Brightness/Sound implementation of the approved 233 build wins.
- Keep the open Wi-Fi/Bluetooth items.
- Then start the Quick Settings continuation branch from the updated main. If 230 has nothing left
  after that, open a continuation PR for its remaining items.
- Heads-up is not touched in this round. Propagating these perceptual criteria to it is a later
  item.
