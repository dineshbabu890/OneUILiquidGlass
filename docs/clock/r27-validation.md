# R27 clock geometry and optics

Candidate for PR #225. R23 is the approved physical baseline. R26 (`965ed2338d`) is the direct software comparison. R27 requires a device retest.

## Wake

The R26 static trace has a native height spring ending before the screen-on marker (6137.292 versus approximately 6137.386). The clock's owner was measured around 583 px before the spring and 966 px afterward. The visual composition update followed first refraction by 635 ms in that wake. Other wakes logged a composition cache hit about 470–500 ms after refraction. These are events on the same clock, with no paired presentation video.

R26's native height hook required the current Depth frame and a recent screen-on broadcast. Its observer also shared the visual anchor's hidden-padlock gate. R27 uses the native scene id, layout config, display projection and effective font to identify persisted heights. It observes the native FontData of the awake owner independently of the visual anchor. It can replay a known height at the existing setter or spring after screen-off and before the corresponding screen-on broadcast. Uncorroborated heights go through Samsung's existing pipeline. The hook sees the effective font after AdaptiveClock processes the native input. No texture or matte is read by the height hook.

The visual alignment is installed from clock inflation/attachment, with first glyph draw as a fallback for owners already in memory. The clock's own date layout and available digit outlines determine the top in display coordinates at pre-draw. The lift is limited by the released band and status-bar clearance. Its parent-space offset is derived using the current transform and removes its own previous contribution. There is no sampled rest position or 80 ms throttle. An awake transition can be aligned while the display is ON. AOD, detached clocks, expanded media and unsupported transforms use native placement. This leaves Samsung's actual timing, render-thread animations and the first presented frame to the wake video.

## Landscape

R26 used a vector silhouette for slot erasure and binary path subtraction for Samsung's separate blur host. Anti-aliasing covered the edge of that vector. It could not retain the photo's fractional coverage around the ridge or represent multiple partial rows in a column.

R27 keeps the contour for Auto overlap and readability. The displayed matte estimates foreground alpha per pixel in a 9-row strip around the existing skyline. It projects the original display-space pixel onto a linear-RGB segment between local sky and ground samples. Confidence in the color separation and residual controls how much the estimate can depart from the geometric edge. The strip is transferred with the corresponding scene result (9 bytes per input column). The worker builds a cropped alpha texture with a 2 Mi-pixel cap. The slot erases the complete clock draw against that texture. The binary Samsung blur path ends on the sky side of the matte's support so its hard edge cannot show underneath partially erased clock pixels. The subject path is unchanged. Missing or oversized matte data uses the existing antialiased skyline route. No new contact shadow is synthesized. The wallpaper and existing glass refraction remain visible where the matte mixes the two.

## Lower terminal highlights

R24 removed much of the hard clipping in the host model. The recessed bevel still flips the sign of relief, allowing strong positive relief on edges facing away from the incident light. The gamma frost can then raise a bright lip well below the linear clipping point. The R26 capture audit lacked a paired original for the rotating frame, so it does not establish a scrim or dimming fault.

An approximate CPU render used digits from the bundled OULG Adaptive Clock font, the logged R26 material, reference EDT normals, and synthetic tree/sky, sea, inverted and uniform backdrops. Removing relief changed mean lower-edge encoded luma by 0.087 over the tree gradient and 0.093 over the sea gradient. Removing key specular changed it by 0.021 and 0.014. Removing frost also changed the entire body, making it unsuitable for a local fix. These are independent ablations in a CPU model and depend on its contour and sampling approximations.

R27 applies a smooth contrast shoulder to the positive highlight on the recessed, away-facing part of the bevel, relative to its own transmitted body after the same tone curve. The correction is continuous in angle and depth. The existing global intensity, refraction, structural incident-light rim, dim, and body are retained. In the host model, p90 added luma over transmission-only on downward-facing edges changed as follows. The maximum change on the flat body was zero in that model.

| Backdrop | Encoded R26 → R27 | Linear R26 → R27 |
|---|---:|---:|
| Tree gradient | .517 → .446 | .542 → .490 |
| Sea gradient | .467 → .444 | .536 → .489 |
| Inverted gradient | .439 → .428 | .520 → .458 |
| Uniform dark | .626 → .466 | .531 → .309 |
| Uniform light | .080 → .080 | .150 → .150 |

## Acceptance on the S25 Ultra

1. Static photo with lighting, top and stretch 100%, date 70%, hidden padlock. Record two wakes, then repeat after more than 3 minutes of sleep. Compare the first visible frame with the resting size and position. Check the status bar, the native AOD and an unlock.
2. Rotating sea and obelisk in Auto. Return to each twice without reapplying it. Check the sea skyline, the lower terminals on both photos and the subject in front of the digits on the obelisk. Put a test notification and Now Bar on screen. Compare the first resting card to the subject's head and exercise expansion and dismissal.
3. Verify manual Subject/Landscape, return to Auto, try stretch 25 → 100 → 60 → 100%, change font and save one edit. Check the next wake, the visible padlock after restoring it and native authentication. Use only test content in the recording.

`bash collect_r27_termux.sh --video` starts live redacted log capture and optionally records the first 110 seconds of WAKE. The archive in Downloads contains the installed APK hash, time markers and the filtered hook buffer plus stage and live logs. Check that the MP4 shows the lock screen before attaching it. If the capture is blank, a recording from another camera can show first presentation. Large captures keep the full ZIP locally and produce a smaller upload ZIP. To isolate remaining glare, keep the scene fixed and compare 100% lighting with 0% lighting and 0% refraction, then restore the profile.

Notification position and editor save in R26 remain unverified on hardware. Its rotating scenes show the expected Auto layers, but `plan=noCapacity` came from an empty stack and the editor stage contained no events. R27 keeps the R26 notification planner, ObjectCapture ownership and editor rules. Require a real card and a saved edit in the next collection.
