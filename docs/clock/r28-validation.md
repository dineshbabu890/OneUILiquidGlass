# R28 — lock icon background and landscape edge

R27 physical evidence records the visible 90 × 90 SystemUIImageView with 9 px padding, imageAlpha=0 and a stateful RippleDrawable with alpha 255. The residual disk occupies that location. R28 suppresses drawing of that exact background instance while hidden, observes native background replacement, and invalidates the drawable and view when suppression changes. Samsung retains the drawable, its state, the touch target, padding and all authentication paths.

On the sea scene R27 repeatedly logged `edge=photoCoverage` from capture:belowSystemUi. On the obelisk it used the existing ObjectCapture nativeClip. The former log was recorded when opening the slot layer, before the erasure ran. Both keep the wallpaper as the background. The landscape differs in its photo-derived ridge coverage and the independent native blur cut. The old 9-row strip hard-pinned coverage outside ±4 source pixels, even with a visibly defocused ridge. It also used single source pixels as its foreground and sky references, exposing the coverage estimate to texture in the rock. R28 uses a 25-row strip and ridge-aligned neighbourhood references. It keeps sharp edges sharp when the source pixels support them and leaves low-confidence areas to the geometric estimate. It forces linear texture sampling and logs the completed coverage erasure, actual hardware-canvas flag, crop, scale, fractional-texel count, inverse transform and fallback route. A recorded hardware draw remains distinct from GPU presentation. Color transport, the glare correction, wake and subject logic stay on the approved R27 paths.

## Physical acceptance

1. Use Extend Unlock with a static photo. Toggle hidden → visible → hidden. Check the disk after a wake and wallpaper change, the recovered native icon and normal authentication. Confirm the clock stays at its approved position.
2. Rotate sea and obelisk twice in Auto at 100% illumination. Compare the mountain ridge to R27 and the subject to the approved baseline. Check CLOCK_DEPTH_COMPOSE for photoCoverage on the sea and nativeClip on the obelisk. Put a test notification and Now Bar on screen and check the resting card against the head.
3. Change the clock in the editor, save and wake again. Check the new layout persists and Auto still selects the intended layer.

Run `bash ~/storage/downloads/collect_r28_termux.sh --video`. The R27 editor stage was empty, so a saved edit and a real resting notification are still needed for physical acceptance.
