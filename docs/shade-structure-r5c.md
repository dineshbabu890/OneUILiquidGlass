# PR 235 R5c: panel admission and the card's structure suppression

Base: R5b (`a9b46442`). Physical verdict on R5b's blur: rejected ("uma aberração esticada"). The
tag's field discovery worked (`mCornerRadiusTL/TR/BL/BR`, both probes agree). Two separate defects
remained: the panel was almost never tagged, and inside the cards the operator drew stretched
bright blotches over a large clock.

## 1. Panel admission (Java)

### Evidence (R5b archive)
- BLUR stage: 14 `PANEL_STRUCT` lines.
  - 12 had `gate=qsOpen`. On all of them `ambientQs` was 0.0 and `composeQs` was at 1.0 or rising/falling toward it.
  - 1 had `gate=open`, 1 had `gate=shadeNotOpen`.
  - The video shows only notifications and media, with no Quick Settings grid.
- The tag went on only when `composeQs` dropped to 0 on the way out, about 120 ms before
  `shadeNotOpen` removed it again. The same pattern appears in CONTRAST: 99 `qsOpen`, 13 `open`,
  13 `shadeNotOpen`.

### Cause
`composeQs` is `SecQSPanelComposeAdapter.expansionFraction`, read through the QS edge light. On this
firmware it follows the shade window's expansion, not whether the Quick Settings panel is on screen.
`docs/qs-backlog-20261028.md` already recorded this: a lateral Notifications → QS pass arrives with
`expansion=1.0`, which only works if the panel's page was hidden while the expansion was already 1.
The R5/R5b gate treated `composeQs > 0.001` as "Quick Settings open", so the gate was closed for
the whole notification shade.

A second defect kept the panel untagged even after a correct gate change: the 120 ms poll ran only
while the panel was tagged.

### Fix
- **Visibility signal.** `QuickSettingsEdgeLight.surface()` reports the Quick Settings root's own
  presence. It is read-only, runs on the main thread and allocates nothing. It reports:
  - root known;
  - attached and `isShown()`;
  - ancestor alpha;
  - visible share of the root's area (`getGlobalVisibleRect`);
  - expansion.
- **Classification.** `PanelStructTag.qs()` maps that report to a state:

  | State | Condition |
  |---|---|
  | `UNKNOWN` | no root seen yet, or the root is on screen with an unreadable expansion |
  | `HIDDEN` | not shown, transparent, or off screen |
  | `COLLAPSED` | on screen, expansion ≤ 0.001 |
  | `OPEN` | on screen, expansion > 0.001 |

- **Gate.** `PanelStructTag.reason()` decides, in this order:
  - `UNKNOWN` → `qsUnknown` (fails closed);
  - `OPEN` → `qsOpen`;
  - `AmbientState.mQsExpansionFraction > 0.001` → veto, `qsAmbientOpen`. An unreadable ambient value
    adds no veto, because ambient may also be stale.
- **Poll.** It runs while the unlocked shade is open, whatever the tag state, with at most one poll in
  flight. Shade updates never postpone it.
  - The tag is removed at once (fail closed).
  - It goes back on only after two reads in a row (`PanelStructTag.Hold`), so a page crossing does not
    toggle it.
  - A shade update that closes the gate removes the tag at once.
- **Logging.** `PANEL_STRUCT` logs only on a change of discrete state: compiled, resolved, gate, tagged,
  bar, expanded, `qs`, and the ambient veto.
  - R5b put the raw fractions in the key, so it logged one line per frame of every opening. Those were
    the 139 lines, written on the main thread.
  - The raw values still ride on each line:
    `qsSurface=shown:…,alpha:…,share:…,expansion:…` and `ambient=…`.
  - The corner read-back runs only when the info changed.
- **Tests** (`PanelStructTagTest`):
  - the classification, including the R5b case (expansion 1 with the root hidden);
  - a replayed session: direct opening, lateral pass to Quick Settings and back, an unknown read, the
    ambient veto, the closing;
  - the hold.

### Not verified
The firmware's visibility of the Quick Settings root on the notification page is inferred from the
lateral-entry log, not observed directly. If the root is on screen there, the log shows
`qs=OPEN qsSurface=shown:true,…`, and the gate stays closed. It fails closed rather than tagging
Quick Settings.

## 2. Structure operator inside the cards (sfhook, compositor v0.52.0)

### What the card draws
`oulg_shade` reads the region texture at the refracted coordinate. With `st:1`, the operator runs on
that read, with taps at screen-pixel offsets around the refracted point. So the card draws
`OP(T_card)(x + F(x))`. This is the suppression in source space, before the optical displacement,
followed by the approved field.

