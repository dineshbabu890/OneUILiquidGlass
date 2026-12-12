# PR #235 R4, work 2: spatially adaptive shade blur (feasibility)

Status: a report, a host simulation (`tools/blur_feasibility_sim.py`) and a proposed opt-in prototype.
No runtime change in this commit. Baseline: HEAD after R4.1, optics 29, `panelblurcap` 34.

## 1. What each layer can reach

| Layer | Owner | Inputs available | Spatial control |
|---|---|---|---|
| Shade panel blur (the area outside the cards: header, gaps, the clock of an app behind the shade) | SystemUI → `View.semSetBlurInfo(SemBlurInfo)` on the shade window; the module rewrites `mBlurRadius`, `mBackgroundBlurColor`, `mBGColorAdjustment` (`PanelBlurPolicy`, `HeadsUpHooks.panelBlur`) | one radius, one colour, one colour curve per window | none: a scalar radius for the whole layer |
| A card's region (refracting, profile 2) | `BackgroundBlurDrawable` (`BackgroundBlurBridge`): radius, colour, corners (tag), curve; the firmware class also has `setBlurGradient` (`BLUR_DRAWABLE_API`, parameters unknown, never exercised) | in the compositor program: the region's already blurred image at its radius (`uTextureSampler_0_S1`), one texture without mips; RenderEngine's sharp input reaches a program only below 10 px (the crossfade) | whatever the rewritten program computes per pixel, inside the card's rounded rectangle only |
| Kawase intermediate passes | RenderEngine | not bound to the region program | none from the module |

The following follow from the table:
- **Panel (outside the cards).** No adaptive filter can be expressed through the ABI the module uses.
  - SemBlurInfo carries a scalar radius.
  - The panel's blur draw is untagged: a full-layer rectangle with radius 0. The sfhook rewrite can
    only recognise a program by the corner-radius tag bands, so it cannot single out the panel.
  - The panel is the same window and the same blur layer that Quick Settings draws over. Rewriting its
    program would change the QS backdrop. That is out of scope for #235 and a shared change to
    coordinate with #234.
- **Cards.** A per-card operator is expressible, within limits.
  - It is profile 2's `oulg_shade`, which today makes one bilinear read on the native path.
  - It only sees the blurred image, so it can lower what that image still shows. It cannot recover
    or measure fine detail the blur already removed, and it does not need to.
  - It covers the card's rectangle only. A clock visible in the gaps between cards, or above them, is
    the panel's.
- **Multi-scale data.** Not reachable. The program gets one radius's output, not the pyramid. A local
  structure mask has to be estimated from that output with extra taps.

## 2. Simulation

Run `python3 tools/blur_feasibility_sim.py` (numpy only, about 70 s).

The scene: a dark gradient wallpaper, four saturated 220 px patches, a large white 7-segment clock
(220 px digits, 22 px strokes), small dark text on a white strip, and a 1 px grid. RenderEngine's Kawase
blur is approximated by a Gaussian with AOSP's sigma (0.577 r + 0.5).

Metrics:
- `digit`: lit-segment versus gap contrast, divided by the original. It is the clock-recognisability
  proxy.
- `*_detail`: stroke-scale modulation above 6 px, divided by the original amplitude.
- `chroma`: RMS of the chroma map against the approved r = 34 chroma map. 0 means the same colour
  distribution.

These are proxies on a synthetic scene, not readability.

