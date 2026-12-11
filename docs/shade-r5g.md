# PR 235 R5g: opening regression, closing synchronisation, performance

Base: `916e712` (R5f). R5f collection: `OULG_PR235_R5f_20261210_140934` (EXIT gens 15-24, BENCH gens 25-34).

The approved configuration is unchanged:
- 0.60 / reach 96 / lo .08 / 8 taps (9 reads); panel 50; card matched-structure;
- paneldim .17, srdim .08, ramp 240; shadehdr 1; textswap 1.

This round does not touch the final contrast, blur, refraction, HDR, the SDR/P3 switch, heads-up, QS, lockscreen or Now Bar. It does not change the compositor: no install, no restart. The R5f tag geometry fix (`capMoved`, `tagFits`) is kept.

Legend:
- **(D)** device log or video;
- **(N)** offline replay;
- **(I)** inference;
- **(V)** pending on the device.

## 1. Opening

### Evidence (D, R5f EXIT gen 19)

- `SHADE_OPEN_BEGIN` reported `previewAgeMs=283`, `preAge=-1`, `preValid=false` and `PANEL_PREVIEW_MISS`.
- The first card was drawn native at +50 ms.
- The decision came at +95 ms (`shared-commit`). It used a preview capture stamped 7 ms before the opening and published at +95.
- The other 9 EXIT openings and the 10 BENCH openings decided before the first draw.
- No `PREVIEW_RATE` transition was near gen 19: the preview was at 8 Hz.
- All 10 EXIT openings had `preAge=-1` and `preInFlightMs=-1`: no pre-open capture was ever requested.

### Causes

Three were found in the code. None is claimed to be the only one.

1. **Preview gate (D code, N).**
   - `ShadeTone.Preview` kept a capture only if it was stamped ≥ 125 ms after the last one it kept.
   - A capture is stamped when the tick has walked the clients' views. Two ticks posted 125 ms apart can therefore be stamped 124 ms apart, and the second one was dropped. The preview then waited a whole extra period.
   - Replay with the R5f readiness distribution (`OpeningPreviewReplayTest`), with main-thread lateness of 0/2/10/20 ms:

     | Gate | Preview older than 250 ms | Max age |
     |---|---|---|
     | R5f (125 ms) | 0.45–4.5 % of instants | 308–318 ms |
     | R5g (100 ms) | 0 | 191–221 ms |

   - Gen 19's 283 ms fits a dropped tick (I). This gate already existed in R5e; its 21/21 openings are consistent with a low rate (I).
2. **Pre-open capture never requested (D code).**
   - `preOpen` returned at once when the shared preview was newer than the last backdrop event.
   - That held at touch-down, but the opening judges the preview 100–300 ms later against `LIVE_MAX_AGE_MS`.
   - So an opening whose preview aged out in that interval had nothing ready before its first draw.
3. **R5f idle cadence (2 Hz).** Its period (500 ms) cannot keep a 250 ms validity. It is removed.

### Changes

- `PreviewGate`: the preview runs at a fixed 8 Hz (the R5e policy). It keeps every capture at ≥ 100 ms spacing; a faster hub still yields at most one reduction per 100 ms.
- `PreviewCadence`, its wiring, `CaptureHub.wake` and `PREVIEW_RATE` are removed.
- `preOpen`: one capture on every top-edge touch-down with the shade closed. The opening keeps the newer of preview and pre-open capture.
- Unchanged:
  - `LIVE_MAX_AGE_MS` (250), the contrast thresholds and exposure;
  - the gesture binding (`Eligibility.preOpenValid`);
  - the foreground-change rule;
  - the in-flight adoption.

No old sample is accepted after a content change, nothing is frozen, and the opening is not delayed.

### Tests (N)

`OpeningPreviewReplayTest`:
- the R5f gate exceeds the limit and the R5g gate does not;
- the 100 ms limit on a faster hub;
- gen 19 with touch-to-open 60–300 ms and capture 27–64 ms is served by its own gesture's capture, ready or adopted in flight before the first draw;
- an app switch: the gesture's capture is newer than the change; a new touch is another gesture.

## 2. Closing

### Composition seen in the video (D, EXIT.mp4)

- Alignment: the video starts at about 14:09:46.17, fixed from the opening and closing of gen 15. The video is variable-rate, so alignment is ±30 ms.
- Gen 16, slow close over the intermediate backdrop:
  - the text fades while every card's capsule (body and outline) stays whole;
  - a column through the card ends, clear of text, ranges 116 levels at rest (row alpha 1) and 28 levels with the rows at about .3–.5;
  - the capsules are gone in the next sampled frame (range 4);
  - this is the R5e observation again (region alpha not honoured), now with the outline as the remaining difference.
- Gen 19, fast close: no capsule is visible after the rows go. The frames show the panel blur thinning to the app.

### Desynchronisation (D, trace)

