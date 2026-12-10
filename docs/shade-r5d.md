# PR 235 R5d: intermediate SDR contrast and the shade's blur radii

Base: R5c (`539fa756`). The compositor is unchanged: v0.52.0, `srstruct 0.85`, reach 64, lo 0.08,
8 taps, rings pattern, diag 0. No userspace restart is needed for this round.

## 1. Contrast: acquisition and revision on one body model

### Evidence (R5c archive, CONTRAST stage)
- Gen 28 (an opening in the intermediate band): `SHADE_ACQUIRE_CHOICE` chose the palette with a
  margin of .0631, computed with the swapped palette's body gain (.92).
- Revisions of the same opening evaluated the same body without that gain. The deficit was -.1077,
  so they argued for the other palette.

### Cause
The panel dim turns on with the swapped palette (`adoptGrid` → `panelDim(textSwap && shadeSwap())`)
and stays on until the shade closes. Acquisition modelled the body under the dim it would apply.
`ShadePerceptualPolicy`'s revisions modelled the body without the dim that was actually on.

### Fix
- `ShadePerceptualPolicy.panelDim(on, gain)` receives the real applied state
  (`ShadePanelState.SHADE.dimmed()`) before `start` and `offer`.
- Every revision path (offer, prefer, relax/hold, repair, baselines) uses one body:
  `predictedLuma × bodyGain(material, dimOn, gain)`.
  - The dim gain applies when the dim is on, or when the candidate material swaps.
  - The static acquisition margin is unchanged.
- `prefer` also accepts an unrevised opening that is near its reference.
  - Before, an unrevised white chosen from a dark history held at a margin of -.0065.
- `SHADE_POLICY_SAMPLE` logs `dim=` and `dimGain=`.
- Not changed: fast acquisition, R3's anti-oscillation, the ramps, the threshold, and HDR (identity).

### Tests
`ShadeR5dContrastReplayTest`:
- the eight R5c generations reproduce the device's choice and margins within ±.002;
- revisions see the opening's margin and hold;
- gain 1 is the identity;
- a path through the band in both directions converges once, without oscillation.

## 2. Media card and footer: ink from their own material

### Evidence
- Media: `MediaArtGlass` reported `nativeForeground=false` whenever the art's alpha was below 1.
  With art at 0.7 the media row took the scene's swap: black text on a dark composition.
- Footer: `noti_setting` and `clear_all` sit under the pill state (`pill=true`). `shelfTone()`
  applied the scene's swap to the whole shelf subtree, whatever the pill's own fill.

### Fix
`SurfaceInk` (pure) decides `SCENE`, `NATIVE`, `LIGHT` or `DARK` by WCAG contrast, with 1.25×
hysteresis against the previous decision.

| Surface | Rule |
|---|---|
| Media | art alpha ≥ .999 → native. Alpha < .5 → scene. Otherwise the composite of the art's measured luma over the glass body (dimmed if the dim is on). Art unread → native. |
| Footer pill | fill alpha < .5 → scene. Otherwise the fill over the panel's measured backdrop. With no backdrop, it needs alpha ≥ .95. |

- Scope: unlocked shade only, non-live, `BAR_SHADE`, not a locked opening. QS, the lock screen,
  heads-up and the Now Bar keep the global `Foreground` path unchanged.
- Measurement: `DrawnColour` draws the fill (8×8) and the art (16×16) in software.
  - The art is measured once per bitmap, not per frame.
  - `MEDIA_ART_LUMA` logs it.
- The decisions are logged as `MEDIA_INK` and `OWN_FILL_INK`.
  - `OWN_FILL_INK` is limited to 24 lines unless tracing.
- Black on light ordinary cards is kept. Ordinary cards follow the scene as before.

### Tests
`SurfaceInkTest`:
- dark and light art at 70%;
- opacity ownership;
- unread art;
- a rebind sweep with one flip and hold at the crossing;
- footer pill 40/40/40 → light;
- light pill, thin fill and no fill;
- light-theme mapping.

## 3. Blur: the collection ran 50/20, not 40/40

### Evidence
- The R5c collection ran with the user's saved prefs `panelblurcap=50 shaderefractradius=20` (TUNING).
- The SurfaceFlinger dump shows the panel at r50 (cornerRadius 44.25) and five card regions at r20.
- The R5c collector printed the intended 40/auto values but never checked the effective ones.
- The automatic card radius (`shaderefractradius 0`) already follows the panel on the native route:
  `max(10, panelRadius)`.

