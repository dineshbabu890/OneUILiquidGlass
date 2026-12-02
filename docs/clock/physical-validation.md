# Physical validation on SM-S938B DZIF

Keep the production APK at hand and check LSPosed recovery before enabling the preview. Use the signed APK from the PR's temporary Actions artifact. Check its SHA-256 against the signing job. Install as an update in Android's installer or in Termux with `su -c 'pm install -r "/sdcard/Download/OneUILiquidGlass-PR…-signed.apk"'` using the actual filename. Keep the existing SystemUI scope. Leave all four new switches off for the baseline.

## Collect metadata in Termux

Run this in one session and stop it with Ctrl+C before archiving.

```sh
termux-setup-storage
OUT="$HOME/storage/downloads/OULG_Clock_Physical_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT"
printf '%s\n' "$OUT" > "$HOME/.oulg_clock_test_dir"
su -c 'logcat -T 1 -v threadtime -s OULG_CLOCK:V OULG_TEST:I' | tee "$OUT/clock-runtime.log"
```

In another session, mark each action with an ID below. Append your pass/fail result, screenshot timestamps if any, and toggle values to `results.txt`.

```sh
OUT="$(cat "$HOME/.oulg_clock_test_dir")"
mark() {
  case "$1" in T[0-9][0-9]_BEGIN|T[0-9][0-9]_END) ;; *) return 2;; esac
  su -c "log -t OULG_TEST '$1'"
  printf '%s %s\n' "$(date -Iseconds)" "$1" >> "$OUT/markers.txt"
}
mark T01_BEGIN
# Do the steps associated with T01.
mark T01_END
```

| ID | Action and observable result |
| --- | --- |
| T01 | All switches off. Lock/unlock, AOD and editor look as before. |
| T02 | Outline diagnostic on, other clock switches off. Standard horizontal outline follows contours, including 0/6/8/9 counters and colon. |
| T03 | Minute rollover, 12/24 h and font weight changes. Verify native dimensions and absence of stale outlines or digits. |
| T04 | Record each stock digital font separately. Note exact fallbacks with and without the OEM blur/gradient. |
| T05 | Test native manual stretch at min/mid/max and native adaptive per-slot height on horizontal. |
| T06 | Switch to vertical/stacked and repeat T02/T05. Check no extra digit or clipping. |
| T07 | Disable outline. Use fill diagnostic alone. Confirm one glyph draw, then clear it and check immediate native restoration. |
| T08 | Use a synthetic static stripe/checkerboard lock wallpaper on the primary display. Enable glass with native blur off. Wait for an image redraw or restart SystemUI using the existing workflow. Verify source alignment, refraction and blur through the contour. |
| T09 | Compare light, dark and saturated solid wallpapers. Report tint, flash and edge/body differences. The preview uses a single material. |
| T10 | Switch to depth/subject fit. Verify original order or native fallback. |
| T11 | Show notifications, expand media, exercise Now Bar. Check available clock area and unrelated materials. |
| T12 | Repeated AOD→lock→AOD, wake, fingerprint and swipe. Check for ghosts or residual glass. |
| T13 | Resize/move/change style in editor. Cancel and reopen. The editor uses native drawing in this preview. |
| T14 | Apply and reopen, then change wallpaper profile. Compare native persistence and scene isolation. |
| T15 | Select a stock stretch font, enable Rounded Adaptive Clock, recreate the clock by returning from editor or restart SystemUI. Compare weighting and native height adjustment with glass off and on. |
| T16 | Disable the adaptive preset and recreate the clock. See native font/width restored and confirm editor selection stayed the same. |
| T17 | Change to live/video wallpaper and back to still. Check fallback and fresh source on return. |
| T18 | Change locale/font scale and portrait orientation. Check formatting, layout and safe fallback. |
| T19 | Restart SystemUI safely with switches off first, then repeat with glass on. Confirm scope and defaults. |
| T20 | Disable glass during a transition, then in the editor. Check recovery on next visible draw. |
| T21 | Exercise existing P3/HDR behavior. Verify no change on other surfaces. |
| T22 | Compare 120 Hz baseline/optical jank, p50/p95/p99, idle and AOD with matched settings. |
| T23 | Analog/world/calendar/module/ClockFace/motion use native rendering. |
| T24 | Compare QS, notifications, Now Bar, cards, toasts and their approved optical edges. |

`CLOCK_DRAW_COMMIT glass` confirms a draw transaction. `CLOCK_BACKDROP_READY staticEngine` confirms source eligibility at publication. `CLOCK_FALLBACK_NATIVE wallpaper` is expected while the source or wallpaper animation makes the current frame unsuitable. These events establish software state. Report visual observations independently.

For timing, first check availability on this build with `su -c 'perfetto --query' | grep -F android.surfaceflinger.frametimeline`. If present, record one 15-second sample per repeated baseline and optical run. A trace includes system frame metadata. Inspect it before sharing.

```sh
OUT="$(cat "$HOME/.oulg_clock_test_dir")"
cat <<'TRACE' | su -c "perfetto --txt -c - -o '$OUT/clock-frame-timeline.pftrace'"
buffers { size_kb: 8192 fill_policy: RING_BUFFER }
data_sources { config { name: "android.surfaceflinger.frametimeline" } }
duration_ms: 15000
TRACE
```

Disable clock switches to roll back. If SystemUI fails before the app can open, disable the module in LSPosed using the recovery route already tested for the device and restart SystemUI once. Existing repository procedure, only after saving current work and when required for provider recreation, uses `su -c 'kill $(pidof com.android.systemui)'`. No SurfaceFlinger restart is needed. Stop log capture before packaging, inspect the contents and zip the metadata you intend to share.
