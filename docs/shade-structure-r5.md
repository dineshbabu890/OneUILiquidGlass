# PR 235 R5: shade structure suppression (implementation)

> 28/12/2026 (optics 33): the operator runs on the panel only; the cards read the panel already treated.

Status: implemented, tested off-device. **Not physically validated.** Baseline: optics 29 at 3dd7c3ed.
Starting points: `docs/shade-blur-feasibility-r4.md` and `tools/blur_feasibility_sim.py`.

## What it does

`sfhook/struct.h` adds one operator to the shade's Clear Glass material. It runs on the blurred texture
that the panel and the refracting cards already read, after the read and before the rim and the dim gain:

1. Luma mean `m` and RMS deviation `d` over N Vogel taps (compile-time offsets: `reach x unit table`;
   no libm in the hook).
2. Weight `w = k * smoothstep(lo, lo + 0.17, d / (m + 0.06))`.
3. `rgb += (m - luma) * w * alpha`, clamped to `[0, alpha]`. Only luma moves. Chroma, and with it the
   spatial colour distribution of the backdrop, stays as it is.

Where the backdrop is uniform, `d` is about 0, so `w` is 0 and there is no extra blur. On structure (clock digits, text
blocks, icon grids), the luma goes to the local mean. The base radius (34 px, BLUR_34) is unchanged, and
so is the refraction: the operator works on the colour the existing field already sampled.

## Panel and cards

- **Cards:** `oulg_shade` calls `oulg_struct` right after its read.
- **Panel:** the panel's own blur is not a tagged card. The module sets the background corner of the
  panel's `SemBlurInfo` to 44.25 px (`PanelStructTag`). That fraction is exact in fp16, and the clip
  uniform is 44.75. The fragment shader recognises it from `voulg_tag.y` / the clip radius
  (`oulg_sp`), and the untagged sample branch then calls the same operator.
- **Continuity:** both read the same texture with the same parameters. The render check gives the
  zero-field card equal to the panel (max 0/255).
- **When the panel tag applies:** only in the unlocked shade, with the cards refracting and Quick
  Settings known to be collapsed (from `AmbientState.mQsExpansionFraction`, or else the QS edge's
  `expansion()`). It fails closed when neither is known. While the tag is on, a 120 ms poll takes it
  off when QS starts to open. QS, the heads-up and the lockscreen are not touched.

## Controls (Glass > advanced; compiled: change, then restart userspace)

| Key | Default | Domain | Role |
|---|---|---|---|
| `sf.srstruct` | 0 (off) | 0–1 | strength k; 0.85 = simulated reference |
| `sf.srstructreach` | 48 | 16–96 px | disc radius on the blurred image |
| `sf.srstructlo` | 0.08 | 0.02–0.3 | relative deviation where suppression begins |
| `sf.srstructtaps` | 8 | 4/6/8/12 | extra texture reads per pixel |
| `sf.srstructdiag` | 0 | 0/1 | red = weight, blue = panel recognised |
| `shadestructpanel` | 1 | toggle, live | also apply it to the panel (0 = cards only) |

The operator is emitted only with `sf.srstruct > 0`, `sf.shaderefract` 1 and the native filter
(`sf.srfilter` 0). `sf.clear` then gains `,st:1`. With `sf.srstruct` 0, the GLSL is byte-identical to optics
29 (`inactive_identity_check.sh`, `clear_check`).

## Cost

- **Texture reads:** `1 + N` per covered pixel instead of 1. The default is N = 8, and 4 is the minimum.
- **Arithmetic:** a few ALU per tap, with no transcendental functions.
- **Where:** the operator is applied only on panel and card pixels. QS, the heads-up and the lockscreen
  do not pay for it.
- **Shader size:** the largest variant (12 taps + diagnostic) uses 22607 of 32768 bytes in the
  rewrite buffer.

Simulation (synthetic scene, proxies, not readability; `tools/blur_feasibility_sim.py`):

| Filter | digit | text detail | chroma vs r34 | reads |
|---|---|---|---|---|
| r = 34 baseline | 0.376 | 0.0034 | 0 | 1 |
| r = 52 (firmware) | 0.141 | 0.0016 | 0.0135 | 1 |
| r = 34 + 4 taps | 0.130 | 0.0090 | 0.0002 | 5 |
| r = 34 + 6 taps | 0.127 | 0.0098 | 0.0003 | 7 |
| r = 34 + 8 taps | 0.132 | 0.0083 | 0.0001 | 9 |
| r = 34 + 12 taps | 0.140 | 0.0079 | 0.0000 | 13 |
| r = 34 + 8 taps, reach 64 | 0.029 | 0.0093 | 0.0006 | 9 |

Readings:
- **Tap count:** the clock's suppression barely depends on it. 4 taps give the same digit contrast as 8
  for about half the reads, so 4 is the first reduction to try if the GPU cost shows on the device.
- **Reach:** reach is what suppresses large structure. At 64, the clock's digit contrast falls to 3 %
  with almost no chromatic spread (0.0006).
- **Residual detail:** the fixed sparse disc leaves a stroke-scale residual of under 1 % of the original
  (0.008 against 0.003 at baseline). Per-pixel disc rotation would remove the regular pattern
  but add grain, so it was not done.

## Tests (off-device)

- `sfhook/tools/check.sh` passes in full. It includes:
  - `struct_render_check.py` (Mesa EGL, both families): the panel matches the model within 1/255, the
    operator removes up to 84/255 on structure and nothing inside a uniform patch, chroma is kept,
    other radii and srstruct 0 leave the output identical, and the zero-field card equals the panel;
  - glslang compile/link of the variants (both builds, both dumps);
  - the clear_check domains and identity;
  - inactive identity: 78 pairs.
