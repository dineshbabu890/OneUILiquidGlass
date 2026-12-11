# Shade R5i — spatial contrast without per-card materials

Follow-up of PR #235. No native change: compositor v0.53.0 / Optics 29 as validated in R5g.
Approved reference configuration unchanged (panelblurcap 50, 8 taps, strength .60 / reach 96 / lo .08).

## Why R5h was reverted

R5h (f417ac1..0b0a352) gave each card its own material, decided on geometry cached from earlier
sessions, with per-card hysteresis timers. Device collection (all three stages rejected):
25 card materials different from the common one, 47 `geometryMoving` holds, late corrections
(gen19 at +588/+1114/+1923 ms), cache/live mismatch on the same row (gen21: cached mean .621,
live .421), footer SCENE→LIGHT 726 ms late, media NATIVE→LIGHT 95–256 ms after the decision.
The first commit of this PR restores every file R5h touched to its R5g content (f8f8b744).

## Design

1. **One material per generation, as R5g.** The collective policy (`ShadePerceptualPolicy`) is
   untouched in its acquisition, offer, revisions and timing. Ink colour is never chosen per card.
2. **Legibility basis from the stack, not from the whole viewport.** `ToneGrid` keeps, from the same
   capture, 12 columns × bands (32-bin histogram of the luma blurred to the glass radius). The basis
   is read over the stack's predictable region: the stack container's laid-out top (minus
   translation, plus padding), leading media rows skipped, the sum of the rows' layout heights, 12–88%
   of the width. Cells are aggregated by area at the 0.80 risk quantile. The same rule is used at the
   opening and at revisions; it never reads a previous session's geometry. Illumination, weight and
   colour of the Body light stay whole-viewport, as the cards draw them.
3. **Stateless text plate (local protection).** When the common ink still falls short over a card's
   actual text lines, a feathered plate (black under light ink, white under dark ink; 8 dp feather;
   union of the laid-out text lines) is drawn in that card's background overlay, under the text.
   Its alpha is the smallest 1/64 step that brings the text area to the model threshold, max .40.
   It is a pure function of (capture, decision, current text position): no timer, no hysteresis,
   no cache. It is recomputed with the card's tone and removed when not needed (`SHADE_PLATE`).
4. **Media:** the art luma is measured synchronously when still unknown and the art lease is held,
   so the first media ink is decided on the art (no late NATIVE→LIGHT). **Footer:** unchanged (R5g).

## Offline replay (`ShadeR5iSpatialContrastTest`, 10 tests)

SoundCloud capture (gens 48/49 fixture): whole viewport → dark ink (R5g decision, margin < −.10 over
the text lines). Stack basis → **light ink**, veil ≤ veilmax, plates ≤ .20.

R5h device generations (card readings from `SHADE_SPATIAL_REGION`, at rest):

| gen | common material | plated cards | max plate | worst WCAG |
|----:|-----------------|-------------:|----------:|-----------:|
| 19 | native / 40 | 3/8 | .156 | 3.40 |
| 21 | native / 40 | 2/8 | .156 | 3.38 |
| 23 | native / 40 | 2/9 | .156 | 3.39 |
| 26 | light / 3f | 2/8 | .172 | 4.42 |
| 28 | native / 40 | 2/7 | .141 | 3.35 |
| 31 | native / 40 | 2/7 | .141 | 3.38 |

Also tested: uniform backdrops (8 colours) keep the R5g decision and no plate; reordered stack gives
the same decision; plate follows a moving text rect without memory; HDR body judged dimmed.

## Measured trade-offs

- **Risk quantile.** 0.80: veil ≈ .25 (R5g level), plates ≤ .17 on 2–3 cards. 0.50: veil ≈ 0 but
  plates .28–.36 on 4–6 cards — more per-card variation, rejected.
- **Text halo (shadow) instead of plate:** simulated gain 0.1–0.6 WCAG on bodies .45–.85
  (e.g. body .55: 3.14 → 3.92), insufficient; rejected.

## Limits (honest)

- WCAG 4.5:1 is **not** reached by the light ink at the approved threshold: shadecap .55 corresponds
  to ≈ 3.4:1 for white text (dark ink at shadelift .45 ≈ 4.4:1). 4.5:1 for white needs shadecap ≈ .47,
  a setting change that would raise veil/plates for every opening; not made here (approved look).
- The stack region is a layout heuristic (class name `StackScroll`, row heights); not verified on
  device yet. If it is not found the basis falls back to the whole viewport (`source=` in
  `SHADE_SPATIAL`).
- The plate uses `BlurMaskFilter` on a hardware canvas (supported since API 28) and redraws with the
  card's tone; per-frame cost not measured on device.
- Offline/CI results are not physical validation.