The texture is RenderEngine's blur at the region's radius. Regions of the same radius share one
blurred image of the whole layer (`cachedBlurs[radius]`), so there is no crop at the card's bounds.
At equal radii the card reads the panel's image; at 40/20 it reads a sharper one.

### Host model
`tools/shade_card_struct_sim.py`, numpy only. The setup:
- the scene is a dark app with a white 15:46 clock (290 px digits, 44 px strokes), coloured patches
  and text lines;
- the card is 1320×216 with r 100, under the CPU twin of the approved field (optics 29:
  `srlong 2`, `sband .6`, `samp .3`, `sbody .03`);
- the blurs are Gaussians of AOSP's sigma for 40 px and 20 px.

GLSL = model is proven separately by `struct_render_check.py` in Mesa.

Metrics:
- `digit`: correlation of the output with the clock's shape seen through the field;
- `ghost`: structure not explained by that shape, i.e. duplicate or stretched contours;
- `middle`: max |card − panel| where the field is about 0;
- `chroma`: change of rgb − luma;
- `flicker`: mean frame-to-frame change while the card scrolls 4 px per frame.

Full table. It was run before the saturated patch beside the clock was added to the scene; CI's
`--check` scene has that patch, which moves the absolute values, not the order:

| configuration | digit | ghost | middle | chroma | flicker |
|---|---|---|---|---|---|
| R4 approved: 40/40, operator off | 0.885 | 0.0344 | 0.004 | 0 | 0.00365 |
| R5b device: 40/20, off | 0.982 | 0.0353 | 0.617* | 0 | 0.00556 |
| **R5b device: 40/20, Vogel 4 taps, 64 px** | 0.677 | **0.0392** | **0.215** | 0 | 0.00299 |
| 40/40, Vogel 4, 64 | 0.660 | 0.0262 | – | 0 | 0.00207 |
| 40/40, Vogel 8, 64 | 0.669 | 0.0190 | – | 0 | 0.00167 |
| 40/40, rings 4, 48 | 0.811 | 0.0270 | 0.003 | 0 | 0.00256 |
| 40/40, rings 6, 64 | 0.727 | 0.0199 | 0.002 | 0 | 0.00186 |
| 40/40, rings 8, 56 | 0.768 | 0.0226 | 0.002 | 0 | 0.00219 |
| **40/40, rings 8, 64 (chosen)** | 0.737 | **0.0200** | **0.002** | 0 | 0.00190 |
| 40/40, rings 8, 64, centre ×2 | 0.764 | 0.0213 | 0.002 | 0 | 0.00210 |
| 40/40, rings 12, 64 | 0.728 | 0.0198 | – | 0 | 0.00182 |
| 40/20, rings 8, 64 | 0.830 | 0.0248 | 0.073 | 0 | 0.00272 |

\* First run's metric, taken at the outline, where the approved field is largest; the later runs
take it at the card's middle. "–": not re-run with that metric.

### Findings
- **R5b's 4-tap Vogel disc is the aberration.** At 64 px over a 40 px blur (sigma about 24 px), its
  mean is the average of four one-sided, shifted copies of the structure, and its deviation is an
  estimate from four values. Over the clock, every pixel is pulled toward a different mixture of
  displaced digits. The result is dark holes, bright blotches and duplicate contours, which the field
  magnifies up to 2.55× on the long edge. The model draws them at equal radii too.
- **The unequal radii (40/20) are a second, independent discontinuity.**
  - With the operator off, the card shows the clock sharper than the panel around it.
  - With any operator on, the card's middle no longer equals the panel (0.073–0.215 against 0.002).
- **The chosen operator.** Point-symmetric taps on two rings, without changing the radius:
  - pairs at reach/2 (weight 1) and at reach (weight 0.5), with the centre included at weight 1;
  - the mean is a zero-phase low-pass, so no structure moves;
  - it removes the blotches and the duplicate contours (ghost 0.0200 against 0.0392);
  - the card continues the panel (0.002), and flicker while scrolling is lower than R4's.
- **Limit.**
  - The clock stays recognisable. The correlation falls from 0.885 to 0.737; it does not disappear.
  - No operator of this cost on a 40 px blur makes it unreadable, and none is claimed.
  - More taps (12) or a longer reach gain little in the model.
