# PR 235 R5e: opening, adaptive blur, closing, shade edge across SDR/P3

Base: `5ec58c87` (R5d). Evidence: handoff of 10/12 (gens 5–20) and the exit addendum (gens 40–42).

Legend: **(D)** code, dump or trace; **(N)** offline simulation or render; **(V)** pending on the device.

The approved settled contrast (R5d) is unchanged. Its thresholds, `paneldim` 0.17 and `srdim` 0.08 are the same at rest. HDR is unchanged. Refraction field, rim and edge fade are unchanged. QS, heads-up and lockscreen are unchanged.

## 1. Opening: the material was applied late

### Cause

**(D) The preview never existed.**
- `CaptureHub.tick()` skipped every capture while the shade was closed (`CAPTURE_SKIP reason=noWindowSurface`). The closed shade window has no valid `SurfaceControl` to exclude.
- So the 8 Hz preview and the gesture pre-open capture produced no frames. `CAPTURE_STATS observedHz=0.5`.
- In R5d, 16 of 16 openings had `preValid=false` and `PANEL_PREVIEW_MISS`. `previewAgeMs` was 1.2–3 s (gen 18: 1842).
- The palette waited for the opening's own capture: +30 to +76 ms, after the first card was drawn in gens 9/10/14/18/20.

**(D) The dim ran on its own clock.**
- `panelDim` started a 240 ms ramp at the decision.
- SystemUI's shade blur goes from 0 to 52 px between +11 and +63 ms.
- The dim was whole at +276 ms (gen 12) and +327 ms (gen 18). This is the second transition after the opening.
- The cards switched their compositor dim level at the ramp's midpoint (+151 / +211 ms).

### Changes

**`CaptureHub`.**
- When no client window has a surface, a full-display capture proceeds with nothing excluded.
- A frame captured that way is dropped if a client window got a surface before it was delivered (`surfaceDuringUnexcluded`). A one-shot client is then served by the next capture, which does exclude.
- The preview therefore stays at most ~125 ms old. The opening adopts it at `SHADE_OPEN_BEGIN` (`shared-live`), before the first draw.
- `LIVE_MAX_AGE_MS` (250) is unchanged, so no stale palette is carried. A foreground change after the capture still invalidates the frame.

**`DimRamp.Opening`.** A decision taken before any card is drawn and before the native reveal is complete is *coupled*:
- The dim level equals the native reveal: SystemUI's current radius over its settled radius. The reference is 52 px; the settled radius is learned from openings of at least 500 ms.
- A decision taken part-way through the reveal joins it over at most 48 ms.
- A stalled reveal (a slow pull) is completed by the 240 ms ramp from 600 ms after the decision.
- The cards take their dim level at the decision, before their first draw. No midpoint switch is visible.

A *late* decision (a card already drawn, no capture in time) keeps the R5 ramp. Its foreground changes too, and the ramp avoids the old step.

Once whole, the level stays 1 through the closing, so R4 exit continuity is preserved. `paneldimramp=0` still gives the R4 step.

While SystemUI sets the blur every frame (during the reveal), the module does not set it again. It sets the whole level once at the end.

**`OPENING_OPTICS`**, one line per opening, records:
- the decision (state, time, capture age);
- the first drawn card (time, source, material, dim and reveal at that moment, card level);
- `commitBeforeDrawn`;
- whether the dim was coupled and the reveal at the decision;
- `dimWholeT` and the settled radius.

### Replay (`OpeningDimReplayTest`, D/N)

| Opening | R5d | R5e |
|---|---|---|
| gen 12, as recorded (decision +30, before the first card at +45) | dim whole +276 | coupled; whole ≤ +78 (decision + 48 ms catch-up), rising with the reveal; cards dimmed before their first draw |
| gen 18, as recorded (decision +86, after the first card at +50) | ramp, whole +327 | late: the same R5 ramp (identical levels) |
| gen 18 with the fresh preview (decision at the opening) | — | level = native reveal at every sample; whole at +89, when SystemUI's blur is settled |