| Filter | digit | text detail | grid detail | chroma vs r34 | reads / covered px |
|---|---|---|---|---|---|
| global r = 24 | 0.576 | 0.0069 | 0.0063 | 0.0097 | (native) |
| global r = 34 (baseline) | 0.376 | 0.0034 | 0.0014 | 0 | (native) |
| global r = 52 (firmware's own) | 0.141 | 0.0016 | 0.0007 | 0.0135 | (native) |
| global r = 80 | 0.007 | 0.0009 | 0.0004 | 0.0283 | (native) |
| r = 34 + adaptive, 8 taps | 0.132 | 0.0083 | 0.0031 | 0.0001 | 1 + 8 |
| r = 34 + adaptive, 16 taps | 0.133 | 0.0077 | 0.0023 | 0.0001 | 1 + 16 |
| r = 24 + adaptive, 8 taps | 0.173 | 0.0142 | 0.0068 | 0.0097 | 1 + 8 |

The adaptive weight averages 0.60 over the clock, 0.00 inside the saturated patches and 0.29 over the
frame.

The operator (in the module's terms, for profile 2 only):
- Take the luma mean and RMS deviation over an 8-tap Vogel disc of 48 px on the blurred image.
- Where the relative deviation `dev / (mean + 0.06)` is high (smoothstep from 0.08 to 0.25), move the
  luma toward the local mean by up to 0.85.
- Keep the blurred image's chroma as it is.

Findings:
- **Large structure.** At the baseline radius the clock keeps 38 % of its segment contrast. The
  operator brings it to 13 %, about what the firmware's uncapped r = 52 gives (14 %). It does this with
  the colour distribution of the r = 34 baseline (chroma 0.0001 against 0.0135 at r = 52 and 0.0283 at
  r = 80), so the patches stay where they are. A global radius cannot do both: every step that lowers
  the digit contrast spreads chroma.
- **Small detail.** Already near zero at r = 24–34, under 0.7 % of the original stroke modulation.
  The sparse disc adds a modulation of its own (0.0034 → 0.0083 at r = 34). That is small in
  absolute terms but larger than the baseline's, and 16 taps barely improve it (0.0077). A shipped
  operator would need rotated or jittered taps per pixel, or fewer, wider taps; both are untested
  here.
- **Lower base radius.** r = 24 + operator is worse than r = 34 + operator on both scales. The operator
  is not a substitute for the baseline blur.
- **Uniform patches.** Inside them the weight is 0: no extra blur where there is no structure, as the
  handoff asks. Luminance steps at patch borders and around the white strip are flattened somewhat
  (frame mean weight 0.29). That changes local luma contrast, not colour placement.
- **Cost.** 9 reads per covered pixel of a refracting card instead of 1, in a program that today has
  1 on the native path. This is still below the disc path's 36. No device measurement.

## 3. Conclusion

- **Panel (outside the cards).** With the current ABI only a scalar radius is possible. This is a
  limitation, not a missing control, and no fake control is added.
  - The large clock or the slanted lines that stay recognisable in the panel at r = 34 (FIELD frames)
    can only be suppressed further there by a larger radius. That spreads colour, as the table shows.
  - Alternatively, a compositor change to the panel's own blur program would first need a way to
    identify that draw. It shares the layer with QS: coordinate with #234 before any design.
- **Cards.** An adaptive operator is feasible and bounded on profile 2. It is a change to the shared
  generator (`sfhook/refract.h`), so per the handoff it is proposed here, not implemented:
  - a new `debug.oulg.sf.srstruct` (0 by default) in `oulg_fix_clear`; at 0 no code is emitted and the
    optics-29 GLSL stays byte-identical;
  - an optics bump only when it is non-zero;
  - profile 2 on the native path only;
  - taps and reach fixed at compile time, with clear_check's library-capacity headroom re-measured;
  - no change to the field, the rim or the strength channel;
  - the module's switch on the shade's refraction group.
  - It acts only on card areas. Over a backdrop where the clock sits behind cards it lowers its
    recognisability there; between cards nothing changes. Combined with work 1, a fading card's
    region also carries the operator at the same alpha.
- **Not claimed.** No privacy or security property; no readability result. The simulation's proxies
  must be checked on matched device frames: same grid and notification arrangement, small text in a
  real app, the large clock, colour patches, and a moving backdrop.
- **Order for a physical decision.**
  1. Matched frames at `panelblurcap` 34 with the region automatic, then explicit 24, using the R4
     collector's blur stages, with the same content underneath.
  2. Confirm what remains recognisable is in the panel or in the cards.
  3. Only then decide on the `srstruct` prototype, after agreement with #234.

## 4. What the FIELD frames already show (frames.jpg, by eye)
- Colour patches remain localised under the cards and the panel.
- The 1 px grid is gone.
- The slanted 6 px light lines remain visible as soft bands, both in the panel between the cards and
  inside the cards. This is the large-structure case above, and most of its area is the panel's.
- The brown card of NO_REFRACTION (14:56) is a different scene. With refraction off the card has no
  region of its own (`semradius` 0), so it shows the panel blur at r = 34 plus the Java fill, veil and
  BodyLift. Separating the backdrop's own colour spread from that fill needs matched frames, as the
  handoff says. It is not inferred here.
