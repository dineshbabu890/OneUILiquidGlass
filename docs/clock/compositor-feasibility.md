# Clock through the compositor optics — feasibility audit (round 9)

Question: can the existing compositor optics (BackgroundBlurBridge / SemBlurBridge, LiveGlassDrawable, LiquidGlassShader, sfhook) render the clock's glyph glass, with arbitrary masks (outer contours and counters), without acquiring the wallpaper? Does the move to LayeredWallpaperService change how the Now Bar and the media player are composed?

## What the compositor pipeline can express today

- **Geometry is a rounded rectangle.**
  - `sfhook/refract.h` rewrites two Skia program families only: `FillRRectOp` (instance attributes: radii selector, normalized radii, half axes) and `CircularRRectEffect` clips (`uradiusPlusHalf`, `uinnerRect`).
  - The rim, lens, layered blur and lighting in SurfaceFlinger are functions of the analytic rounded-rect distance computed from those parameters.
- **Identification is a corner-radius tag.** A card is recognised by the fractional part of its corner radius (`SemBlurBridge.cornerTag` / `sfTag`), which also carries the profile and strength.
- **A path clip carries no tag.**
  - `docs/architecture.md`: "on the Samsung path the single-radius shape (a clip path carries no tag)".
  - `SemBlurBridge.tagForeign` returns `clipPath` and leaves such blurs alone.
  - No rewrite targets the program Skia uses for an arbitrary path clip.
- **No texture or per-pixel geometry reaches SurfaceFlinger from the module.** The hook changes shader text and reads geometry from the draw's own uniforms and attributes. There is no channel for a distance field.

## The clock in that model

- Samsung already gives the digits a compositor blur clipped to the glyph outlines: `ClockBlurManager` → `CombinedBlurStrategy` → `SemBlurInfo.Builder.setBackgroundClipPath(union of getPathForBlur())`. It includes the counters.
- SurfaceFlinger therefore already has the real backdrop under the exact glyph shape, live, at full resolution, following every animation, with no wallpaper acquisition. This is the part the clock's texture pipeline keeps struggling with.
- What it cannot do with the current hook:
  1. **Recognise the region.** A path clip has no corner radius, so it has no tag.
  2. **Know where the contour is.** A path clip reaches the fragment shader as coverage (tessellation, stencil or atlas: which one is unconfirmed on DZIF), not as a distance. Bevel width, refraction displacement, normals and rim position all need the distance to the outline and the inward normal. Coverage only defines the antialiased edge pixel.
  3. **Receive the clock's own field.** There is no way to hand SurfaceFlinger the glyph distance texture GlyphGlass computes.

## Options

| Option | Backdrop | Refraction | Rim / lighting | Clock parameters | Effort / risk |
|---|---|---|---|---|---|
| A. Current GlyphGlass textures (kept) | wallpaper acquired (ImageEngine, manager, live provider) | yes, field-based | yes | all 18 | done; depends on acquisition |
| B. Samsung path blur as body + GlyphGlass lighting without refraction | compositor, exact, live | no | yes (SystemUI pass over the native blur) | blur radius via Samsung blur; lighting params; no refraction params | small: the body is the existing native-blur mode, the shader would run with gain 0 over transparent; a fallback for providers with no acquisition route |
| C. Full compositor optics for glyphs | compositor | needs a distance source in SF | needs the same | would need a new channel | large: tag channel for path blurs (e.g. a blur-radius or colour-curve code), identification of the path-clip program from the shader dump, and a distance estimate. With coverage only, the realistic outcome is a 1–2 px edge band, not a bevel |
| D. Display capture below the keyguard window (CaptureHub) | composited layers below the notification-shade window: on the lock screen only the wallpaper; secure frames back off | yes (feeds GlyphGlass) | yes | all | medium: the infrastructure exists (used by lockscreen rows); provider-agnostic; latency of a capture, acceptable on a static lock screen |

Verdict:
- The existing compositor optics cannot render the glyph glass, because they have no arbitrary-mask geometry and no distance.
- Making SurfaceFlinger do it (C) needs evidence first: the program SurfaceFlinger uses for `setBackgroundClipPath` blurs, from `/data/misc/surfaceflinger/oulg_shaders.txt` with Samsung's clock blur on. Even then refraction would be limited by the missing distance.
- B and D are practical complements to A:
  - B keeps a correct glass body when no route can read the wallpaper.
  - D removes the dependence on each wallpaper provider's contract.
- Neither is implemented in this round, so the type-7 fix is not delayed.

## LayeredWallpaperService and the Now Bar / media player

- **Now Bar cards, live updates, toasts and the lock media capsule** (`LiveGlass`, `LiveGlassDrawable`, `LockMediaGlass`) use the compositor blur through `SemBlurBridge` / `BackgroundBlurBridge`, plus SystemUI edge optics. SurfaceFlinger samples whatever layers lie below, so a type-7 lock wallpaper changes nothing in their composition path, profile or settings.
- **Now Bar icon tone** (`NowBarIconLease` → `ShadeTone.measure`) measures luminance through `CaptureHub` (display capture). That is also provider-independent.
- **One effective change, outside the Now Bar and the player:**
  - Lockscreen notification rows in APK-only mode choose `WallpaperBackdrop` while it is available (`HeadsUpHooks.sampledSource`).
  - `WallpaperBackdrop` reports a live lock wallpaper as unavailable, so with LayeredWallpaperService those rows use `capture-keyguard` (CaptureHub) instead.
  - In compositor mode (`sfrefract` or live), the rows keep the Samsung blur and are not affected.
  - This is the documented fallback, not a regression; there is no evidence of a visual regression, so nothing was changed.
