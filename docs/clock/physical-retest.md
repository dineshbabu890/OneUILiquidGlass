# Round 23 — Landscape Depth on the lock screen

R22 device evidence: W6 published an ObjectCapture mask in both attempts and rejected sky before IPC. M6 did not record a new segmentation. A repeated scene could therefore reuse a subject-only reply, and explicit Landscape silently selected that subject. The missing R22 reason cannot be recovered from those logs.

The R22 segmenter also rejects the original sea photo on the host. At 720 × 1560 with an approximated centre crop, the estimated sky occupies 32.5% and passes the smoothness and extent gates, but the global colour separation is 0.296 (minimum 2.0). Water below the ridge shares much of the sky colour. The score stays below 2.0 in left/right crops and an uncropped resize. These are independent host reproductions, distinct from the phone's W6 source. The supplied grey-sky obelisk has a different failure risk: a narrow tall foreground interrupts the sky, and the old outermost columns can default to full-height sky.

R23 scores the local change across each candidate ridge and retains subpixel refinement. It admits the supplied source photos for these projections in a host run. The acceptance still depends on supported sky/ground evidence across the frame, so ambiguous scenes can be unavailable. The landscape layer is carried as a border independently of the native cut-out. A confident rejection is reused for that content and projection. Scene changes and wallpaper saves fence pending results. Notifications use the native subject with its semantic region. The landscape settings apply to the rendered lock screen. Dressroom uses the native preview subject.

## Physical retest on DZIF

1. **Same sea portrait, three modes.** Keep Depth enabled and use the crop where the mountains cross the lower part of the numbers and the person's head is below them. Switch Sujeito → Paisagem → Automático → Paisagem, waking once in each mode. The digits stay in front of the sky. Paisagem cuts the lower digits at the ridge. Automático should do the same when the person has no meaningful overlap with the painted glyphs. Sujeito uses the person. Check the edge for stair steps or missing bits of sky.
2. **Mountain ridge and indoor control.** Save a static mountain photo with a ridge across roughly the bottom quarter of the clock. Confirm Paisagem and Automático. Then save an indoor photo without sky and select Paisagem. The clock should stay whole. If the ridge crosses most of the height, try a higher clock position before judging segmentation. The legibility limit is 55% of the painted clock area.
3. **One rotation.** In a collection with mountains and a no-sky photo, wake through both. The occlusion follows each photo. Check that the glass, clock height, centred date and Adaptive notification position still look like R22.

Collector: `tools/clock-diag/collect_r23_termux.sh` via Termux and su. Pair `CLOCK_DEPTH_PRODUCER sky`, `CLOCK_DEPTH_MASK`, `CLOCK_DEPTH_MODE` and `CLOCK_DEPTH_CLIP applied=` by key. The clip line is emitted after the canvas accepts the path. A matching `landscapeUnavailable`, `noOverlap` or `legibility` distinguishes detection, placement and readability. In a cached photo, switching modes should add mode and clip events without a new producer event.

R22's residual stretch-save validation warnings remain tracked in the handoff. The supplied originals and R22 logs are private test inputs.

# Round 22 — expansion in one frame, effective contour values, glass after a wallpaper save, landscape modes

Tested base: a4d37f4f (R21 collection, 20,082 lines, P5 empty). Approved in R21 and not reopened: date centring, adaptive notifications, neck margin, editor resize, glass stability once acquired. Collector: `tools/clock-diag/collect_r22_termux.sh` (four stages).

**1. Expansion (cc5afd08).**
- R21 logged 43 rejections. ut0's rect already lay in the lifted area (100 %: [96,144][1344,1164]); `StretchSave.place` lifted it a second time (to [96,-34][1344,986]).
- Now:
  - the solved height is kept and its top is put at the area's top, where getTopMargin draws it: 100 % = [96,128][1344,1148], 1020 px; 50 % = 810 px;
  - computed, valid, persisted (hook on `aod.yc6.a`) and applied are separate stages;
  - only a valid result confirms the layout.
- Look for: `CLOCK_DEPTH_SOLVER placed … valid=true`, `CLOCK_STRETCH_SAVE persisted`, `CLOCK_STRETCH_SAVE applied`, and no `skip invalid stretch save`.

**2. Contour and luminance (68e991fa).**
- The stored 0.60/0.60/1.20 were the old defaults, written by an earlier "Restore".
- Restore now removes values. The app offers an explicit "Use current contour defaults" when exactly the old defaults are stored.
- The original for the luminance audit now comes from the Depth producer's native draw, paired by wallpaper ids and scene.
- Look for: `CLOCK_LUMA_AUDIT pair … ratio=` and `light{… stored=[…] formerDefaults=0}`.

**3. Glass after a wallpaper save (26652797).**
- Cause: a capture refused at publish (old photo still on screen) completed the epoch as ready with no texture, so nothing asked again until another edit.
- Now:
  - ready means published;
  - refused captures are retried with bounded backoff;
  - a wake rearms one round;
  - READY and REJECTED are not rate-limited.
- Look for: `CLOCK_BACKDROP_REJECTED stage=reacquire` followed by `CLOCK_BACKDROP_READY`.

**4. Landscape mask and modes (33c4941f, f5d620ae).**
- The border is refined at mask resolution with subpixel position, and the clip is a polyline.
- Depth modes: Automático, Sujeito and Paisagem. Both masks are kept, and a mode change never re-segments.
- Look for: `CLOCK_DEPTH_PRODUCER sky … refined=` and `CLOCK_DEPTH_MASK mode=`.

# Round 21 — expansion saved by Samsung's manager, centred date, luminance audit and contour, landscape Depth, wake descent

Tested base: 361da839 (R20 collection, five stages, 41,111 lines). Host tests are not physical validation. Collector: `tools/clock-diag/collect_r21_termux.sh`.

**1. Expansion saved (e8a9826f).**
- Confirmed (L4 at 100%): the solver returned FULL_STRETCHED, but the save was skipped 4 times with "skip invalid stretch save clockRect=Rect(96, 306 - 1344, 1323), movableArea=Rect(96, 306 - 1344, 1164)", so the bundle kept the 50% heights.
- The contract, from the decompile with names checked in the dex:
  - aod.gs0.b gives the movable area, which becomes J.e;
  - aod.ut0.a places rt0.k from Samsung's top, growing down, and saves rt0.h;
  - aod.ws3 saves only when rt0.k lies inside J.e.
- Fix:
  - gs0's area starts at the freed top. It is a new Rect, never lifted twice, lock screen only.
  - The solved rect is placed at that top, with rt0.h recomputed.
  - Samsung's validation stays.
- Tests: StretchSaveTest reproduces ws3's rule on the L4 case.

**2. Date centred (cbc601bd).** The scale pivot was the TextView's gravity edge. It is now the visual centre of the laid-out text. The vertical pivot, gap and restore are unchanged, and the editor keeps Samsung's date.

**3. Luminance and contour (a51b7cbe).**
- R20 had 3 CLOCK_BACKDROP_READY lines and no audit line: the once-per-wallpaper audit ran before logcat -c.
- Every early return now logs its reason, the last result is repeated in CLOCK_PRODUCER_STATUS luma{…}, and the line carries the shader gains.
- Contour:
  - rim 1.0 px with a softer falloff;
  - key highlight 0.45;
  - inner line 0.35, set apart from the rim.
- Bevel and refraction are unchanged. The new defaults apply where the owner has not saved explicit values.

**4. Landscape Depth (6361fb16).**
- When ObjectCapture finds no subject, a local sky segmentation runs: per-column sky/ground border with the Shen & Wang 2013 energy criterion. Own code, no model, a few ms.
- The ground becomes the subject, so the clock goes behind mountains and in front of the sky.
- Explicit confidence; otherwise Samsung's behaviour. The VexFwk probe is retired.

**5. Wake (fbacf71f).**
- O4: the cards are hidden at display ON, and the material resumes in the frame of their first visible draw. The 132–248 ms are Samsung's card reveal.
- The adaptive descent is eased (smoothstep) on Samsung's doze animation. There is no new animator, and the drags stay linear.

**6. Neck margin (84b250d5).** 0.25 face heights below the collar for a person detected with confidence. Capacity first.

# Round 20 — date stability, expansion into the freed top, editor resize, notification capacity, semantic region

Tested base: e1514405 (R19 collection, five stages, 31,190 lines). Approved, not reopened: saving with Depth, the lock-screen expansion slider, a single static photo's optics, wake. "Confirmed" = read in the dex/decompile or in the R19 log; "inferred" = not yet on the device. Host tests are not physical validation. Collector: `tools/clock-diag/collect_r20_termux.sh`.

**1. Date (d2732f32).**
- Confirmed (R3: 29→22→14→11→7→5→3 px): AbsClockView o0/p0 re-read the base size from the view (getBaseTextSize()/scale). The module's factor, written into textSize, became Samsung's base on the next wake.
- Fix:
  - Size is now scaleX/scaleY with the pivot at the edge facing the figures, and the gap is a translation. Samsung's textSize is never written.
  - Colour and font are treated in TextView.setTextColor/setTypeface as Samsung writes them (native kept apart), not per draw. With the module off, every native value is restored.
- Tests: ClockDateTest (factor never compounds over 8 wakes; font change; owner recreated; restore).

**1b. Editor instability with the date styled (707fa57c).**
- Confirmed (OULG_Editor_Resize_AB, R19 build): CLOCK_DATE ran in Dressroom (pid 14625) 2, 340 and 625 times per stage, up to 55/s, why=size. It was called from the numerals' onDraw and wrote textSize, which requests a layout, during the gesture.
- Fix:
  - The draw no longer reaches ClockDate; the style is applied at inflation, setters, layout passes and settings changes.
  - The transform never requests a layout.
  - In Dressroom, neither the date style nor the position/padlock hook is installed: the editor keeps Samsung's date, top and limits.
- Not isolated: the padlock option's own effect on the lock screen. In the editor it no longer exists.