### Off-device comparison (`tools/shade_card_struct_sim.py`, rings 8 taps, reach 64)
Full height (H 1000, analysis run):

| Panel/card | clock in card | clock on panel | detail | colour HP | ghost | card ≠ panel | flicker |
|---|---|---|---|---|---|---|---|
| 50/20 (R5c device) | .548 | .363 | .0482 | .0236 | .0309 | .093 | .00312 |
| 40/40 | .474 | .398 | .0320 | .0184 | .0252 | .002 | .00238 |
| 34/34 | .495 | .424 | .0361 | — | .0269 | .002 | .00257 |
| **50/50 (chosen)** | **.455** | **.363** | **.0292** | **.0157** | **.0238** | **.002** | **.00227** |

Decomposition (H 1000):
- **Radius.** With the operator off, the clock residual in the card is .819 at 50/20 and .545 at 50/50.
  The card's 20 px region is the main source of the visible clock and of the colour blotches.
- **Structure operator.** It acts on luma only. Colour high-pass is unchanged (.0247 with the
  operator off at 50/20, .0236 on).
- **Refraction.** It adds about .005 of colour high-pass. Cards carry it at either radius.
- **Larger reach (not taken).** Reach 80 at 50/50 gives .406 in the card; reach 96 gives .367 but
  moves chroma by .0045. Either needs a compositor rebuild and a userspace restart.

The CI check (`--check`, 1440×480 crop) asserts that the chosen configuration:
- continues the panel (≤ .01), where 50/20 does not (≥ .05);
- lowers the clock in the card by ≥ .05;
- cuts colour blotches to ≤ .75× of 50/20;
- adds no duplicate contours or temporal change;
- keeps chroma;
- orders the residual 50 < 40 < 34.

`sfhook/tools/struct_render_check.py` adds a GL case: a card drawn from a less blurred region does
not continue the panel (56/255 jump), while the matched one does (0/255).

### Fix (no compositor change)
- `SHADE_REFRACT_ROUTE` reports `radii=matched|manual|unsettled|disc`.
- A manual card radius that differs from the panel logs `SHADE_RADII_MISMATCH` once per change.
- No pref is overridden: a manual value stays manual and is reported.

## 4. Configuration for the physical test (one)
Set in the app before the collection:
- Panel blur radius (`panelblurcap`): **50**.
- Card radius (`shaderefractradius`): **0, automatic** (= 50).
- Unchanged: `shaderefract 1`, `paneldim 0.17`, `paneldimramp 240`, `shadehdr 1`, `textswap 1`,
  `mediaart` (0.7), structure 0.85 / 64 / 0.08 / 8 / diag 0.
- Expected compositor: `sf.clear` `hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1`, v0.52.0.

## 5. Collector
Script: `tools/collect-shade-r5d.sh`.
- **Preflight.** Checks the compositor, the struct constants, and the module's effective TUNING line
  (made to log by the trace switch). Any difference from §4 is printed and marked
  (`TUNING_MISMATCH`), and nothing is changed.
- **BLUR stage.** A single opening over the clock with an ordinary card crossing it, hold, and scroll.
  - The SurfaceFlinger dump is taken automatically while the tag is stable.
  - The region radii are read from the dump and from the route lines: `radii=matched`, and no
    `SHADE_RADII_MISMATCH`.
- **CONTRAST stage.** Direct openings over the grey and the white backgrounds, then the luminance video
  dark → light → dark with the shade open, a dark media card and the footer buttons visible.
- No HDR or PERF stage. Manual Enter / `p`, no timers, output to Download.

## Limitations
- The media and footer measurements have not been seen on the device. The `MEDIA_ART_LUMA` and
  `OWN_FILL_INK` lines will show whether the art and the fill can be read.
  - With unread art the media row stays native. With no fill the footer follows the scene.
- `shadeArtAlpha` multiplies the art view's alpha by the transition alpha. Whether the firmware
  carries 0.7 in one or the other is unverified; their product is used.
- The simulation is a model of RenderEngine's Kawase blur as a Gaussian. It ranks configurations; it
  does not prove what the eye sees.
- Robolectric tests (`MediaArtGlassTest`, `ForegroundTransitionTest`, …) ran only in CI.
- Heads-up stages remain pending. This PR is not approved.
