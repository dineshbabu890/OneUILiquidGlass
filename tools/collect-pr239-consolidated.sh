#!/data/data/com.termux/files/usr/bin/sh
# OneUILiquidGlass PR #239 — final consolidated physical validation collector (SF v0.55.0, WP1-WP4).
#
# One run, one installed build. Termux, root (su). Every phase is driven by Enter; 'p' + Enter skips
# a phase; inside a phase 'c' + Enter takes a lossless snapshot (bounded). Diagnostic phases run with
# debug.oulg.trace=1 and the compositor crossfade diagnostic on; benchmark phases run with both off
# and no tracing, logcat filter or screen capture during the measured cycles. Every property touched
# is restored on exit (normal, error or Ctrl-C). Root uptime marks bracket each phase in the logs.
# Output: /sdcard/Download/OULG_PR239_FINAL_<ts>.tar.gz, kept <= 29 MB (dumps, then extra PNGs, are
# dropped first). Screens can show personal content: use only the synthetic notifications this script
# posts, and do not publish the raw archive.
#
# Usage: sh collect-pr239-consolidated.sh

set -u

TS="$(date +%Y%m%d_%H%M%S)"
NAME="OULG_PR239_FINAL_${TS}"
OUT="/sdcard/Download/${NAME}"
ARCHIVE="/sdcard/Download/${NAME}.tar.gz"
LIMIT_BYTES=$((29 * 1024 * 1024))
SNAP_MAX=4
PKG="io.github.igorcv88.oneuiliquidglass"
TAGS="OULG:I OULG_SF:I OULG_MARK:I"
mkdir -p "$OUT" || { echo "cannot write $OUT"; exit 1; }

root() { su -c "$*"; }

# ---------------------------------------------------------------- properties (snapshot + restore)
PROPS="debug.oulg.trace debug.oulg.sf.xfadediag debug.oulg.previewqsdefer debug.oulg.shadeinkonly debug.oulg.shadeexcept debug.oulg.qsdeopt"
for p in $PROPS; do
    echo "$p=$(getprop "$p")" >> "$OUT/props-orig.txt"
done
RESTORED=0
restore_props() {
    [ "$RESTORED" = 1 ] && return
    RESTORED=1
    [ -n "${LPID:-}" ] && kill "$LPID" 2>/dev/null
    while IFS= read -r line; do
        k="${line%%=*}"; v="${line#*=}"
        root "setprop $k '$v'" 2>/dev/null
    done < "$OUT/props-orig.txt"
    echo "[restore] properties restored: $(tr '\n' ' ' < "$OUT/props-orig.txt")"
}
trap 'restore_props; exit 130' INT TERM
trap restore_props EXIT

# ---------------------------------------------------------------- helpers
uptime_s() { cut -d ' ' -f 1 /proc/uptime; }
mark() {
    # Boot-time seconds (= SystemClock.elapsedRealtime, the OULG log's t=) and a logcat line.
    u="$(uptime_s)"
    echo "$1 $2 boottime=$u wall=$(date -Iseconds)" >> "$OUT/marks.txt"
    root "log -t OULG_MARK '$1 $2 boottime=$u'" 2>/dev/null
}

identity() {
    f="$1"
    {
        echo "=== $(date -Iseconds) boottime=$(uptime_s)"
        apk="$(root "pm path $PKG" 2>/dev/null | head -n 1 | sed 's/^package://')"
        echo "apk_path=$apk"
        echo "apk_sha256=$(root "sha256sum '$apk'" 2>/dev/null | cut -d ' ' -f 1)"
        root "dumpsys package $PKG" 2>/dev/null | grep -m 2 -E "versionCode|versionName"
        echo "sf_build=$(root 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)"
        echo "sf_health=$(root 'cat /data/misc/surfaceflinger/oulg_health' 2>/dev/null | tr '\n' ' ')"
        echo "sf_xfade=$(root 'cat /data/misc/surfaceflinger/oulg_xfade' 2>/dev/null)"
        echo "sf_pid=$(root 'pidof surfaceflinger')"
        echo "sysui_pid=$(root 'pidof com.android.systemui')"
        echo "sf.optics=$(getprop debug.oulg.sf.optics)"
        echo "sf.clear=$(getprop debug.oulg.sf.clear)"
        echo "sf.qsxfade=$(getprop debug.oulg.sf.qsxfade)"
        for p in $PROPS; do echo "$p=$(getprop "$p")"; done
        echo "refresh=$(root 'dumpsys display' 2>/dev/null | grep -m 1 -oE 'mRefreshRate=[0-9.]+|renderFrameRate [0-9.]+')"
        echo "peak_refresh=$(settings get system peak_refresh_rate 2>/dev/null)"
        root "dumpsys thermalservice" 2>/dev/null | grep -m 1 "Thermal Status"
        root "dumpsys battery" 2>/dev/null | grep -m 1 temperature
    } > "$f"
}