Other cases in the replay:
- The level never falls while the reveal rises.
- A reversal before the dim is whole follows the blur down.
- Once whole, the closing keeps 1.
- The settled alpha is 0x2b, as in R5d.

**(V)** Physical presentation is not measured here. `FIRST_VISIBLE_MATERIAL` is recorded at pre-draw, not when the frame is presented.

## 2. Adaptive blur: the pearl

### Cause (N)

The R5c/R5d operator weighted the luma shift by the local RMS deviation over rings at R/2 and R. Inside any object wider than the ring, the deviation is ≈ 0. So the core of a large bright object was kept while its flanks were pulled toward the mean: a bright core with dimmed edges.

### Operator (`sfhook/struct.h`, compositor v0.53.0)

```
m  = (c·l0 + Σ w_i·l_i) / (c + Σ w_i)     three rings: reach/2, reach, 2·reach; weights 1, .5, .25
w  = k · smoothstep(0, lo, |l0 − m| / (m + 0.06))
rgb' = clamp(rgb + (m − l0)·w·a, 0, a)     luma only, premultiplied headroom
```

- The weight is continuous in the relative contrast to the context mean. Core and boundary are treated by the same rule, with no variance gate.
- Taps are paired, point-symmetric samples on rotated rings. With 12 taps there are 13 reads.
- Configuration: `srstruct 0.6`, `srstructreach 96`, `srstructtaps 12`, `srstructlo 0.08`; panel 50, card matched.
- Operator off: the GLSL is byte-identical (`check.sh`).

### Simulation (`tools/shade_card_struct_sim.py --check`) and Mesa render (`struct_render_check.py`)

| | R4 (off, 40/40) | device R5d (50/20) | R5d intended (50/50) | **R5e** |
|---|---:|---:|---:|---:|
| 160 px disc: core kept | 1.00 | 0.98 | 0.98 | **0.76** |
| pearl index (core/flank, >1 = pearl) | 1.00 | 1.08 | 1.08 | **0.92** |
| 44 px numeral stroke core | 1.00 | 0.78 | 0.78 | **0.71** |
| clock residual in the card | 0.625 | 0.548 | 0.461 | **0.388** |
| clock residual in the panel | 0.551 | 0.362 | 0.362 | **0.309** |
| moving-card ghost / flicker | .039 / .0039 | .030 / .0031 | .024 / .0023 | **.019 / .0017** |
| halo (160 / 44 px) | 0 / 0 | .046 / .084 | .046 / .084 | .048 / .103 |
| chroma shift | 0 | .0034 | 0 | .0027 |

- The Mesa render matches the model within 1/255.
- A uniform patch is untouched (0).
- The zero-field card equals the panel (≤ 1/255).
- The diagnostic still works.

### Limitation (N)

A strictly local filter cannot erase an arbitrarily large uniform object while it leaves arbitrary uniform regions alone. The core of a 320 px disc is still ~0.93. The operator removes the pearl, a non-monotonic profile, and reduces objects up to about 2 × reach.

### Card radius provenance (D)

- The card ran at 20 px with the prop at 0. The app's saved `shaderefractradius=20` (written by following the R5b collector's instructions) takes precedence over the `debug.oulg` prop. It was served at boot (`CONFIG_RECEIVED revision=1`).
- R5e: while the structure operator is compiled (`sf.clear st:1`, native filter), the card radius is the panel radius by rule (`radii=matched-structure` when a different saved value is set aside).
- The saved value is never rewritten and applies again without the operator.
- `TUNING_SOURCE` logs `key=value@app|prop|default[/prop=raw]`. `SHADE_RADII_MATCHED` and `SHADE_RADII_MISMATCH` carry the source.

## 3. Closing: the luminous ghost

### Evidence (D, measured in `exit.mp4`; mapping anchored on the release at 05.27 = 4.10 s)

