# PR 230 after the bc0f0c43ed physical capture

## Evidence and limits

The 463-frame run produced 119 janky frames (25.70%) and 111 Slow UI thread events. The 293-frame run at a0598c933b produced 76 (25.94%) and 73 respectively. The sequences differed and the newer run lost optical coverage. This is not evidence of a performance improvement.

The source comparison shows a deterministic alpha regression. a0598c933b preserved the product of the first 48 ancestor alpha values. bc0f0c43ed returned NaN at the same cutoff, and the caller converted that to zero. The patch preserves the bounded product and only caches complete suffixes within the caller's remaining depth budget. Depth-limit hits are counted. The physical capture cannot tell how often that cutoff was reached. In session 8, incompatible or detached nodes clearly dominated, because compatibleRebinds and parkedTags were zero.

The 47 invalid-radius events are a separate geometry path. A zero corner request minus the measured outline inset explains the logged -4 px. The patch accepts a measured, matching Compose rounded clip as a fallback for invalid corner requests, without guessing a radius. The previously approved popup inset alignment is unchanged.

Brightness and Sound were selected as separate roles in the same opening, but only Sound is established by the first region (1320x1260, radius 102 px, alpha 255). AGSL previously depended on a radius written by the SF draw, which only runs after the host fade, slider suppression and alpha checks. Each draw path now resolves the current owning node's rounded clip independently. This removes a code-level order dependency. No event identifies the exact failing Brightness clip during the skipped second stage.

Stage 03 contains no material-style or text swaps. The trace has 188 optical revisions, 900 body updates and 35 layer updates. In generation 23 two captures 24 ms apart changed body weight from .188 to .180 without a material-style change. The configured hold threshold is .05, but sameOptics includes raw capture values and previously reset that hold on any difference. The hold now survives equivalent material class and tuning within the same opening. Backdrop color and luminance can still legitimately update; the precise final visible flicker is not uniquely attributable from the log.

## Dialog discovery

The supplied screenshot shows a separate Bluetooth scanning and selection window over a dimmed app. In the available SystemUI DEX the Bluetooth adapter state receiver launches com.samsung.settings.bluetooth.scandialog.LAUNCH via startActivityAsUser. WifiUtils defines com.android.settings.WIFI_DIALOG. Neither the screenshot nor that DEX proves the actual DZIF target class or verifies that the equivalent tile path uses the Wi-Fi action. A Settings-process discovery probe reports the exact action, Activity, window type, background, outline bounds, clipping and dim once on pre-draw. ActivityTaskManager logs can independently identify the resolved component. There is no AlertDialog hook or connectivity material mutation. Package Installer, charging and call coverage are unchanged.

## Four manual checks

Run tools/collect-pr230-regression-followup.sh. It writes the script and archive to Download. Use Enter at each boundary. Settings must be in LSPosed scope to get the optional window discovery event. The QS performance run keeps trace off; the Shade stage temporarily enables it, and the script restores the prior property on exit. Confirm restoration of QS optics before interpreting frame deltas.
