#!/data/data/com.termux/files/usr/bin/sh
# OneUILiquidGlass — Shade contrast (PR240 R5): physical validation of one build (one collector).
#
# Termux, root (su). PREREQUISITE: the R5 compositor (SF v0.58.0, sf.clear tm:5) installed by you from
# the app, and SurfaceFlinger restarted BY YOU beforehand; this script never restarts anything. With a
# tm:4 compositor the run is still valid for polarity, timing and owners (lifts only, no reduction);
# without tm:4/tm:5 every correction stays identity.
#
# Stages (three; the opening count is read from the log, never from a Termux return):
#   GOV_DARK_INK  gov.br where the stack decides BLACK ink over dark cards: 2 openings with the group
#                 collapsed, then 2 where you EXPAND the group once the shade is still (one of them:
#                 collapse it again before closing). The expansion is SystemUI's own setUserExpanded.
#   GOV_LIGHT_INK gov.br where the stack decides WHITE ink and some cards sit over a very light area:
#                 2 openings still, then 2 where you expand the group and SCROLL the stack a little.
#   CONTROL       HOME (3 openings), then SoundCloud with the player (2 openings), in the same stage.
# No timers that end a stage, no restart. Per stage: [Enter] here, switch to the app, do ALL the
# openings of the stage there WITHOUT coming back to Termux, then come back and 'f' + [Enter]. 'c' +
# [Enter] arms ONE screenshot taken 8 s later (switch to the app and open the shade meanwhile); at most
# 2 per stage.
#
# R2 method (validated): no background logcat (it failed in R1), no 'logcat -c', no compositor or
# SystemUI restart, no optical property changed. Each stage writes a BEGIN and an END marker to the
# log buffer; after END the buffer is dumped ONCE ('logcat -d') and the lines between the two markers
# are kept (OULG tags only). Both markers and the dump's exit code are checked and recorded. Java
# trace (debug.oulg.trace) is set to 1 during the stages and restored on any exit; the native trace is
# not touched. Clocks: the OULG line prefix 't=' is elapsedRealtime (ms) and is the ONE clock the timing
# summary uses; 'up='/'captured='/'requested=' inside a line are uptime (ms), compared only with each
# other; logcat's own column is wall time.
#
# Output: /storage/emulated/0/Download/OULG_SHADE_CONTRAST_R5_<ts>.tar.gz (kept under ~30 MB). The
# screenshots and logs can show personal content: keep the archive private, never attach it to a PR.
#
# Usage: sh collect-shade-contrast-final.sh

set -u

TS="$(date +%Y%m%d_%H%M%S)"
NAME="OULG_SHADE_CONTRAST_R5_${TS}"
BASE="/storage/emulated/0/Download"
OUT="${BASE}/${NAME}"
ARCHIVE="${BASE}/${NAME}.tar.gz"
LIMIT_BYTES=$((29 * 1024 * 1024))
SNAP_MAX=2
PKG="io.github.igorcv88.oneuiliquidglass"
mkdir -p "$OUT" || { echo "cannot write $OUT"; exit 1; }

root() { su -c "$*"; }

# ---------------------------------------------------------------- trace property (snapshot + restore)
ORIG_TRACE="$(getprop debug.oulg.trace)"
echo "debug.oulg.trace=${ORIG_TRACE}" > "$OUT/props-orig.txt"
RESTORED=0
restore() {
    [ "$RESTORED" = 1 ] && return
    RESTORED=1
    root "setprop debug.oulg.trace '${ORIG_TRACE}'" 2>/dev/null
    echo "[restore] debug.oulg.trace='${ORIG_TRACE}' (now '$(getprop debug.oulg.trace)')"
}
trap 'restore; exit 130' INT TERM
trap restore EXIT

uptime_s() { cut -d ' ' -f 1 /proc/uptime; }
pid_start() { root "cut -d ' ' -f 22 /proc/$1/stat" 2>/dev/null; }