The requested region alpha followed the row (ROW_FRAME drawableA 128 → 2). On screen, inside a card with no text:
- luma stayed ~155 and the Laplacian stayed ~1.0 (blurred, not the sharp app) from row alpha ~0.3 down to ~0;
- luma then fell 27–40 levels in one frame when the material was released;
- the strip's structural contrast held at ~25 levels, then dropped to ~10 at the release.

The region was therefore effectively whole until removal. A sharp-backdrop crossfade is ruled out: sharpness did not rise.

### Composition (D)

The rewritten program composes premultiplied output linearly: `vec4(oulg_sample(...).xyz, 1.0) * outputColor_S0.w`. `oulg_sf.c` does not touch alpha. So the alpha that reaches the program is not the requested one, as 16/10 had inferred ("turns whiter, not fainter"). Whether RenderEngine or the region dispatch is responsible cannot be decided from this collection. Region alpha is not a channel to rely on in the unlocked shade.

The tag carries only three levels (fp16), so a continuous fade cannot be encoded there.

### Change (`ShadeExitDim`)

**Panel dim during the exit.** At matched radii, the ghost is the card's optical difference from the panel: gain 1 − srdim against 1 − paneldim. While the rows of a closing shade fade, the panel's dim moves from 0.17 toward the cards' 0.08, linear in the rows' visibility. That visibility is the highest row alpha among the shade's region-carrying cards; sideways dismissals and removals are excluded. It is latched when no card reports, and reset at open and close.
- This is the honoured, continuous channel: the panel colour, as in the R5 ramp.
- It is exactly 0.17 at rest and during the opening.
- A reversal returns it continuously.

**Exact zero.** In the continuous mode, a card's region is removed (alpha exactly 0) once its shown alpha is below 0.02. Content and envelope go together; the region does not linger ~130 ms at 1–2/255 until release.

**Instrumentation.**
- `SHADE_EXIT_MILESTONE`: per card, when shown first falls below .5/.25/.1/.02/0 in a transition. It is not capped at 48 lines. It logs requested and sent alpha, the region (radius, tag, level), the panel's applied colour and the exit visibility.
- `SHADE_EXIT_DIM`: the panel alpha during the exit.

### Replay (`ShadeExitReplayTest`, D/N; gen 40 row sequence with hold and reversal, b = 0.65)

| Model | R5d | R5e |
|---|---|---|
| device (region whole until removed) | ~15 levels until the release, then a step | ≤ 1.6 levels at row ≤ 0.1; each frame's change ≤ the row's own change × the resting difference |
| linear compositor | a·15 levels | never above R5d |
| dark scene (no dim, level 0) | unchanged | unchanged (dim 0) |

### Not removed (N, inference)

- The field and rim difference at the outline remains at matched radii. It is small on light backdrops (rim gain ∝ a − L).
- At 50/20 (operator not compiled) the radius difference also remains. The chosen configuration is matched.

## 4. Edges lost across the SDR/P3 switch with the shade open (edge addendum)

### Cause (D, gen 66 of the 10/12 edge collection)

- The unlocked shade sampled the compositor's active colour mode once, at `updateShade` (expanded false → true): mode 7. `colorModeFor` then served that cached mode to every card while expanded.
- Behind the open shade the display went to Display P3 (SurfaceFlinger samples 33.664, 35.812, 37.961: mode 9).
- From the first P3 sample to the close (5.1 s) there was no `P3_EDGE_ROUTE`, `MATERIAL_ROUTE` or `P3_EDGE_DRAW_STATE`. The cards kept the additive SDR edge (mode 0) on a P3 display.
- The heads-up does not lose its edge because a 33 ms watcher re-samples the same physical signal (`SurfaceControl.DynamicDisplayInfo.activeColorMode`) and re-routes the view in place (01.405 mode 9, 01.418 `P3_EDGE_DRAW_STATE p3Compat=true`). That watcher is gated to a collapsed shade, so nothing sampled the expanded shade.
- That the additive edge is clipped in P3 is consistent with the code and the report. It is not a GPU measurement.