- **Not changed:**
  - the operator's weight (`k smoothstep(lo, lo + .17, d / (m + .06))`), its luma-only offset and its
    place (after the refracted read);
  - the field, the rim and the R4 fade;
  - inactive identity: `srstruct 0` emits nothing, as before.

### CI regressions
- `tools/shade_card_struct_sim.py --check`, run in `sfhook/tools/check.sh`, uses a 1440×480 crop with
  the clock, the card, a saturated patch, the full field and scrolling. It ran in 39 s on this host:
  R5c ghost 0.0247, against 0.0389 for R4 and 0.0423 for R5b; middle 0.002; correlation 0.640,
  against 0.785 for R4; flicker 0.00236, against 0.00393 for R4; chroma 0.0001; 40/20 middle 0.072.
  It asserts:
  - the R5c choice has less ghosting than R5b (≤ 0.75×) and than R4's baseline;
  - the card's middle equals the panel within 0.01;
  - the clock correlation is reduced against R4;
  - flicker is ≤ R4;
  - chroma is kept;
  - unequal radii are detected as a discontinuity;
  - `struct.h`'s tap tables equal the model's.
- `struct_render_check.py` now parses the weights and the centre. It requires every tap's mirror, and
  checks the device configuration (reach 64, 8 taps) in both program families, as before.

### Persistent evidence
SurfaceFlinger writes `/data/misc/surfaceflinger/oulg_struct` when it compiles the shade programs. The
file holds the pid, the start time, the version and the compiled constants (`pattern=rings`). The R5b
archive had no `OULG_SF` line left in the log buffer.

## 3. The R5c configuration (one; set in the app beforehand)

| Setting | Value |
|---|---|
| panel radius (`panelblurcap`) | 40 |
| card radius (`shaderefractradius`) | **auto (= the panel's 40)**; was 20 in R5b |
| `sf.srstruct` | .85 |
| `sf.srstructreach` | 64 |
| `sf.srstructlo` | .08 |
| `sf.srstructtaps` | **8**; was 4 in R5b |
| `sf.srstructdiag` | 0 |
| `shadestructpanel` | 1 |
| `paneldim` | .17 |
| `paneldimramp` | 240 |
| `shadehdr` | 1 |

The compositor changed (v0.52.0), so it needs installing once from the app, and the userspace
restarted once. Nothing else is restarted.

## 4. Evidence chain and what stays unobservable

| Stage | Evidence |
|---|---|
| Compiled | `debug.oulg.sf.clear` ending `,st:1`; `oulg_struct` file with the constants and `pattern=rings` |
| Admitted / submitted | `PANEL_STRUCT gate=open tagged=true qs=HIDDEN` with `now=[44.25, 44.25, 44.25, 44.25]` |
| Received by SurfaceFlinger | the collector's full `dumpsys SurfaceFlinger`, taken only after the tag has been the current state for ≥ 1 s with the shade expanded, and checked again after the dump (`valid=1`) |
| Recognised in the draw | not observable without the visual diagnostic. The hook rewrites shader sources only and sees no per-draw uniforms. The claim is the visual result plus the chain above; the read-back alone is not a draw. |

## 5. Collector (`tools/collect-shade-r5c.sh`)

### Preflight
The script records the reason and stops if any of these fails:
- `sf.clear` must be `…,st:1`;
- the running SurfaceFlinger's `oulg_build` must show v0.52.0 for its pid;
- `oulg_struct` must show `strength .85`, `reach 64`, `lo .08`, `taps 8`, `pattern=rings`, `diag 0`
  for that pid;
- no diagnostic may be on.

### Stages
- **BLUR.**
  - One direct opening over the clock pattern.
  - Hold about 4 s, then scroll the notifications across the clock.
  - The event-driven snapshot comes from polling the trace (not `tail -F`), at most two attempts, each
    with a verdict file.
  - Also recorded: the gate histogram and the card and panel radii.
- **CONTRAST.** Optional: grey, white, then one uninterrupted dark→light→dark session.
- **HDR.** Only with real HDR content playing.
- **PERF.** Only after a valid snapshot and the user's yes. No trace; gfxinfo plus the SurfaceFlinger
  dump before and after.

The only property the script changes is `trace`, which it restores.

## 6. Not addressed here
- **Contrast policy.** Unchanged. In R5b, `hdrRatio` was 1.0 in all 112 samples, so the HDR path was
  not exercised.
- **Delay and jank at the direct opening.** Acquisition took 25–234 ms, median 101.5, measured under
  the trace. The only change is the removal of R5b's per-frame `PANEL_STRUCT` logging and read-back on
  the main thread. No acquisition change, no performance claim.