snapshot() {
    dir="$1"
    mkdir -p "$dir"
    mark SNAP "$dir"
    root "screencap -p '$dir/screen.png'" 2>/dev/null
    root "dumpsys SurfaceFlinger" > "$dir/sf.txt" 2>/dev/null
    grep -E "BlurRegion|blurRadius|cornerRadius|NotificationShade" "$dir/sf.txt" > "$dir/blur-regions.txt" 2>/dev/null
}

ask() {
    # $1 id, $2 instruction. Returns 1 when skipped.
    echo ""
    echo "================================================================"
    echo "PHASE $1"
    echo "$2"
    printf "[Enter] start  |  p + [Enter] skip > "
    read -r a
    case "$a" in p|P) echo "SKIPPED $1" >> "$OUT/phases.txt"; return 1 ;; esac
    return 0
}

run_until_enter() {
    # $1 id. 'c' takes a snapshot (at most SNAP_MAX per phase), Enter ends.
    n=0
    while :; do
        printf "  doing %s ... c + [Enter] snapshot (%d/%d), [Enter] done > " "$1" "$n" "$SNAP_MAX"
        read -r a
        case "$a" in
            c|C)
                if [ "$n" -ge "$SNAP_MAX" ]; then echo "  snapshot limit reached"; continue; fi
                n=$((n + 1))
                snapshot "$OUT/$1/snap-$n"
                echo "  snapshot $n saved" ;;
            *) break ;;
        esac
    done
}

diag_phase() {
    # $1 id, $2 instruction: logcat of the module and compositor only, between marks.
    ask "$1" "$2" || return 0
    mkdir -p "$OUT/$1"
    root "logcat -c" 2>/dev/null
    mark BEGIN "$1"
    root "logcat -v threadtime -v uptime -s $TAGS" > "$OUT/$1/logcat.txt" 2>/dev/null &
    LPID=$!
    run_until_enter "$1"
    mark END "$1"
    sleep 1
    kill "$LPID" 2>/dev/null; LPID=""
    echo "DONE $1" >> "$OUT/phases.txt"
}

bench_phase() {
    # $1 id, $2 instruction: no tracing, no logcat filter running; framestats + per-thread CPU.
    ask "$1" "$2" || return 0
    mkdir -p "$OUT/$1"
    identity "$OUT/$1/identity-start.txt"
    sysui="$(root 'pidof com.android.systemui')"
    root "dumpsys gfxinfo com.android.systemui reset" >/dev/null 2>&1
    root "cat /proc/$sysui/task/*/stat" > "$OUT/$1/threads-start.txt" 2>/dev/null
    mark BEGIN "$1"
    echo "  run the 5 cycles now, then [Enter]"
    read -r _
    mark END "$1"
    root "cat /proc/$sysui/task/*/stat" > "$OUT/$1/threads-end.txt" 2>/dev/null
    root "dumpsys gfxinfo com.android.systemui framestats" > "$OUT/$1/framestats.txt" 2>/dev/null
    root "dumpsys gfxinfo com.android.systemui" 2>/dev/null | grep -E "Total frames|Janky|percentile" > "$OUT/$1/gfx-summary.txt"
    identity "$OUT/$1/identity-end.txt"
    echo "DONE $1" >> "$OUT/phases.txt"
}

