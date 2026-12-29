# Shade card radius under the structure operator (follow-up of PR #236)

> 28/12/2026: the default is now 10 px (-1 keeps the matched rule).

No native change. Compositor v0.53.0 / Optics 29, approved R5g/R5i configuration.

## Device evidence

User screenshots 162314/162316 (1440×3120, panelblurcap 50, struct .60/96/.08/8, card matched 50/50):
the lock clock behind the panel in one frame and behind the WhatsApp card in the other, same screen
position. Horizontal luma profiles over the card's middle (y 350–405, x 720–1260), fitted as
`card = g · G(σ_extra) * panel + o`:

| rows | σ_extra (px) | gain g | R² |
|---|---:|---:|---:|
| 350–405 (card middle) | 43 (plateau 30–50) | 0.78 | 0.988 |
| 340–440 | 38 | 0.80 | 0.996 |

A 15 px extra already fits worse (R² 0.969). With σ = 0.57735 r + 0.5, the panel's 50 px is σ ≈ 29.4;
the card is σ ≈ 41–52, 1.4–1.7× the panel. The flat gain (≈ 22 % toward a dark grey) is the shade's
contrast veil (up to veilmax 0.25) plus srdim.

This matches A3 (`shade-refraction.md` §8.6, 2026-12-08): the card's region blurs an image that already
holds the panel's blur, σ_eff² = σ_panel² + σ_card²; AUTO (matched) ≈ 1.4× the panel's σ, 10 px ≈ the
panel's own. R5e's matched rule (`SemBlurBridge.structureMatches`) was justified by a simulation that
assumed the card reads the unblurred backdrop (`shade_card_struct_sim.py`), which A3 had already
contradicted. A field displacement of ≤ ~19 px (sramp × band) is not visible under σ 40–50.

## Change

`shadecardradius` (live, advanced, Central → lens → Desfoque): with the operator compiled (`st:1`,
native filter) the card's own region radius. −1 (default) keeps the matched rule (no visible change);
0–60, never below 10 (RenderEngine's crossfade). `SHADE_RADII_CARD` logs panel/card px and the
predicted σ ratio (`SemBlurBridge.cascadeSigmaRatio`). Without the operator, `shaderefractradius`
governs as before.

## To decide on the device

Same scene (clock behind panel and card): −1, then 10. If at 10 the card's blur matches the panel's,
the cascade is confirmed and the default should become the complement (10), not the match. The struct
operator then runs on the card's already suppressed image once more; whether that reads as a second
suppression is part of the same comparison.
