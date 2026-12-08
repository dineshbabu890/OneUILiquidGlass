# Unlocked Notification Shade: refractive material (stage A)

Status: experimental. Off by default and off in the compositor. Not approved physically. Stacked on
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
- **Color.** `rgb × (1 − srdim)`, with default 0.08, continues the panel's `paneldim` inside the card.
  This is not extra dimming; it restores the fill the card region does not receive.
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

1. Install this PR's APK (signed by the PR workflow) and activate its compositor bundle (v0.47.0/48).
2. `su -c 'setprop debug.oulg.sf.shaderefract 1'`, then the usual userspace restart, done by you. The
   module never restarts SurfaceFlinger.
3. Check `getprop debug.oulg.sf.clear` ends with `sr:1`.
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