post_synthetic() {
    # Synthetic notifications only (no personal content). Long text = two lines of secondary text.
    for i in 1 2 3 4; do
        root "cmd notification post -S bigtext -t 'OULG teste $i' oulg_pr239_$i 'Texto sintetico de validacao, linha secundaria $i para contraste'" >/dev/null 2>&1
    done
    echo "  4 synthetic notifications posted (tags oulg_pr239_1..4); dismiss them by hand at the end."
}

# ---------------------------------------------------------------- preflight
echo "OneUILiquidGlass PR #239 final collector -> $OUT"
root "id" 2>/dev/null | grep -q "uid=0" || { echo "root (su) required"; exit 1; }
identity "$OUT/identity-before.txt"
cat "$OUT/identity-before.txt"
PRE="$OUT/preflight.txt"
{
    sf_pid="$(root 'pidof surfaceflinger')"
    xf="$(root 'cat /data/misc/surfaceflinger/oulg_xfade' 2>/dev/null)"
    build="$(root 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)"
    ok=1
    case "$build" in v0.55.0/*) echo "OK sf build $build" ;; *) echo "FAIL sf build is '$build' (expected v0.55.0/...)"; ok=0 ;; esac
    [ "$(getprop debug.oulg.sf.optics)" = 30 ] && echo "OK optics 30" || { echo "FAIL optics=$(getprop debug.oulg.sf.optics)"; ok=0; }
    case "$(getprop debug.oulg.sf.clear)" in *tm:2*) echo "OK tm:2 (fine exceptional gain negotiated)" ;; *) echo "WARN no tm:2: exceptional gain stays off" ;; esac
    case "$xf" in *"installed=1"*"pid=$sf_pid"*) echo "OK crossfade diagnostic hooks in SF pid $sf_pid" ;;
        *) echo "WARN crossfade diagnostic not installed in this SF pid ($xf): SF_XFADE_* will be absent";;
    esac
    free="$(df /sdcard 2>/dev/null | awk 'NR==2 {print $4}')"
    echo "free_kb=$free"
    echo "ready=$ok"
} > "$PRE"
cat "$PRE"
if ! grep -q "installed=1" "$OUT/identity-before.txt"; then
    cat <<'EOF'

To capture SF_XFADE (WP2), debug.oulg.sf.xfadediag must exist when SurfaceFlinger starts. Answer y to
set it now (value 0), then use the app's compositor restart once and come back; any other key goes on
without it.
EOF
    printf "set debug.oulg.sf.xfadediag=0 and wait for the compositor restart? [y/N] > "
    read -r a
    if [ "$a" = y ] || [ "$a" = Y ]; then
        root "setprop debug.oulg.sf.xfadediag 0"
        echo "Restart the compositor from the app now, then [Enter]."
        read -r _
        identity "$OUT/identity-after-restart.txt"
        grep sf_xfade "$OUT/identity-after-restart.txt"
    fi
fi
grep -q "ready=1" "$PRE" || { printf "Preflight not ready (see above). Continue anyway? [y/N] > "; read -r a; [ "$a" = y ] || exit 2; }

# ---------------------------------------------------------------- A: diagnostics (trace on)
root "setprop debug.oulg.trace 1"
root "setprop debug.oulg.sf.xfadediag 1"
diag_phase DIAG_QS_GRID "QS grid: expand slowly past the middle, reverse, expand to the end, 3 times. Snapshot (c) at the
normal and the end states. Checks: no milky centre, SF_XFADE_DRAW/SUM k values, SF_XFADE_LINK, one region."
diag_phase DIAG_QS_POPUPS "QS pop-ups: Wi-Fi, Bluetooth, brightness, volume; open and close each twice. Also swipe QS<->Shade
laterally 3 times. Checks: QS_RIM_SUMMARY draw>0 and recompose counters, no double outline, no 0-radius flash."
root "setprop debug.oulg.sf.xfadediag 0"
echo ""
echo "Synthetic notifications for the Shade phases:"
post_synthetic
diag_phase DIAG_SHADE_DARK "Shade over a DARK wallpaper/app: open, scroll the stack, close; 3 times. Snapshot once open."
diag_phase DIAG_SHADE_MIXED "Shade over a MIXED backdrop (light top, dark bottom, e.g. a web page with a dark band). Open, hold
3 s, scroll so a card crosses the boundary, close; 3 times. Snapshot at rest. Checks: SHADE_INK_DECISION one polarity,
SHADE_INK_CORRECTION only on the deficient card, residual reported, no flicker."
diag_phase DIAG_SHADE_BRIGHT "Shade over a BRIGHT backdrop: open, scroll, close; 3 times. Snapshot once open."
diag_phase DIAG_SHADE_LOCK "Lockscreen -> pull down the Shade -> unlock with the Shade open; 3 times. Checks: material and
polarity kept through the transition, ink state reset on close."
diag_phase DIAG_CAPTURE "Capture classes: open/close Shade 5x, QS 5x, then leave 15 s idle. Checks: CAPTURE_STATS class=A/P/L,
P observedHz <= 8, deferred and maxLateMs bounded, classIdle flushes."

# ---------------------------------------------------------------- B: benchmarks (trace off)
root "setprop debug.oulg.trace 0"
root "setprop debug.oulg.sf.xfadediag 0"
sleep 2
bench_phase BENCH_GRID "QS grid: 5 full expand/collapse cycles (no pop-ups)."
bench_phase BENCH_QS "QS pop-ups: Wi-Fi and Bluetooth, open/close, 5 cycles."
bench_phase BENCH_SHADE "Shade: open, scroll, close, 5 cycles (mixed backdrop)."

# ---------------------------------------------------------------- summary
identity "$OUT/identity-final.txt"
S="$OUT/summary.txt"
{
    echo "phases: $(tr '\n' ' ' < "$OUT/phases.txt" 2>/dev/null)"
    for d in "$OUT"/DIAG_*; do
        [ -f "$d/logcat.txt" ] || continue
        l="$d/logcat.txt"
        echo "== $(basename "$d")"
        for e in SHADE_INK_DECISION SHADE_INK_SAMPLE SHADE_INK_CORRECTION QS_RIM_SUMMARY QS_RIM_CONTROL CAPTURE_STATS \
                 SF_XFADE_LINK SF_XFADE_DRAW SF_XFADE_SUM SF_XFADE_DIAG PANEL_STRUCT SHADE_SPATIAL TextPlate; do
            n="$(grep -c "$e" "$l" 2>/dev/null)"
            [ "${n:-0}" -gt 0 ] && echo "  $e=$n"
        done
        grep -m 3 "SF_XFADE_SUM" "$l" | sed 's/^/  /'
        grep "QS_RIM_SUMMARY" "$l" | tail -n 2 | sed 's/^/  /'
        grep "CAPTURE_STATS" "$l" | tail -n 3 | sed 's/^/  /'
        grep -E "SHADE_INK_(DECISION|CORRECTION)" "$l" | tail -n 4 | sed 's/^/  /'
    done
    for d in "$OUT"/BENCH_*; do
        [ -f "$d/gfx-summary.txt" ] || continue
        echo "== $(basename "$d")"; sed 's/^/  /' "$d/gfx-summary.txt"
    done
} > "$S"
cat "$S"

# ---------------------------------------------------------------- bounded archive
size_of() { du -sk "$OUT" | awk '{print $1 * 1024}'; }
if [ "$(size_of)" -gt "$LIMIT_BYTES" ]; then
    find "$OUT" -name sf.txt -delete
    echo "trimmed: full SF dumps removed (blur-regions kept)" >> "$S"
fi
if [ "$(size_of)" -gt "$LIMIT_BYTES" ]; then
    find "$OUT" -path '*snap-[2-9]*' -name screen.png -delete
    echo "trimmed: only the first PNG per phase kept" >> "$S"
fi
tar -czf "$ARCHIVE" -C /sdcard/Download "$NAME"
bytes="$(wc -c < "$ARCHIVE")"
echo "archive: $ARCHIVE ($bytes bytes)"
[ "$bytes" -le "$LIMIT_BYTES" ] || echo "WARNING: archive above 29 MB; send summary.txt and logcats only."
