# Shade R5h — spatial contrast

Round of PR #235. No native change: compositor v0.53.0 / Optics 29 as validated in R5g.

## Failure (handoff evidence, gens 48/49)

The ink decision read one whole-viewport sample (mean .4566, p90 .7397 under the SoundCloud cover).
Under that sample dark ink won (margin −.0797 vs +.0217 the other way), while the text of the
cards sat on the dark part of the cover. Two side paths had the same defect: the media card judged
its ink against the whole art mean (.498), and the footer pills kept black labels on their own dark
fill (no `OWN_FILL_INK` route: the fill lives on an ancestor, not on the label).

## Change

- `ToneGrid` keeps, from the same capture, 12 columns × the existing bands with a 32-bin luma
  histogram per cell (plus min/max). With step 1 the luma plane is blurred first to the glass radius
  (Skia sigma, two box passes at capture scale), so the quantiles describe what the glass shows, not
  the sharp backdrop. No extra capture; work stays on the worker.
- `ShadeSpatialContrast.Reading`: per card, the region under its text/icon footprints
  (TextView lines, small ImageViews; clipped to the drawn part of the row). Light ink is judged at
  mean→p90 shoulder, dark ink at mean→p10 shoulder (`BodyLift.BRIGHT_PULL`), not p90 for both.
- Common decision: area-weighted risk aggregate (quantile .80 of the per-card deficit) feeds the
  existing policy as `Legibility`; optics weight and illumination stay whole-viewport, so the
  approved material/optics are unchanged when the backdrop is uniform (tests: identical choice and
  margins within ±.003, HDR included).
- Per-card departures (`ShadeSpatialContrast.Local`): a card whose own region cannot carry the
  common ink takes the other ink at opening; in session a departure is confirmed only by the
  existing timing (flash ignored, moving stack holds), and relaxes after `relaxMs`.
- Geometry for the pre-open capture comes from a cache with staleness checks; when stale, a fallback
  column is used instead of mixing old rects with a new stack.
- Media: ink judged over the art actually shown under the text (`DrawnColour.shownLuma` through the
  image matrix, 24×12 map) composited with the glass low/high (`SurfaceInk.onAreas`).
- Footer pills: fill found on self or up to 3 ancestors; with scene ink, labels judged on their own
  area (`footerArea`).

## Offline results (`ShadeR5hSpatialContrastTest`, SoundCloud fixture 180×390)

| | before (whole) | R5h |
|---|---|---|
| Common choice | dark ink | native / light ink, margin +.0676 |
| Descanso card | short | +.116, WCAG 5.05 |
| GitHub card | short | +.167, WCAG 6.14 |
| Screenshot card | short | +.068, WCAG 4.23 |
| Shelf | dark | departs to light fill / dark ink, +.048, WCAG 5.25 |

WCAG is a validation metric over the modelled glass, not a photometric guarantee.

## Known residuals

- Screenshot card: WCAG 4.23 (< 4.5) in the model; text remains on the brighter edge of the cover.
- Pre-open geometry is a cache; if the stack changed while the shade was closed, the first decision
  uses the fallback column until the live rects arrive (one revision).
- Preview at 8 Hz now also builds the cells and blurs the luma plane on the worker (small cost, not
  benchmarked in this round).
- Local Gradle unit/lint blocked by Maven Central 429 (infra); CI is the reference.

## Validation

`tools/collect-shade-r5h.sh`: one run, `panelblurcap=40` fixed, stages CONTRAST (SoundCloud cover),
CONTROL (uniform light, uniform dark), MEDIA (media card + footer). Only `debug.oulg.trace` is set and
restored. No restart, no video, no benchmark.
