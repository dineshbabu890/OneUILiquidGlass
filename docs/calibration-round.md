# Perceptual and aesthetic calibration: Notification Shade and heads-up

Base: `main` at `dd322fe` (PRs #230 and #233, physically approved). No later approved change exists on
`main`. Optics stays 29, compositor v0.50.1/52: **this round changes no compositor code and no GLSL**.

Order of the request: stage 1 (shade aesthetics) → physical validation → stage 2 (heads-up policy) →
physical validation → stage 3 (heads-up optics). Each stage is a separate, live, reversible property.
Stage 1 is on by default; stage 2 is off by default; stage 3 is designed here and not implemented,
because it depends on the validation of the first two.

## 1. Stage 1 — Notification Shade

### 1.1 Audit of the approved transition

What changes on a card when the open shade revises its material (`ShadePerceptualPolicy.offer` accepts,
`adoptGrid(…, "legibility", …)`, `State.setTone(…, decision)`), on the device's route (`sfrefract=1`,
`live=0`, `shaderefract=1`, native filter, `rm:1`):

| element | before the switch → after | timing | verdict |
|---|---|---|---|
| veil (region colour) | native (semalpha 0: none) ↔ light glass `shadelightglass` 0.05 × tone opacity (white 13/255), or a small black/white repair ≤ 24/255 | `VeilRamp` over `REVISION_RAMP_MS` 360 ms | already minimal; unchanged |
| text and icon polarity | native light ↔ dark | at the veil's midpoint (`flushPendingSwap`) | text stays legible: the swap happens when the veil is half-way; unchanged |
| glass light style | `setLightStyle` at the midpoint | step | on this route it changes only `outline()` and the thickness shadow, both gated by `Tuning.live`, and `SharedGlassFill` (shared backdrop only): **no visible step here**; unchanged |
| **Body brightness** (`shadebodylift` 0.15 × weight) | **weight frozen at the opening** | `BodyRamp` 360 ms, started at the midpoint | **defect, fixed (1.2)** |
| bright-edge boundary (`brightEdge`) | continuous smoothstep of the card's own mean/p90 | every draw | continuous; unchanged |
| edge diffusion | 0 on refracting cards (`rm:1` owns the rim) | — | unchanged |
| compositor rim (`srrim`), field, chromatic influence | from the sampled colour, per pixel | live | unchanged |
| panel dim (`paneldim` 0.17) | held for the opening | — | unchanged (section 10.2 of `shade-refraction.md`) |

The defect: `ShadePerceptualPolicy.start` computes Body brightness's weight once,
`BodyLift.adaptiveWeight(mean, p90)` of the opening's sample (1 up to effective luma 0.30, smoothstep to
0 at 0.75), and `accept` never recomputed it. `pushBodyLift` reads `shadePolicy.bodyWeight()` for every
unlocked card, so after a revision the card is lit for the opening's backdrop, not the one it shows:

| revision | weight kept (PR 233) | weight of an opening over the new backdrop | body light (predicted body luma, `ShadePerceptualPolicy.predictedLuma`, validated model) |
|---|---|---|---|
| opened dark (0.10) → light (0.72), light glass + dark ink | 1.00 | 0.0015 | 0.802 instead of 0.755: +0.047 of white that this round removes |
| opened light (0.72) → dark (0.10), native light ink | 0.0015 | 1.00 | 0.189 instead of 0.214: the approved dark look's +0.025 missing, restored by this round |

The first row is the "material whitens when the ink inverts" seen on the device: the light glass itself
adds 13/255 white; the frozen lift added roughly three times that. The second row is the opposite:
after switching back over a dark app the card is flatter than any dark opening.

### 1.2 Change (`shadelightadapt`, default 1, live)

- `ShadePerceptualPolicy.accept`: with `reweighOnRevision(true)` the weight becomes
  `BodyLift.adaptiveWeight(sample.mean, sample.p90)` of the accepted sample, and the baseline deficit is
  measured with that weight, exactly as `start()` would for an opening over that sample
  (`ShadeLightCalibrationTest.revisedWeightEqualsAnOpeningOnTheSameSample`). The decision logic, the
  constants and the cadence are unchanged; only what is drawn after a decision changes.
- `State.setTone`: on an in-session revision the body lift starts easing with the veil instead of at the
  midpoint, so veil, body and text finish within the same 360 ms (before: the lift started at 180 ms and
  ended at 540 ms).
- Polarity and illumination are decoupled: the weight depends on the backdrop's luminance only, never on
  the ink. The ink's role stays where it was: under light ink the lifted body is held under `shadecap`
  (`BodyLift.delta`), under dark ink it only gains contrast.
- Continuity: the weight is a smoothstep of the effective luma; the test sweeps 0–1 in 0.005 steps and
  finds no weight step above 0.02 and no added-light step above 0.004 luma; at 1.0 the added light is
  below 0.001 (no white saturation). The regimes requested (dark: full approved lift; intermediate:
  proportional; light: progressively less; extremely light: none, with the existing `brightEdge`
  boundary keeping the outline) are this one function.
- `shadelightadapt=0` restores PR 233 exactly (the weight stays the opening's, lift starts at the
  midpoint).

