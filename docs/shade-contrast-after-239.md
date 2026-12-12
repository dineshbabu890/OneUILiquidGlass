# Shade contrast after #239 — one plan per opening, native first

Scope: contrast of the unlocked Shade's notifications on the ink-only route (`debug.oulg.shadeinkonly`).
The optical material approved in #239 (refraction, saturation, chroma, thin rim, transparency, Body
brightness, panel) is unchanged. QS, heads-up, lockscreen, Now Bar, global capture and shaders are not
touched. Evidence: the R2 collection (generations 76-86, APK `0.1.134-pr239+g79612bf123`, SF v0.55.0
optics 30, `tm:2`). Raw logs and screenshots stay private and are not in the repository.

## Cause → change → test → physical state

| R2 evidence | Cause in code (#239 merge) | Change | Tests | Physical |
|---|---|---|---|---|
| HOME 76-80: black from start to end; projected `neither:darkBetter` (light sev 3, dark sev 2) | `ShadeInkPolicy.decide` ranked by severe count first; native was only the last tie-break | Native ink kept unless it is severely deficient on ≥ 50 % of the known cards AND the alternative leaves < half of that AND raises the typical (median) contrast ×1.5 (`departs`); 4.5:1 is reported, never a trigger | `homeColourfulMidWallpaperKeepsNativeWhiteWithoutCorrection`, `homeRepeatedOpeningsAreWhiteFromTheStartAndStable`, `departureNeedsAllThreeConditions` | pending (stage HOME) |
| SOUND 81: dark → light (+1050 ms) with gains darkening/lifting; 82/83: light → dark (+1026 ms); penumbra in 162702 | `ShadeInkState.offer` accepted any opposite candidate persistent 600 ms, with no comparison of the backdrop; gains retargeted every sample; `changed` cleared cards and started again | One immutable plan per opening. Revision only when the raw backdrop lattice changed extremely (`ShadeBackdropBaseline`, ≥ 50 % of cells by ≥ 25 L* with a net direction), the applied ink departs on the new evidence, on 3 distinct captures over ≥ 500 ms; any other sample cancels. No gain while a revision is pending | `soundOpeningsNeverReviseAndNeverDarkenTheCards`, `scoreOrPopulationChangesWithoutBackdropDeltaNeverRevise`, `smallPersistentDifferenceNeverRevises`, `extremeRealChangeRevisesOnceAfterConfirmationAndBack`, `revisionNeedsDistinctConsistentCapturesSpanningTheWindow`, `noGainIsStartedWhileARevisionIsPending` | pending (SOUND, EXTREME) |
| SOUND: gain .74 on five views, a dark semi-veil in the middle of the cards | Darkening of a light-ink body (`DARKEN_MIN`) applied whenever it reduced the residual, also at the bound | Darkening not offered (`HeadsUpHooks.INK_ALLOW_DARKEN = false`): the body multiply keeps the rim and reads as a dark layer | `darkeningOnlyWhenExplicitlyAllowed`, `soundSplitHorizontallyKeepsNativeWhiteAndNoPenumbra` | pending |
| GOV 84-86: dark correct; one card lifted to 1.35 with p2.57 after it | `correction` returned the bound when the bound only reduced the residual; any `!legible` (even 4.49) was a candidate | A correction only for a measured, known card whose main text is severe (< 3:1), only if the budget brings it to ≥ 3:1, smallest such gain, outside a 3 % deadband; decided once per card per plan on two agreeing captures, never retargeted | `govSplitVerticallyTakesDarkAndCorrectsNothingTheBudgetCannotFix`, `govDarkCardWithinReachIsLiftedAloneModestlyAndNotEqualised`, `noRuleAppliesTheBoundJustBecauseItReducesTheDeficit`, `marginalDeficitsNeverEarnACorrection`, `reachableDarkCardIsDecidedOnceOnTwoAgreeingCapturesAndNeverRetargeted` | pending (GOV) |
| Acquisition population: media row scored as a notification (`media=false` transiently); 6 projected keys, only 2 equal to the measured ones | `stackRegion` classified media by `shadeArtAlpha` (transient); projected evidence was dropped as soon as one row was measured | Media by structure (`MediaArtGlass.shadeMediaRow`: registered player or its root/art id), cached per opening; evidence = measured rows ∪ projected stack rows not covered by a measured row (itself or a child: groups), one entry per surface; cards weigh equally (no area domains mixed) | `ShadeInkStateTest` populations with different keys; log `evidence=[measured= projected= coveredRows= merged=]` | pending |
| `floor230` → `floor115` after a switch; `pInfinity` cards | `ShadeInkEvidence.measure` mirrored the colour on screen (floor fed back) and multiplied the opening fade (chain alpha); empty region = +inf | Native colour from `Foreground.nativeTextColor` (what the swap saved); opacity = colour alpha × the TextView's own alpha (never the row's fade); secondary raised only to 3:1 and only for the mirrored ink; empty evidence is `unknown`, not legible; a card without primary is judged on its secondary | `ShadeInkEvidenceTest`, `missingEvidenceIsNotLegibility`, `secondaryOpacityTargetsItsOwnRoleOnlyForTheMirroredInk` | pending |
| Luma of codes ≠ luminance for saturated colours | `ToneGrid.cellMeans` (mean of BT.709 luma of codes) | Cell mean colour → relative luminance in linear light, body composed per channel (`identityBodyLuminance`) | `ToneGridLuminanceTest`, `saturatedAndMixedFixtures`, `lumaOfCodesIsNotLuminance` | n/a |
| Reacquisition inside the same generation | `adoptGrid` acquired on every call (tuning tick, config, palette) | One plan per generation; re-plan only when `inkConfigKey` (ink-only, exceptional flag, `tm:2`, native polarity) changes, logged `cause=config:` | `generationCloseReopenAndRecycledRowsLeakNothing` | pending |
| Player | `mediaInk` returned the stack scene while the art alpha read 1 | On the ink route a structural media row with opaque/unknown art keeps its native foreground; translucent art keeps `SurfaceInk.media` | — (hook) | pending (SOUND) |
| Text commit | `setTone` could hold the text for a veil ramp's midpoint (`pendingSwap`) | Identity route: foreground committed at once, stale `pendingSwap`/light style dropped | — (hook) | pending |