identity() {
    {
        echo "=== $(date -Iseconds) boottime=$(uptime_s)"
        apk="$(root "pm path $PKG" 2>/dev/null | head -n 1 | sed 's/^package://')"
        echo "apk_sha256=$(root "sha256sum '$apk'" 2>/dev/null | cut -d ' ' -f 1)"
        root "dumpsys package $PKG" 2>/dev/null | grep -m 2 -E "versionCode|versionName" | sed 's/^ *//'
        echo "sf_build=$(root 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)"
        echo "sf_health=$(root 'cat /data/misc/surfaceflinger/oulg_health' 2>/dev/null | tr '\n' ' ')"
        sf="$(root 'pidof surfaceflinger')"; ui="$(root 'pidof com.android.systemui')"
        echo "sf_pid=$sf sf_start=$(pid_start "$sf")"
        echo "sysui_pid=$ui sysui_start=$(pid_start "$ui")"
        for p in debug.oulg.sf.optics debug.oulg.sf.clear debug.oulg.trace debug.oulg.shadeinkonly \
                 debug.oulg.shadeexcept debug.oulg.shadeinkprefer debug.oulg.shadelightadapt debug.oulg.shadesample \
                 debug.oulg.shaderefract debug.oulg.sf.srstruct; do
            echo "$p=$(getprop "$p")"
        done
        echo "density=$(wm density 2>/dev/null | tr '\n' ' ') size=$(wm size 2>/dev/null | tr '\n' ' ')"
    } > "$1"
}

mark() {
    # $1 BEGIN|END, $2 stage. The marker goes to the same buffer the dump reads.
    u="$(uptime_s)"
    echo "$1 $2 boottime=$u wall=$(date -Iseconds)" >> "$OUT/marks.txt"
    root "log -t OULG_MARK 'OULG_FINAL_$1 $2 $TS boottime=$u'" 2>/dev/null
}

extract() {
    # $1 stage: one dump of the buffer, the lines between this stage's markers, OULG tags only.
    d="$OUT/$1"
    root "logcat -d -v threadtime -b main,system" > "$d/buffer.tmp" 2>/dev/null
    rc=$?
    awk -v b="OULG_FINAL_BEGIN $1 $TS" -v e="OULG_FINAL_END $1 $TS" '
        index($0, b) { on = 1; begin = 1 }
        on && ($0 ~ / OULG/ ) { print }
        index($0, e) { on = 0; end = 1 }
        END { print "markers begin=" (begin ? 1 : 0) " end=" (end ? 1 : 0) > "/dev/stderr" }
    ' "$d/buffer.tmp" > "$d/oulg.txt" 2> "$d/markers.txt"
    rm -f "$d/buffer.tmp"
    echo "dump_rc=$rc" >> "$d/markers.txt"
    echo "lines=$(wc -l < "$d/oulg.txt")" >> "$d/markers.txt"
    grep -q "begin=1 end=1" "$d/markers.txt" || echo "WARN: markers incomplete for $1 (buffer rolled over?)" | tee -a "$d/markers.txt"
}

