# DZIF clock font axes

| AOD asset | fvar axes |
| --- | --- |
| `OneUISansClockHRd.ttf` | wght 100–900, HEGT 0–1000 |
| `9_One_Stretch_Clock_H.ttf` | wght 1–1000, HEGT 1–1000 |
| Default/Mono NumVF | wght 100–900, RNDN 0–100 |
| Compact rounded and Modex/Stamp/Trimex variable variants | wght 100–900 |
| Non-height OneStretch | wght 1–1000 |

At weight 650, fontTools variable-font instantiation produced these outline heights (font units). "Rounded" in this table is the earlier label for `OneUISansClockHRd.ttf`; its outlines have flat terminals with small corner radii. `9_One_Stretch_Clock_H.ttf` (OneStretch) is the family with round terminals.

| Glyph and font | HEGT min | mid | max | advance at each point |
| --- | ---: | ---: | ---: | ---: |
| Rounded `0` | 747 | 1827 | 2907 | 552 |
| Rounded `:` | 497 | 935 | 1366 | 239 |
| OneStretch `0` | 800 | 1893 | 2987 | 433 |
| OneStretch `:` | 589 | 1441 | 2294 | 249 |

Digits 6, 8 and 9 also retained the same advance across the three samples in each family. Neither height font contains an avar or HVAR table. The colon varies differently from the zero. This rules out a uniform affine height multiplier as a substitute for the OEM axes.

AOD classes.dex qn1.D constructs per-slot variation settings. AOD classes3.dex vo1.E maps native view-height ratios as roughly round(max(0, ratio−1) × baseMinHeight / baseDelta + axisMin). vo1.L clamps the axis value at the native minimum and 1000 for measurement and scales using the source font configuration. ## Effective font (third round)

`DigitalHorizontalClockView.g0`/`DigitalVerticalClockView.g0` route rl2.u types (0/800/801/802) to slot 801/802 and rl2.t types (803/804/805) to 804/805. `rl2.o` builds 800–802 from `fonts/OneUISansClockHRd.ttf` and 803–805 from `fonts/9_One_Stretch_Clock_H.ttf`. The earlier preset mapped 0/800/801/803/804 to 801: for the 0/800/801/802 starting fonts it selected the file already in use, with only the weight changed to 650. The `hegt=false` marker came from the slot's requested settings string (`d0`), not from the font.

The preset now maps 0/800/801/802 to 804 (horizontal) or 805 (vertical) and leaves 803/804/805 native. Weight and the RNDN request pass through unchanged. Neither HEGT file has an RNDN axis, so RNDN is ignored by both. Measured at wght 700 with fontTools (digits 0–9, mean):

| File | bytes / CRC-32 | HEGT | digit height / upm | advance / upm | ink / bbox |
| --- | --- | ---: | ---: | ---: | ---: |
| `OneUISansClockHRd.ttf` | 19792 / `2e12db37` | 0 / 500 / 1000 | 0.736 / 1.815 / 2.893 | 0.554 | 0.582 / 0.516 / 0.512 |
| `9_One_Stretch_Clock_H.ttf` | 9240 / `7f2f8c87` | 1 / 500 / 1000 | 0.792 / 1.887 / 2.983 | 0.445 | 0.646 / 0.614 / 0.608 |

The target is about 20% narrower per digit. The native measurement owner receives the same preset, so the OEM layout re-measures it; nothing scales the glyphs. HEGT still comes from `qn1.D` with the target type's converter (`p35`, OneStretchConfig).

`CLOCK_PRESET_RENDER_APPLIED effective=true` is emitted only after the slot's own Paint shapes its own text (`TextRunShaper`) with a font whose bytes match the target asset (size and CRC-32 read from the AOD assets), with an fvar HEGT axis and no fallback font. The line reports the applied variation of that font instance (for example `applied=wght:700,HEGT:240`). Any other result is `CLOCK_PRESET_RENDER_MISMATCH reason=...`. The check repeats whenever the slot Typeface object changes and logs only verdict changes. `CLOCK_PRESET_RESTORED` reports how many visible slots are shaped by the target file after the native data is replayed.

An imported font or a style that fails the native stretch capability stays native. No Apple/Samsung font files are distributed. This is the Samsung intermediate step, not the Apple-inspired font.