Not changed, with the reason:
- `REVISION_RAMP_MS` 360 ms: no defect attributable to its duration was found; the desynchronised lift
  was the only element outside it.
- `shadelightglass`, `shadebodylift`, `shadelinegain`, `shadediffuse`, `shadediffreach`, `paneldim`,
  `panelblurcap`, `shaderefractradius`, `sf.srfilter`, `sf.srlong`, `sf.srrim`: the approved reference.
- The light-style step: invisible on the device's route (table above).
- The policy's timing, dead band and relevance (approved).

## 2. Stage 2 — heads-up perceptual policy (`hupolicy`, default 0, live)

### 2.1 Audit

- A heads-up measures the backdrop under itself every 50 ms while it enters or after a touch, every
  250 ms otherwise (`popupTone`). The first sample decides its look; later ones go through `ToneGate`
  (`popuplock=1`): a reading of the other class (`stylelo`/`stylehi` hysteresis) is confirmed by a second
  one 100 ms later (dwell 220 ms), and a **strong** reading (|luma − 0.55| ≥ 0.2) applies **at once, from
  one sample**.
- Sources of the excess sensitivity:
  1. one bright frame of a feed (an image scrolling under a dark-backdrop heads-up) is "strong" and
     swaps the ink (`HeadsUpPerceptualPolicyTest.aSingleBrightFrameNeverSwapsTheInk` shows the gate
     flipping on that sample);
  2. the decision is a class (light/dark), not a legibility deficit: a mid-tone drift across a threshold
     swaps although the ink in use is still legible;
  3. geometry and contrast are mixed: a sample taken while the heads-up slides or is dragged is a
     different region and can confirm or start a change.
- On the device's route (`sfrefract=1`, `live=0`) the heads-up's veil is **not drawn** into the body
  (`BackgroundBlurBridge`: the lens route draws `popupVeil` only with `live`); it only drives the text
  and edge transition. This is why `lightglass` 0.75 → 0.05 changed nothing visible: the light glass
  of the heads-up does not exist on that route. A legibility model must not count that veil.

### 2.2 Design

- `ShadePerceptualPolicy` gains a `Timing` (the shade's is `SHADE`, the PR 233 constants, unchanged and
  tested) and a `Model.veilDrawn` flag. The decision rules are shared; each surface keeps its own
  controller (the shade's in `updateShadeGrid`, the heads-up's in `popupPolicySample`).
- `HeadsUpPerceptualPolicy` (pure): one per heads-up row, reset on each arrival.
  - **Acquisition** (unchanged): the first sample and samples taken while the heads-up enters decide
    through the existing first decision and gate. The policy records the look and the sample it was
    chosen with.
  - **Revision**: from the first sample taken while the heads-up is still and opaque, the policy starts
    from the acquisition's sample (so a look acquired mid-slide that is wrong for the settled backdrop is
    still repaired, `aLookAcquiredMidSlideIsRepairedOnceSettled`) and decides on the predicted deficit of
    the ink in use.
  - **Geometry**: a sample taken while the heads-up moves (alpha < 0.99 or > 8 px since the previous
    sample) decides nothing and drops a pending change.
- Timing (`HeadsUpPerceptualPolicy.TIMING`), chosen for a surface that lives a few seconds:

  | | shade | heads-up |
  |---|---|---|
  | persistent worsening (severity ≤ 0.05) | 900 ms | 450 ms |
  | extreme (≥ 0.12) | 300 ms | 150 ms (three samples at 50 ms: one transient frame never confirms) |
  | removal of an unneeded correction | 1800 ms | 900 ms |
  | sampling while pending / idle | 100 / 900 ms | 50 / 250 ms (the existing cadences) |

- On the device's route (`veilDrawn=false`) a repair by veil is predicted to change nothing, so the
  policy degrades to ink changes with hysteresis: light ink is replaced once the backdrop passes
  `shadecap` + 0.03 (0.58) for the confirmation, dark ink once it falls under `shadelift` − 0.03 (0.42).
  On the Live route the veil repairs small deficits and is removed when no longer needed.
- Trace (`debug.oulg.trace=1`): `HU_POLICY_SAMPLE … settled=… decision=… reason=… confirm=…` per
  sample, never per frame; acquisition gate lines carry `phase=acquisition`.

Known limit: the prediction ignores the compositor's heads-up material (`sf.hclift` 0.30 lifts the body;
`hcneutral` desaturates highlights). The previous classifier ignored it too. Stage 3 is where that
belongs.

### 2.3 Transitions heads-up → shade → app (audit, no change)

- A heads-up pulled into the shade: the row's surface becomes `shade` and `setNative()` resets it at
  once; the shade's own opening decision then applies. The heads-up policy is reset with the next
  arrival, so no heads-up decision leaks into the shade.
- The refraction route excludes a card while a heads-up shows (`surface`) and during scaling (`scaled`,
  `pending`); the collapse `panel → surface → lens` route change (section 10.3 of
  `shade-refraction.md`) is unchanged.
- Opening an app from the shade: unchanged; the PR 233 grid fix holds (no diagnostic block without
  `sf.srdiag=1`).

## 3. Stage 3 — heads-up optical material (design only)

