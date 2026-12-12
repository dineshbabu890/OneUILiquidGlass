# PR 235 R5: opening contrast choice and panel dim onset

Base: 3dd7c3ed (R4). Not physically validated. Approved values are unchanged: paneldim 0.17,
sf.srdim 0.08, shadecap 0.55, shadelift 0.45, and the R2/R3/R4 behaviour.

## A. Opening ink over intermediate backdrops (`ShadePerceptualPolicy.acquire`)

### Device evidence (R5)
- Direct openings kept the luma-classified white ink past shadecap:

  | Gen | Mean | p90 | Deficit |
  |---|---|---|---|
  | 23 | 0.4933 | 0.5473 | +0.0079 |
  | 27 | 0.5081 | 0.5649 | +0.0228 |
  | 15 | 0.4059 | 0.6400 | +0.0103 |

- Gen 18 reached the same region from a light backdrop and held dark ink with a margin of about 0.11.
- Cause: `initial()` only trimmed the veil of the one proposal that stylelo/stylehi gave it.

### Change
At acquisition both inks are judged on the opening's own sample. This uses `predictedLuma` with the
weight `start()` draws, the same margins, and maxVeil:
- **Legible proposal** (margin ≥ 0): it stays, unless the R3 preference applies exactly (margin
  < RELEVANT 0.03, the other ≥ RELEVANT and ≥ PREFER_GAIN 0.06 more).
- **Short proposal:** take the other ink if it is legible. Otherwise add the smallest neutral veil
  (≤ maxVeil) that a revision would repair the proposal with. If that is still short, take the less
  short of the two.
- No luma threshold, no extra sample, no change to revisions or their confirmations.

### Model audit (dim)
- The swapped palette turns on the panel dim (`adoptGrid` → `panelDim`).
- Refracting cards continue the dim inside the card as 1 − srdim (0.92). This is profile 2's level 1, a
  multiplicative gain in `OULG_FS_SHADE_*`.
- At acquisition the swapped ink's body is therefore judged at `predicted × (1 − srdim)` when the cards
  refract and paneldim > 0. Non-refracting cards do not take the panel's colour, so the gain there is 1.
- Effect on gen 15: with gain 0.92 dark ink is short too (−0.011). The choice is white ink with a 0x06
  black veil.
- Revisions keep their own model, unchanged.

### Region 40/20
- The sample (mean, p90) comes from the unblurred low-resolution capture, not from the 40 px panel or the
  20 px card blur.
- p90 is therefore a conservative (higher) estimate of the highlights a 20 px card shows.
- The model is an sRGB luma proxy, not measured contrast.

### Header limitation
The header on near-white stays white (headertone = false). This is unchanged and recorded as a
limitation.

### Trace
`SHADE_ACQUIRE_CHOICE` is logged once per opening, with:
- the proposal;
- the choice and its reason;
- both margins;
- the weight and swapGain.

### Tests
`ShadeAcquireChoiceTest` covers:
- the three device openings: legible, and gen 23/27 take dark ink with margin ≥ RELEVANT;
- a direct opening matching the light history;
- stability: the revision rules do not undo the choice over 5 s;
- extremes unchanged;
- p90 deciding at one mean;
- saturated colours never worse;
- a 0.20–0.80 sweep that is legible everywhere and changes ink exactly once;
- textswap off.

## B. Panel dim onset (`DimRamp`, `paneldimramp`)

### Device evidence (R5, gen 20)

| Time | Event |
|---|---|
| 05.744 | open |
| 05.778 | radius 40, appliedColor 0 |
| 05.804 | SHADE_ACQUIRE at 61 ms |
| 05.809 | appliedColor 0x2b000000 |

The panel's whole colour stepped by 43/255 in one blur update.

### Change
- The decision is not delayed. The foreground, the palette and the cards' material are applied at once.
- The panel colour's dim alpha follows a smoothstep in time from the decision, over `paneldimramp` ms
  (default 240, live; 0 = the R4 step).