`debug.oulg.shadeinkprefer` is read only by `ShadePerceptualPolicy` (the legacy route); it has no effect on the ink route.

## PR240 addendum — opening evidence and mixed backdrops

Evidence: the PR240 collection (APK `0.1.134-pr240+gdd3ba9fd97`, generations 14-24) as summarised in the
addendum, and the R2 `SHADE_STACK_GEOMETRY` rows (the only per-row geometry available). No new hardware
run has been made with this change.

| Evidence | Cause in code (`dd3ba9f`) | Change | Tests | Physical |
|---|---|---|---|---|
| GOV mixed: opening `.50/.50` (kept white) vs the same population at rest `10/14` vs `4/14` (`depart:keptSevere`), backdrop delta 0 | The opening's evidence was not the resting one; see the three rows below | — | `govMixedIsDarkFromTheFirstDecisionAndNeverFlips` (same population at acquisition and at rest → dark from the plan, no flip) | pending (GOV) |
| R2 rows at rest 390/900/1140/1395/1635/1890 vs projected 386/860/1100/1355/1595/1850: every text row 40 px high | `CardBasis.restingRowTops` walked `topPadding + Σ(h + gap)` only | The native walk at rest (`CardBasis.Rest`): ambient top padding + the first-row inset (`StackScrollAlgorithm.mNotificationScrimPadding`) + `mPaddingBetweenElements`, + `mGapHeight` before a row that begins a section (SystemUI's own `beginsSection`, else the structural media boundary). All read from SystemUI, nothing calibrated; a field not found counts 0 and is logged (`rest=[pad= inset= gap= section= sections=]`). Ink route only; the legacy route keeps its band | `nativeWalkReproducesTheR2RestingRowsPerRow` (4/24/36 → the six resting tops exactly), `legacyWalkIsTheMeasuredFortyPixelError`, `sectionGapOnlyAtABoundaryAfterARowWithHeight` | pending: `SHADE_STACK_PROJECTION` gives predicted vs resting top per key, once per opening |
| `measured=13 projected=1 coveredRows=11 stackRows=12`; R2 row 4 laid out 2281 px, drawn 231 | `recordStackRows` re-walked the stack and matched rows by height; `measure` clipped to `getGlobalVisibleRect` (layout, not `mActualHeight`) and a parent's walk also read its children's text, which their own rows read again | One walk keeps identity, order and drawn height. One vote per notification row that shows theme text: a stack row or a row nested in a group; each text belongs to its nearest row only (`ShadeInkEvidence.units`). Clipped to what each row and its enclosing rows draw (`mActualHeight`, and once still the top/bottom clips) and to the visible stack; rows outside it do not vote (`offscreen`, not `unknown`) | `parentAndChildRowsEachCountTheirOwnTextOnce`, `offscreenRowsDoNotVoteAndPartlyVisibleOnesAreClipped`, `offscreenRowsAreNotVisibleAndPartialOnesAreClipped`, `foreignColourTextIsNotAVote` | pending |
| Acquisition used a generic 18-85 % × 18-82 % band per row | Rows are invisible and translated before their first draw, so `measure` found nothing | The text's real layout (offsets inside the row, valid before the first draw, independent of the opening's fade and translation) placed at the row's resting top (role `l`); once the stack is still (same rows at the same places on two walks ≥ 60 ms apart) at its place on screen (role `m`, the only one a correction may use). The generic band only for a row with no theme-tone text (role `p`) | `restingProjectionReadsTheLayoutOfAnInvisibleFadingRow` | pending |
| Tied votes: a card at 1:1 counted like one at 2.9:1 | `departs` compares severe shares only | `departsOnTie`: on an exact tie of severe shares (≥ 0.5), the ink whose failures are at least twice as shallow (mean ln(3/main), `def=` in the logs) wins; otherwise native. Non-tied cases unchanged | `aTieDoesNotTreatOneToOneLikeTwoPointNine`, `aTieOfEquallyDeepFailuresKeepsTheNativeInk`, `addendumAggregatesKeepTheApprovedControlsAndLeaveWhiteOnStableGov` | pending |
| GOV: residual deficits, zero exceptions, no reason logged | — | Per card: role/parent/rows, contrast under both inks (`L`/`D`), gain, target and the reason (`noSample`, `notMeasured`, `legible`, `noDarken`, `unreachable`, `imperceptible`, `waitingSecond`, `disagree`, `transport`, `revisionPending`, `unreliable`, `committed:*`). `describe()` prints `candidate=` (what the sample would pick), distinct from `applied=` | `correctionReasonsNameWhyACardIsLeftAlone`, `correctionReasonsReportTransportAndPendingRevisions` | pending |

