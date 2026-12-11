# Shade R5j — common veil from the stack's typical area

Follow-up of PR #236 (R5i). No native change. Stacked on `ccr-4f82a21b-zcw2wn`; it does not contain the
diagnostic card radius of PR #237.

## Device finding (R5i, 2026-12-10 21:20 captures, colourful wallpaper)

Same backdrop point (the lock clock), panel vs card: the card is drawn at **0.74–0.78 of the panel's
luma** (profile fit, rows 296–346, x 520–1250, R² ≥ 0.98). User: the cards are veiled in every
situation, including backdrops where white text needs no help.

Cause (by design, measured in R5i and not shown to the user): the common material was decided on the
stack's **brightest fifth** (`RISK` 0.80). Any bright patch anywhere in the stack set the veil of every
card, up to `veilmax` (0.25): R5i replays show the common veil at 0.25 in five of six R5h generations.

## Change

`shadeveilshare` (new, live, default **0.50**): the share of the stack's area, as the area-weighted
quantile of `ShadeSpatialContrast.aggregate`, that the common decision makes legible. The whole policy
(acquisition, revisions, repair) uses that one basis, so revisions do not re-add what the opening left
out. Text over the rest of the stack is protected by the R5i per-card plate (behind the text lines
only, black under light ink, at most 0.40). 0.80 restores R5i.

Untouched: the ink rule (one ink for every card), shadecap/shadelift/veilmax, the plate, media and
footer, the lock-screen opening (its own whole-viewport material), blur, refraction.

## Offline replay (`ShadeR5jVeilShareTest`)

| gen | ink (R5i = R5j) | common veil R5i → R5j | cards with plate > .05 | max plate | worst WCAG |
|----:|-----------------|----------------------:|-----------------------:|----------:|-----------:|
| 19 | native | .251 → .075 | 4/8 | .281 | 3.35 |
| 21 | native | .251 → .075 | 4/8 | .281 | 3.36 |
| 23 | native | .251 → 0 | 6/9 | .344 | 3.40 |
| 26 | light glass | .247 → 0 | 4/8 | .359 | 4.46 |
| 28 | native | .251 → 0 | 4/7 | .328 | 3.37 |
| 31 | native | .251 → 0 | 4/7 | .328 | 3.36 |

SoundCloud fixture: light ink kept, common veil ≤ 0.05, every text line legible. Uniform backdrops: the
share changes nothing.

## Trade-off (honest)

- The veil leaves the cards; it moves, stronger, behind the text of the cards over bright parts
  (plates .28–.36 on about half the cards in these generations, R5i: ≤ .17 on two or three).
  Whether that reads as acceptable "slight tonal variation" is a physical judgement.
- In-between values are not monotone: R5h gen 28 at 0.75 has both inks short and the policy's
  `lessShort` rule takes the dark ink (light glass). 0.50, 0.65 and 0.80 keep the R5i ink in every
  replayed generation.
- The legibility threshold is unchanged (white text ≈ 3.4:1 at shadecap .55).
- Offline/CI results are not physical validation.

## Physical validation

One run, `tools/collect-shade-r5j.sh <apk sha256>`, configuration fixed beforehand: the approved R5i one
plus `shadeveilshare` 0.50 (default).