Facts from the code: `sf.hclift` is `rgb = 1 − (1 − rgb)^(1 + hclift)` on every heads-up body pixel
after the material (`OULG_FS_LIFT_FMT` in `oulg_material_hu`), independent of the ink; its largest
absolute effect is on mid tones. `hcneutral` pulls light, unsaturated pixels toward grey.

Proposal for the next round, once stages 1 and 2 are approved:
- an adaptive heads-up lift: `k_eff = hclift × (1 − smoothstep(a, b, Y))`, with `Y` the body's wide
  local mean that the adaptive body kernel already computes (`oulg_hu_adapt`), not the pixel itself
  (a per-pixel `Y` can invert local contrast); dark backdrops keep `hclift` exactly (`Y < a`);
- the light-ink bound the shade uses (`BodyLift.delta`: never above `shadecap`), as a compositor clamp,
  so the lift cannot erode light-ink contrast;
- emitted only when a new `debug.oulg.sf.hcliftadapt` is set: unset, the generated GLSL must stay byte
  identical to optics 29 (`inactive_identity_check.sh`), no extra texture read, compile-time
  (userspace restart).
It is not implemented here: it is a compositor change that needs its own identity, glslang and physical
checks, and the request orders it after the validation of stages 1 and 2.

## 4. Checks run on host

- Unit tests: `ShadeLightCalibrationTest` (revision weights both ways, identity with an opening,
  continuity of the light, PR 233 clock), `HeadsUpPerceptualPolicyTest` (stable backdrops, oscillations
  at every threshold, one bright frame vs `ToneGate`, flashes shorter than the confirmation, extreme and
  moderate latencies, the way back, legible drift, motion, mid-slide acquisition, ink-only repair and
  hysteresis on the compositor route, relaxation on the Live route), the existing
  `ShadeAdaptationReplayTest`, `ShadePerceptualPolicyTest`, `ShadeRevisionTransitionTest`, the
  registry/matrix contracts (`CONTROL_MATRIX` regenerated); full `testDebugUnitTest`; `lintDebug`.
- Generators (`tools/generate-*.py`), `test-distribution.py`, `live_check.sh`.
- `sfhook/tools/check.sh` is unaffected: no compositor file changed (the CI runs it).
- Not measurable on host: the look, the perceived stability, cost (no new per-frame work: the heads-up
  sample adds a 256-bin histogram and channel sums to the existing every-third-pixel pass).

## 5. Physical validation (short, manual)

Install the PR's signed APK. No compositor update, **no userspace restart** for anything in this round:
both properties are module properties, read live.

Stage 1 (default on). Compare on the same content, shade open, backdrop changed by hand dark → light →
dark:

    su -c 'setprop debug.oulg.shadelightadapt 0'   # PR 233 reference
    su -c 'setprop debug.oulg.shadelightadapt 1'   # this round (same as empty)

Expected with 1: after a dark → light switch the light glass is not whiter than a shade opened directly
over the light app; after light → dark the cards match a shade opened over the dark app. With
`debug.oulg.trace=1`, `BODY_LIFT … weight=` follows the revision's luma (≈1 over dark, ≈0 over light),
`phase=later-ease rampMs=360` at the veil's start.

Stage 2 (only after stage 1 is approved):

    su -c 'setprop debug.oulg.hupolicy 1'   # policy
    su -c 'setprop debug.oulg.hupolicy 0'   # previous gate (same as empty)

Test: heads-ups over a dark feed scrolled past bright images (no swap expected), over a mid-tone app
(no swap), an app switched dark ↔ white while a heads-up shows (swap within about 0.2–0.5 s), a
heads-up dragged (no change while moving).

Optional read-only collector, three stages (shade, heads-up, transitions), each started and ended with
Enter; it sets nothing:

    bash /storage/emulated/0/Download/collect-calibration.sh

| property | default | effect | restart |
|---|---|---|---|
| `debug.oulg.shadelightadapt` | 1 | stage 1: body light follows the revised backdrop | no (live) |
| `debug.oulg.hupolicy` | 0 | stage 2: heads-up perceptual policy (needs `popuplock=1`) | no (live) |
| everything else | unchanged | approved PR 233 values | — |

No merge or release without physical approval.

## 6. Round R2 — stage 1 after the physical A/B of 09/12/2026 (stage 1 rejected)

Device: SM-S938B, One UI 9 / Android 17, APK `0.1.133-pr235+g973d403fe9`, compositor identity
`hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1` (unchanged by this round). The user saw a
smoother transition (keep it) but a slow opening, slow in-session changes and imperfect contrast
choices. Heads-up (stage 2 stays default off, its clock untouched) and stage 3 are out of scope;
no compositor, Quick Settings, approved property or dimming change.

### 6.1 What the evidence and the code showed