summary() {
    # $1 stage: per generation, compact facts from the stage's own lines (no notification text):
    # the opening marker it belongs to, the APPLIED ink of each decision (candidate= is what the
    # policy would pick from that sample, not what is drawn), plan reason, evidence population, the
    # projection error per row once the stack was still, the cross-opening memory (match reason at
    # the decision, ink endorsed by resting evidence, ink stored at close) and the correction reasons.
    f="$OUT/$1/oulg.txt"
    {
        echo "== $1"
        awk '
            function gen() { match($0, /generation=[0-9]+/); return substr($0, RSTART + 11, RLENGTH - 11) }
            function val(k,   r) { if (match($0, " " k "=[^ ]+")) { r = substr($0, RSTART + length(k) + 2, RLENGTH - length(k) - 2); return r } return "-" }
            /event=SHADE_OPEN_BEGIN/ { g = gen(); if (!(g in gens)) { order[++ng] = g; at[g] = "#" ng } gens[g] = 1 }
            /event=SHADE_INK_DECISION/ {
                g = gen(); dec[g]++
                if (match($0, /evidence=\[.*\] memory=/)) ev[g] = substr($0, RSTART + 10, RLENGTH - 19)
                if (match($0, /memory=\[.*\] endorsed=/)) mem[g] = substr($0, RSTART + 8, RLENGTH - 19)
                if (!(g in first)) {
                    first[g] = val("applied"); fresh[g] = val("fresh")
                    if (match($0, /hold=\[[^]]*\]/)) hold[g] = substr($0, RSTART + 6, RLENGTH - 7)
                    if (match($0, /scene=\[[^]]*\]/)) scene[g] = substr($0, RSTART + 7, RLENGTH - 8)
                    if (match($0, /tones=\[[^]]*\]/)) tones[g] = substr($0, RSTART + 7, RLENGTH - 8)
                    if (match($0, /admission=\[[^]]*\]/)) adm[g] = substr($0, RSTART + 11, RLENGTH - 12)
                    toe[g] = val("expo") " places=" val("places") " projDy=" val("projDy") " early=" val("early")
                    if (match($0, /owners=\[[^]]*\]/)) own[g] = substr($0, RSTART + 8, RLENGTH - 9)
                }
                seq[g] = seq[g] " " val("applied") "@" val("tFromOpen") "ms(" val("cause") ",plan=" val("plan") ",early=" val("earlyDraws") ")"
                if (val("cause") !~ /^opening/) rev[g]++
            }
            /event=SHADE_INK_SAMPLE/ {
                g = gen(); smp[g]++
                if (/revision:pending/) pend[g]++
                last[g] = "applied=" val("applied") " candidate=" val("candidate") " note=" val("note") " revisions=" val("revisions") " exceptions=" val("exceptions")
                n = split($0, parts, /\//)
                for (i = 1; i <= n; i++) if (parts[i] ~ /^(unreachable(:expo|:dim)?|mild:dim|notRobust:dim|dim|legible|gain|expo|noDarken|noSample|notMeasured|noGlass|pending|retry[0-9]|unstable|confirmed|released|adjusted|early|waitingSecond|transport|revisionPending|unreliable|imperceptible|committed:[a-zA-Z]+)/) { sub(/[];].*$/, "", parts[i]); why[g, parts[i]]++; whys[g] = 1 }
            }
            /event=SHADE_INK_SAMPLE/ { endo[gen()] = val("endorsed") }
            /event=SHADE_INK_MEMORY/ { g = gen(); stored[g] = val("stored") "/units=" val("units") "/" val("lattice") }
            /event=SHADE_STACK_PROJECTION/ {
                g = gen(); proj[g] = val("worstDy") " section=" val("section") " place=" val("place")
                if (match($0, /sections=[^] ]+/)) proj[g] = proj[g] " " substr($0, RSTART, RLENGTH)
            }
            /event=SHADE_INK_CORRECTION/ && !/ to=1\.000/ { corr[gen()]++; curves[gen()] = curves[gen()] " " val("curve") "/" val("enc") "/" val("via") "/" val("handoff") "/sent=" val("sent") }
            /event=SHADE_INK_NEWROW/ { nr[gen()] = nr[gen()] " " val("row") "#" val("attempt") ":" val("plan") "(age=" val("ageMs") ")" }
            /event=SHADE_INK_OWNER/ { ho[gen()] = ho[gen()] " " val("own") ":" val("owner") ":" val("note") ":" val("drawn") "->" val("target") }
            /event=SHADE_INK_CAPTURE/ { cap[gen()] = cap[gen()] " " val("reason") ":" val("state") (val("latencyMs") == "-" ? "" : "/" val("latencyMs") "ms") }
            /callback=setUserExpanded/ { if (ng > 0) exp_[order[ng]]++ }
            END {
                p = ""; flips = 0; prev = ""
                for (j = 1; j <= ng; j++) {
                    f1 = (order[j] in first) ? first[order[j]] : "-"
                    p = p " " f1
                    if (prev != "" && f1 != "-" && f1 != prev) flips++
                    if (f1 != "-") prev = f1
                }
                printf "first-decision ink per opening:%s  (changes between successive openings: %d)\n", p, flips
                for (j = 1; j <= ng; j++) {
                    g = order[j]
                    r = ""
                    for (k in why) { split(k, kk, SUBSEP); if (kk[1] == g) r = r " " kk[2] "=" why[k] }
                    printf "gen=%s opening=%s expansions=%d decisions=%d revisions=%d samples=%d pendingSamples=%d correctionsEntered=%d projWorstDy=%s\n  owners=[%s] newRows=%s\n  handoffs=%s\n  captures=%s\n  fresh=%s admission=[%s] hold=[%s] expo=%s\n  scene=[%s]\n  tones=[%s]\n  seq=%s\n  evidence=%s\n  memory=%s endorsed=%s stored=%s\n  last: %s\n  reasons:%s\n  curves:%s\n",
                        g, at[g] == "" ? "?" : at[g], exp_[g], dec[g], rev[g], smp[g], pend[g], corr[g], (g in proj) ? proj[g] : "-",
                        own[g], (g in nr) ? nr[g] : "-", (g in ho) ? ho[g] : "-", (g in cap) ? cap[g] : "-", fresh[g], adm[g], hold[g], toe[g], scene[g], tones[g], seq[g], ev[g],
                        (g in mem) ? mem[g] : "-", (g in endo) ? endo[g] : "-", (g in stored) ? stored[g] : "-", last[g], r, curves[g]
                }
            }' "$f"
        # Timing, all on the OULG line prefix t= (elapsedRealtime ms), from the opening: per glass
        # (background view id) its first visible frame, its first eligible ink route, its first
        # non-identity encoded value (enc: L lift / D reduction + slot) with the owner it drew for, the
        # last value it was sent, and dt = correction - visible (<= 0: on or before the first frame).
        awk '
            function v(k,   r) { if (match($0, " " k "=[^ ]+")) return substr($0, RSTART + length(k) + 2, RLENGTH - length(k) - 2); return "" }
            /event=SHADE_OPEN_BEGIN/ { g = v("generation"); open[g] = v("t") }
            /event=FIRST_VISIBLE_MATERIAL/ { k = v("generation") "/" v("viewId"); if (!(k in vis)) vis[k] = v("t") }
            /event=SHADE_INK_CORRECTION/ {
                k = v("generation") "/" v("viewId"); fin[k] = v("enc"); fat[k] = v("t"); fown[k] = v("owner")
                if (!/ to=1\.000/ && !(k in cor)) { cor[k] = v("t"); enc[k] = v("enc"); via[k] = v("via"); own[k] = v("row") ">" v("owner"); hand[k] = v("handoff") }
            }
            END {
                for (k in fin) {
                    split(k, a, "/")
                    o = (a[1] in open) ? open[a[1]] : ""
                    printf "  timing gen=%s view=%s visible=%s correction=%s dt=%s enc=%s via=%s owner=%s handoff=%s final=%s@%s(%s)\n", a[1], a[2],
                        (k in vis && o != "") ? vis[k] - o : "?", (k in cor && o != "") ? cor[k] - o : "-",
                        (k in vis && k in cor) ? cor[k] - vis[k] : "-", (k in cor) ? enc[k] : "-", (k in cor) ? via[k] : "-",
                        (k in cor) ? own[k] : "-", (k in cor) ? hand[k] : "-", fin[k], (o != "") ? fat[k] - o : "?", fown[k]
                }
            }' "$f" | sort
        echo "SHADE_INK_ROUTE (first eligible frame per glass): $(grep -c 'event=SHADE_INK_ROUTE' "$f")"
        echo "panelDim!=0: $(grep -c 'panelDim=0\.[0-9]*[1-9]' "$f")"
        echo "MEDIA_INK changes: $(grep -c 'event=MEDIA_INK' "$f")"
    } >> "$OUT/summary.txt"
}