### Change (`ShadeColorReconcile` + `HeadsUpHooks`)

A watcher for the open unlocked shade:
- **Signal and cadence.** It uses the heads-up's signal and cadence (33 ms, 4 ms minimum gap) on the same single worker.
- **Lifecycle.** It runs only while the shade is expanded, unlocked and compatibility is on, so it never runs at the same time as the heads-up watcher. It starts at open (and at bar state SHADE while expanded) and stops at close or lock; the generation is incremented on stop.
- **Heads-up unchanged.** Its gate, cadence and code are untouched.
- **Task change.** A task focus change samples at once. The watcher still covers a switch that comes later or inside the same app.

On each result:
- A result from an earlier watch is dropped.
- An unknown mode (-1, failed query) changes nothing: the cache and the cards keep the last valid mode (`SHADE_COLOR_UNKNOWN`, once per run of failures).
- Otherwise the cache (`shadeActiveColorMode`) takes the mode. Every glass card whose last applied mode differs is routed in place with `applyP3Mode`. That call already sets the compatibility and invalidates the owner view (not only `invalidateSelf`).
  - No material or blur is released or re-created, and the edge is never disabled.
  - Cards bound after the change take the current cache; recycled or reset cards are caught on the next sample without a mode change.
- The HDR listener is unchanged. The route follows the gamut, not the HDR ratio.

Instrumentation, by state change:
- `SHADE_COLOR_WATCH` start/stop, with samples, failures, changes and maximum query time.
- `SHADE_COLOR_RECONCILE`: previous and next, changed, compat, routed count, view ids, generation, display ratio, query time, round trip and time since the task change.
- Per card: `MATERIAL_ROUTE` and `P3_EDGE_ROUTE` (phase `shadeWatch`), and the draw confirmation `P3_EDGE_DRAW_STATE`, whose trace the compatibility change resets.

### Replay (`ShadeColorReplayTest`, D/N)

- 7 → 9 → 7 with 10 cards and no bind: each card is routed once per change, in place (same drawable). Endpoints: mode 0 in sRGB, compat edge mode 3 in P3.
- A failed query keeps P3.
- A stale result is dropped.
- A card bound after the change needs no route.
- A recycled card is reconciled without a mode change.
- An HDR ratio of 1 or an oscillating ratio does not decide the gamut.
- The gate is disjoint from the heads-up's.

### Remaining window (inference, V)

Polling cannot guarantee zero frames: between the physical switch and the next sample there are at most ~33 ms + round trip (~2 ms on the device) + one frame, as on the approved heads-up. Using the premultiplied program in sRGB too would remove the window, but it would change the approved SDR edge, so it is not done.

### Physical test

Stage **SHADE_COLOR** of the same collector:
- No video or screenshot.
- Open the shade on the home screen and keep it open. An app that switches the display to P3 comes to the front behind it; then, if possible, return to sRGB with the shade still open.
- Read-only SurfaceFlinger samples every ~2 s, plus the route lines.

## Configuration for the physical test (one, fixed)

- Compositor v0.53.0. One install and one userspace restart.
- App: Estrutura força 0,60, alcance 96, amostras 12, limiar 0,08; `panelblurcap` 50; card radius by rule; refraction, rim, HDR, dim 0.17 / 0.08 as approved.
- Collector `tools/collect-shade-r5e.sh` has four stages:
  - **BLUR:** the clock pattern; dump; `radii=matched|matched-structure`.
  - **OPENING:** direct openings over grey, white and black, and an app switch.
  - **EXIT:** a slow bright closing with a reversal, then a dark comparator.
  - **SHADE_COLOR:** shade held open across SDR → P3 → SDR, without video.
- Preflight checks the APK hash, the compositor PID and build, the compiled constants (`strength=0.600 reach=96.0 lo=0.080 rule=context taps=12 reads=13`), `TUNING` and `TUNING_SOURCE`.
- Manual Enter only; no timed ends. The trace is restored. Video is at 3 Mb/s.