**2. Expansion (9de15550).**
- Confirmed (L3): the top went 306→128 while the solver kept movable=[96,306][1344,1164], so the clock moved and did not grow. Samsung anchors the clock's bottom (306+841 = 372+775 = 1147).
- Fix:
  - The composition is [movable top − lift, Samsung's bottom]. The lift comes from the movable area's fixed top.
  - The solver's layout is moved by the lift, with the freed band added. 100 % is the free height there.
  - A clock grown by the lift is not lifted again.
- Tests: LockLayoutTest, StretchAreaTest.

**3. Editor (d33f3133).**
- Confirmed (dex of Dressroom 301038000): ql.h's typed method is h(Region, Size); d(Object, Object) is the synthetic bridge, which jadx printed as d.
- Fix:
  - Binding is by signature, stage by stage. The status lists what is missing.
  - The editor measures with the subject-free layout and Samsung's own max rects. The resize log showed native limits: left 96 and region bottom 1143..1157.
  - CLOCK_DEPTH_APPLIED reads the scene at the wake spring. A scene change in between gives SKIPPED; heights of another confirmed scene give OTHER_SCENE, not MISMATCH.

**4. Notification capacity and no subject (38bb5599).**
- MIN_ROOM (8 %) is gone. The room is never under one full card (the first row's intrinsic height), the shelf and two notification_divider_height gaps.
- When the area below the region is shorter, the stack starts just high enough (plan=capacity). When even Samsung's start cannot hold it, Samsung's position and capacity stay.
- plan=noSubject keeps Samsung's position (R19 P3: shift=785).

**5. Semantic region (c81f2386).**
- The width-profile head (A3: 8 px) is removed.
- Dressroom runs Samsung's SemFaceDetection and the deepsky object model (object_detection_model.tflite, score > 0.39) on the masked image, as IntelligentCrop does. Only boxes and labels are passed on.
- Per kind:
  - person: hair, chin, neck and collar from the face's scale;
  - animal: head plus neck;
  - object: its box;
  - landscape or a mask with no class: Samsung's position.
- Confidence threshold 0.5. Log: CLOCK_SEMANTIC and CLOCK_NOTIF_ANCHOR head kind=… confidence=….
- Open: there is no part segmentation on S938BXXUCDZIF, in SystemUI or in Dressroom; V-1.0.15 is an indoor/outdoor classifier. The open-shirt chest rule is tested, but on the device a closed collar is assumed.

**6. Luminance (7aca27da).**
- R19 had no lines because there was no engine Observation, and a static photo has no scene token.
- The audit is due once per scene, or once per wallpaper, and without an Observation it uses the no-hint centre crop. It logs originalRoute and Samsung's dim amount. The shader is unchanged.

**7. Landscape Depth (0bf383be).**
- The probe result goes into CLOCK_PRODUCER_STATUS landscapeDepth{…} (every 10 s) and survives logcat -c.
- The collector reads from dumpsys whether SystemUI holds BIND_BROKER_SERVICE.

**Open, not fixed:**
- Wake flash. R19 R3 shows park, then display OFF, then resume ~190 ms later from the draw path (no KG_WAKE_DISPLAY state=2 before it). resumeFromWake restores the material in a single frame. The R20 O4 stage gives the order of display ON, first card draw and resume before any change.
- Date/clock micro-descent: not investigated in this round.

# Round 19 — protected region, no late reposition, applied heights, layout controls, landscape probe, luminance audit

Tested base: 92e625eb (R18 collection: N2 and W2 with mode=1; Adaptativo afterwards, E2 included). Approved, not reopened:
- saving with Depth;
- the lock-screen expansion slider;
- a single static photo's optics;
- wake.

"Confirmed" = read in decompiled code or seen in the R18 log. "Inferred" = not yet seen on the device. Host tests are not physical validation.

**1a. Adaptativo protected region (b2914919).**
- Confirmed in R18:
  - obelisk photo: head=934..1494, which is the chin; the cards started on it;
  - sea photo: head=710..2309; the shoulders were taken as the head, and it was right only by overflow.
- Now the region follows the head's own scale:
  - head width: within one width of the top;
  - chin: the narrowest row between 0.8 and 1.8 widths, before the shoulders;
  - collar: chin + ½ head height, or the shoulders' onset, at most 0.7;
  - margin: 0.1 head height, at least 0.6 % of the screen.
- Log: `CLOCK_NOTIF_ANCHOR head top= chin= collar= clear=`.

**1b. No late reposition (f84a0a3f).**
- Confirmed in E2: cache hits were published 250–870 ms after the scene's first draw.
- At the scene change (main thread), the scene's cached mask becomes current synchronously, or none; never the previous scene's mask.
- Adaptativo holds one region per scene per wake. A photo seen for the first time keeps its first resting position until the next wake: no jump and no animation.
- Logs: `CLOCK_DEPTH_MASK reused … sync=sceneChange` or `cleared`, and `CLOCK_NOTIF_ANCHOR frozen`.
- Prefetching the next photos was not implemented; the cache keeps 4 recent scenes.

**1c. Editor and regression after saving (61960027, 7a55f996).**
- Editor: every `CLOCK_EDITOR_CONFIG`/`REMEASURE` line now carries `stretch=installed:n|unavailable:<step> measureRuns= measureHooked= loader=`.
  - The executor `ql.c.e(long,Object)` counts runs and records the measure stage; it is deoptimized.
  - This shows whether 50 % failed because of the install or because the stage hooks were not reached. The cause is still to be confirmed in E3.
- After saving: `DepthPolicy` now keeps the heights the solver confirmed per scene and compares them with what Samsung hands the clock at each wake (`ClockFontData.getFontHeights`).
  - A mismatch measures the scene again through Samsung's manager, with no SystemUI restart.
  - Log: `CLOCK_DEPTH_APPLIED result=`.
- Not done: detecting the editor's confirm event directly. Recovery is driven by the applied heights instead.

**2. Layout controls (efe3fc42, 856d9051).**
- Expansion: 100 % = each digit's real free run, beyond Samsung's maxRects. The solver gets taller max rects for that call only.
  - Inferred risk: the font axis or the clock container may clip above the default max. Check in L3.
- Padlock: `imageAlpha 0` on `SecLockIconView.mSecLockIcon`. The view stays, for the accessibility tap, Lottie and errors.
- Clock top: `getTopMargin` is moved 0–100 % toward the status bar with the padlock hidden, or toward just below it when visible.
- Date: size, wght, date–time gap, and its own translucency switch (85 %, up to 95 % for thin weights).
  - This is translucency, not refraction: glass refraction on the date is not implemented.
- `CLOCK_DATE applied why=… previousRepeats=` says what Samsung keeps resetting.
- Not done: the editor preview's clock position (Dressroom).

**3. Landscape Depth (b7e521b7).**
- Confirmed in the APKs:
  - The VexFwk client SDK is not in the service APK; the AIDL contract is documented in `VexFwkDepth`.
  - SystemUI, AOD and Dressroom do not declare `BIND_BROKER_SERVICE`.
- Only an availability probe ships: `CLOCK_LANDSCAPE_DEPTH probe service= permission= held= bind=`.
- The session, buffers and output depend on that answer and are not implemented.

**4. Luminance (a21347ed).**
- `CLOCK_LUMA_AUDIT` logs once per scene the shown wallpaper (capture below SystemUI) against the original photo: mean, p10/p50/p90, ratio, colour spaces.
- The scrim is `dim=` in the material line. Material and shader are unchanged.

**5. P1 scene-switch sync and notification micro-descent.** Not started this round.

**Collector:** `tools/clock-diag/collect_r19_termux.sh` (A3_ADAPTIVE, R3_ROTATING, E3_EDITOR, L3_LAYOUT, P3_LANDSCAPE).

# Round 18 — Adaptativo notifications, wake continuity, rotating wallpapers, editor binding, bounce

Validated base: f77cf06 (R17c collection, all four stages with valid logs). Still approved, not reopened:
- saving with Depth;
- the expansion slider on the lock screen;
- a single static photo.

"Confirmed" means read in the decompiled code or seen in the R17c log; "inferred" means not yet seen on the device. Host tests are not physical validation.

**Editor slider (P1). Cause confirmed in E1.**
- Log: `CLOCK_EDITOR_STRETCH unavailable NoSuchMethodException`, then `REMEASURE skipped reason=noStage`.
- What did not match: `ql.h` (DrawingSize stage, Dressroom 301038000) declares `Region d(Region, Size)`. `d(Object, Object)` exists only as the compiler's synthetic bridge, which `ClockContract.method` skips.
- So the install stopped at the first hook, and none of the editor stages was bound.
- Fix: bind the declared signature. A failure now logs `at=<class#method(signature)>` and `detail=`.
- The configuration was already arriving (`expansion=50%`, then `expansion=100%`). The ConfigProvider is unchanged.

**Bounce (P1). Path confirmed in code (AOD 896703000).**
- The R17c hook (`enableStretchAnimator`, `aod.c97`) only acted in Dressroom.
- The spring logged by `ClockAnimationStateManager.setSpringAnimationRunning` (23 lines in R1) is `aod.nr0.e(ClockFontData, List axes)`:
  - It builds the HEGT/weight animators (380 ms, then 270 ms), starts the `AnimatorSet`, and stores it in `nr0.i`.
  - Callers: `AbsClockView.startSpringAnimation` and the doze path `AbsClockView.K0`.
- Fix: with the clock glass on, the set is `end()`ed right after it starts. The final values are applied, and Samsung's update and end listeners run.
- Glass off: untouched. The `enableStretchAnimator` override was removed.
- R1 shows the effect on the optics (timing, an inference):
  - In 5 of 6 slow wakes, the first refraction came 80–160 ms after the spring ended (spring 280–370 ms; refraction at 222–336 ms).
  - Wakes without a running spring took 9–58 ms.

**Rotating wallpapers (P0).**
- **Numerals switch together (`ClockCoherence`).** While a numeral of the same clock is flat (its exact field pending), a numeral whose field is ready keeps the transmission-only material.
  - When the last field arrives, they all switch on the same frame.
  - The hold is bounded at 500 ms. Log: `material=transmissionHeld siblings=`.
  - Static photo: every field is cached, so nothing is held.
- **Another scene's pixels and black frames.**
  - R1 note (last cycle): the wallpaper went black and the clock showed the previous photo. The R1 log ends at 16:18:42, before that cycle, so the origin is not in the log.
  - Code path that allows it: a capture is stamped with the identity read at publication. Right after a scene-id change, the engine can still show the previous photo, or nothing.
  - Fix: a capture whose signature is within 0.03 of another recent scene's texture is refused (`foreignScene`), as is an all-dark one (`blank`). This applies at publication and at the wake verify. Logs: `CLOCK_BACKDROP_REJECTED reason=foreignScene|blank`, `CLOCK_BACKDROP_VERIFY why=wake:foreignScene`.
- **Depth.** In R1 every scene had `mask=ready` (masks reused per scene) and `layout=depth`. The intermittent Depth was not reproduced in this log, and nothing was changed for it.

**Notifications: Adaptativo (P0).**
- N1 and the screenshot (Inferior): stackY 1214, content 696, bottomPadding 936, shift 274. The stack lay over the face.
- 936 = 0.3 × 3120. Confirmed in code: with dynamic lock, `mKeyguardBottomPadding = max(plugin getBottomMarginY, height × mNotiCardBottomPaddingRatio)`. So it is the wallpaper's card ratio, not the space actually occupied below.
- Adaptativo (`NotificationPlacement`):
  - **Region to keep clear: the head, not the body box.** It is taken from the subject mask's width profile: from the top down to the neck (the narrowest row before the shoulders), capped at 1.5 head widths.
  - **Placement.** The stack starts 1.2 % of the height below the head, down to the plugin's floor (`FaceWidgetPositionAlgorithmWrapper.mPositionAlgorithm.getBottomMarginY()`, read after `requestScrollerTopPaddingUpdate`).
  - **Overflow.** When the cards do not fit, `notifSpace` passed to `computeMaxKeyguardNotifications` (`SharedNotificationContainerBinder$$ExternalSyntheticLambda0.invoke`) is capped to the room below the head. Samsung's own overflow shelf then takes the rest. At least 8 % of the height is always offered.
  - **No subject:** the lowest position down to the floor.
  - **Head above Samsung's start:** Samsung's position.
- Same fades as Inferior (AOD, shade, QS). Portrait only. Offered in the app as the third option.
- Logs:
  - `CLOCK_NOTIF_ANCHOR head subject= head=`;
  - `rest mode=2 plan=belowHead|overflow|clear|noSubject floor= plugin= head= shift= room=`;
  - `capacity notifSpace= room=`.
- To check on the device:
  - whether the plugin's margin keeps the Now Bar and the shortcuts clear;
  - whether the overflow shelf appears;
  - heads-up and PIN.

**Notification wake continuity (P1).**
- Cause confirmed in code (no device line: the R17c filter took `OULG_` only, and the notification probe logs under the tag `OULG`).
- In `HeadsUpHooks`, a card whose ancestors fade (alpha < 0.999) or scale loses its compositor refraction tag (`BackgroundBlurBridge.setScaled`) until it has been still for 300 ms.
- Samsung fades the lock-screen cards in at wake. So the blurred body appeared first, and the edge and refraction after the fade.
- Fix: on the lock screen, within 1.2 s of the display turning on, a fade no longer removes the tag (`Eligibility.untagMotion`).
- Unchanged:
  - scale still removes the tag;
  - the shade and the pull-up keep the earlier rule;
  - the #218 park/resume.

**Landscape Depth (P0). Contract identified, not implemented.**
- `VexFwkUsecase.DEPTHMAP_PROCESSOR = 21` (VexFwk 3.0.00.7). The Dressroom client only goes up to 20.
- Node `VexFwkDepthmapProcessorNode`:
  - parameters `VexFwkDepthMapParams(DepthModeType AUTO|LOW|MID|HIGH, DepthDataType BYTE|FLOAT, depth level, VexFwkOrientation)` under `DEPTHMAP_PARAMS`;
  - capabilities under `vexfwk.property.depthmapCapabilities`;
  - input up to 8160 px per side.
- Access (`VexFwkAccessControlManager.isAllowedUsecase`): a caller signed with a Samsung signature (Platform, App, …) is allowed. SystemUI is Platform-signed, so the native route is open to the module inside SystemUI.
- Missing: a client (session, buffers and metadata over the service binder) inside SystemUI. Nothing implemented, and no external model added.

### Next collection (`collect_r18_termux.sh`, 4 stages)
1. **N2:** Adaptativo with a face photo and 1, 3 and 6 notifications: touch, dismiss, shade, heads-up, PIN.
2. **W2:** the same photo with 3 notifications, 5 wakes. Notification and clock continuity, and bounce.
3. **R2:** a rotating wallpaper, 8 wakes. Depth, numeral by numeral, black or foreign texture.
4. **E2:** the editor preview at 50 %, then the slider at 100 % with the editor still open.

The filter now also takes the notification probe (` OULG *:`).

# Round 17c — notifications, native landscape segmentation, editor slider, rotating wallpapers, bounce

APK base: 0.1.132-pr222+g0d66f12bd9. Approved on the device, and kept without reopening:
- saving with Depth on;
- the expansion slider on the lock screen;
- optics and wake continuity on a single static photo.

"Confirmed" means read in the decompiled code; "inferred" means not yet seen on the device. Passing host tests is not physical validation.

**Notifications (Samsung / Inferior), `clock.NotificationAnchor`.**
- Contract (SystemUI S938BXXUCDZIF), confirmed in code:
  - The keyguard stack is laid out from `AmbientState.getStackY()`, which places the children, the shelf (`getStackY() + mStackHeight`) and the QS expansion.
  - `updateStackPosition` writes `mStackY` from the top padding (`getKeyguardNotificationStaticPadding()` → `getMinStackScrollerPadding()`).
  - `updateContentHeight` sets `mIntrinsicContentHeight` from `computeHeight(stack, maxDisplayed, shelf)`.
  - `requestScrollerTopPaddingUpdate` sets `mKeyguardBottomPadding` to the plugin's `getBottomMarginY()` plus Samsung's extras on keyguard, and to −1 elsewhere.
- Inferior: adds to `getStackY()` the free room down to that margin, `height − bottomPadding − (stackY + content)`, never negative.
  - The top padding, and so the available height and the number of notifications shown, stay Samsung's. Changing them would feed back into `computeMaxKeyguardNotifications`.
  - The shift fades with the doze amount, `mFractionToShade` and `mQsExpansionFraction`, so AOD, pulsing, the shade, QS and the bouncer return continuously to Samsung's position.
  - Portrait only. Heads-up (`mHeadsUpInset`), the wallpaper and the clock are untouched.
  - There is no translation per card: touch, swipe, groups and animations follow the algorithm's positions.
- Setting **Relógio > Posição das notificações** (`clock.notif.anchor`): Samsung or Inferior. The value 2 is reserved for Adaptativo, which is not implemented and not offered.
- Log: `CLOCK_NOTIF_ANCHOR rest mode= stackY= content= height= bottomPadding= shift=`.
- To check on the device:
  - whether `getBottomMarginY()` leaves room for the Now Bar and Live Activities;
  - heads-up on the lock screen with Inferior;
  - the transition to the PIN.

**Landscape segmentation, native services.**
- `cat2025.txt` (VexFwk 3.0.00.7) has 139 object categories (background, people, animals, vehicles, food, utensils). It has no sky, mountain, building, water or vegetation, except "potted plant".
  - `PORTRAIT_BOKEH_EFFECT` + `SEGMENTATION_MAP_OUTPUT` and `object_segmentation` separate objects from "background". They do not separate landscape planes.
- `depthmap_processor` (IMAGE → MASK, `libdepthmap.so`) is the useful layer for landscapes: a monocular depth map.
  - The VexFwk client inside Dressroom 3.0.10.38 lists 21 usecases (`VexFwkUsecase` 0–20), with no depth map among them.
  - Availability goes through `VexFwkProvider.fetchPropertiesNative(usecase.id)`, so the depth product's id has to come from the service.
  - The decompile of `VexFwkService_3.0.00.7.apk` (SHA-256 6a3ea5e3…211d9d) was stopped by the system for lack of memory and was not restarted. The id is still open.
- Dressroom weather effect (`i7/g`, `WeatherSurfaceView.setImageConfiguration`), confirmed in code: it does not segment the sky.
  - Foreground: the ObjectCapture cut-out (`d7.m.k`). Background: the whole photo. Plus the subject's bounds.
  - `is_outdoor` and `is_night` come from the intent / editor data.
- SamsungVisionModel 3.0.02.12 contains:
  - `wallpaper/wallpaper_time_translation.tflite`: inferred from the name to be image-to-image time-of-day translation, not segmentation.
  - `inoutpaint`: generation.
- Nothing implemented and no external model added. Next steps:
  - the service's usecase table, once memory allows;
  - the `isAvailable :` lines in collection S1.

**Editor slider (regression 1).**
- Cause, from code (device log pending, because the R17 collection was empty):
  - `ConfigClient.startReadOnly` is asynchronous. The first StretchMeasure can run with no configuration: Depth reads as off, so Samsung's adaptive stretch runs.
  - A slider change made with the editor open never triggered a new measure.
- Fix:
  - A measure that runs without configuration is marked `pending`.
  - A change of Depth or expansion, or a pending measure, re-runs the StretchMeasure stage with its own last input through Dressroom's scheduler (`ql.f.b(stage)` → `requestProcess` → `stage.e(now, stage.d)` on the pipeline's looper; confirmed in 301038000).
  - Unreadable rects are now logged (`uniform unavailable`).
- Logs: `CLOCK_EDITOR_STRETCH_LAYOUT mode=pending`, `CLOCK_EDITOR_STRETCH_REMEASURE requested config=`, `CLOCK_EDITOR_CONFIG ... expansion=`.

**Samsung's bounce.**
- `AbsClockView.enableStretchAnimator(false)` is called while the clock glass is on, using Samsung's own flag.
  - This stops `StretchAnimator` (`aod.c97`, a per-digit spring on `setStretchAreaData`) and drops its foreground.
  - Samsung's requested value is kept per view and restored when the glass is turned off.
  - Other animations are untouched. It does not depend on Depth or on the font.
- Inferred, to check: that this spring is the bounce, and that its transient heights rebuild geometry fields at wake.
- Log: `CLOCK_STRETCH_BOUNCE requested= applied=`.

**Rotating wallpapers (regressions 2 and 3): no change.**
- What the code shows:
  - With no scene id the token is `w<epoch>`, and `DepthPolicy.needsMeasure` only re-measures `s…` tokens.
  - The B1 layout does not depend on the mask, so Depth heights appear when Samsung measures on its own (inferred).
  - `transmissionFlatPending` is a geometry-cache miss for a new contour; the bounce is a candidate cause.
- No device log yet (the R17 collection was empty). Collection R1 records it.

### Next collection (`collect_r17c_termux.sh`, 4 stages)
1. **E1:** editor preview at 50 %, then the slider set to 100 % with the editor still open.
2. **R1:** rotating wallpaper, 6 wakes.
3. **N1:** Inferior with 0, 1, 3 and 6 notifications: touch, dismiss, shade, heads-up, PIN. Then Samsung again.
4. **S1:** the weather effect and one other background effect.

About the collector:
- It validates its regex before starting and uses `pipefail`.
- A stage with no module line marks the ZIP `INCOMPLETO`.
- It does not read the ConfigProvider.

# Round 17b — consolidation of #222 and #223 (Depth, save, WYSIWYG, uniform expansion)

Base: #222 with #221 merged (`a416acf`). From #223 (`b8a1f59`) only concepts were recovered, rewritten here; nothing was merged or cherry-picked. Contracts read in the decompiled Dressroom 301038000 / AOD 896703000 (owner's permission); "inferred" = not seen on the device yet. Host tests passing are not physical validation.

**P0 — Dressroom save with Depth on.**
- Contract (confirmed in code): `SribObjectCaptureImpl` keeps `CLASS_LOCK` and `IS_INIT_STATE` static (process-wide). `init()` returns at once when the flag is set ("already init state"). `release()` deinits whoever initialized. `capture()` reads the flag before taking the lock. Samsung's `GetObjectProcess` (`d7.l`/`d7.d`) keeps its own "initialized" flag and skips `init()` when it is set.
- Cause (code): the module's unconditional `release()` deinitialized an engine Samsung believed ready. Samsung's next capture then threw "init api must be called first", failing analysis and save. Device log pending.
- Fix:
  - `ObjectCaptureContract` refuses (`busy`) when:
    - a Dressroom activity is started;
    - a native init, capture or release is in flight;
    - the engine is already initialized;
    - the static state cannot be read.
  - Locking:
    - The check and `init()` run in one `CLASS_LOCK` section.
    - The capture runs under `CLASS_LOCK`, after re-checking the epoch and the flag. A native release therefore cannot fall between the SDK's flag read and `Execute`.
    - The release also runs under `CLASS_LOCK`, and only when nothing native happened since `init`. Otherwise the engine is left initialized for Samsung.
    - Lock holds are the SDK's own (`init`, `Execute`) plus its result conversion; mask building and IPC run outside.
  - `EngineOwnership` / `DressroomEngineGate` is the production policy:
    - It observes `Instrumentation` start/stop and the implementation's `init`/`capture` (both overloads)/`release`, on threads other than the module's.
    - It reports `busy` until both observers are installed.
  - SystemUI treats `busy` as a 5 s wait, not a failure. The current mask and policy stay: no fallback to adaptive stretch.
- The editor no longer runs ObjectCapture (see WYSIWYG).

**WYSIWYG — editor subject.**
- `objectRegion` (`d7.m.n`), confirmed in code:
  - It is a binary run-length Region of the cut-out's non-zero pixels, translated by the bound rect (`ObjectBitmapRegionDetector`).
  - So it is a silhouette at capture resolution, not a placement box, and has no coverage information.
- Source used instead: the cut-out itself.
  - The cut-out is `d7.m.h` (alpha) at `d7.m.f`, copied to a ≤720 px grid on Samsung's thread.
  - Each copy is bound to its `setObjectRegion` call by identity (the same `Region` object).
  - The capture image size comes from `d7.i`.
- Projection to the screen:
  - It uses `CropImageView.getDrawableBounds()` (effective crop, zoom and pan) plus the view's screen origin.
  - It is refused when the preview is rotated or when the drawable's aspect differs from the capture image (`CLOCK_EDITOR_SUBJECT unprojected reason=`).
- Inferred, to check on the device: that the preview drawable is the whole capture image, scaled uniformly.

**B1 / C1 — geometry only at the solver input; `regionValue` semantic.**
- Lock screen:
  - `aod.bt2.b` is no longer altered. Its region is semantic: `vr3` (`KeyguardStretchClockPositionSuggester`) hands the same object to `PositionSuggestionConfig.setRegion` and to `fa6`.
  - With Depth on, the module calls `bt2` a second time with a whole-display background.
  - It stashes that layout against the returned `Region` object: by identity and scene, one-shot, bounded, weak.
  - The matching `fa6` call swaps the layout in. `fa6` uses the region only for the solver and its log.
- Editor:
  - No crop stage is changed.
  - StretchMeasure's input becomes the last DrawingSize frame minus the ExclusiveRegion stage's exclusion, recorded per measure-stage instance.
  - The `pl.a` result is rebuilt with the original region, so `vo.t` stores Samsung's semantic `regionValue`.
  - Known gap: frame wallpapers whose frame paths clip the region are not modelled.

**Uniform expansion.**
- `StretchArea.uniformLayout` is one function, used by the lock screen (`fa6` input) and the editor (StretchMeasure input).
- Every digit gets the most restrictive free height of the set, capped by `maxRects`. The setting **Relógio > Expansão com Depth** (`clock.depth.expansion`, 0–100 %, default 100) scales it between the min rects and that height.
- The result is a band of equal rects, so the solver can only return equal heights:
  - `FULL_STRETCHED` at 100 % with room;
  - equal partial heights below that;
  - Samsung's defaults when no digit fits its min.
- A change of the setting makes Samsung's manager measure again. A missing mask never enables adaptive stretch: the layout is subject-free by construction.
- Range: 100 % = Samsung's `maxRects`. Going beyond `maxRects` (HEGT/B2) waits for `CLOCK_STRETCH_SOLVE model=FULL_STRETCHED maxHeights=` from the device.

**Mask identity.**
- The identity is: wallpaper ids, scene token, content revision, display size and rotation.
- The content revision is bumped by `ACTION_WALLPAPER_CHANGED` (recovered from #223), which also clears the measured-scene policy.
- Nothing optical is part of it: blur, light, refraction, wake, clock geometry, glass frame revision.
- The lock-screen mask is segmented from the wallpaper pixels (`ManagerBackdrop.drawNative` / capture), never from the shader texture.

**#223, item by item.**

| #223 | Here |
| --- | --- |
| `DepthSdkOwnership` + `DressroomDepthGate` (activity lifecycle, native init/capture/release observation, `MODULE` thread mark) | Replaced by `EngineOwnership` + `DressroomEngineGate`, plus the SDK's own static state. |
| `ObjectCaptureContract` with `synchronized(instance)` and leases | Replaced. The instance is new per `getInstance()`, so locking it excluded nothing; `CLASS_LOCK` sections are used instead. |
| `DepthProducer` "editorBusy" while not on the keyguard | Replaced by `busy` from the ownership policy. The producer answers whenever Samsung is not using the engine. |
| `EditorBackdrop` without depth (`mask()` null) | Replaced: Samsung's own subject, projected (Depth stays WYSIWYG in the editor). |
| `ClockHooks` `clearDepth` in the editor; `StretchExclusion` off in the editor | Discarded: the editor applies the same uniform layout as the lock screen. |
| `ACTION_WALLPAPER_CHANGED` → `wallpaperSaved` (policy cleared, depth invalidated) | Kept, as a content revision in the mask identity. |
| `DepthPolicy.wallpaperSaved` | Kept. |
| `DepthSource` generation / stale-result checks | Kept in substance: request identity, `publishable`, scene re-check after the reply. |
| `DepthSource` placement key (glass frame revision + surface offset) and `placedReply` (segmenting the glass frame bitmap) | Discarded: they tie the mask to the optical frame, and the frame can be the processed texture. |
| `lockscreenActive` gates on refresh / solver / tick | Discarded: they would leave Depth off in the editor and on transitions; ownership covers the save conflict. |
| Visible-owner policy tick (1 s) | Discarded: scene/config/mask events already drive the policy. |
| `DepthSdkOwnershipTest` and the 3 failing `ProducerRecoveryTest` | `ProducerRecoveryTest` now injects a simulated owner, and `FakeSdk` mirrors the static engine state. New: `EngineOwnershipTest`. |

**Wake after inactivity (owner's log `OULG_Wake_LongIdle.log`, APK c30b0e0).**
- Observed: first wake `CLOCK_SCENE token=w34 source=wakeEpoch`, `BACKDROP_STATE verdict=noFrame`, `REJECTED reason=rendering`, five slots on the native body, tier B 83 ms with `epochAdvanced=true`, `firstRefraction ms=996`. Second wake 2.7 s later: tier D 12 ms, `epochAdvanced=false`, same texture (gen 45), verify `diff=0.0 kept`.
- Cause, in code:
  - With no scene id, the token is `w<wakeEpoch>`, and it is part of every texture identity (`CaptureBackdrop`, `ManagerBackdrop`, `LiveBackdrop`).
  - `WallpaperScene` advanced that epoch on a static wallpaper once `STATIC_REFRESH_MS` (3 min) had passed since the last advance. A new identity disqualifies the published frame in `current()`, `recent` and `admission`, so the first wake waited for a fresh capture.
  - Inferred: the 180 s expiry. The log does not show when the epoch last advanced. The second wake, with a known type and no advance, is consistent with it.
- Fix:
  - The expiry is now a revalidation (`WakeAction.REVALIDATE`). The identity is unchanged, so the frame stays eligible and is drawn at once.
    - Capture route: the wake verify (800 ms, unchanged) compares signatures and replaces the frame only when the content differs.
    - Engine routes: a refresh counter in the key starts one background re-render, and the old frame is served until it publishes.
  - A verify that replaces the frame also bumps the mask's content revision.
  - Unknown or rotating types (`ADVANCE`) and a changed wallpaper (ids) still invalidate, and an old photo is never served for another identity.
  - Nothing runs while the screen is off: the revalidation is posted at screen-on, and the re-render starts from a draw.
- Logs: `CLOCK_BACKDROP_REVALIDATE why=staticExpiry how=verify|rerender|noFrame`, and `wake=ADVANCE|REVALIDATE|KEEP` next to `epochAdvanced=`.
- Physical: leave the phone locked for over 3 min, then wake.
  - Expected: no `verdict=noFrame` and no native slots, `wake=REVALIDATE`, and a `firstRefraction` close to the second cycle's.
  - Then change the photo: the new one appears with no old image.

**Not in this round:** adaptive notifications (Samsung / Inferior / Adaptativo) and landscape segmentation (VexFwk). Their P0 discovery (device collector) is unchanged, and no implementation was started.

### Physical test (one session, `collect_r17_height_termux.sh`)

1. **P0 save, Depth on.**
   - Steps: pick a photo with a person in Wallpaper e estilo, crop it and save; repeat with a second photo.
   - Expected: both save with no stall or error, and no `init api must be called first` in the log.
   - In the log, any `CLOCK_DEPTH_PRODUCER failure=busy:*` should overlap the editor session.
2. **Depth off.**
   - Expected: Samsung's adaptive stretch, unchanged.
3. **Depth on, 100 %.**
   - Expected: every digit has the same height, up to widgets/shortcuts, with the subject in front.
   - In the log:
     - `CLOCK_STRETCH_AREA ... layout=`;
     - `CLOCK_DEPTH_SOLVER layout=depth area expansion=100%`;
     - equal `heights=`.
4. **Depth on, 50 %.**
   - Expected: a lower clock, equal in every digit.
5. **Editor.**
   - Steps: tap the clock, then pan and zoom the photo.
   - Expected:
     - the preview has the same height as the lock screen;
     - the subject stays in front while panning and zooming;
     - `CLOCK_EDITOR_SUBJECT native ...` and `CLOCK_EDITOR_STRETCH_LAYOUT mode=depth ...` appear;
     - after saving, the lock screen matches.
6. **2–3 photos with the subject high, low and to the side.**
   - Expected: the same uniform height, the mask follows each photo, and nothing stale appears.

# Round 17 — clock height with Depth (item 2, phases A/B1/C1) and P0 for the landscape layer (item 3)

Sources: AOD 8.9.67.3 (896703000) and Dressroom 3.0.10.38 (301038000) from the `clock-apks` draft release, decompiled locally with JADX 1.5.7 (owner's permission, outside the repo). Details and what is inferred: `depth-feasibility.md`, round 17.

- Cause (code, not yet a device log): with Depth the solver got the bounding box of `GetClockMovableAreaRegionUseCase.b` (`aod.bt2`) output, i.e. of `background ∩ movable area − shortcuts`. That box still ends where Samsung's subject-avoiding background ends, so every max rect got the same, short free height (R14 `[1.37×5]`, `[2.66×5]`), and the box ignored shortcut holes.
- Change (B1): with Depth, `bt2.b` receives the whole display as background; the solver gets the movable area minus widgets and shortcuts with no subject, and keeps the region as is (no box). Samsung's own ceiling (`maxRects`) still applies. Off: untouched. Fallback, if `bt2` cannot be bound: the old envelope (`fallback=envelope` in the log).
- Editor (C1): Dressroom never calls `aod.fa6`; `EditorStretchAreaMediatorImpl` runs its own pipelines. With Depth, the two crop stages (`Stretch__wallpaperCropRectProcess`, `Stretch__BgRegionCropRectProcess`) answer the whole crop as free; the exclusive (widget/shortcut) stage and the same solver follow. Pinned to Dressroom 301038000.
- Logs (A1/A2/A4): `CLOCK_STRETCH_AREA` (background in, movable area, region out), `CLOCK_STRETCH_SOLVE` (region in/given, min/max/default unions, model type and max heights, solved heights), `CLOCK_EDITOR_STRETCH_AREA`, `CLOCK_EDITOR_STRETCH_SOLVE`. Geometry only. A3 (px per slot) not added: `CLOCK_PRESET_RENDER_APPLIED applied=...HEGT:` already gives the effective axis.
- Host: `StretchAreaTest` (solver replica, envelope cap reproduced, Depth area fills to the max rects, stops at widgets, keeps shortcut holes, editor crop, log format).
- Collectors: `tools/clock-diag/collect_r17_height_termux.sh` (4 steps: Depth off, Depth on, editor max expansion + save, 2–3 photos), `tools/clock-diag/find_scene_segmentation_termux.sh` (P0, metadata only).

Pending physical: with Depth on, the clock fills the free height (same area Samsung's stretch used) on the lock screen and in the editor preview, no cut digits, no overlap with widgets/notifications; Depth off returns to Samsung's heights. If the log shows `model=FULL_STRETCHED` with a short `maxHeights`, the ceiling is Samsung's `maxRects` (phase B2/D), not the region.

# Round 16d — wake "popcorn": the same figure at another size reuses its field

Owner: on wake the numbers appear, then their edges and refraction fill in one digit at a time. The geometry cache was keyed by the absolute contour, so a figure that only changed size or place (the wake / AOD transition animates the clock) was a new contour: the slot went flat and got its field when its own raster finished (the R14 log showed `queued=70` at wake). `Contour.shape` is now a scale/translation-invariant hash (flattening tolerance proportional to the height, points normalised to the bounds); `GeometryCache.scaled` maps a cached field of the same shape onto the new size at once (`CLOCK_GEOMETRY scaled ratio=`), and asks for an exact raster in the background only when the size changed by more than 15%. Hit rate on real figures 0–9 rendered at 0.8–1.25× text size: 60/60. Also: `VectorDistance.boundary` emits runs of boundary pieces as one segment (tall-glyph raster 46 → 26 ms host). Not done: holding a whole clock until every slot is exact (a truly new figure, e.g. a new minute, still updates alone).

# Round 16c — a lip and a step down, not a bulge

Owner (round 16b APK): the surface looks good, but it reads as a bubble coming out of the screen; in the reference the thin top edge catches the light and the glass face starts just after it, a little lower. Model change: the narrow edge is a lip and a step down into a flat face. The step's wall leans inward, so the relief shades inverted (the wall on the lit side darker, the far wall brighter) and the refraction samples just outside the figure (a neighbouring shape's colour appears on the edge, as with the reference's green arc) instead of pulling the inside outward. `GlyphGlass.EDGE_FORM` (−1 step, +1 the round-15 convex edge). Defaults: bevel ratio 0.3, max 8 px. Board: `renders/round16/r16c-step-vs-convex.png`. Test `stepReliefShadesTheWallsInverted`.

# Round 16b — composition: buried edges and an unstable rim

Owner's photo with the round-16 APK: lines inside the "4" where its strokes cross; a rim that vanished over dark areas and came back abruptly. Both reproduced on a host board ("47" over a dark column, `renders/round16/r16b-47-column.png`).
- Lines in the 4 (introduced in round 15c): fonts draw some figures with overlapping contours; the vector distance measured to every segment, including the parts buried inside the fill, so depth fell to ~0 along them and the rim and bevel were drawn there. `VectorDistance.boundary` keeps only pieces (≤ 1 raster px) whose two sides are not both covered. Test: a cross of two overlapping rectangles has depth > 15 px on the buried edges (0.5 px without the fix).
- Rim and relief: the light direction came from the backdrop gradient 6 px beyond the bevel, which turns within a pixel at a sharp backdrop edge; the rim facing away fell to ~0 and the relief flipped. Now the gradient footprint is 24 px beyond the bevel, the rim has a continuous floor (never disappears), and the relief follows the profile's light with the backdrop bending it by at most 35%.

# Round 16 — flat frosted slab with a narrow edge (after v0.1.132)

Owner's photos after v0.1.132: chrome-like, inflated, grey digits; further from the reference (a flat frosted glass slab) than the round-12 look. Cause: round 15 widened the bevel to 0.95 of the half-stroke with relief over all of it, and the lift mixed the body toward white (grey on dark/saturated backdrops). Kept from round 15: the exact vector distance field and the lens displacement profile.

Defaults now (host board against a reference-like composition, `renders/round16/r16-reference-look.png`): bevel ratio 0.5, min 2, max 14 px (flat body, narrow slab edge); refraction 3 px (with 6 px the fold guard widened every bevel to ~13 px and the stroke read as a tube); relief 2.0 on that narrow edge (light side bright, far side dark: the slab's thickness); rim 1.2 px, key 0.6 / back 0.05, Fresnel 0.02 (no uniform white outline); body lift 0.3 as a **gamma frost** (hue kept, darks lifted most, lights barely, a small milky part) instead of a mix toward white; blur 10 px (range 0–24, the texture blur clamp follows); saturation 1.12. Route B keeps a faint milky body (0.4 × lift).

Not yet (owner's requests, see the PR): reflection of a foreground object (an occluder) on the glass edge; vertical fill with Depth on; multi-layer depth (mountains vs subject).

# Round 15d — bevel profile: a rounded cross-section instead of an edge spike and a mid-bevel band

Owner's photo after `bc90f02` (outline improved): right after the outer contour an abrupt concave band that reads as a reflection, another one against the inner contour, a shadow band on the lower left; lighting abrupt and artificial. Reproduced on a Samsung-like thick "0" (half stroke 35 px): two bands per stroke with a crease in the middle on a light backdrop, narrow swirls of compressed backdrop along the edges on a textured one (`renders/round15/r15d-zero-profile.png`, left).

Cause in the shader: refraction used a Snell profile across the bevel, its displacement concentrated next to the edge; the relief was a bump `band·(1−band)` peaking in the middle of the bevel, computed from each contour, so the bumps from both contours met in the middle of the stroke.

Change (`renders/round15/r15d-zero-profile.png`, right):
- Displacement `amp·(1−d/b)²` over the bevel: zero with zero slope at its end, so the two sides of a stroke meet without a crease; across a stroke the backdrop is magnified smoothly (a cylindrical lens). Fold guard: amp ≤ 0.45·b (slope 0.9 at the edge).
- Relief proportional to the slope `(1−d/b)`: largest at the edge, crossing the middle linearly (a lit cylinder), no mid-bevel band.
- Default amplitude 8 → 6 px: with the new guard a medium stroke reaches its capacity at ~7.5 px, and 200% must still show more than 100%.
- Rim continuity test: facets are now measured as the residual after the smooth directional term (first harmonic): old field 3.01% (fails), vector field 0.76% (passes, bound 1.5%). A smooth directional term of ~2.7% remains with the relief off; its source is not identified yet (pre-existing, not a facet).

# Round 15c — exact distance to the vector outline (rim thickness and pixelated bevel)

Owner's photos after `6ba96c9` (bevel on: pixelated bevel; bevel off: a rim whose thickness rose and fell abruptly) point at the field, not at the bevel model: the same field feeds the rim (thickness), the bevel (depth), the refraction direction and the relief (normals). The field was an anti-aliased Euclidean distance transform of the rasterized coverage (Gustavson's area-to-edge model), whose edge estimate errs by a fraction of a pixel depending on edge angle and sub-pixel position.

`VectorDistance`: the outline is flattened (`Path.approximate`, 0.05 raster px) and every pixel within 48 raster px of the contour takes its exact distance to the nearest segment; coverage decides only the sign; the transform remains the far field and the fallback. Host measurements:
- Field error within 6 px of a circle's edge: 0.287 px → 0.100 px (the rest is the 8-bit encoding).
- Rim brightness along a ring (4x supersampled, uniform backdrop): octagonal 45° modulation ~7% and roughness 1.19 → one smooth period of 2.8% (the relief) and roughness 0.78. The continuity test now bounds roughness < 1.0 and modulation < 4.5%.
- Boards: `renders/round15/r15-thick-ab.png` (thick stroke, half 35 px; left transform, right vector) and `r15-bevel-zoom-edt-vs-vector.png` (4x crop of the bevel on a light backdrop: rippled bands vs continuous ones).
- Raster cost, tall figure, host JVM: 18 ms → 29 ms, on the field worker.

Not addressed: the field is still encoded in 8 bits up to 32 raster px; a half-stroke above ~33 px puts the end of the bevel at that limit. Device validation pending.

# Round 15b — wrong backdrop content kept for minutes; relief toned down

Owner's photo after `37f10a5`: the glass showed grey/white where trees are behind the digits, with chrome-like bands; it persisted across wakes until the lock-screen editor was opened. Log (`OULG_CLOCK`, 20:37–20:40):
- Projection correct: `sample=[60,245][176,553]` of a 720x1560 texture = display y≈490–1106, where the clock is; `out=0% projection=ok`.
- One texture generation (`gen=2`, route `capture:belowSystemUi`) at every wake; type 3 custompack with a fixed `mSceneId`, so the identity never changed and the texture was legitimately reused.
- The capture itself held other content. When it was taken is outside the log window, so the state (bouncer or shade blur, dimming, unlock transition) is not known; a still wrong state passes the settle test.

Fix: content check on every wake. 800 ms after screen-on (lock screen shown and interactive, the existing capture rule), the capture route re-captures the current scene in the background, with the texture in use kept on screen, and compares a 12x26 luminance signature with the one of the texture in use; above 0.06 mean difference the texture is replaced. `CLOCK_BACKDROP_VERIFY why=wake diff=… kept|replaced`. A bad capture now lasts at most one lock cycle instead of until a wallpaper change. Cost: one settled capture per wake on the capture route (type 3/7), in the background. It runs on its own low-priority thread (`oulg-clock-verify`), through the capture source already in use only (`Engine.checkNative`, the fallback chain and its chosen source are not touched), so a scene change during a check is produced at once and the stale check result is dropped. The Depth mask is segmented from its own capture and is not checked here yet.

Known, pre-existing, not fixed: the rim's brightness along a contour has an octagonal (45° period) modulation of about 7% peak to peak on a uniform backdrop, with the relief off as well (host measurement, 4x supersampled ring). It was hidden while the rim was directional (round 12) and by the round-15 relief at 1.3; the continuity test now bounds it absolutely instead of against the directional swing. Likely a direction-dependent error of the distance field; to investigate.

Relief: default 1.3 → 0.6, and the far side darkens at half the rate the lit side brightens; full-strength darkening turned mid-grey strokes into chrome bands (simulated on a medium weight before the change).

# Round 15 — material: from "outline" back to a glass volume

Owner's photo after `90d2260` (Samsung font, thin weight): a transparent body inside a thin opaque line, nothing like the reference glass. The round-13 calibration removed the milky veil and the fixed corner light, and with them every term that gave volume: lift 0.04, sheen 0, an even 1.6 px rim, shade 0.05, blur 3 px, bevel capped at 12 px. A host replica of the shader (`renders/round15/glass_sim.py`, numpy; distance field by EDT, identity transform; not the device GPU) reproduces the photo (column R13/R14 of `renders/round15/r15-material-sim.png`).

Change:
- `clock.body.shade` becomes **bevel relief** (range 0–2, default 1.3): across the whole bevel, brighter on the side facing the light, darker on the other. The direction is the wallpaper's local gradient where there is one (round 13), the profile angle on a uniform backdrop, at 60% strength there. Route B keeps the old small shade (scaled).
- Defaults: bevel ratio 0.62 → 0.95 and bevel max 12 → 40 px (a rounded edge over most of the half-stroke, where the refraction shows), rim width 2 px, key 0.7 / back 0.2 (directional only where the backdrop has a gradient), Fresnel 0.08, inner line 0.6, lift 0.14 (luminance-adaptive, as before), saturation 1.08, blur 6 px (frosted body). Amplitude stays 8 px: the fold guard caps it at ~0.62 × bevel, so a larger default would not appear and the basic control above 100% would do nothing.
- Stored values are kept. A profile saved with the round-13/14 values (for example blur and refraction set by the basic sliders) keeps them until the optical profile is reset.

Limits: thin weights have a narrow half-stroke, so bevel and refraction stay narrow; the material reads as pressed glass there, not as the reference's thick slab. Validation is physical: Samsung font, bold and thin, uniform and structured wallpapers, refraction 0/100/200%.

# DZIF clock retest — fourteenth round (pipeline consistency after the round-14 physical log)

Physical evidence (`90d2260`, APK `0.1.131-pr217+g90d2260277`, SHA-256 `30c7e2be…f0b23d`, 01/12/2026 19:40–19:46, Termux video collector): failed. Kept from round 13 and confirmed on device: the editor reads its configuration and draws glass (215 editor refraction events, 6 `CLOCK_EDITOR_CONFIG`); the Depth solver reaches the other scenes (`subjectAvoidance=off` on four scenes); the date loop is gone (343 events). Investigation stays open for the monochrome clock, the misplaced cut-out and the black awake screen: none was unambiguously reproduced in this collection, none is declared fixed.

## Findings in the code (round 14)

1. `surface=0,0` in `CLOCK_GLASS_MATERIAL` was the surface **origin** on the display (`Placed.surfaceLeft/Top`), 0,0 for a display-sized wallpaper, not a size. Renamed `surfaceOrigin=` and logged with `frame=` (surface size), `tex=` (texture size) and the sampled box.
2. Flat geometry was logged `material=refraction` (180 events with `ampPx=0`). It is transmission with a pending field: now `material=transmissionFlatPending`.
3. Geometry queue: the visible lane was FIFO and never dropped work. During drag/resize and minute changes, contours no longer shown were rastered before the shown ones (queues of 64–80, up to 2266 ms flat). Now the newest visible request runs first, and a visible job whose contour no slot shows flat any more is skipped (not a failure, no backoff).
4. Geometry cache: 8 MB held about eleven tall fields after the raster went to 448 px, and a prewarmed shape stayed marked done after its field was evicted, so it was never prewarmed again and the next minute's digit started flat. Budget 24 MB; a shape is prewarmed again when its contour is no longer cached.
5. Rotating collection on wake (correlated with the video: white, then outline, then glass at 02:15–02:18 of segment 2): each wake changes the scene; the sequence is native → route B `modulePathBlur` (rim only, reads as an outline) → route D after the settled capture (~1–1.5 s). Scene ids repeat per photo, but texture and mask existed only for the current scene, so every revisit recaptured and re-segmented (gen 10–15 for three scenes). `LockBackdropSource` and `DepthSource` now keep the last 3 textures / 4 masks keyed by the full identity (wallpaper ids, scene token, native state, surface/display size, engine, blur); a scene shown again gets its own texture and mask at once while a fresh capture runs. Never another photo's: the scene token is in the key. Cleared on a real wallpaper change, engine loss, blur change and switch-off. Log `CLOCK_BACKDROP_REUSED`, `CLOCK_DEPTH_MASK reused`.
6. Depth cut-out on Samsung's blur path: `glyph.depthLocal` (subject outline also subtracted from `getPathForBlur`) was not cleared on every path of `depthBegin` (AOD returned early) and the blur hook did not check that the mask was still current. A cut from another scene, transform or phase could be subtracted. Now cleared at the start of every `depthBegin`, bound to its mask identity, and used only while that mask is in force. A failing `clipOutPath` restores the canvas.
7. Depth confirmation: `heights=null` (scene `35f9364f`) was recorded as measured. Only solved heights confirm a scene now (`confirmed`/`unconfirmed` in `CLOCK_DEPTH_SOLVER`); an unconfirmed scene is asked again. Exhausted attempts re-arm after 15 s (at most 3 times) and start over on a new clock owner/plugin.

## Projection contract

Before a refracting draw, `GlyphGlass.project` maps the glyph's sampled box through the same transform and surface origin the shader uses, into texture pixels. A box under one texel, non-finite, or more than 35% outside the texture (CLAMP would spread the edge row/column over the glyph) is refused: the slot takes the discreet material and `CLOCK_PROJECTION_REJECTED` logs owner/slot, generation, route, frame/texture sizes, surface origin, root, the sampled box, the clamped share and a transform hash. This is a guard and a probe for the monochrome-clock report; whether it was the cause is not established.

## Wake stages

`CLOCK_WAKE_LATENCY` is now split: `firstGlassDrawMs` (any glass route, B included, proxy=draw) and `stage=firstRefraction` (first route A/D draw with an exact field). Neither is the presented frame.

## Not addressed / blocked

- Editor stretch path (P0-E): still not traced; no decompiled Dressroom. `tools/clock-diag/extract_editor_apks_termux.sh` copies the Dressroom and AOD APKs locally (su, no ADB) for private analysis.
- AOD continuity, collapse/expand (P0-F), Apple font (P0-H), optical ablations (P0-G), landscape depth (P2): unchanged this round. The optical defaults of round 13 were not isolated on device (the R14 profile had blur 5 px set by the user).
- Host Robolectric tests could not run in the development session (Maven Central 429); CI is the reference.

## Collection

`tools/clock-diag/collect_r15_video_termux.sh`: the owner's R14 video collector, with the Termux timeline's uptime read through `su` (empty in R14). Expected new lines: `CLOCK_BACKDROP_REUSED` and `CLOCK_DEPTH_MASK reused` on the second lap of a collection, `material=transmissionFlatPending` instead of flat "refraction", `CLOCK_PROJECTION_REJECTED` if a projection error occurs, `CLOCK_DEPTH_SOLVER … confirmed|unconfirmed`, `CLOCK_WAKE_LATENCY stage=firstRefraction`.

# DZIF clock retest — thirteenth round (fixes after the round-13 physical log)

Physical evidence (`eda724b`, APK `0.1.131-pr217+geda724bf6a`, 01/12/2026 18:37–18:44, Termux collector v3): failed. This round follows the consolidated handoff (owner's private package); host tests are not physical validation.

## P0-A — Depth on every photo of a rotating collection

Evidence: one `CLOCK_DEPTH_SOLVER layout=depth` line, for scene `a79e9f36` (the photo shown when the edit was saved), and none for the three other scenes, although each got its own `objectCapture+capture:scene` mask. The solver's scene argument and `WallpaperScene.token` share one namespace (`s` + hash of the scene id: `sa79e9f36` ↔ `scene#a79e9f36`).

Cause, as far as the code shows (not yet physically confirmed): Samsung solves and persists stretch heights per scene. The module re-measured only on a Depth toggle (`invalidateGlyphs` → `StretchExclusion.remeasure`), i.e. only the scene on screen at that moment; mask publication cleared the region cache and redrew, but never asked the solver again. The other scenes kept heights measured without the policy. A contributing cause: the editor process could not read the configuration (next section), so its own measurement ran with every flag off.

Fix:
- `DepthPolicy`: the solver hook records which layout (`depth`/`samsung`) each scene was measured with. On a scene change (`WallpaperScene.token`) and on every mask commit, a scene whose layout differs from the requested one is measured again by Samsung's own manager (bounded: two attempts per scene and layout). Depth on: no scene keeps subject avoidance, whether its mask is ready, pending, failed or too large to occlude (`drawnWhole`). Depth off: a scene measured with Depth gets Samsung's heights back the first time it is shown. Wake-epoch tokens (`w…`, no scene id) stay on the toggle path.
- `CLOCK_DEPTH_POLICY scene=… requested=… measured=… action=remeasure|none why=scene|mask mask=ready|pending|failed:<reason>` per change; `CLOCK_DEPTH_LEGIBILITY` is now logged once per mask (scene) with `scene=` and `layout=`, not only when the decision flips.

## P0-E — editor configuration

`ConfigProvider.authorize()` admitted only SystemUI and the app UID. Dressroom has its own UID, so `ConfigClient.startReadOnly` there failed and `ClockHooks.enabled()` returned false for everything: no glass in the preview (no DRAW/SHADER/COMMIT from PID 1521) and the editor's solver hook in `samsung` mode. The failure was logged under the `Probe` tag, outside the `OULG_CLOCK` collection.

Fix: a system-image `com.samsung.android.app.dressroom` (package, UID and `FLAG_SYSTEM` verified) may query the snapshot URI only, and receives only the clock's keys (`schemaVersion`, `generation`, `enabled`, `surface.clock.*` flags, `clock.*` parameters). Calls, files and every other key remain SystemUI/app-only; nothing is writable. The editor logs `CLOCK_EDITOR_CONFIG revision=… glass=… depth=…` on each received snapshot, or `readFailed=<type>`.

Limitation: the round-13 log has no `CLOCK_DEPTH_SOLVER` line from the Dressroom process at all, so the editor's stretch measurement does not go through `aod.fa6` there. Its solver (`ClockStretchData` path) was not traced: no decompiled Dressroom is available to this session. Effect: the editor preview may still adapt per digit with Depth on; the lock screen no longer depends on it (P0-A).

## P0-B — wake latency

Type 7 (`LayeredWallpaperService`) has no scene id, so the token was a wake epoch that advanced on every screen-on (w18…w30): texture and mask identities changed at each wake, and the glass waited for a new settled capture (native→D median 953 ms, 404–4120 ms in the log). Now the epoch advances on every wake only for a rotating (type 3) or unknown type; a known non-rotating wallpaper keeps its epoch for `STATIC_REFRESH_MS` (3 min), which bounds staleness if a layered wallpaper changes its own pixels. Wallpaper ids remain in every identity. New `CLOCK_WAKE_LATENCY firstGlassDrawMs=… epochAdvanced=… proxy=draw`: screen-on to the first draw recorded with a glass route (a proxy; not the presented frame).

## P0-C / P0-D — field resolution and material

- `GlyphGlass.MAX_DIMENSION` 256 → 448 (≈0.8 MB per glyph for the two rasters, off the main thread). The flat-geometry log now reads `ampPx=0/<amp>(flat)`: the old `0.7(foldCap)` was the minimum bevel's cap on a glyph with no field, not a refraction limit.
- Rim light follows the wallpaper: direction from the local luminance gradient (the same four samples as the adaptation); its strength relative to the local level decides how directional the rim is. On a uniform sky the rim is one even, thin line (key/back averaged); the profile angle only breaks ties.
- Defaults: `body.lift` 0.22 → 0.04, `body.sheen` 0.22 → 0, `rim.key` 0.65 → 0.42, `rim.back` 0.32 → 0.38, `rim.fresnel` 0.10 → 0.14, `body.saturation` 1.25 → 1.15, `body.blur` 5 → 3 px (sharper content to refract). Stored user values are kept: an owner who saved the round-12 values keeps them until reset.
- Not measured on the device GPU. Ablation boards and measured displacement per setting are pending (host Robolectric rendering was unavailable in this session; see the PR).

## P1 — date

~60 000 `CLOCK_DATE applied … face=false` in seven minutes: Samsung's date view keeps a face derived from the one set, the identity check failed after every set, so the face was set (and the view invalidated) on every draw — a redraw loop while the date option was on. `ClockDate.style` now remembers the face the view kept and the colour shown after its own set, and writes again only when Samsung changes them.

## Not addressed this round

- P0-F (collapse/expand, AOD) and P0-G (own font: figure 2, width at maximum resize): no change. Comparing the font and the shader at the same time was avoided on purpose (handoff §4); the material is to be judged first with Samsung's font.
- P2 (landscape depth): not started.

## Physical validation

`tools/clock-diag/collect_r14_termux.sh` (Termux, root via su, no ADB, no wake lock): three steps — glass and font; Depth and editor; collection A/B/C/D saved with A only, two laps, then AOD. Expected lines: `CLOCK_EDITOR_CONFIG … depth=true glass=true` in the Dressroom process; for each new scene `CLOCK_DEPTH_POLICY … action=remeasure` followed by `CLOCK_DEPTH_SOLVER layout=depth … scene#<same hash>`; on the second lap `action=none`; `CLOCK_WAKE_LATENCY` per wake.

# DZIF clock retest — twelfth round

Eleventh-round evidence (`ac971f6`):
- Material: 37 of 110 events were flat. At 14:57:47 the hours and colon were exact while both minutes stayed flat.
- Depth: zero `subjectAvoidance=off` lines, and per-digit heights still applied with Depth on.
- Occlusion: decisions came with `slots=1`.
- Editor and date: no `CLOCK_EDITOR*` or `CLOCK_DATE*` lines.
- Aesthetics were still rejected.

The addendum added three topics: a rotating wallpaper refracting the previous photo, glass vanishing during the lock/wake animations and in the AOD, and the typography methodology. Its `evidence/rotating` package (`OULG_RotatingWallpaper_20261201_152255.zip`) did not reach this session; the facts it states were used as given.

## P0 — no persistent flat geometry

Causes found:
- The field worker's queue held 24 jobs, and prewarm put ten per new shape on it, across many owners, weights and HEGT steps. When the queue was full, `submit` dropped the job and nothing asked again, because only a Shape change submitted.
- A null raster also left the slot flat with no job.
- While `retryAt` was pending, a slot kept the previous digit's field.

`GeometryJobs` replaces that path:
- Visible slots have their own lane, served before prewarm. Prewarm is a bounded, droppable lane.
- Every request completes exactly once, on the main thread, whatever the outcome (result, null, exception or refusal).
- Retries per contour use backoff (100/400/1600 ms), then a 10 s cool-down. Every draw of a flat slot asks again; a failure also re-invalidates the flat slots after the backoff, so they recover at rest.
- A stale completion never lands on another contour.
- A slot flat for more than 1.5 s logs `stuckFlat`.

Every exact adoption is logged per slot: `CLOCK_GEOMETRY exact owner=… slot=… via=… flatMs queueMs attempt`. `event()` throttled by event name, which also hid per-slot and Depth lines; the per-slot lines now use `trace`.

## P0 — material, measured

The round-11 body was clean transmission of an already blurred backdrop with a 6% veil, so on a soft photo only the rim showed. That matches the physical report.

Round 12 adds a distributed sheen (`Brilho do corpo`, a glyph-relative gradient toward the light) and a luminance-adaptive body: a milky lift on dark and mid backdrops, a slight smoky tint on light ones.

The default profile was picked from a controlled comparison (`renders/round12/r12-material-profiles.png`: rows r11 / b / c / d, columns bokeh / detail / light / dark, same figures, shipped shader). Default "d": amplitude 8 px, bevel 0.62, rim 0.65/0.32, Fresnel 0.10, inner line 0.32, adaptation 0.40, shade 0.05, lift 0.22, saturation 1.25, blur 5, sheen 0.22.

Refraction is measured through the shader, with a backdrop that encodes its own coordinates (`MaterialCalibrationTest`):
- Above 100% the basic Refraction control saturated on `min(gain, foldLimit × bevel)` at 7.2 px and changed nothing.
- The bevel now widens to what the set amplitude needs, at most 95% of the half stroke. Measured at 500 px text: 0% → 0, 100% → 8.06 px, 200% → 11.4 px (weight 700) and 15.1 px (weight 900), with no fold.

Logging:
- `CLOCK_MATERIAL_PROFILE` lists every effective value SystemUI received, plus the percentages of the basic controls, on each change.
- `CLOCK_GLASS_MATERIAL` adds `bevelPx`, `ampPx` and `(foldCap)` per slot.

These are host hwui/Skia renders, not the device GPU.

## P0 — Depth excludes the adaptive Stretch, at the solver

AOD 8.9.67.3 decompiled:
1. `KeyguardClockStretchMeasureManager` (`aod.ys3`) fetches the region through the `aod.k49` cache.
2. `RunStretchMeasureProcessUseCase.a` (`aod.fa6`) solves the per-digit heights (`o97.a` then `calculateStretchHeightList`).
3. `SaveWallpaperDataBundleUseCase` persists them as the scene's `fontHeights`.
4. `ys3.T` skips scenes already measured.

Round 11 rewrote the WallpaperManager reply only when `k49` was on the stack. The cache answered first, and `T` skipped the measurement, so the persisted heights stayed.

`StretchExclusion` now does three things:
- With Depth on, it gives the solver itself the native region's bounds, with no subject obstacle. The min/max/default rects and the movable area stay Samsung's.
- On every toggle it clears `ys3.T` and calls Samsung's own manager (`ys3.u`, `forceRefresh`, `CLOCK_DATA_CHANGED`). Samsung re-measures and re-persists, its native heights included when Depth goes off.
- The clock-position use of the same region is no longer touched. The old WallpaperManager hook is removed.

Logged: `CLOCK_DEPTH_SOLVER layout=depth|samsung subjectAvoidance=off|samsung … heights=[…]` and `remeasure reason=… managers=n/n`.

## P0 — atomic occlusion

The legibility decision now measures every visible digit and colon slot of the owner at once: current outline, face and view-to-display transform. It is recomputed only when the mask, a slot's text, transform or face, or the slot set changes. It is published to all slots in the same frame, and the log reads `slots=n/n`.

## P0 — rotating wallpapers (addendum)

- **Scene identity.** The scene token (`semGetWallpaperSceneId(FLAG_LOCK | FLAG_DISPLAY_PHONE, user)`, the AOD's own contract, or a wake epoch when the scene id is absent) is part of every route's identity: ImageEngine, manager, live and capture.
- **Manager route.** It declines a rotating collection (type 3, `!manager:rotatingUnproven`), because its stored image cannot be proven to be the photo on screen.
- **Capture route.** A frame is accepted only when two captures 300 ms apart agree and the scene did not change in between (`CLOCK_CAPTURE settled`). A rotating collection never takes an unsettled frame.
- **Producer.** A result whose key is no longer the engine's key is not published (`publish:superseded`), even when no callback fired, and is acquired again.
- **Depth.** The mask carries the scene token and is not clipped for another scene. For a rotating collection, Dressroom segments the settled capture of that same scene (`oulg.clock.subjectMaskOf`, JPEG at mask resolution, wallpaper layers only), so texture and mask are the same photo.
- **During a change.** Until the new texture exists, the transition is served by the coherent fallback, never by the previous photo.

## P0 — lock/wake and AOD continuity (addendum)

Samsung collapses the lock clock into the AOD clock on screen-off and expands it on wake: the same owner, with `dozing` and `dozeAmount`. Round 11 rejected doze, `dozeAmount ≠ 0` and every display state but ON, so the glass vanished during both animations and in the AOD.

`ClockGate.phase` now classifies the visible clock:

| Phase | When | Material |
| --- | --- | --- |
| awake | not dozing, `dozeAmount` 0, display ON | Refraction. |
| transition | dozing or `dozeAmount` > 0 | Refraction while a texture of the current scene is valid. Otherwise the discreet material: the profile's light and translucent body, with no wallpaper sample. Never the solid fill. |
| aod | display DOZE/DOZE_SUSPEND, or fully dozed | The discreet material. No acquisition and no Depth clip. One static display list. |

Native alpha (AOD gray level, burn-in, transition alpha) applies once, and pixel shift and every transform follow the view. An AOD-category clock is admitted only while dozing.

Whether the AOD shows the lock wallpaper, and with what dimming, is not verified. The discreet material therefore claims no refraction there, and `CLOCK_PHASE` logs `aodWallpaperSetting`. `CLOCK_PHASE` lines carry phase, dozing, `dozeAmount`, display state and category per owner change.

## P1 — native editor

The lock-screen editor is Dressroom's activity: `KeyguardEditModeControllerImpl.startEditActivity` sends `SHOW_LOCK_EDITOR` with the keyguard dismissed. The clock comes from `ClockManager.getClockView(type, 2 = LOCK_SCREEN)` in Dressroom's process.

Round 11's thumbnail rule (below 45% of the display width) also rejected the editor card's clock, which measures 43% in capture 02. Picker chips are now the ones below 25%.

Each stage logs: `CLOCK_EDITOR_INSTALLED process=…`, `CLOCK_EDITOR_PLUGIN`, `CLOCK_EDITOR_CLOCKVIEW`, `CLOCK_EDITOR_BOUND`, `CLOCK_EDITOR_GATE canvas|thumbnail width=…%`, slot rejections, and `CLOCK_EDITOR_BACKDROP`.

A `SurfaceView` scene is now read with `PixelCopy` of that view, rate-limited. A copy that is blank (another process's child surface) is reported as `editorBlank` and stays native. The round-11 logs held only SystemUI's PID: the collection must include Dressroom's process.

## P1 — figures and date

- **Shapes.**
  - 2: a fluid reverse curve between straight sides, no angular diagonal.
  - 5: a rounded shoulder from the stem into the bowl.
  - 3/5/6/9: long, flat-height terminals proportional to the figure height.
  - 4: open, with the diagonal closer to the stem.
  - Round ("soft") terminals.
- **Comparison.** Silhouettes were compared with the KWGT Reflection board at the same height. The comparison board holds the owner's reference images and stays out of the repository.
- **Weights and contract.** Weights 100–900 (Samsung's Thin–Bold control) and the HEGT contract are unchanged.
- **Boards.** `renders/round12/r12-type-figures.png` and `r12-type-times.png` (9:41, 19:04, 14:57, 14:53, 00:38, 23:39, 13:24) come from the compiled Typeface.
- **References evaluated.**
  - InterNumeric: OFL 1.1, Inter-derived, "inspired by SF Soft Numeric". Not adopted: an OFL derivative, compact proportional figures, no height axis compatible with HEGT.
  - Clock26: a third-party report that the iOS face has HGHT/wdth/wght and SOFT 70. It was used only as a hint for soft terminals. No Apple font is distributed.
- **Date.** The date line is Samsung's again by default. The independent date option is opt-in (off). Views are resolved again after inflation and recreation, a missing view is never cached, and `CLOCK_DATE` logs `resolved`, `applied` (weight and alpha) and `restored`, without the date text.

## Physical validation (three steps)

1. **Material.** Depth off, same image, native font and Apple Bold. Set Refraction to 0, 100 and 200%, reset, and wait for a minute change. Expect:
   - `CLOCK_MATERIAL_PROFILE`;
   - `CLOCK_GLASS_MATERIAL … ampPx`;
   - `CLOCK_GEOMETRY exact` for every slot, with no `stuckFlat` at rest;
   - a visible body on light and dark areas.
2. **Depth and lifecycle.** Turn Depth on with the clock over the subject. Expect:
   - `CLOCK_DEPTH_SOLVER remeasure`, then `layout=depth subjectAvoidance=off heights=[…]`;
   - one occlusion decision (`slots=n/n`);
   - Samsung's heights back when Depth is turned off.

   Then lock and wake with AOD on and off. Expect `CLOCK_PHASE transition|aod` with glass (`material=discreet`) through the collapse and expansion. With the rotating wallpaper, expect a new `CLOCK_SCENE token`, `CLOCK_CAPTURE settled`, and refraction of the new photo, not the previous one.
3. **Editor.** Collect logs from all processes (SystemUI and Dressroom). Move and resize live, change the font and weight, save, then cancel once. Expect:
   - `CLOCK_EDITOR_* … canvas`;
   - the Samsung date by default;
   - the basic controls in the app.
# Eleventh round

Tenth-round evidence (`cdedfe6`): all 70 material events used route D (`capture:belowSystemUi`). Of those, 40 had `geometry=flat`, 25 `exact` and 5 `cached`. There was also a residual white region over the subject while notifications were present, 8 `drawnWhole` depth decisions at 58–67% hidden, a conflict with Samsung's Adaptive Stretch, and the three basic controls were missing.

## P0 — material

- **Exact geometry.** The geometry cache was keyed on Typeface identity. Samsung creates a new Typeface per slot and HEGT step, so path-drawn stretch slots never adopted their field. The key is now the effective contour (`Contour`: quantised outline hash plus bounds). The worker prewarms the slots' real glyphs. Each switch from flat to exact logs `CLOCK_GEOMETRY exact flatMs=… queueMs=… cache=… pending=…`, with durations only.
- **Calibration, measured.** The host shader is rendered over a backdrop that encodes its own coordinates, with neutral transmission (`MaterialCalibrationTest`). The measured displacement matches `min(amplitude, FOLD_LIMIT × bevel)`: 2.00 vs 1.97 px and 3.16 vs 3.28 px. With the new condensed figures, the 0.30 bevel ratio let the fold guard bind, so only about 63% of the 5 px amplitude showed. The default bevel ratio is now **0.48**. At a 500 px text size the measured displacement is 5.10 px for a set 5.0 px, with no fold. Boards in `renders/round11/r11-material-*.png` show, left to right: backdrop, refraction only, lighting only, full material. The backdrops are detail, light, dark and complex. They are host hwui/Skia renders, not the device GPU.
- **Display-space optics.** Normals are taken through the inverse transpose of the glyph Jacobian. Bevel, amplitude, rim and footprint are in display pixels, so a scaled, rotated or sheared slot keeps the same optical widths: rim width 1.13–1.30 px across scales 1–3, anisotropic scale and 30° rotation (`GlyphMaterialBoardTest`). Translation does not rebuild the field.
- **Route indicator.** SystemUI reports route tier A/D/B/native, texture availability, provisional or exact geometry and the last failure to the app (`ClockStatus`, on change only). The Clock page shows this report. On B and native, the Refraction control is dimmed and the page says why.

## P0 — dimming and white residue

- **Dimming.** The D capture excludes SystemUI windows, so it has no scrim. Scrim colour and alpha (`scrim_behind`, `scrim_notifications`: drawable alpha × view alpha) are read on each draw and applied once in the shader (`dim` uniform). A change in dim re-records the slot through the pre-draw listener. The rim-only route B fades with the same alpha.
- **Solid body under the glass.** The native shadow pass (OEM pass A, and the re-drawn shadow of the single pass) painted the full solid white body under the material. Any transparent or anti-aliased part of the material showed it. With glass lit, these passes now draw with the glyph interior clipped out: the native shadow outside the glyph stays, and no body is drawn inside it (`CLOCK_SHADOW_ONLY`, `ShadowOnlyPassTest`). The subject clip still applies to every pass, because the depth clip wraps the whole glyph draw. The subject cut is an occlusion of the drawn glass, not a new glass edge, so no bevel lighting is added on it.

## P0 — Depth and Stretch exclusive

With Depth on, the stretch solver receives the full region with no subject obstacle (`DepthSource.depthLayout`, `CLOCK_DEPTH_SOLVER layout=depth subjectAvoidance=off`), whether or not a mask exists, for every eligible family including the Apple style. Manual expansion, uniform heights and the screen limits are Samsung's own. With Depth off, the solver cache is cleared and Samsung's avoidance returns. WallpaperManager regions are not relaxed for other consumers. The app states the exclusivity.

## P0 — whole-clock occlusion

Legibility is decided per owner from the summed painted and hidden area of all its slots (`ownerOccludes`, `DepthMask.groupOccludes`). Every slot follows the same decision: all occluded, or the whole clock drawn in front. It is logged once per change (`CLOCK_DEPTH_LEGIBILITY clock hidden=…% slots=…`). The vertical clock goes through the same owner.

## P1 — native editor (Dressroom)

Dressroom's `ClockManager.loadPlugin` loads the AOD APK's `UfClockProvider` into Dressroom's own process through a `PathClassLoader`. The editor's clock views are therefore the same AOD classes. The module now binds the same glyph hooks to that loader (`CLOCK_EDITOR_INSTALLED`, `CLOCK_EDITOR_BOUND`):

- Configuration is read through a read-only client. It sends no acknowledgement and runs no energy policy or status report, so SystemUI's state is never overwritten.
- Admission requires the editor canvas clock. Picker thumbnails, drawn below 45% of the display width, are rejected as `thumbnail`. The keyguard check does not apply.
- The texture is the scene being edited: the views drawn below the clock in the editor window, recorded in drawing order and rendered by HWUI (`EditorBackdrop`, `CLOCK_EDITOR_BACKDROP`). The views above the clock, other windows and lock-screen captures are not used, so an unsaved wallpaper is what refracts. It is re-rendered at most every 250 ms, and a new texture is made only when the content changed.
- Depth in the editor runs ObjectCapture in-process on that same scene, debounced 600 ms after the scene settles (`CLOCK_EDITOR_DEPTH`).
- The Apple-style font follows the same owner-level font hook as the lock screen.
- Save and cancel are untouched: no Dressroom model or persisted value is written.

Contracts not supported, reported and never simulated:

- A scene inside a `SurfaceView` (live or video previews hosted through `SurfaceControlViewHost`) cannot be read. It reports `editorSurface` and the editor clock stays native.
- Editor depth needs a full-screen editor window at the display origin, otherwise it reports `unavailable reason=window`.
- If the editor's clock category is not `LOCK_SCREEN`, the gate rejects it with `category` (to be confirmed in the log).

## P1 — figures

OULG Adaptive Clock 2.0 is drawn from original outlines, with no font file read. It is built by `tools/clock-font/build_adaptive_clock_font.py`.

- **Construction.** Each figure is a constant-width stroke along straight centrelines with circular fillets, offset into TrueType quadratics. Masters are wght 100, 700 and 900 at HEGT 1 and 1000, all with the same topology.
- **Shapes.** Tall condensed figures (400/1000 em wide): stadium 0 and 8, a footless 1 with a flag, an open 4, a 6 and 9 with straight stems and hooks (the 9 with a longer tail), straight-sided 2/3/5/7, and round colon dots that move toward the middle as the clock grows.
- **HEGT contract unchanged.** Figures are 0.80 em at HEGT 1 and 2.189 em taller at 1000, with the top fixed. Curves keep their radius and the stroke its width at any height.
- **Licence.** The Inter derivation and its OFL file are gone. The font is MIT, like the sources.
- **Tests.** `TypeBoardTest`: measured bounds equal rendered ink within 1 px at three height/weight settings, and the times are tabular. `AdaptiveFontTest`: the contract.
- **Boards.** `renders/round11/r11-type-figures.png` and `r11-type-times.png` (9:41, 19:04, 13:24, 00:38, 23:39, 12:00).
- **Limits.** These outlines follow the owner's references by eye. They are not Apple measurements, and their aesthetic needs physical approval.

## P1 — date line

With the Apple style on, the date above the clock (`common_date`, plus `common_local_date` for an alternate calendar) now uses the system Roboto variable font at wght 600, a semibold text face. With glass on, its text is also 85% opaque, so it sits with the translucent figures. Size, position, shadow and colour choice stay Samsung's. Samsung's typeface and colour are kept per view and restored exactly when the option or the Apple style is off. The app toggle is "Data no estilo Apple", on by default. The date is not glass: at its size the material would be mostly rim and hurt legibility.

## P1 — basic controls

Refraction, Blur and Lighting intensity are at the top of the Clock page. Each edits its canonical parameter (AMPLITUDE, BLUR_SIGMA, INTENSITY) as a percentage of its default (100% = default, 0–200% in 5% steps).

- An advanced value that no slider step writes is shown as custom, with its exact percentage and physical value. Merely showing it never rewrites it.
- Legacy REFRACTION/BLUR/LIGHT levels are folded once into the physical values SystemUI already used. This applies to stored preferences, imports and undo snapshots.
- Reset and undo are atomic.
- The 18 advanced parameters stay in four groups, collapsed by default.

## Physical validation (three steps, `VALIDATION.md`)

1. Glass with Depth off, Samsung and Apple fonts, compact and expanded. Adjust the three basic controls and one advanced parameter. Expect the route indicator to show A or D with exact geometry, `CLOCK_GEOMETRY exact flatMs` short, `CLOCK_SHADOW_ONLY` on the shadow pass and no white residue when notifications arrive.
2. Depth with a well-defined subject: no stretch avoidance (`CLOCK_DEPTH_SOLVER layout=depth`) and one decision for the whole clock. In the editor, drag and resize. Expect `CLOCK_EDITOR_BOUND`, `CLOCK_EDITOR_BACKDROP frame` and `CLOCK_EDITOR_DEPTH mask`. Save, then switch Depth off: Samsung's stretch returns. Also test Depth without glass.
3. Switch wallpaper (type 0 or 7) and back without restarting SystemUI. Glass and mask recover, with no residue.

# Tenth round

Ninth-round evidence (`OULG_Clock_Round9.zip`, 288 lines):
- 55 glass requests, 55 admissions, 55 intercepted draws, all rejected `wallpaper`. There was no READY, shader or commit, and no backdrop line at all in the window.
- Ten effective adaptive-font applications.
- Depth: `capture:NoSuchMethodException`, attempts 1/3 to 3/3.

**ObjectCapture (cause and fix).**
- **Cause.** The producer asked the SDK result for `getIsCaptured()`. In the Dressroom APK's bytecode, `ObjectResult` is a Kotlin data class: its getter is `isCaptured()`, and `getIsCaptured` is only jadx's label for `component1()`.
- **Fix: `ObjectCaptureContract`.**
  - Resolves each step against the real bytecode: `ObjectCaptureProvider.getInstance(Context)`, then the `base.ObjectCapture` interface (`isObjectCaptureSupported`, `init`, `capture(Bitmap)`, `release`), `isCaptured()`, `getOutput()`/`getObjects()`, and `getObjBitmap()`/`getBoundRect()`.
  - Calls go through the interface, not the implementation class. The SDK is always released.
  - Every failure names its stage: `sdk` (missing or unsupported), `init`, `method:<class>#<names>(<params>)`, `capture`, `noSubject`, `invalidMask` (empty or full frame). Publication failures stay in `DepthSource` (`stale`, `regionSize`, binder).
- **Reference.** The Dressroom Advanced reference (`ObjectCaptureBackend.java`) was not available in this environment. The contract was read from the Dressroom APK itself.

**Producer lifecycle.**
- `produce()` exceptions now complete the request, so `working` is always reset.
- A production that never reports back is abandoned after 15 s (epoch abandon; a late result is dropped).
- Exhausted attempts are retried after an exponential pause (5 s up to 120 s), never abandoned. Attempts reset on wallpaper change and on switching the glass off and on.
- `CLOCK_PRODUCER_STATUS` (every 10 s while glass draws are rejected) reports engine, attempts, cycles, readiness, publications, last failure, and the depth producer state.
- `DepthSource`: after three failures the same identity is retried after 10 min instead of never. Wallpaper change or switching depth on starts over.

**Backdrop routes (order).**
1. **A.** Direct wallpaper: ImageEngine (`engine:*`), WallpaperManager (`manager:*`), Wallpaper Live (`live:*`).
2. **D.** `capture:belowSystemUi`: one display capture with every SystemUI window excluded (`LayerCapture`, the CaptureApi used by CaptureHub).
   - That removes the notification shade with the clock, notifications, Now Bar and media, plus the status and navigation bars. What remains on the lock screen is the wallpaper layer.
   - Taken only while the keyguard is shown and the screen interactive, once per wallpaper identity, at half resolution, then reused. Secure frames are refused.
   - Display space, origin 0. Full refraction and all 18 parameters.
   - Switching to it costs no extra capture (a size switch is announced first).
3. **B.** No texture: `samsungBlur` when Samsung's clock blur is on, else `modulePathBlur`.
   - `modulePathBlur` is Samsung's contract (`SemBlurInfo.Builder(0)`, `setBackgroundClipPath(union of getPathForBlur)`, `setRadius`) on the `lock_clock_blur` container. Counters are included, and the container's visibility is restored when it is removed.
   - The glyph draws the profile's light only (premultiplied, no fill, no refraction), so the body is never composed twice.
   - Until the body is installed the slot stays native, so no frame shows light over nothing.
4. **Native.**

`CLOCK_ROUTE tier=A|D|B|native route=… refraction=true|false` is logged on every change. `CLOCK_GLASS_MATERIAL` carries `material=refraction` or `material=rimOnly`.

Limits:
- D freezes an animated wallpaper at its capture.
- B follows the glyphs on the next draw after a movement, as Samsung's own blur does.
- C (SurfaceFlinger glyph optics) is not implemented.

# Ninth round

Eighth-round evidence:
- Build `9c2f1b4`: 60 glass requests, admissions and intercepted draws, all rejected `wallpaper`. There was no READY, shader or commit.
- The new fallback was selected (`engine=manager id=mgr:49:37:t7`), and in three generations publishing failed with `manager:animatedType7,manager:noSurface,wallpaperManager:noProjection`.
- `OULG_Wallpaper_State.txt`: the lock wallpaper (`mWhich=6`, `mWpType=7`, `contentType=layered`, crop 1442×3120, `hasCroppedObject=false`, set by Dressroom) is served by `com.samsung.android.wallpaper.live/.layered.LayeredWallpaperService`. The home wallpaper stays type 0 on SystemUI's ImageWallpaper.

**Provider audit (Samsung Wallpaper Live 2.8.78, decompiled).**
- `LayeredWallpaperService` is a `UnifiedWallpaperService`. Its engine factory (`c3.a`) builds the layered engine `f3.a` for type 7 with `contentType=layered`.
- The package's provider `com.samsung.android.wallpaper.live.provider.sepwallpaper` (`C2.a.call`) accepts platform-signed callers and answers:
  - `get_screenshot` (`which`, `user_id`, `purpose`, `image_format`) → `image_file_descriptor`. The layered engine PixelCopies its own surface for any purpose but `next`, and renders the scene afresh for `next`.
  - `get_thumbnail` (render at display size), `get_state_shot`, `get_background_region` (built from the wallpaper's `bg_region` asset) and `get_scene_id`.
- Its read permission is signature-level. SystemUI's manifest does not request it; Dressroom (system uid) does and calls `get_screenshot` itself.

**New routes.**
- `LiveBackdrop`. When the lock component is Samsung Wallpaper Live, the running engine's frame is read through `get_screenshot`, which covers only the wallpaper engine's own surface. The routes, in order, each used only if it yields opaque pixels:
  - directly from SystemUI;
  - else through Dressroom (`DepthProducer.METHOD_FRAME`, SystemUI's uid only, descriptor passed through);
  - each first with the displayed surface (dimming included), then with the engine's fresh render.
- The texture is the engine surface (1442×3120). It is placed centred on the display: offset 0.5, surface at −1, as the lock ImageEngine reported on this device. The live engine's own offsets cannot be read from SystemUI.
- `FallbackBackdrop`. Used while no ImageEngine qualifies. The source matching the active provider goes first: `LiveBackdrop` for Wallpaper Live, `ManagerBackdrop` otherwise. The other source is still tried, and only valid content counts. A registered ImageEngine always wins, so `engine:fullQuality` is kept.
- Wallpaper change: the colour event resets the provider choice, identities and attempts; the texture is rebuilt with no restart.
- Depth: when the still image is unavailable, the Dressroom producer segments the live engine's fresh render, placed on the display the same way.

| Provider | Route | Automated tests | Physical |
|---|---|---|---|
| ImageWallpaper type 0 (ImageEngine) | `engine:fullQuality` / `downScaled` | yes | validated (rounds 6–7) |
| ImageWallpaper other types, no ImageEngine | `manager:*` | yes | not yet |
| Samsung Wallpaper Live type 7 layered | `live:*` | yes (real PNG descriptors, direct refusal, three old routes failing, placement, composition, change and recovery) | not yet |
| Wallpaper Live video / gif / multipack | `live:*` (a still frame of a moving surface) | route shared with type 7 | not yet; refraction shows the frame captured at render time |
| Other third-party live wallpapers | none (`manager:animatedType`) | — | no glass |

Limits:
- The live engine's zoom during unlock is not followed: the frame is the one captured when the texture was built.
- Layered wallpapers may carry a subject layer, but this one reports `hasCroppedObject=false`. The depth mask still comes from ObjectCapture.

# Eighth round

Seventh-round evidence (`OULG_Clock_Round7_Filtered.zip`, build `fe17402`):
- 77 glass requests, 77 admissions and 77 intercepted draws, all rejected `wallpaper`. There was no `CLOCK_BACKDROP_READY`, shader or commit.
- After a SystemUI restart: `CLOCK_BACKDROP_REJECTED reason=noEngine` and `CLOCK_BACKDROP_STATE engine=none offsets=null`.
- Depth: `CLOCK_DEPTH_MASK rects=8 subject=[2,2][1439,3115]` and `CLOCK_DEPTH_LEGIBILITY hidden=100%`.
- Font: 4 + 4 `CLOCK_PRESET_REJECTED reason=fontType`, for Samsung types 503 and 814.

**Wallpaper recovery (cause and fix).**
- **Cause.**
  - Samsung's `ImageWallpaper.IntegratedEngine.onCreate` only builds an `ImageEngine` for wallpaper type 0. Types 1, 3, 4, 5 and 8 build Motion, Multipack, Animated, Gif or Video engines (decompiled DZIF SystemUI), and those never registered.
  - `LockBackdropSource.current()` returned before any route when no engine was registered.
- **New route (`ManagerBackdrop`).** It does not depend on ImageEngine and reproduces `WallpaperManagerImageSupplier.getWallpaperImage`:
  - with the `cropHints` extra (Gson `List<Rect>`): the original file, decoded at a power-of-two reduction, plus those hints;
  - otherwise the cropped bitmap with a full-image hint;
  - in both cases projected with the native `drawFrameOnCanvas` transform (`NativeProjection`): nearest-aspect hint, cover fit, rounded centring. No centre crop is assumed.
  - Animated types are refused, because their surface does not show a still image.
- **Selection.** The route is used whenever no ImageEngine qualifies. An ImageEngine that registers replaces it, so the `engine:fullQuality` route that worked before is kept.
- **Wallpaper changes.**
  - `WallpaperManager.addOnColorsChangedListener` fires on every change, whatever the engine.
  - On each change the ids are re-read, a new generation starts, attempts reset and the forView retries clear. No SystemUI restart is needed.
  - The texture identity is the lock and system wallpaper ids plus the wallpaper type, so a texture from an earlier wallpaper is never served.

**Optical profile (cause and fix).**
- **Cause.** The seventh-round screenshot shows a tube or inflated look: a 0.72 × half-stroke bevel, refraction scaled with the bevel, a wide highlight on one side and a dark band on the other.
- **References.** Your iOS 26 references show a flat slab instead: high transmission with a slight milky lift, a crisp thin specular rim on both sides, a narrow lens band at the contour, and no inner shading.
- **New `GlyphGlass.Profile`:**
  - refraction amplitude in pixels, independent of the bevel width, with a fold guard on narrow bevels;
  - specular rim with its own width (1.6 px) and a flat top, so it does not alias;
  - second specular on the edges facing away from the light;
  - shade 0.03, perceptual lift 0.06;
  - adaptive inner line on bright backdrops, for legibility;
  - backdrop blur σ 2.2 surface px;
  - depth encoded as sqrt(d), so the rim is resolved below a pixel.
- **Boards.** Variants A, B and C against the round-7 material on identical backgrounds: `renders/round8/variants-{swirl,light,dark,detail}.png`. B is shipped. The round-7 normals are kept. Rim continuity at 4×: mean second difference ~1 % of the rim swing.

**Depth.**
- `background_region` is a coarse placement region, not a silhouette, and is no longer used as a mask.
- The mask comes from Samsung ObjectCapture, run inside Dressroom, where the deepsky SDK is:
  - `DepthProducer` hooks `DressRoomProvider.call` for one private method, accepts only SystemUI's uid, and segments the lock wallpaper as projected on the display (same transform as the glass backdrop);
  - the reply is an 8-bit mask at half resolution, deflated. There are no pixels in logs.
- **SystemUI side.**
  - One request per identity (wallpaper ids, scene, display, rotation).
  - A result for a superseded identity is dropped, and a mask from another scene of the same size never applies.
  - Failures are retried with backoff, up to three times, and again right after a wallpaper change.
- **Solver.** Only `aod.k49` (the stretch clock's region provider) sees the relaxed region: native background, plus everything outside the subject, plus the top 30 % of the subject. Its cache is cleared when the flag or the mask changes.
- **Legibility.** Measured on the glyph's painted area (native outline), not on the slot box.
- **Scope.** The module's LSPosed scope now includes Dressroom (`com.samsung.android.app.dressroom`). LSPosed has to enable it once.

**Typography.** Apple style now moves every Samsung digital font type, including a downloaded font file, to the 804/805 HEGT contract. The original data is restored when switched off.

Physical validation (three steps):
1. Glass quality and motion.
2. Wallpaper change and automatic recovery.
3. Depth effect with the adaptive font.

# Seventh round

Sixth-round evidence (`OULG_Clock_Motion.log`): glass works on a still clock, with Samsung and adaptive fonts. 31 requested/admitted, 25 shader/commit, 6 `ownerOrVisibility`, 6 `distancePending`, no wallpaper/zoom/transform rejections.

**Motion (cause and fix).**
- `ownerOrVisibility` included `alpha != 1` on the slot and every ancestor. Gestures, notifications and the bottom shortcuts animate that alpha. A draw during the animation was rejected, so the slot was re-recorded with the native solid material and stayed that way until the next text change.
- Alpha no longer gates anything. The RenderNode multiplies the recorded glass by the same alpha as the native paint, so there is no double transparency and no forced opacity.
- The remaining causes log their own reason: `detached`, `visibility`, `noDisplay`, `displayId`, `displayState`, `family`, `doze`, `dozeAmount`, `mediaExpanded`, `category`, `noOwner`, `limit`, `slot`, `keyguard`. Transient reasons get up to six re-records with increasing delay.
- The shader's screen position is recorded with the display list. A slot moved by an ancestor's animated translation or scale, which does not call `onDraw`, kept the old mapping. A pre-draw listener on each glass window now compares each slot's display transform with the recorded one and re-records only the slots that moved: more than 0.25 px of translation, or any scale or rotation change. The wallpaper is not touched. Limit: an animation that runs only on the RenderThread (`RenderNodeAnimator`) bypasses pre-draw. It keeps the last mapping until its end.
- Zoom: admission still rejects glass while the wallpaper engine is zooming and visible. This round's log showed no such rejection; it stays a guard.

**Geometry interruptions.**
- `requestGeometry` used to clear the optics first, so every minute change drew the native material for the worker's ~100 ms.
- Fields are now cached per shape in an LRU of 8 MB, shared by all slots.
- After the first digit of a paint set, the other nine digits and the colon are computed in the background, so a minute change is a cache hit.
- A shape not yet computed draws flat glass: a 1×1 field deeper than any bevel, so no displacement and no rim. Another glyph's field is never reused.
- The swap is atomic, with the shader rebuilt on the next draw. Stroked slots, whose outline comes from the OEM, cannot be prewarmed. They use the cache and flat glass.
- `CLOCK_GLASS_MATERIAL` now logs `geometry=exact|cached|flat` and `repositions=`.

**Rim striations (cause and fix).**
- The field was a 3-4 chamfer, binarized at alpha 128. Chamfer isolines are octagons, so the normal snaps to eight directions, and `pow` amplified the steps.
- It is replaced by an anti-aliased Euclidean transform: signed, with edge seeds placed inside the pixel by coverage and gradient (Gustavson-Strand model), and nearest-seed ties resolved over the 3×3 neighbourhood.
- Refraction normals come from the field smoothed with σ 0.8 px. Lighting has its own low-pass normal (σ 2.2 px) in the thickness texture's G/B. The local half-stroke is smoothed with an inside-only mask.
- Lighting response: smoothstep, no `pow` cusp. Ambient adaptation uses a fixed four-tap footprint, independent of the normal.
- Measured: normal error on an analytic circle was 27.1° (chamfer), now 3.0° (refraction) and 0.7° (lighting). Rim roughness on a lit ring over a uniform backdrop (mean absolute second difference along the contour) was 3.68 levels, now 0.35, for the same rim swing (83 vs 86 levels).
- Boards: `renders/round7/cmp-*.png` (before `b27de6c` / after, same inputs): lighting only on uniform grey (2× zoom), refraction only on detail, full material on light, dark and complex backgrounds. `motion-translate-expand.png` shows 0, 0.5 px and 7.3 px translation and a 1.15 expansion.

**Clock profile.** Backdrop blur σ 7 → 4.5 surface px, so the blur is discreet. Refraction gain and bevel are unchanged. There is no tint. Refraction, blur and lighting controls are unchanged.

**Depth effect (implemented).** See `depth-feasibility.md`, section "Implementation".

Physical validation: three steps, as in the handoff `VALIDATION.md`, plus the depth toggle on a portrait wallpaper.

# Sixth round

Fifth-round evidence (`3baf9b7`): 30 glass draws were admitted and reached the body path. All were rejected `rootSize`: window 1440x3120, wallpaper surface 1442x3120 (texture 721x1560, identity matched, engine `which=7 visible=false alive=true`).

**Placement, not equal sizes.** AOSP `WallpaperController.updateWallpaperOffset` positions a wallpaper surface wider than the display at `-(int)(avail * offset + .5f)` per axis. The default LTR offset is 0, and the engine stores the same offset in `WallpaperService.Engine.mPendingX/YOffset`. Admission computes that origin and requires the placed surface to cover the window. The shader samples `(display - surfaceOrigin) * texture/surface`. Glyph-local to window (`transformMatrixToGlobal`) to display (root location on screen) is composed explicitly. Unreadable offsets reject as `placementUnknown`; a real gap rejects as `coverage`. Geometry is logged on every verdict change in `CLOCK_BACKDROP_STATE`: display, root position and size, surface origin and size, texture size, offsets. This follows AOSP. Samsung's WMS could still differ, which only the device can show.

**Post-admission audit.**
- `textLength` was a silent return and is now logged.
- `forView` retries are bounded to three per reason and generation, so there is no 400 ms invalidation loop.
- `CLOCK_GLASS_MATERIAL` is logged when the shader is positioned. `CLOCK_DRAW_COMMIT mode=2` still only follows a replaced Paint reaching the recorder call.
- Build identity: `CLOCK_LOADER_RESOLVED ... build=<commit>`, and the version name ends in `+g<commit>`.

**Material.** The bevel follows the local stroke half-width (steepest-ascent thickness map), not a global median. Every styling term is gated by `lit`. The additive veil is gone, so blacks stay black. Host renders with identical backgrounds are in `renders/material-*.png`: native fill, `3baf9b7`, this round, and controls without refraction, without lighting and with an unblurred backdrop.

**Typography.** The round-4/5 font wrote hmtx lsb = 0, so every figure sat at the left of its advance (the left-shifted clock). Outlines are now centred with equal side bearings. Following the owner's KWGT "iOS Reflection" reference (geometry only), the revised font has: a narrow footless 1 (0.72 advance), open 4/6/9 with straight stems (Inter ss01), and own circular colon dots centred on the measured digit box. The HEGT contract is unchanged. Boards: `renders/type-board.png` (before/after, min/mid/max, weights) and `renders/type-board-reflection.png` (against the reference). Limits: Inter's flat terminals remain where the reference has rounded stem ends; widths do not adapt; this is not SF Pro and not a claim of iOS parity.

Physical validation: three steps, as in the handoff `VALIDATION.md`.

# Fifth round

Fourth-round evidence (`4cbbe53`): with Samsung clock blur on, 30 fill draws committed, 30 glass draws were rejected `nativeBlur`, and 2 backdrops were ready. With blur and adaptive colour off, 15 glass draws were admitted and reached the body path. The backdrop was ready three times (`engine:fullQuality`, 1442x3120 to 721x1560 HARDWARE), but `forView` rejected it each time with `engineHidden`, so there was no commit.

- **Validity vs producer.** `mIsEngineAlive` is the ImageEngine lifecycle (onCreate to onDestroy). `isVisible` is the WallpaperService window state. Neither tells whether a published texture still shows the displayed wallpaper. `LockBackdropSource.admission` now accepts a frame when all of these hold: the selected engine is alive; the wallpaper identity (WallpaperManager lock/system ids and flags) and native state (dim, colour decor, type) match the frame; there is no keyguard zoom on a visible engine; the display is primary and unrotated; root size equals surface size. Visibility is reported in `CLOCK_BACKDROP_STATE`, with `visible`, `alive`, `preview`, `which`, the selected and frame engines, the generation and the verdict, but it no longer rejects. While a re-render runs, the last texture is served only if its identity is unchanged.
- **Engine selection.** Preview engines (picker and editor) and destroyed engines are never selected. A hidden engine never displaces a visible one. Destroying the selected engine falls back to the remaining live lock engine.
- **Re-invalidation.** A rejection schedules a clock invalidation 400 ms later. Engine visibility changes and every toggle invalidate every digit slot seen so far, not only the slots admitted earlier. That earlier restriction is the likely cause of the intermittent fill.
- **Samsung blur.** ClockBlurManager (cq0) draws the body at alpha 127 over a SemBlurInfo host that blurs the wallpaper through the same glyph paths. Glass now draws the body copy opaque, which replaces that material inside the glyph. No Samsung setting or view is changed: with glass off or not composable, the native blur and alpha return on the next frame.
- **Fill colour.** The diagnostic fill is now saturated magenta.

Steps for this round: (1) glass with Samsung clock blur off; (2) glass with Samsung clock blur on, with adaptive colour left as you use it; (3) glass with the adaptive font. Expect `CLOCK_BACKDROP_READY`, `CLOCK_BACKDROP_STATE ... verdict=admitted`, then `CLOCK_SHADER_APPLIED mode=2 ... nativeBlur=replaced|none` and `CLOCK_DRAW_COMMIT`.

The adaptive font logged `requestedHegt=false applied=wght:700`: Samsung sent no HEGT for that clock (no stretched heights). Expansion is verified on the host and still has to be confirmed on a stretched clock.

# Fourth round

Third-round evidence (`5106b85`): fill and the font preset confirmed on device; 20 glass requests admitted and routed to the body primitive, all rejected `reason=wallpaper`, with no `CLOCK_BACKDROP_*` event.

## Backdrop (cause and fix)

Decompiled SystemUI 17 `ImageEngine`:

- `drawFrameOnCanvas(Canvas, long, Rect, Bitmap, ArrayList, float)` draws to the surface when the canvas is null and into the given canvas otherwise. The earlier adapter only copied a frame from inside the surface-draw hook, and only if glass was already on at that moment. A wallpaper drawn before glass was enabled was never published. The adapter also silently refused down-scaled sources (`scale != 1`), non-sRGB images and colour-decor filters.
- `useBitmap` recycles the full-quality source right after the draw, so a bitmap reference kept from the hook is not a usable backdrop.
- `WallpaperAnimator.mCurrentScale` is 0 until the first keyguard transition. `forView` treated 0 as a zoom and rejected every draw.

`LockBackdropSource` (producer model from WaEnhancerX Community: epoch per wallpaper key, one worker, stale completions dropped, bounded retries) now asks for the texture whenever glass needs it. Routes:

1. The engine draws its own frame into a module canvas: `drawFrameOnCanvas` on the in-memory down-scaled source, else `drawFullQualityFrame` (Samsung's screenshot path). Crop hint, cover fit, colour decor and dim are native.
2. A copy of the wallpaper surface buffer only.
3. WallpaperManager image replayed with the crop hints and source scale observed from the engine's last surface draw. Without an observation it stays unavailable; no centre crop is assumed.

The texture is half the surface resolution with the exact aspect, Gaussian-blurred once (sigma 7 px) over the whole wallpaper and uploaded as a hardware bitmap. Rejections are logged as `CLOCK_BACKDROP_REJECTED stage=publish|forView reason=... gen=... route=...`; success as `CLOCK_BACKDROP_READY route=... gen=...`.

## Material

`GlyphGlass`: the bevel follows the glyph's own stroke (0.72 x median ridge half-width, 1.5–30 px), the Snell shift of a quarter-circle bevel (ior 1.5, gain 2.2, about 0.46 x bevel at peak; previously a fixed 0.55 px), per-channel dispersion, screen-space light from the upper left with luminance-adaptive rim, Fresnel and thickness shadow. Counters are distance seeds, so inner edges bend too.

## Apple-style Adaptive Clock

The adaptive switch now draws **OULG Adaptive Clock**: tabular digits and the case colon of Inter (SIL OFL 1.1), rescaled and given a HEGT axis that reproduces the 804/805 contract measured on `9_One_Stretch_Clock_H.ttf`. Digits are 0.80 em at HEGT 1 and grow 2.189 em downward at 1000, linearly, with the top fixed. Height is inserted only in bands crossed by narrow steep strokes, so bars, bowls and terminals keep their shape and the stem width does not change. Colon dots stay centred. Samsung's data is moved to 804/805 (from 0/800–802) so its p35 converter computes HEGT, and the font is swapped after `ClockNonePaddingTextView.i()` with the exact variation string Samsung built. Measurement and drawing use the same Typeface. It is an Apple-inspired design built from an open font, not SF Pro.

## Physical steps

Start with every clock flag off. Collection commands are in the handoff `VALIDATION.md`.

| Step | Action | Expected evidence |
| --- | --- | --- |
| T01_GLASS | Glass on only, detailed static lock wallpaper, Samsung clock blur off. Horizontal normal, stretch, vertical; lock/unlock; toggle glass while locked. | `CLOCK_BACKDROP_READY route=engine:...` without a wallpaper change, then per slot `CLOCK_SHADER_APPLIED mode=2` and `CLOCK_DRAW_COMMIT`. Visible refraction at the glyph edges, lit upper-left rims, wallpaper aligned behind the digits. |
| T02_ADAPTIVE | Adaptive on only, any stock stretch font. Change the heights in the editor (manual) and leave automatic expansion on. Toggle off. | `CLOCK_PRESET_SELECTED ... font=OULGAdaptiveClock`, `CLOCK_PRESET_RENDER_APPLIED effective=true bytes=... crc=... applied=wght:...,HEGT:...`. Wide Apple-style digits that stretch per slot. Off: `CLOCK_PRESET_RESTORED ... adaptiveSlots=0`. |
| T03_BOTH | Adaptive and glass on together. | Both chains on the same slots. Glass bevel follows the tall strokes. |

Known limits: the native shadow pass still paints a solid body under the material, so edges can show a faint rim of the text colour. Wide-gamut wallpapers are converted to the sRGB texture. Host tests use Robolectric hwui/Skia, not the device GPU. Animated clocks, the editor, AOD glass and P3/HDR stay native. The PR stays in draft.

## Round 16f — branco a cada wake (wallpaper sem sceneId, Depth off)

Evidência (log do dono, 09:08): wallpaper `LayeredWallpaperService` tipo 7, `sceneId=null`. Tokens
`w17`→`w18` em 3 s, `epochAdvanced=true` em todo wake, `CLOCK_BACKDROP_REJECTED forView rendering`,
rota `native/bodyPending` → B → D com `firstRefraction` 804–853 ms. O round 13 só congela o epoch
para tipos conhecidos não-rotativos, mas o tipo era lido apenas pelo produtor de Depth ou por captura
"unsettled". Com Depth desligado o tipo ficava desconhecido para sempre.

Correção: `CaptureBackdrop.drawNative` lê o tipo em toda captura (worker) e `ManagerBackdrop`
registra o tipo que já lê. (Um aumento do cache recente para coleção de 4 fotos foi revertido: o
dono testou com foto única, sem evidência de rotação.)
O primeiro wake após reinício do SystemUI ainda captura (tipo desconhecido até a primeira captura).

Reteste: Depth off e on, wallpaper tipo 7; esperar `CLOCK_SCENE` estável entre wakes e
`CLOCK_WAKE_LATENCY tier=D` no segundo wake em diante.