ask() {
    echo ""
    echo "================================================================"
    echo "STAGE $1"
    echo "$2"
    printf "[Enter] start  |  p + [Enter] skip > "
    read -r a
    case "$a" in p|P) echo "SKIPPED $1" >> "$OUT/stages.txt"; return 1 ;; esac
    return 0
}

stage() {
    # $1 id, $2 instruction.
    ask "$1" "$2" || return 0
    mkdir -p "$OUT/$1"
    identity "$OUT/$1/identity-begin.txt"
    mark BEGIN "$1"
    n=0
    echo "  Switch to the app now and do all the openings of this stage there; come back only to end it."
    while :; do
        printf "  %s: c = screenshot in 8 s (%d/%d), f = end > " "$1" "$n" "$SNAP_MAX"
        read -r a
        case "$a" in
            c|C)
                if [ "$n" -ge "$SNAP_MAX" ]; then echo "  screenshot limit reached"; continue; fi
                n=$((n + 1))
                echo "screenshot $n armed boottime=$(uptime_s) wall=$(date -Iseconds) delay=8s" >> "$OUT/$1/screens.txt"
                ( sleep 8; root "screencap -p '$OUT/$1/screen-$n.png'" 2>/dev/null ) &
                echo "  screenshot $n in 8 s: switch to the app and open the shade" ;;
            f|F) break ;;
            *) echo "  (only c or f here; the openings are counted from the log)" ;;
        esac
    done
    wait
    mark END "$1"
    sleep 1
    identity "$OUT/$1/identity-end.txt"
    extract "$1"
    summary "$1"
    echo "DONE $1" >> "$OUT/stages.txt"
}

