# PR 235 R5f: closing ghost (last frames) and performance

Base: `a2217a5` (R5e). R5e was approved on the device for blur, contrast, opening and the SDR/P3 switch. This round does not change them.

Approved configuration, unchanged: 0.60 / reach 96 / lo 0.08 / **8 taps (9 reads)**; panel 50; card matched-structure; paneldim .17, srdim .08, ramp 240; shadehdr 1; textswap 1. The app's default for `sf.srstructtaps` is back to 8, and the "Referência" label follows it. The compositor is the same: no install, no restart.

Legend: **(D)** code or log, **(N)** offline replay, **(V)** pending on the device.

## 1. Ghost in the last frames of a light or intermediate closing

### Evidence (D, R5e EXIT, gens 21–23)

- `SHADE_EXIT_MILESTONE tagSafe` by threshold:

  | below | tagSafe=false | tagSafe=true |
  |---|---:|---:|
  | .5 | 30 | 5 |
  | .25 | 0 | 35 |
  | .1 | 25 | 10 |
  | .02 | 0 | 40 |
  | 0 | 20 | 20 |

- Example, gen 21, card `a0f35a2`, short side 216, corners 108:
  - at scale .9515 the corner sent was 102.125;
  - the cap of the scaled rectangle was 102.0.
- When the encoded corner is above half the short side the compositor receives, the corner is clamped and the tag is lost. The region then falls back to the untagged composition while the content fades. That is consistent with the luminous capsule seen over light and intermediate backdrops and not over dark ones.
- Not measured: which program the GPU ran on each frame.

### Cause (D)

- `BackgroundBlurBridge.setAncestorScale` rebuilt the region only when `floor(cap)` changed.
- `tagCap` moves in half-pixel steps: `(floor(short·scale) − 1)/2`.
- So a corner encoded under a cap of 102.5 (`shadeTag` → 102.125) was kept when the cap fell to 102.0.

### Changes

- **`capMoved`.** Every half-pixel move of the cap rebuilds the tag. The encoded corner (`shadeTag`, always ≤ its radius) then never exceeds the cap. `tagSafe` and the new `tagFits` use the same rule.
- **Endpoints.** `setRegionFade` always writes exactly 0 and exactly 1. The 0.004 step no longer hides a residue (0.003 → 0).
- **Withdrawal at zero.** A shade card whose fade is exactly 0 (`ShadeExitDim` below .02) does not record its blur drawable. The compositor drops the region on that frame, whatever it does with a zero alpha.
  - Nothing is released or rebuilt.
  - On a reversal the card draws again at the same radius.
  - Scale or geometry updates while it is withdrawn do not bring it back.
- **Instrumentation.** `SHADE_EXIT_MILESTONE` is logged after the pre-draw commit (scale, tag, fade). It adds `submitted` (the drawable's alpha) and `recorded` (whether the next draw records the region). It is requested state, not a presented frame.

Unchanged: the dim convergence (`ShadeExitDim`), the opening, the field, rim and shader. The fade stays continuous above .02.

### Tests

- `ShadeExitTagReplayTest` (N): the scale 1 → .92 for the 216/108 card.
  - The R5e rule leaves more than 20 frames with the tag above the cap.
  - The R5f rule leaves 0 at every step size (0.0003–0.013).
  - The encoded corner always fits and keeps the level fraction.
- `ShadeRegionFadeTest.aZeroFadeWithdrawsTheRegionAndAReversalRestoresIt` (Robolectric, CI):
  - an exact zero is written from 0.003;
  - nothing is recorded at zero, even after a scale update;
  - a reversal draws again at the same radius;
  - 1 is written.

## 2. Performance

Reference (D, R5e benchmark, descriptive only, not a causal control):
- Shade window: jank 21.07%, p95 32 ms.
- SystemUI CPU: 7.78% of one core in IDLE, 46.02% in SHADE.
- Preview: 8 Hz continuously with the shade closed.

### Changes (no optical algorithm, threshold, tap count or palette rule touched)

1. **Content-driven preview while the shade is closed (`PreviewCadence`).**
   - It stays at 8 Hz while successive grids differ (video, scrolling: any band beyond 0.5/255) and for 1.5 s after any event: a task change, a touch on SystemUI, the bar state changing, the shade opening or closing.
   - Only after 4 identical grids with no event, and with the shade closed, does it go to 2 Hz.
   - The first differing grid or event restores 8 Hz at once (`CaptureHub.wake`).
   - `LIVE_MAX_AGE_MS` (250) and the opening's decision rules are unchanged. An opening whose preview is older is served by the pre-open capture at touch-down, as before; the touch also wakes the preview.
   - On a static screen, about 75% of the idle captures go: each was a SurfaceFlinger screenshot, a software copy and a band reduction.
   - `PREVIEW_RATE` is a passive line, one per transition.
2. **`CaptureHub` tick (main thread, 8 Hz).** The `getViewRootImpl` / `getSurfaceControl` methods are looked up once. Before, `getMethod` ran on every tick for every client.
3. **Shade colour watcher (main thread, 30 Hz while open).** A sample that changes nothing builds no card wrappers. The approved behaviour, cadence and signal are unchanged.

Not done, because there is no evidence of a safe gain:
- a lower active preview rate;
- fewer taps;
- a change to pre-draw ordering in the approved paths.

The pre-draw hot path was reviewed. No redundant rebuild was found there that could be removed without per-frame state that the optics depend on.

### Tests

`PreviewCadenceTest` (N):
- a static screen goes idle after the hold and 4 identical grids;
- a video (one code value per frame) never goes idle;
- the first change and any event wake it at once;
- it is never idle while the shade is open;
- `same` compares every band;
- the idle period is longer than `LIVE_MAX_AGE_MS`, so the pre-open capture serves those openings.

### Limits (V)

- What the ~2 Hz idle rate saves on the device has to be measured by the next benchmark.
- An opening less than ~27 ms after the touch-down that follows a static period depends on the pre-open capture landing before the first card is drawn. That is the case in the R5e trace (`SHADE_PRECAPTURE opened=false`), but it is only one sample.

## Next physical test (one configuration, two stages)

Collector `tools/collect-shade-r5f.sh`:
- **EXIT:** trace on, video. Light and intermediate closings, each with a reversal, then a dark control. Summary: tagSafe by threshold, and submitted/recorded below .02.
- **BENCH:** trace restored, logcat capture stopped, no video.
  - IDLE ~18 s, then SHADE with ten openings.
  - `/proc` stat of SystemUI and SurfaceFlinger; gfxinfo reset before SHADE and framestats after.
  - Thermal at both ends.
  - `dumpsys SurfaceFlinger --latency` of the shade layer (read only).
  - Afterwards, the passive lines from the log buffer: TUNING, CAPTURE_STATS, PREVIEW_RATE, OPENING_OPTICS.
- SurfaceFlinger timestats would need to be switched on, which changes the device state and adds overhead, so they are not collected (a limitation).