Not changed: the depart thresholds, the correction budget (×1.35), the eligibility (< 3:1) and acceptance
(≥ 3:1), the darkening switch (off), the revision gate, material, capture and cadence.

### Black ink over a dark area (GOV): what a correction can and cannot do

*Superseded by PR240 R3 (shadow toe, below): the owner asked for a treatment of GOV's dark cards; the
analysis of the multiplicative lift here still holds.*

For opaque near-black ink (#1d1d1d, Y ≈ 0.012) the contrast is `(Y + 0.05) / 0.062`. A multiplicative lift
`g` on the body moves `Y` to `gY`. From 2.34:1 (Y ≈ 0.095) the ×1.35 budget reaches ≈ 2.9:1 (2.81 for pure black); from 1.5:1
(Y ≈ 0.043) ≈ 1.7:1 (`multiplicativeLiftCannotRescueDeepBlackInkDeficits`). Reaching 3:1 from 1.5:1 needs
Y ≥ 0.136, ×3.2 in linear light: a shadow-selective tone curve strong enough to do that lifts the whole
dark area by ~1.7 stops, which is a grey veil over the image under the card (the thing #239 removed),
not a subtle correction. A smooth shadow-lift curve therefore buys nothing over the bounded gain for
the deep cases and costs the material; no curve, shader or ABI was added. Those cards are logged as
`unreachable` and remain the residual. The only intervention that would make them read is a local,
stable foreground choice for that card, which is a design alternative to validate with the owner before
any implementation, not a default.

## PR240 addendum 2 — polarity between successive openings

*Superseded by PR240 R3 (below): the symmetric robust departure and the memory that could keep
black are gone; the rest of this section is the history of that choice.*

Report: the same paused video scene opened twice with the build before this change gave white ink
on one opening and black on the next (white is the reference). No log of those openings was
collected, so the generations that made each choice cannot be named. This section describes what in
the code can produce such a flip and what now prevents it.

| Source of the flip | Change | Tests |
|---|---|---|
| Acquisition noise (geometry 40 px off, duplicate/hidden votes) | Removed by addendum 1 (above); it reduces the variance between openings but does not, alone, move a decision away from its threshold | as above |
| Threshold sensitivity: over a mid-tone scene where white sits at ~2.9-3.1:1 card to card, the count rule's "severe share ≥ 0.5" is decided by one card crossing 3:1. In the fixture `midScene` (7 ± 1 cards, ±2.5 L* noise per card) the rule alone departed to black on 81/200 openings at white ≈ 3.0:1 and 157/200 at ≈ 2.9:1 | A departure from the kept ink must be **robust**: it must still hold with every backdrop moved ±4 L* (luminance), and, with ≥ 5 known cards, without any single card (composition/geometry: a row more or less, a row the walk did or did not reach; there the strict halving may be met with equality). Otherwise the kept ink stays, `plan=kept:notRobust(lighter|darker|without:<key>)` | `midSceneNearTheThresholdDoesNotFlipUnderSmallPerturbations`, `robustnessKeepsRealDeparturesAndTheApprovedReferences` (HOME, SOUND white; GOV mixed dark, also under perturbed variants), `aFragileDepartureNamesTheVariantItDoesNotSurvive`, `perturbationMovesLightnessByTheGivenLstar` |
| No relation between openings: each opening decided from the native ink, so a scene on the boundary could go either way each time | **Hysteresis only over a proven-equivalent scene** (`ShadeInkMemory`): the ink kept at the next decision is the one the previous opening's *resting* evidence endorsed (stack still, real text places, robust rule with the held margin ±8 L*), never its plan. Used only when native polarity and ink configuration are equal, age ≤ 10 min, the backdrop lattice over the same screen rectangle is equivalent (mean \|ΔL*\| ≤ 6 and ≤ 25 % of cells moved ≥ 12 L*) and the population is the same within max(1, ⌈20 %⌉) rows. It is only the starting ink of the decision: robust evidence still departs from it (a wrong memory is not perpetuated), and a resting capture that is itself fragile endorses nothing. No app identity is read | `successiveOpeningsOverAnEquivalentSceneNeverFlip`, `aHeldInkIsLeftOnRobustEvidenceSoAMistakeIsNotPerpetuated`, `restingEvidenceEndorsesTheCorrectInkWithoutRevisingTheOpening`, `aFragileRestingCaptureIsNotEndorsedAsAChange`, `ShadeInkMemoryTest` |

Within an opening: the endorsement is recorded, never applied; the revision gate (extreme backdrop
change, three captures, 500 ms), its thresholds and the correction path are the same. The only
difference is that the decision a revision confirms is also the robust one, which an extreme change
(≥ 25 L* on most cells) satisfies by construction (`extremeRealChangeRevisesOnceAfterConfirmationAndBack` and the other revision tests unchanged
and passing).

Offline probe (fixture `midScene`, 200 independent openings per row; sequences of 40 openings with the
memory, three seeds):

| White typical | Count rule alone: black | Robust rule: black | 40 openings with memory |
|---|---|---|---|
| 3.23:1 | 0 | 0 | white, 0 changes |
| 3.03:1 | 81 | 0 | white, 0 changes |
| 2.93:1 | 157 | 0 | white, 0 changes |
| 2.84:1 | 195 | 0 | white, 0 changes |
| 2.67:1 | 200 | 71 | the first opening decides (2 seeds white, 1 black), 0 changes after |
| 2.51:1 | 200 | 188 | black, 0 changes |
| 2.36:1 | 200 | 200 | black, 0 changes |

Limit: between ~2.6 and ~2.75:1 (white typical) a single opening is still a real boundary; the first
opening over the scene decides and the memory holds it while the scene is equivalent. Black there is
not wrong by the rules (most cards are below 3:1 with white), only not the reference.

## PR240 R3 — asymmetric polarity, shadow toe, section gap

Evidence: the repeat collection (21 openings, generations 8-28). With the symmetric robust rule and
its memory, 12 of 21 first decisions were not the reference: REPEAT 8-13 black (reference white),
GOV 15-17 white (reference black), CONTROLS 22, 23, 28 black (reference white). Every resting
projection was off by `worstDy=36` px.

| Cause | Change | Tests |
|---|---|---|
| A symmetric rule: either ink could "depart" from the other on a severe-share majority, so a mid scene (REPEAT, CONTROLS: whole-viewport luma ≤ 0.46) where white is at 1.7-3.3:1 on most cards went black | **Asymmetric admission** (`ShadeInkPolicy.admission`). The native ink is the default everywhere, colourful/mid/heterogeneous scenes included. The other ink is admitted only on positive evidence, all of: (a) **scene**: ≥ 50 % of the whole-viewport lattice cells (24, CIE L*) are where the native ink is below 3:1 (for white: cells above L*≈62); (b) **cards**: ≥ 1/3 of known cards are catastrophic with the native ink (≤ 1.5:1) and read with the other (≥ 3:1); (c) **depth**: the other ink's mean deficit is smaller; (d) **robust**: (a)-(c) hold with every cell and card moved ±4 L* and, with ≥ 5 known cards, without any one of them. No halving veto; luminance only (chroma is never a veto). Reasons: `admit`, `native:<scene|cards|deeper|notRobust(...)>` | `ShadeR3ReplayTest` (the 21 cases rebuilt from the logged scores: the previous policy fails 12, the new one passes all 21; resting evidence endorses the same ink; CONTROLS at rest kept white by the scene), `admissionNeedsSceneCardsAndDepth`, `sixToThreeAndFiveToFourOverALightSceneAreAdmittedWithoutHalving`, `numericallyBetterBlackOverAMidSceneIsNotAdmitted`, `aMidSceneNeverAdmitsBlackUnderSmallPerturbations`, `twoUniformSaturatedScenesAreJudgedByLuminanceNotChroma`, `blackNeedsAPredominantlyLightViewport`, `longStacksDecideLikeShortOnes` |
| Memory could promote/keep black from an earlier opening | The fresh native decision is always computed first. The memory can only **keep** an ink the fresh decision did not choose when that ink is still *holdable* over this scene (scene ≥ 35 %, ≥ 1 catastrophic card, deficit condition); it never promotes black, and a white memory never blocks an admission. Black is stored only on positive robust endorsement at rest. Logged: `fresh=`, `memory=[...]`, `hold=[held/released/native/freshAgrees/none]`, `endorsed=` | `blackColouredMixedColouredIsDecidedByEachSceneWhateverTheOrder`, `memoryNeverPromotesBlackAndAWhiteMemoryNeverBlocksAnAdmission`, `aHeldBlackStaysOnlyWhileItIsStillHoldable`, `endorsementIsPositive`, `successiveOpeningsOfAMidVideoAreWhiteAndNeverFlip` |
| `mGapHeight` reads 0 on the device while the real section gap after media is 36 px (60 total): every resting row below the media section 36 px high | The section gap is learnt from SystemUI's own laid-out rows when the stack is settled (`CardBasis.observeSections`: consistent steps, flags agreeing); the field is used when it is > 0, else the learnt gap, else 0 logged as `unknown`. When the pre-draw layout already holds resting-relative offsets they are used directly (`place=layout`), else the walk (`place=walk`). The section provider is used only when its flags agree with the layout (`mediaBoundary(providerMismatch)` otherwise). Logged: `section=<px>/<field|layout|unknown>/field<raw>` | `CardBasisTest`: `theZeroSectionGapIsTheThirtySixPixelErrorOfTheCollection` (rows 390/900/1140 fixture), `theSectionGapIsLearntFromTheLaidOutRowsWhateverTheProviderSays` (provider true/false/null, gap 0, collapsed layout → none), `theWalkWithTheLearntGapAndTheLayoutProjectionReachTheRestingRows` |

Declared approximation of the replay: each card is rebuilt as two samples that give exactly its
logged white and black scores, and the viewport lattice as uniform at the logged whole luma (the
cells were not logged by that build; they are now: `scene=[... dist=dark/mid/light ...]`).

### Shadow toe for dark cards under black ink (sf.clear tm:3) — superseded by R4 (tm:4)

> Rejected on the device (R4 collection): applied only through the body mask `oulg_bw`, it read as a
> dark central cloud, and it ramped one slot per ~40 ms after ~0.8 s. Kept below as history; the
> code and `ShadeToeTest` are removed.

GOV's dark cards under black ink score 1.22-2.40:1 (body Y 0.011-0.070). The ×1.35 lift reaches 3:1
only from Y ≈ 0.074, so none of them is reachable by the gain. R3 adds a **localized shadow toe** on
the card body, chosen only when the gain cannot reach 3:1:

* Curve in linear light: `f(Y) = Y + F·(1 − Y/K)²` below `K = 3F`, identity at and above K. C1 at K,
  f(0) = F, slope from 1/3 (at black) to 1: monotonic, never clips, contrast inside the shadow kept at
  ≥ 1/3 of the original. Five floors F = 0.125, 0.105, 0.085, 0.065, 0.045 (L* 42-25 at black).
* Colour (`oulg_regional_toe`, mirrored by `RegionalTone.toeRgb`): the colour is scaled by
  min(target/Y, 3, 1/max) and the remaining luminance is added as white (a convex mix: in gamut,
  hue order kept, saturation reduced only in the deepest shadows). Pixels at or above K are returned
  unchanged (no transfer round trip). Applied after dim and before the rim exactly where the gain was;
  refraction, rim, alpha and the text are untouched (the text is not in the body texture).
* Choice (`ShadeInkPolicy.correction`): eligible < 3:1, measured, dark ink only; the approved gain
  first; if the gain budget does not reach 3:1, the **weakest** toe slot that does (`toe`); if none
  does, identity (`unreachable:toe`). Two captures must agree (same or adjacent slot); the weaker is
  kept. The toe ramps one slot per 40 ms from identity. Never on light ink, legible cards, resting
  projections or the light cards of a mixed stack. No tint, no BodyLift, no dim.
* Offline on GOV g15/g16 dark cards: six take F 0.105 (black point L*39), two F 0.085 (L*35); all
  reach ≥ 3:1; the next weaker floor does not (`ShadeToeTest`).
* Transport, versioned: `sf.clear tm:3` (`OULG_TONEMAP_PROTOCOL 3`, SF v0.56.0). Same TR band; slots
  5-10 decode exactly as tm:2 (identity, lift); slots 0-4 (tm:2's darkening, which no module sends)
  carry the toe as the negative varying −F. The module sends a toe only after reading tm:3; a tm:3
  compositor no longer advertises tm:2 (a module able to darken can never reach the toe decode); a
  tm:2 compositor never receives a toe. Host checks: ESSL 300 compile and link on both dumps, decode
  and dispatch strings (`optics30_check.sh`), `hook_init_check` (`tm:3`, no `tm:2`).
* Cost, stated plainly: a toe of F 0.105 turns the darkest part of a dark card into a dark grey
  (≈ #5c5c5c at black); that is what 3:1 with black text costs on such a body. Mid-tones change little
  (Y 0.2 → 0.214), highlights not at all. Whether that grey is acceptable is for the physical review.
* Not covered: P3/HDR bodies are processed with the same sRGB transfer and BT.709 weights as tm:2
  (the body is clamped to [0, 1] before the tone, so extended range never reaches the curve; P3
  primaries are treated as their sRGB-encoded values). No render test on a GPU here (no EGL in this
  container); the GLSL is compile/link checked and the Java mirror is exact by construction.

Activation needs the new compositor: install SF v0.56.0 from the app and restart SurfaceFlinger
yourself. Until then `tm:2` stays and every dark card is `unreachable`, as before.

## PR240 R4 — whole-card exposure, plan before the first draw, owners

Cause (R4 trace, SF v0.56.0 installed): (1) the tm:3 toe was multiplied by `oulg_bw`, the field's
body/bevel depth weight: zero at the optical edge, full in the middle: a central cloud, never the
whole card; (2) the toe darkened-to-grey in the deepest shadow only and stepped one slot per
~40-44 ms; (3) the first correction was committed at ~0.76 s (measured capture at +505 ms, second
capture at +758 ms) although the acquisition at +1 ms already had the real-layout projection
(`units=4 layout=4`, later measured `worstDy=0`); (4) the collapsed group 45870ea has no glass of its
own (`glassOwned=false`), and its expanded children d212231/59ff36e were locked at identity by one
disagreeing capture (`committed:disagree`).

### A/B — the operator (sf.clear tm:4, SF v0.57.0)

* `oulg_regional_expo` (mirror `RegionalTone.expoRgb`), linear light, **whole card**: no `oulg_bw`
  (that weight still drives the optics it belongs to). Order: refracted read → dim → exposure → rim
  from the exposed body (a lit card gets the rim a naturally lighter card would get).
* `lin = src·g`; neutral black lift `min(0.03, 0.0035(g−1))·q²`, q = max(1 − Y/0.1, 0) (only pixels
  still below Y 0.1); shoulder on the largest channel above 0.8, `0.8 + 0.2(1 − e^{(0.8−m)/0.2})`,
  **bounded below by the input's own largest channel**: no pixel is ever darker than its input, white
  stays white, the three channels are scaled together (hue and chroma ratios kept). No white mix.
* 11 slots, g = 2^(0.1(k+1) + 0.022k²): ×1.07 … ×9.85. Identity = no slot: the program output is
  bit-identical to the tone-less program (render check).
* Transport versioned: `OULG_TONEMAP_PROTOCOL 4`; the compositor advertises `tm:4` only; tm:4 decodes
  neither tm:2 gains nor tm:3 toes; the module sends tm:4 slots only after reading `tm:4`, tm:2 gains
  only after reading tm:2/tm:3 (`Tuning.compiledShadeTonemapExpo` / `…Fine`).
* Choice (`ShadeInkPolicy.exposure`): dark ink only, measured or real-layout places, main < 3:1:
  the **smallest** slot whose main text reaches 3:1 (`CORRECTION_ACCEPT`, the operating floor;
  4.5:1 is reported only; no conformance is claimed); none reaches it: identity
  (`unreachable:expo`).
* Cost, stated plainly (GOV g15/g16 dark-card fixtures): six of eight need slot 7-10 (×3.7-×9.85),
  two slot 3/5. The darkest part of such a card goes from sRGB ≈ 0.11-0.14 to ≈ 0.36-0.41 (a mid
  grey); its lighter parts approach white through the shoulder. That is what 3:1 with black text
  costs on those bodies; whether it reads as "the light cards' material" is for the physical review.
* Tests: `tone_render_check.py` (headless Mesa EGL, the real generated program): uniform fields
  (spread ≤ 1/255 inside, equal to the model within 2/255), gradients and colours at centre and
  periphery, nothing changed outside the card, alpha untouched, rim of an exposed card = rim of a
  naturally lighter card, monotonic in the slot. `ShadeExpoTest`: Java constants = shader text,
  identity, monotonicity, never darker, hue order, transport round trip, capability, policy.
* SDR/P3/HDR limit: sRGB transfer and BT.709 luma on the body as the compositor samples it;
  negative (P3-in-709) components are clamped to 0; extended values are never darkened and never
  pushed above their own peak, but no HDR headroom is added and an 8-bit target clips at 1.

### C — plan before the first draw

* At the acquisition, on the same capture: `ShadeInkState.planEarly`. Place quality is logged
  (`places=measured|layout|generic|none`, `projDy=`): `layout` = SystemUI's own resting layout with a
  known section gap and no measured projection error above 12 px; generic bands never plan.
* A **clear** deficit (still one with the backdrop 4 L* lighter) commits at once and is drawn from the
  first frame (no ramp). Anything else stays identity, undecided. Exactly one confirmation follows:
  agree → kept (no pulse), legible → released, else adjusted once.
* Later decisions: a clear demand on one reliable measured capture; a marginal one on two agreeing
  captures; identity only on two legible readings (one transient reading never locks it); after 3
  captures without either, identity (`unstable`).
* A change of a visible card moves over 120 ms on the absolute frame clock (log magnitude): a late
  frame lands where the clock says (`ShadeEarlyPlanTest`).
* A unit that first appears later (expanded group child, scroll) is planned before its first draw on
  the last fresh capture (`SHADE_INK_NEWROW`), once per generation.

### D — owners and populations

* Unit → optical owner: a row's own glass; a collapsed group (no glass) is drawn by its children's
  glass, which inherit its plan; expanded, each child is its own unit and the group header has no
  owner (`noGlass`, never committed, not an exception). Logged as `owners=[glass inherit unresolved
  pill media noGlass]`. A unit with no registered glass at all stays owned (unresolved), never
  assumed absent.
* Polarity is decided on the visible initial population; a later population (expansion) without a
  backdrop change never revises it (replay of GOV_MIXED 50-54, collapsed and expanded, in
  `ShadeEarlyPlanTest`). Not changed: the admission thresholds. Consequence, not hidden: GOV_MIXED
  gen 52/53 stay white (one practically invisible card of four, cat 0.25 < 1/3), and under white no
  correction exists (darkening is not offered), so that card stays unreadable. Changing that needs a
  calibration decision, not a silent threshold change.

### Instrumentation

`SHADE_INK_DECISION`: `places=`, `projDy=`, `early=`, `owners=[…]`, per card `reason@path`
(early/confirmed/released/adjusted/single/clear/second/legible/unstable). `SHADE_INK_CORRECTION`: one
line per change of the **encoded** slot: row, uptime `t`, policy `target`, drawn value, `slot=a->b`,
`sent` (radii really re-sent), `via` (path). Target, slot and emission are distinct fields.

Activation needs SF v0.57.0 (tm:4): install it from the app and restart SurfaceFlinger yourself.
Against v0.56.0 (tm:3) the module falls back to the tm:2 gain path (dark cards stay unreachable).

## PR240 R5 — bidirectional exposure, decoupled chroma, owner handoff

R4 was progress, not the final state: the lifted Shizuku card read as an intense yellow/green and
neighbouring cards had unequal intensity; under white ink a card whose text was practically invisible
over a very light area had no correction at all (`pending:noDarken` gen24, `committed:noDarken`
gen26 with L 1.00/1.00/1.36). R5 replaces R4's absolute prohibition of darkening and keeps the rest
of R4. Nothing per application.

### A — the lift with luminance and chroma decoupled (sf.clear tm:5, SF v0.58.0)

* Order unchanged: refracted read → dim → exposure → rim from the transformed body; whole card;
  identity (no slot) returns the sample untouched (bit-identical to the tone-less program).
* Y → Y′ is R4's monotone exposure of the luminance (×g, black lift below Y 0.1, soft shoulder from
  0.8, never below Y); on a neutral the result is exactly R4's (`aNeutralLiftIsExactlyR4sExposure`).
* Y′ is capped where the gamut could not keep half the chroma at it:
  `Y′cap = max(1, src max) / (1 + 0.5 (src max / Y − 1))` (1 on a neutral, never below Y). Without
  it, ×9.85 took a Y 0.25 yellow to pure white.
* `RGBscaled = src · Y′/Y` (luminance Y′), `out = Y′ + k (RGBscaled − Y′)`: the chroma term has zero
  luminance, so the luminance is exactly Y′ and the hue stays on its line through the white point.
  `k = min(k_pref, k_gamut)`, `k_pref = clamp(1 − log2 g · (0.05 + 0.07 sat), 0.5, 1)` (exposure and
  source saturation), `k_gamut` the largest k keeping every channel in [0, max(1, src max)]: no
  global k.
* Measured on software EGL against R4 (same slot, `tone_render_check.py` prints them): a Y 0.25
  yellow at slot 7 goes to Y 0.895 with relative chroma 0.99 → 0.56 (R4: Y 0.796, chroma 0.99, a
  neon); green slot 10 Y 0.85 / 0.63 (R4 0.74 / 1.27); blue slot 10 Y 0.253 / 2.99 (R4 0.145 /
  5.96); hue within 1°. Whether this reads as "slightly more neutral light, not white" is for the
  physical review; no SDR/P3/HDR equivalence is claimed (sRGB transfer, BT.709 weights, body clamped
  to [0, 1] before the operator as in R4; uncorrected paths untouched).
* Known consequence: the policy predicts a lift from the card's luminance only (grey codes); on a
  strongly saturated dark-blue card the delivered luminance is lower than predicted (the gamut limit
  above). R4 delivered even less there (blue slot 10: Y 0.145).

### B — the reduction for light ink

* `out = src · g`, g = 1/2^(0.1(k+1)+0.022k²) (×0.93 … ×0.10): chromaticity exact, in gamut,
  monotone; same stage, whole card, before the rim (a reduced card gets the rim a naturally darker
  card would get). No black overlay, no mask, no alpha change.
* Admission (`ShadeInkPolicy.reduction`): light ink, measured places, main text ≤ 1.5:1
  (`CATASTROPHIC`), and every sample under the text (its darkest included) ≤ 2:1, also with the
  backdrop 4 L* darker: a backdrop light only in part is not admitted (`notRobust:dim`). A mild
  deficit is identity (`mild:dim`): HOME gen27 2.61/3.04/3.83/4.65 and children 2.18–2.72, gen26
  688ac23 2.48 → identity (`ShadeR5Test`). Then the smallest slot reaching 3:1; none:
  `unreachable:dim`. Illustration: white at 3:1 needs Yb ≤ 0.30 (asserted on the L 1.00 fixtures).
  The early commit still needs a clear demand (the same 4 L* margin), else two agreeing captures.
* The stack keeps one polarity (the R3 decision and memory are unchanged); only the cards
  incompatible with it are treated: lift for black over dark, reduction for white over light.

### ABI tm:5

* Same TR fraction band and slots as tm:4; the direction is `floor(TR) − floor(TL)`: 0 lift, −1
  reduction, +1 no value (identity). A lift is never shifted (encoded − TL ≤ 0.835 px), a reduction
  always by −1; exact in FP16 below 128 px. tm:4 shifted its two top slots by −1 for small tag
  fractions, which tm:5 would read as reductions: the R5 compositor therefore advertises `tm:5`
  only, a tm:4-only module sends nothing to it, and the R5 module sends reductions only after reading
  `tm:5` (to a tm:4 compositor: lifts only, encoded the tm:4 way). The transport value is −g (lift)
  / −1/g (reduction); one slot per state change, no double gain (the bridge re-sends radii only on a
  new slot or direction). `ShadeR5Test` round-trips every slot both ways in Java; the shader's decode
  and both operators are rendered by `tone_render_check.py` (headless Mesa EGL: the generated
  program's arithmetic, not the device GPU).

### C — timing and owners

* Handoff (`ShadeInkHandoff`, per glass): when the unit a glass draws for changes (collapsed child →
  its own unit on expansion, or back), the glass keeps the value it really drew until the new unit's
  plan is decided (≤ 1.5 s), then moves from it over 120 ms on the frame clock; the same slot and
  direction is taken at once (no reset, no ramp: gen21's ×9.85 → 1 → ×9.85 pulse); a different target
  moves from the inherited value, never via 1 (gen23); an identity plan or the bound releases it; a
  glass that drew identity holds nothing (no speculative value).
* New rows (`planNewRow`): "evaluated" (planned by an evaluation) is separate from "seen"; a transient
  failure (`noFreshCapture`, `notAUnit`) no longer consumes the row: it is retried when the evidence
  token changes (a new capture or a topology event), at most 4 times, never twice on the same
  evidence (per-frame cost: two map lookups).
* Expansion/collapse (`setUserExpanded`, before its pre-draw) is a topology event: one prioritized
  capture is asked for (`SHADE_INK_CAPTURE requested`/`ready latencyMs`), coalesced with one in
  flight or asked for within 150 ms, at most 8 per opening; it advances the periodic resample (no new
  client, no faster preview) and takes its own capture, never an earlier preview frame (a backdrop
  stability proof is not available, so no older sample is reused).
* A plan made after a card's first tone pass is sent by its next pre-draw (R4 sent it one frame later:
  first visible 31–37 ms, first command 42–54 ms).
* Not done, stated: the geometric gate of the native region (a stacked card may have no region) is
  unchanged; a value is transported at the first eligible frame.

### Instrumentation (one clock)

The OULG line prefix `t=` (elapsedRealtime) is the clock of the timing summary; in-line uptimes are
now `up=` (R4 repeated `t=` with uptime). `SHADE_INK_CORRECTION`: `row=` and `owner=` (target and
path are the owner's), `enc=L3->D4`, `handoff=`, `sent=`; `SHADE_INK_OWNER` (own, owner a→b, note,
drawn, target, decided); `SHADE_INK_ROUTE` (first eligible frame per glass); `SHADE_INK_NEWROW`
(`attempt`, `topology`, `ageMs`); `SHADE_INK_CAPTURE` (requested / coalesced / ready with latency).

Activation needs SF v0.58.0 (tm:5): install it from the app and restart SurfaceFlinger yourself.
Against v0.57.0 (tm:4) the module sends lifts only (no reduction).

No physical validation of R5 has been done; the unit and software-EGL tests do not show what the
device's GPU draws nor the perceived result.

## Thresholds and their units

* `SEVERE` 3:1 (WCAG large text / non-text floor), `TARGET` 4.5:1 (reported only), `COVERAGE` 0.90 of a region's area.
* R3 admission of the other ink: scene share ≥ 0.5 of 24 cells, catastrophic share ≥ 1/3 (native ≤ 1.5:1, other ≥ 3:1), smaller mean deficit, robust to ±4 L* and leave-one-out (≥ 5 cards). Hold (memory): scene ≥ 0.35, ≥ 1 catastrophic card, deficit condition. (The R2 departure rule is removed.)
* Memory equivalence: mean |ΔL*| ≤ 6, ≤ 25 % of cells moved ≥ 12 L*, population within max(1, ⌈20 %⌉), age ≤ 10 min.
* Backdrop change: CIE L*, cell changed at |ΔL*| ≥ 25 (L*50 → L*75 moves white from 4.5:1 to 2.0:1 and #1d1d1d from 3.8:1 to 8.6:1), ≥ 50 % of ≥ 8 comparable cells, |mean signed ΔL*| ≥ 12.5 (a scroll of a mixed page has no net direction).
* Revision confirmation: 3 distinct captures, ≥ 500 ms of capture time.
* Shadow toe (tm:3): F ∈ {0.125, 0.105, 0.085, 0.065, 0.045}, K = 3F, chroma scale ≤ 3, one slot per 40 ms, agreement within one slot.
* Correction: lift ≤ ×1.35 linear, eligible < 3:1, accepted only if it reaches 3:1, deadband |ln g| < 0.03, agreement between two captures |ln| ≤ 0.10, conservative of the two.

## Known limits (not hidden)

* The model reads the backdrop at cell resolution (~120 px) from the shared capture; it is not a per-glyph luminance and does not prove what SurfaceFlinger drew (no native probe in the default build).
* A mixed extreme (black and white cards at once) has no single polarity that reads everywhere; the native one is kept and the residual is logged, never a per-card polarity.
* With tm:2 corrections are reachable only for dark ink on cards between ~2.2:1 and 3:1; with tm:3 the toe reaches cards down to ~1.2:1 at the cost of a grey black point (above); a card no floor makes readable keeps its deficit (`unreachable:toe`).
* The resting walk reads `mNotificationScrimPadding`, `mGapHeight` and `beginsSection` by their AOSP names; on a build where they differ the walk falls back to 0 / the media boundary and the log says so. Its accuracy is proven only per key by `SHADE_STACK_PROJECTION` on the device.
* With a scrolled stack at the opening the resting walk ignores the scroll; the evidence switches to the rows' real places once the stack is still.
* The memory lives in SystemUI's process (lost on its restart) and compares the scene at cell resolution only: two different scenes with the same coarse luminance count as equivalent, which is the intended behaviour (the ink depends on that luminance) but is not identity of content.
* Whether the R2 penumbra frame (162702) came from generation 81's darkening cannot be attributed to a frame; darkening is simply no longer produced.

## Physical validation

`tools/collect-shade-contrast-final.sh` (Termux, root). R5: three stages, GOV_DARK_INK (collapsed,
then expanding the group, once collapsing it again), GOV_LIGHT_INK (still, then expanding and
scrolling) and CONTROL (HOME, then SoundCloud), preflight `tm:5` / v0.58.0, per glass timing on the
prefix clock with owner, encoded value and handoff. Earlier (R3): stages HOME, SOUND (expand a group on the
last opening), GOV_MIXED (scroll once), GOV_LIGHT, TIKTOK_PAUSED (one paused frame, six openings),
TIKTOK_FRAMES (a different paused frame before each of four openings) and an optional EXTREME stage.
Inside a stage all openings are done in the app without returning to Termux; they are numbered by
their order in the log. A screenshot is armed from Termux and taken 8 s later. R2 method: markers in
the log buffer, one `logcat -d` per stage, both markers and the dump's exit code checked, OULG tags
only, Java trace restored on exit, no `logcat -c`, no restart, no optical property touched. Preflight
reports `tm:3` and the SF build. `summary.txt` per generation: first-decision ink and the number of
changes between openings, `fresh`, admission, hold, toe availability, scene (L* distribution),
per-third tones (luma, chroma, hue), projection error with section source and placement, memory,
correction reasons and curves (`gain:x` / `toe:F/K`).

No physical validation of R3 has been done; the collection is pending.