# ---------------------------------------------------------------- preflight
echo "OneUILiquidGlass Shade contrast final collector -> $OUT"
root "id" 2>/dev/null | grep -q "uid=0" || { echo "root (su) required"; exit 1; }
identity "$OUT/identity-before.txt"
cat "$OUT/identity-before.txt"
case "$(getprop debug.oulg.sf.clear)" in
    *tm:5*) echo "OK tm:5 present (lift and reduction can be carried)";;
    *tm:4*) echo "NOTE tm:4: lifts only, no reduction (install v0.58.0 and restart SF yourself)";;
    *tm:2*|*tm:3*) echo "NOTE tm:2/tm:3: no whole-card exposure (install v0.58.0 and restart SF yourself)";;
    *) echo "NOTE no tm:2-5: every correction stays identity (expected fallback: foreground only)";; esac
case "$(root 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)" in
    v0.58.0/*) echo "OK sf build v0.58.0";;
    *) echo "NOTE sf build is not v0.58.0: the R5 compositor is not running";; esac
root "setprop debug.oulg.trace 1"
echo "debug.oulg.trace=1 for the stages (restored on exit)."

cat <<'EOF'

Protocol, for each stage: press [Enter] here, switch to the app, open the shade, keep it still about
3 s, close it; repeat for the stage's openings WITHOUT returning to Termux. Then come back, 'f' +
[Enter]. Do not switch apps while the shade is moving. Arm a screenshot ('c') for anything wrong (wrong
ink, a flip after opening, a dark cloud in the middle of a card, a card that lightens visibly AFTER it
appeared, a milky/whitened card).
Expected (references, not rules per app):
  GOV_DARK_INK : black from the first appearance (no flip); light cards untouched; dark cards lighter
                 and less saturated (a pale, not neon, tint; whole card, edge included) on the first
                 frame. Expanding a group: a child keeps the group's value until its own plan, then
                 moves once (handoff=held/sameTarget/transferred); never a flash to native and back.
  GOV_LIGHT_INK: white from the first appearance; a card whose white text is practically invisible
                 over a very light area turns darker as a whole (dim:x/sN, no black veil); every
                 other card untouched. Scrolling does not change the ink.
  CONTROL      : HOME white, native glass, NO correction (its mild deficits stay identity);
                 SoundCloud white on every opening, the player unchanged.
EOF

stage GOV_DARK_INK "gov.br with black ink over dark cards. Four openings: 2 collapsed, then 2 expanding the group (one collapses it again)."
stage GOV_LIGHT_INK "gov.br with white ink and a very light area under some cards. Four openings: 2 still, then 2 expanding the group and scrolling a little."
stage CONTROL "HOME (reference wallpaper): 3 openings; then SoundCloud with the player: 2 openings. Same stage, no Termux in between."

# ---------------------------------------------------------------- package
identity "$OUT/identity-after.txt"
for f in "$OUT/identity-before.txt" "$OUT/identity-after.txt"; do grep -E "pid=|apk_sha256" "$f"; done > "$OUT/provenance-check.txt"
cat "$OUT/summary.txt" 2>/dev/null
tar -czf "$ARCHIVE" -C "$BASE" "$NAME" 2>/dev/null
size="$(wc -c < "$ARCHIVE" 2>/dev/null || echo 0)"
if [ "$size" -gt "$LIMIT_BYTES" ]; then
    echo "archive ${size} bytes > limit: dropping screenshots beyond the first per stage"
    find "$OUT" -name 'screen-2.png' -delete
    tar -czf "$ARCHIVE" -C "$BASE" "$NAME" 2>/dev/null
fi
echo ""
echo "Saved: $ARCHIVE ($(wc -c < "$ARCHIVE") bytes). Folder kept: $OUT"
echo "Press Enter to finish (trace is restored on exit)."
read -r _