| Finding | Evidence | Cause in code |
|---|---|---|
| No pre-open capture at the first frame | 13/13 `SHADE_OPEN_BEGIN preValid=false preAge=-1`; the gesture's capture lands 77–134 ms *after* the opening starts (`SHADE_PREFETCH state=preopen tFromOpen=77..134`) | The capture asked for on ACTION_DOWN takes ~100–180 ms; the opening starts 35–205 ms after the touch. Nothing was invalid: `preGrid` was still in flight. The shared 8 Hz preview was stale at every opening (`PANEL_PREVIEW_MISS ageMs` 256 ms – 36 s); why it stops while the shade is closed is **not established** (no `CAPTURE_SKIP` in the selected log). R2 logs it per opening (`previewAgeMs`, `preInFlightMs`, `capture`). |
| Previous palette on the first frames | gen 95: `SHADE_PALETTE_HOLD age=3686 swap=true`, first visible material `heldPalette` native then light at 89/92 ms, the opening's own dark capture at 231 ms | `beginShadeTone` held the last palette for up to 30 s whenever the foreground task had not changed. |
| Post-open capture confirmed against stale state | a held palette has the new generation, so `updateShadeGrid` sent the opening's first capture to `shadePolicy.offer` with the previous opening's reference | `updateShadeGrid` only checked the palette's generation. |
| Slow detection | gen 92: 4 accepts, `pendingMs` 391–491 ms on capture timestamps, `confirmMs=300` | idle cadence 900 ms + capture age + 300 ms confirmation. |
| Weight frozen between accepts | gen 92: hold over 0.4902/0.5282 kept weight 1 (target 0.553) when reached from dark, 0.035 when reached from light; 0.8804/0.9516 kept 0.035 (target 0) | `accept()` re-weighed; a hold changed nothing optical. |
| No 360 ms ramp after the opening | gen 92: 12 `opening-now/0`, 96 `prepare/0`, no `later-ease` | `GlassDrawable.setBodyLift` judged visibility from a draw within 100 ms; a settled card in the open shade is not redrawn while nothing changes. |

### 6.2 Changes

1. **Acquisition** (`HeadsUpHooks.beginShadeTone`, `updateShadeGrid`, `paletteHoldAllowed`).
   - The held palette now covers an opening only when capture is unavailable or within
     `UNLOCK_HOLD_MS` = 2.5 s of an unlock (the secure lockscreen's capture gap it was written
     for). Otherwise it is refused (`SHADE_PALETTE_HOLD state=refused`) and the cards keep their
     native look until the opening's own capture lands; no wallpaper, no retained panel.
   - A capture that arrives before this opening has adopted one (held palette or nothing) is an
     acquisition (`SHADE_ACQUIRE`), never a confirmation against the previous opening's policy.
   - The locked-shade path is unchanged.
2. **Detection cadence** (`shadesample`, ms, default 250, live).
   - Only the idle interval between in-session reads changes. The confirmations stay 300 ms
     (extreme), 900 ms (persistent) and 1800 ms (relax), on capture timestamps.
   - A shared preview newer than the last sample is still reused instead of a new capture.
   - Deduplication, task-change bursts, suspension outside the shade and contrary-sample
     cancellation are unchanged. 900 restores the PR 233 cadence. This is an experiment, not an
     approved constant.
   - Cost: up to 4 one-shot captures/s at 1/8 resolution while the shade is open and the preview
     is stale. Not measured on the device yet: the BENCH stage collects SystemUI frame stats.
3. **Optics independent of polarity** (`ShadePerceptualPolicy.trackOptics`, on with
   `shadelightadapt`).
   - A fresh, valid sample whose weight differs by more than 0.05 from the drawn one, or whose
     mean or p90 differs by more than 0.03, starts a candidate. Near the endpoints the weight band
     is 0.005, so a very light backdrop reaches 0 and a dark one reaches 1.
   - The candidate is adopted after 300 ms of consistent captures. A contrary sample drops it
     (`suppressed:returned`); an inconsistent one restarts it.
   - Adoption updates the weight and the whole-viewport basis (mean, p90, RGB: the basis the
     material is decided on). `applyShadeOptics` re-lights each shade card from it and BodyRamp
     retargets from what is on screen. Palette, rows and foreground are not touched; a hold is
     not promoted to a revision. `SHADE_OPTICS` logs each change.
   - `shadelightadapt=0` is the #233 path: no re-weighing, no tracking. A replay test verifies
     that the weight stays the opening's.
4. **Contrast model** (`ShadePerceptualPolicy.offer`).
   - With tracking on, the current material and every candidate are judged with the weight the
     optics converge to on the sample, because that is what persists whichever polarity wins.
     Without tracking, the drawn weight is used as before.
   - The weight drawn during easing is not used for decisions. Deficit, repair, the opposite ink
     and relax are all evaluated with that one weight.
   - Thresholds, `initial()` (weight 0 for the light-glass veil search, which is conservative)
     and the oscillation rules are unchanged. Polarity on the device's samples is identical (test
     below).
   - Luminances are the sampler's sRGB proxy, not WCAG or panel photometry.
5. **BodyRamp visibility** (`BodyRamp.hiddenReason`, `GlassDrawable.setBodyLift(..., ownerVisible)`).
   - Visibility comes from the card's view: attached, window visible, `isShown`, the product of
     ancestor alphas above 0.01, and a non-empty global visible rect. The last-draw rule remains
     only for owners that report nothing.
   - A visible settled card eases over 360 ms; one hidden or reused is prepared at once; the
     120 ms opening correction is unchanged. A retarget during easing starts from the current
     value, and the same target never restarts the ramp.
   - `BODY_LIFT` adds `visible=<yes|reason>` and `up=` (uptime).
   - The invalidation path is unchanged: `setBodyLift` calls the owner's
     `postInvalidateOnAnimation`, and every easing draw asks for the next frame.