- App:
  - `PanelStructTagTest`, `ShadeStructControlsTest`, `SfBuildIdentityContractTest`, `ControlMatrixTest`.

## Unknowns that only the device can settle

Use `sf.srstructdiag` 1 to check them; blue means the panel was recognised.
1. Whether the window-mode corner radius reaches the blur rrect in RenderEngine, i.e. whether the panel
   is recognised at all. If not, only the cards are treated, and the diagnostic shows no blue.
2. Whether the display's own corner rounding hides 44 px corners on the panel.
3. Whether the QS sources work in split QS. The tag fails closed when they do not.
4. The GPU cost at 120 Hz with 8 taps.

## R5b: the panel was never tagged on the device (handoff PR235_R5_Panel_Failure)

### Device evidence (active run, gens 9–12)
- `st:1` was compiled and the cards were admitted (profile 2, 20 px).
- 61 `PANEL_BLUR_POLICY`, zero `PANEL_STRUCT`, and no `PANEL_STRUCT_FIELD` in the window.
- `Probe.log` does not depend on trace. `PANEL_STRUCT` is logged on every state change once a tag
  exists, and the bar and expanded state changed four times. So the tag object was null: discovery
  had failed.
- The failure was cached before the collection by `panelStructResolved = true`, which was set ahead of
  the probe.
- The panel did not change visually; the clock outside the cards stayed recognisable.

### Probable cause (code; the device ABI is not yet seen)
- The R4 probe accepted exactly one float field holding the sentinel, or one uniform `float[]`.
- A single-radius setter that writes four corner fields was therefore rejected as ambiguous, which
  would give exactly this outcome.
- Other possibilities stay open: the builder may not keep the corner, or the call may throw.

### Fix (`PanelStructTag`, `HeadsUpHooks.resolvePanelStruct`)
- **Two probes** through the firmware's own builder (`BLUR_MODE_WINDOW`):
  - **Single-radius setter, sentinel 37.375.** It accepts one float field, one uniform `float[]`, or
    every float field it wrote (the setter's own fan-out, written back the same way).
  - **Four-corner setter, distinct sentinels.** Each corner maps to exactly one field, or all four map
    to one `float[]`.
  - If both setters exist, the two probes must name the same storage. Otherwise nothing is tagged.
- **Caching and retries.**
  - A success is kept for the process.
  - A failure is retried at most once per shade opening, three times in total, never per frame.
  - The storage found must belong to the class SystemUI hands the panel.
- **Logs.**
  - `PANEL_STRUCT_FIELD` on every attempt: step, corner setters, what each probe found, and the
    result. On failure it logs `step` plus the exception's cause.
  - `PANEL_STRUCT_ABI`: the float, `float[]`, int and boolean fields of both built infos and of the
    panel's own info.
  - `PANEL_STRUCT` on every change of compiled, resolved, gate (with an explicit reason: `notCompiled`,
    `panelSwitchOff`, `cardsNotRefracting`, `shadeNotOpen`, `qsUnknown` or `qsOpen`) and tagged.
    It includes a read-back of the corner values in the info being submitted.
- **Gate unchanged.** It still fails closed when the QS state is unknown.

### What each piece of evidence proves

| Stage | Evidence |
|---|---|
| Configured | `TUNING` |
| Compiled | `st:1`, `SHADE_STRUCT_OPTICS` |
| Resolved | `PANEL_STRUCT_FIELD` |
| Admitted | `PANEL_STRUCT gate=open tagged=true` |
| Submitted | the read-back `now=[44.25…]` |
| Received by SurfaceFlinger | `dumpsys SurfaceFlinger` with the shade open (collector): the shade's blur region and its corner radius |
| Recognised in the draw | not observable without the visual diagnostic. The hook only rewrites shader sources and sees no per-draw uniforms. A passing visual test plus the evidence above is the claim; `st:1` alone is not. |

### Shader-side checks added (Mesa, both families)
- Display-size panels (1440×3120, 1080×2340, and an odd height) match the model inside the rect.
- The R5 physical configuration (reach 64, 4 taps) passes the whole render check, including its own
  diagnostic.
- The operator's mathematics is unchanged.

## R5b collector (`tools/collect-shade-r5b.sh`)

### Before running
- Set the configuration in the app beforehand. The script only reads and records it:

  | Setting | Value |
  |---|---|
  | panel | 40 px |
  | cards | 20 px |
  | `sf.srstruct` | 0.85 |
  | `sf.srstructreach` | 64 |
  | `sf.srstructlo` | 0.08 |
  | `sf.srstructtaps` | 4 |
  | `shadestructpanel` | 1 |
  | `sf.srstructdiag` | 0 |
  | `paneldim` | 0.17 |
  | `paneldimramp` | 240 |
  | `shadehdr` | 1 |

- Install the compositor and restart userspace once, if it is needed.

### What the script does
- Preflight requires `sf.clear` to end in `,st:1` and no diagnostic. If it fails, it records the
  reason and exits.
- It keeps the whole OULG log buffer from before any filtering (startup lines).
- The only property it changes is `trace`, which it restores.

### Stages

| Stage | Steps | Evidence recorded |
|---|---|---|
| BLUR | One opening over the reference image | When `PANEL_STRUCT tagged=true` or the acquisition appears, `dumpsys SurfaceFlinger` is filtered to blur and corner lines with the shade open |
| CONTRAST | Without returning to Termux: grey, white (dim), the luminance video, then one HDR opening | Trace logs, screen recording |
| PERF | Only if the tag is in the log and you confirm the blur: 10 open/close cycles, no trace, no recording | SystemUI gfxinfo, plus SurfaceFlinger missed-frame counters before and after |