- The panel's blur is set again on every frame (Choreographer) until the dim is whole.
- SystemUI's own blur calls in the meantime take the same level.
- The level is monotonic in time and computed from one start per opening. A late call, a cancel or a
  reversal never steps the dim back, and it never doubles.
- The ramp stops on close or detach.
- At 120 Hz the largest per-frame step is 3/255, against 43/255 before.

### Cards
- Refracting cards take profile 2's discrete level 1 (1 − srdim) at the ramp's midpoint, when the
  panel's dim is half way. Neither surface leads the other by more than half the ramp.
- srdim stays 0.08 and paneldim stays 0.17. They are not equalized.

### Trace
- `PANEL_DIM` logs rampMs, tFromOpen and nativeRadius.
- `PANEL_DIM_RAMP` logs three phases with the applied colour, t and the frame count:
  - `cards`: the midpoint;
  - `whole`: the dim is complete;
  - `cancelled` or `off`.

### Limits
- The ramp is in the module's time, not in the presentation time measured in SurfaceFlinger.
- Not every flash is proven to be the dim.

## Final collection (`tools/collect-shade-r5.sh`, Termux, manual)

### Before running
For the blur stages, do this in the app:
1. Set Glass > Structure suppression in the blur (`sf.srstruct`) to 0.85.
2. Install and self-test the compositor.
3. Restart userspace yourself.

The script never restarts anything. It accepts `sf.clear` exactly equal to the R4 identity, or that
identity plus `,st:1`. Without `st:1` it skips the blur stages and says so.

### What it changes
Only `paneldimramp` and `shadestructpanel` (both live) and `trace`. All three are restored on exit.
It also records the installed APK's SHA-256, the identity and the reference properties.

### Stages

| Stage | Setting | What it covers |
|---|---|---|
| `R5_direct_grey` | | Direct openings over intermediate backdrops |
| `R5_direct_light` / `_step` / `_repeat` | `paneldimramp` 240 / 0 / 240 | Direct openings over a light backdrop |
| `R5_dynamic` | | Dark → intermediate → light → intermediate within one session |
| `R5_blur_panel_and_cards` / `_cards_only` / `_repeat` | `shadestructpanel` 1 / 0 / 1 | Clock, small text, colour patches, grid and video; Quick Settings once |
| `R5_struct_diag` | | Only if `sf.srstructdiag` 1 was compiled |
| `BENCH_struct_panel_*` | | No trace and no recording; SystemUI gfxinfo only. SurfaceFlinger's GPU cost is not measured here |

## C. Contrast over HDR video (`shadehdr`, default 1, live)

### User report (09/12)
- Over HDR video the shade showed a dark card body with black text on the screen.
- A screenshot of the same moment shows light cards with dark text. The screenshot is the SDR
  rendition and does not match what the display shows.

### Hypothesis
- While HDR content is shown, the display draws the SDR layers (the shade and its cards) at
  1/hdrSdrRatio of the HDR peak.
- The backdrop capture that the policy judges is SDR tone-mapped, so it reads the app as light and
  chooses dark ink.
- On the screen, beside the HDR highlights, the body looks dark.

### Change
- `Model.displayDim` is 1/hdrSdrRatio, read from `Display.getHdrSdrRatio()` (API 34) when the model is
  built. It is 1 below a ratio of 1.05.
- The body's predicted luma is dimmed by that factor in linear light (gamma 2.2), in both the
  acquisition and the revisions.
- No HDR (ratio 1) gives exactly the R5 model, which is tested. `shadehdr` 0 turns it off.
- Logs: `hdrRatio` in `SHADE_ACQUIRE_CHOICE` and in `SHADE_POLICY_SAMPLE`.

### Material coherence
A sweep test shows the module never produces a dark-ink material with a black veil, or a light-ink
material with a white veil (`ShadeHdrContrastTest.inkAndVeilNeverFight`). The "dark body + black ink"
seen on the device therefore comes from the display or capture mismatch above, not from the module's
own veil.

### Not changed
- The heads-up pop-up's tone path (`hupolicy`).
- The header.
- QS.

These are not covered by this change.

### Physical status
Unvalidated. One HDR opening is part of the R5b collector's CONTRAST stage.