6. **Instrumentation** (single lines, no per-frame trace in normal mode).
   - New events: `SHADE_OPEN_BEGIN` (preview age, capture in flight, availability, time since
     unlock), `SHADE_PRECAPTURE` (gesture capture landed, request→land, consumed or late),
     `SHADE_ACQUIRE`, `SHADE_PALETTE_HOLD state=refused`, `SHADE_OPTICS` (old→new weight,
     mean/p90/RGB, cards, hidden cards), and `SHADE_POLICY_SAMPLE` (`optics=` and `weight=`,
     trace only).
   - New fields carry `up=` (uptime ms), the clock of `captured`. The `t=` field of every line is
     elapsed realtime: do not subtract one from the other.
   - `BODY_LIGHT_DRAWN` is a draw, not a proven presentation time.

### 6.3 Tests (host)

- `ShadeR2ReplayTest` replays the device's 192 samples (`app/src/test/resources/pr235_r2_policy.csv`)
  for gens 91/92/95/97/99. It checks that:
  - every sustained backdrop ends at its opening weight within the band, whatever came before;
  - the 0.4902/0.5282 backdrop gets one weight from both histories;
  - 0.8804 takes no lift;
  - gen 92's four polarity revisions match the device's, with tracking on and off;
  - the 0.51/0.47 oscillation changes no ink;
  - `shadelightadapt=0` keeps the opening weight.
- `ShadeR2PolicyTest` covers the optical candidate (flash, restart, stale, applied), checks that
  faster detection confirms on the same capture-time rules, and that `retime` keeps a pending
  start. It also pins the shade's confirmation clock and the heads-up `TIMING`.
- `BodyRampVisibilityTest` covers:
  - hidden reasons;
  - owner visibility winning over the last draw;
  - a visible revision 5 s after the last draw easing over 360 ms and ending;
  - a retarget with no jump;
  - a hidden row prepared at once;
  - the 120 ms opening correction;
  - the same target not restarting the ramp.
- `ShadePaletteHoldTest` (Robolectric, CI) covers `paletteHoldAllowed` and `shadeTiming`.
- `ShadePerceptualPolicyTest`, `HeadsUpPerceptualPolicyTest` and `ShadeLightCalibrationTest` run
  unchanged. Tracking is off by default in the class, so the heads-up and older expectations keep
  their behaviour.

### 6.4 Physical collection R2 (`tools/collect-shade-r2.sh`)

Termux, root, manual. Each step starts and ends with Enter and `p` skips it. The script opens no
app, sets no countdown and imports no settings, restores `shadelightadapt`, `shadesample` and
`trace` on exit, and writes `Download/OULG_PR235_SHADE_R2_<stamp>.tar.gz`. It refuses to run on
a different compositor identity or with a diagnostic on. It uses the same video and the same rows
as the 09/12 run.

| Stage | shadelightadapt | shadesample | Purpose |
|---|---|---|---|
| A_dynamic | 1 | 900 | R2 fixes with PR 233's detection cadence |
| B_dynamic | 1 | 250 | R2 fixes with the 250 ms experiment |
| B_direct | 1 | 250 | openings over each fixed backdrop (dark, two intermediates, light, near white) |
| BENCH_B | 1 | 250 | no trace, no recording: 5 + 5 openings, SystemUI `gfxinfo` |

To read from the log, measured separately per change:
- detection: first `SHADE_POLICY_SAMPLE` with `pending`, minus the capture that first saw the
  change;
- confirmation: `accept` `pendingMs`;
- first correct foreground: `TEXT_REAPPLY` / `FIRST_VISIBLE_MATERIAL`;
- end of easing: `BODY_LIGHT_DRAWN` after a `BODY_LIFT phase=later-ease`.

The latency targets are experimental: first valid reading at or before the first draw where
possible, then detection at about 250 ms plus capture age. Compare against the 09/12 baseline and
check that stability holds. Physical approval is required before any merge.

## 7. Round R3 — refraction controls, neutral/colourful gains, intermediate contrast

R2's initial acquisition (median 32 ms, `held=false`) is physically approved. So are the
independent light adaptation and the BodyRamp interpolation. R3 leaves all three untouched: no
change to `adoptGrid`, the palette hold, the policy's clocks or `BodyRamp.set`. Quick Settings,
PR 234, heads-up, the lock screen and the Now Bar are not touched.

### 7.1 R3.1 — "Refração" group in the Notification Shade section

- **Where:** `CONTROL_MAPPING.json` adds the shade detail group `refraction` on route F, the lens
  route the shade takes. Its keys, in order: `shaderefract`, `sf.shaderefract`, `sf.sramp`,
  `sf.srband`, `sf.srbody`, `sf.srlong`, `shaderefractradius`, `sf.srfilter`, `sf.sredge`,
  `sf.srcore`, `sf.srrim`, `sf.srlight`, `sf.srdim`.