1. **Panel dim one frame late.**
   - `exitObserve` accumulated a running max per animation time from each card's pre-draw. It re-applied the panel blur in a Choreographer frame callback, i.e. on the next frame.
   - Gen 19 drew nine cards withdrawn (shown .0035) under a panel at 0x2a (42/255) for one frame; that is its value for visibility .94.
   - At the last milestone (rows at 0) the panel was still at 0x17–0x23 (23–35/255) instead of 0x14 (20) in gens 15, 18, 20, 21 and 24.
2. **Card radius held while the panel's blur departs.**
   - Cards kept 45 px with `departHeld` while the panel went 45 → 24 → 7.
   - 63 frames of the EXIT trace drew a visible card (shown ≥ .02) with the panel below 90 % of its settled radius. In 18 of them the panel was below half.

### Changes

- **One progress, same frame.**
  - A pre-draw listener on the shade window reads each steering card's row alpha from the views (`State.exitRowAlpha`): a shown refracting card with a continuous fade, not stacked, not leaving, not swiped.
  - It takes their max for this frame (`ShadeExitDim.frameVisible`, no running max). If the visibility moved, it re-applies the panel's blur info right there, before the draw that also records or withdraws the cards' regions.
  - `SHADE_EXIT_DIM` adds `sync=preDraw`.
  - Reversal and individual dismissal follow from the same rule.
- **Radius.** A held card's region takes the panel's applied radius in the same frame (`followDeparture`, `ShadeExitDim.departureRadius`):
  - never above its admitted radius;
  - never below 10 px, the matched rule's floor (RenderEngine's 1–9 px crossfade);
  - tag, level and corners are unchanged.
- **Instrumentation.**
  - `SHADE_EXIT_MILESTONE` adds `lastRecordedAgoMs`: the frame whose display list last recorded the region, set by `draw()` itself (not the `recorded()` predicate).
  - Not instrumented: HWUI/SurfaceFlinger transaction association and presentation time.

At rest and during the opening nothing changes: paneldim .17, cards at the panel's radius.

### Not fixed: the outline

- What can still differ while rows fade is the compositor's own material (refraction field and rim at the outline, body gain). Its alpha is not honoured (R5e, and the gen 16 frames above).
- Java has no continuous channel into it:
  - the tag carries three levels (fp16 radius, 1/16 px at 64–128 px);
  - corner and rect are geometry;
  - colour and radius are not a strength.
- A continuous neutralisation needs a new compositor channel (GLSL, install, restart). It was not done without a simulation and a device check (addendum).
- Expected effect of this round (I):
  - the body difference converges in the same frame as the rows;
  - the radius stays matched in fast closes;
  - the outline still fades only at withdrawal (< .02).

### Tests (N)

`ShadeExitSyncReplayTest`:
- gen 19: R5f drew 42 for target 20 under withdrawn cards; R5g matches every frame;
- radius 50 → 45 → 24 → 10 (floor) → withdrawal at 0;
- a slow close with reversal at matched dim;
- non-steering rows and an empty frame;
- rest and opening unchanged.

`ShadeRegionFadeTest` (Robolectric, CI):
- the held card follows to 21 and then 10;
- same tag;
- nothing is sent at the same radius.

## 3. Performance

### Evidence (D)

- R5f BENCH against R5e is descriptive, not an A/B:
  - thermal status 2 against 1, with AP about 54 °C against 45 °C;
  - gestures and content not paired.
- `SHADE_PANEL_STATE rebuilt=11` 58 times in the EXIT trace: every settled step of the panel radius (45–50 px) rebuilt all 11 cards.
- R5f's half-pixel `capMoved` rebuilds every card on most frames of a scale animation.
- Each rebuild called `setBlurRadius`, `setColor` and `setCornerRadius` reflectively, even with unchanged values. It also logged `SHADE_REFRACT_ROUTE` / `SHADE_RADII_MATCHED` per card per radius step; those are not gated by the trace (726 `RADII_MATCHED` lines in the EXIT trace).

### Changes (no optical value or rule touched)

- `BackgroundBlurBridge`: a setter whose value did not change is not called again. A park or release forgets the sent state.
- Route log: in matched mode a radius step is not a route change, so it no longer logs.
- `semSetBlurInfo` is looked up once (it was `getMethod`/`forName` on every dim-ramp and exit frame).
- Kept from R5f: the cached `CaptureHub` reflection and the colour watcher without wrappers.
- Removed: the idle cadence (it cost the opening).

Not measured: the device effect. The next benchmark measures it, at a comparable temperature.

## Next physical test (one configuration, three stages)

Collector `tools/collect-shade-r5g.sh`:
- one session;
- manual Enter, `p` skips;
- no parameter change, no restart.

| Stage | What to do | What it records |
|---|---|---|
| OPENING | Light and intermediate backdrops, each after ~5 s of rest and right after an app switch | Preview age, pre-open capture, decision before the first draw, video |
| EXIT | Light and intermediate closings with a reversal, then a dark control | Milestones with `lastRecordedAgoMs`, panel against rows, `sync=preDraw`, video |
| BENCH | Device cooled first, trace restored, no video. IDLE 20–30 s, then ten openings over the same app with the same gesture | /proc stat, gfxinfo, thermal at both ends, passive module lines |

SurfaceFlinger `--latency` (period only) and timestats are not used.