- **Diagnostics:** they leave the technical "diagnostic" group, which keeps only
  `shaderefractdiag` and `sf.srdiag`. No key appears twice.
- **Names:** titles follow the handoff (`Controls`, `generate-settings.py`, EN translations).
  Section is Glass/Edges/Colour and tier is Advanced.
- **Defaults:** stored keys, domains and defaults are unchanged, and no preset is reapplied. The
  limits are the compositor's own (`oulg_fix_clear`: `acap = (0.75 - sbody) / 1.5`, the anti-fold
  invariants).
- **Applicability:** read from the effective route, not the preset name.
  - `shaderefract`: active only when the observed identity `debug.oulg.sf.clear` reports `sr:1`
    at optics 27 or later. This is a pure-Java copy of `Tuning.compiledShadeRefract`.
  - Before that it shows "Requer o Material refrativo do compositor compilado (sr:1); aplicado
    após reiniciar o userspace". It is still usable, because the switches that enable the route
    are never locked.
  - `shaderefractradius`: additionally requires `shaderefract`.
  - Compiled `sf.sr*` keys require the desired `sf.shaderefract=1`, then are "Aplicado ao
    reiniciar o userspace". This separates desired from compiled.
  - `sf.sredge` and `sf.srcore` are inactive on the native filter (`sf.srfilter 0`): they are
    disc-only.
  - `sf.srrim` is inactive on the disc filter: `oulg_shade_rim` requires `sfilter == 0`.
  - `shadediffuse` and `shadediffreach` are inactive while an admitted card hands its edge to the
    compositor rim (`rm:1`, `NotificationEdgeLineGain.compositorShadeLight`).
- **Fixed description:** `sf.srdim` now states paneldim approved 0.17, reference 0.08. The code
  default of `paneldim` stays 0.08.

### 7.2 R3.2 — neutral / colourful gains (Java, live, unlocked shade only)

**`ShadeChroma.share(rgb)`**

- Colourfulness is a continuous measure, separate from luminance: `(max - min) / (max + 0.10)`,
  then smoothstep 0.12 → 0.40, times smoothstep 0.03 → 0.12 on `max`.
- Near black: the pedestal and the dark fade protect it. There is no division by a luma near zero.
- Neutrals of any luminance read 0, including the warm greys of the R2 run. White is
  high-luminance and neutral, not dark grey.
- Saturated blue, red and green read 1.
- `gain(rgb, n, c) = n + (c - n) * share`. It is exactly 1 when both gains are 1, so the defaults
  are R2 bit for bit.

**Body gains (`shadebodyneutralgain`, `shadebodychromagain`)**

- **What they scale:** the lift (`shadebodylift × weight`). The renderer does this in
  `HeadsUpHooks.pushBodyLift` over the card's measured backdrop. The policy's model
  (`ShadePerceptualPolicy.Model.bodyLift`) applies the same factor over the sample.
- **Bounds kept:** cap, `HIGHLIGHT_CEIL`, alpha, hue and veil are untouched. The lift goes through
  `BodyLift.delta` / `limitHighlights` as before.
- **Continuity:** changes ease through BodyRamp.
- **Scope:** the lock screen's openings keep 1, so lockscreen → locked shade stays equal.

**Edge gains (`shadeedgeneutralgain`, `shadeedgechromagain`)**

- **What they scale:** the Java edge only: outer line, basal line, diffusion, and the dark
  boundary drawn on bright bodies.
- **How:** `GlassDrawable.edgeChromaFactor` reads the factor at draw time from the eased body
  backdrop, so it moves with the body. Over white the share is 0, so the neutral gain controls
  the white contour.
- **What they do not touch:** text and the policy.

**Not implemented: `shadebodywhitegain`**

Over white the body lift is already zero (`lift(1) = 1`, and `adaptiveWeight` is 0 above 0.75).
A white body gain would multiply a lift that does not exist, which is exactly the slider the
handoff rules out.

**Compositor rim audit (`sfhook/refract.h`, `OULG_FS_SHADE_RIM_FMT`)**

- The rim scales the colour already read by `1 + srrim · w · (a − L)`. It keeps hue and channel
  ratios, adds no white term and caps at alpha.
- It has no white specular component: it vanishes on white (`a − L → 0`) by construction.
- The Java gains do not control it.
- **Proposal, not implemented:** a separate `sf.srrimneutral` / `sf.srrimchroma` pair, multipliers
  0–2, default 1. They would apply as `srrim · mix(n, c, share_glsl(c.rgb))` in the three rim
  lines. That means no extra texture read; the GLSL must be byte-identical with both at 1 (emit
  the current line when both are 1); and the optics version and `sf.clear` identity would be
  bumped.
- **Not in this round:** this changes the shared compositor program. The user asked for
  coordination with PR 234 first, so the SF side is left for an isolated commit or PR after that.
  Until then, the rim with `rm:1` is calibrated only by `sf.srrim`.

### 7.3 R3.3 — contrast choice at intermediate luminance

**Evidence (gen 5 of the R2 run)**

The same backdrop (0.49 / 0.55) was reached from two sides:

| Arrived from | Ink kept | Deficit | Policy state |
|---|---|---|---|
| Dark | White ink | +0.0073 (at its limit) | Inside `DEAD_BAND`: hold |
| Light | Dark ink | −0.108 (comfortable margin) | — |

The hysteresis is working as designed, but it leaves the worse ink in one history. Replayed on
the host, the margins match the device: `gen5MarginsMatchTheDevice`.

**Change: `ShadePerceptualPolicy.preferInk`**

- Controlled by `shadeinkprefer`, default 1, live, unlocked shade only. The heads-up policy never
  enables it.
- **Where:** in the no-worsening branch.
- **Condition:** the material in use came from a revision, its margin is below `RELEVANT` (0.03),
  and the other ink is legible with margin at least `RELEVANT` and `PREFER_GAIN` (0.06) larger.
  The margin uses the same body prediction as the renderer, with the R3.2 gains.
- **Confirmation:** over the persistent confirmation (900 ms). A contrary sample cancels.
- **Never replaced:** the opening's own choice, i.e. the approved acquisition.
- **Unchanged:** acquisition, confirmation clocks, cap, veil and `textswap`.
- **Stability:** once switched, the 0.47–0.51 oscillation cannot flip back, because the new ink
  has the larger margin.
- **Not modelled:** edge prominence. The decision uses text legibility only, and the edge gains
  never reach the policy.

**Trace fix**

The `BODY_LIFT phase=prepare rampMs=0` lines with `visible=yes`, 28 in the R2 run, were a
mislabel. After a `later-ease`, a text-only change (same inputs, the ink flipped) logged
`prepare 0`, although `BodyRamp.set` returned −1 and the 360 ms ramp continued. `setBodyLift`
now returns `TEXT_ONLY` and the trace logs `phase=text rampMs=-1`.

### 7.4 Tests (host)

- `ShadeRefractionGroupTest` checks:
  - group, route and order;
  - diagnostics kept technical, no duplicates;
  - route switches never locked;
  - desired vs compiled;
  - native vs disc filter for edge, core and rim;
  - the radius;
  - `shadediffuse` vs `rm:1`;
  - identity parsing;
  - the srdim text;
  - new gains bounded, live, shade-only.
- `ShadeChromaTest` checks:
  - neutrals read 0 at every luminance, saturated colours 1, white 0;
  - near-black protection and NaN handling;
  - continuity along a grey → colour path;
  - default gains exactly 1;
  - the R2 prediction bit for bit;
  - each body gain isolated: neutral moves grey and not blue, colourful the reverse;
  - cap and highlight ceiling kept;
  - white takes no lift.
- `ShadeR3ContrastReplayTest` (`pr235_r3_gen5.csv`, 16 rows, held backdrop re-offered every
  250 ms) checks:
  - preference off reproduces R2's history-dependent polarity;
  - preference on ends both visits on the dark ink, after at least 900 ms, with reason `prefer`;
  - the 0.47–0.51 oscillation keeps one ink;
  - clear backdrops end on R2's ink, and every worsening accept is R2's;
  - the opening's choice is never replaced;
  - a contrary sample cancels.
- `ControlMatrix`, registry, layout and generators are regenerated, with 249 catalogue rows.
- `test-distribution.py` now expects the edge gain on `notificationLineGain`.

### 7.5 Physical collection R3 (`tools/collect-shade-r3.sh`)

Termux, root, manual, as in R2. It changes only live keys and restores them on exit: the four
gains, `shadeinkprefer`, `shadesample` and `trace`. No restart and no import. It refuses to run
on another compositor identity.

| Stage | Values | Backdrops |
|---|---|---|
| R3_default | all 1 | dark neutral, ~50 % grey, white, saturated blue/red/green |
| R3_bodyneutral0 / 2 | one gain at an extreme | grey, white, blue |
| R3_bodychroma0 / 2 | one gain at an extreme | grey, white, blue |
| R3_edgeneutral0 / 2 | one gain at an extreme | grey, white, blue |
| R3_edgechroma0 / 2 | one gain at an extreme | grey, white, blue |
| R3_return_default | all 1 | grey, white, blue |
| R3_prefer_off / on | `shadeinkprefer` 0 / 1 | the backdrop video (intermediate from dark and from light) |
| R3_lock_to_shade | all 1 | lock screen → locked shade → unlocked shade over grey |
| BENCH_900 / BENCH_250 | `shadesample` | no trace, no recording: 5 + 5 openings, `gfxinfo` |

**What to read:**

- `BODY_LIFT chroma= bodyGain=` per card.
- `SHADE_POLICY_SAMPLE reason=prefer` for the R3_prefer stages.
- `phase=text` instead of the old `prepare 0`.

The compiled refraction keys need a userspace restart. They are not part of this collection and
should be grouped in a separate round if they are calibrated.

## 8. Round R4, work 1 — fade continuity of the refracting shade card

### Evidence (archive `OULG_PR235_SHADE_R3_OPTICS_20261209_150103`, FIELD 15:01:36.95–.995)
- Requested state before the compositor (pre-draw and route logs), not presentation.
- Rows at accumulated alpha .95, then .61, kept `drawableA=255`. Under `shadefadecut` .5 the region is
  whole until the card is below half opacity. The compositor draws the profile-2 body, the field and the
  SF rim at full strength there, while the row's own content and Java glass already fade with view alpha.
  This is the edge and refraction that outlive the content.
- At .983, nine regions dropped together to `reason=panel` (`regionPx=0`, `rampSkipped=true`). The
  panel's blur had fallen 51 → 40 → 21 under cap 34, below the 0.9 settle share. That is the one-frame
  pop. Releases (`hidden`) followed 3–8 ms later.

### Change (`debug.oulg.shaderegionfade`, default 1, live; unlocked shade, drawable path only)
- **Continuous region.** A refracting card's region alpha is the card's shown alpha
  (`CardExit.regionFade`): the ancestors' alpha and, while it leaves, its exit (content) alpha.
  - Content alpha enters once, through `shown`.
  - The Java glass is not touched: it is drawn in the view and already takes view alpha.
  - `SharedShadeAlpha` and the Samsung path are unchanged. Non-refracting regions, heads-ups and every
    other surface keep the cut.
- **Departure hold.** `ShadePanelState` records the radius at which the panel was last settled.
  - While the panel's blur falls from that radius (`departing`), an admitted card keeps its region
    radius, tag and level. Its alpha is multiplied by `applied / departFrom`.
  - The hold ends when the panel reaches 0 (alpha already 0) or settles again (a reversal).
  - The opening's admission is unchanged: it waits for a settle and never holds.
  - Each panel update during a departure redraws the held cards, so their alpha follows the panel and
    not only the rows' own animation.
- **Off (0).** Exactly the previous behaviour: the cut and the one-frame drop to the panel.

### Why a fractional alpha should not show the sharp backdrop (inference, to verify on device)
- On the native path (`sf.srfilter` 0, automatic region radius), the card's region has the panel's
  settled radius. That is at least 10 px, so it is outside RenderEngine's crossfade below 10 px.
- RenderEngine draws a layer's background blur before its blur regions, so a region at alpha `a` is
  composited over the panel's blurred image, not the sharp layer below.
- `a` therefore mixes refracted panel blur with panel blur.
- During the departure the held region (radius `departFrom`) is weighted by the share of the panel's
  blur left. It never contributes more than the panel itself still blurs.
- **Not measured in SurfaceFlinger.** The white pill of 16/10 was observed with an untagged radius-180
  region, which is not this configuration.
- An explicit `shaderefractradius` (for example 24) still gives a blurred mix, not a sharp one, but
  with a different filter from the panel.

### Trace
- `SHADE_FADE_FRAME` (trace only) is logged on change while an unlocked-shade card's region is
  anything but whole and still.
- At most 48 lines per transition; it resets once the region is whole again.
- Each line carries:
  - row, ancestor and exit alpha, and shown alpha;
  - mode and departure;
  - region alpha, radius, profile, level and `departHeld`;
  - the Java glass alpha, `isShown`, and the panel state (including `departFrom`).
- `SHADE_REFRACT_ROUTE` adds `departHeld` and `regionFade`.
- No per-frame logging outside trace.

### Tests
- `hooks/ShadeRegionFadeR4Test` (pure JUnit):
  - the legacy cut versus continuous mode;
  - no step;
  - no double content alpha;
  - the departure bounds;
  - the FIELD panel sequence 34 → 21 → 6 → 0;
  - reversal;
  - a low settle as the new origin.
- `glass/ShadeRegionFadeTest` (Robolectric):
  - hold with the same radius and tag;
  - hand-back at 0 without passing 1–9 px;
  - reversal;
  - off restores the drop;
  - a card never admitted is not held.
- `ShadeRefractContinuityTest`'s two collapse cases now pin the legacy route with `shaderegionfade 0`.

### Physical checks (open)
For each case, compare `shaderegionfade` 0/1 over the same backdrops:
- open/close, slow and fast;
- reversed gesture;
- shade → QS and QS → shade (only the outgoing notification material);
- tap card → app;
- removal by button and by swipe;
- group scroll.

Look for:
- no card-shaped blur or rim after the content is gone;
- no white or sharp frame;
- no pop when the panel's blur begins to fall.

### R4 collector (`tools/collect-shade-r4.sh`, Termux, manual)
- Enter starts and ends each step; `p` skips. No UI automation, no countdowns, no restart.
- No compositor change: it expects the R3 identity `sf.clear` and logs the installed APK's SHA-256,
  identity, raw properties and a reference check.
- It changes only three live keys and restores them on exit: `shaderegionfade`, `shaderefractradius`
  and `panelblurcap` (34 in every stage).
- Stages:
  - fade with `shaderegionfade` 1, 0, 1 (ABA), with the open/close, reversal, QS, tap, removal and
    group-scroll sequence;
  - blur with the region automatic, explicit 24, automatic again, over grid, small text, large clock,
    colour patches and video;
  - lock → shade;
  - four benchmark stages (`shaderegionfade` 0/1/0/1) with trace off, no recording and no detail
    probe; SystemUI gfxinfo only, not the compositor's GPU cost.
- The script and the tar are saved in Download.
- Use test notifications only: recordings and the trace keep the screen.
