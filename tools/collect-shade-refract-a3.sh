#!/data/data/com.termux/files/usr/bin/bash
# Shade refraction, stage A3 (docs/shade-refraction.md, "Stage A3"): the filtering paths compared.
# Three manual stages in one run, plus an optional fourth run after a restart you do yourself; each
# stage starts and ends with Enter. No interaction timers and no touches: where captures must match
# across conditions the script opens and closes the shade itself (`cmd statusbar expand-notifications`
# / `collapse`) with fixed settle waits. It never restarts SurfaceFlinger or the userspace.
#
# Written, and restored on exit: the module's live switches debug.oulg.shaderefract,
# debug.oulg.shaderefractradius, debug.oulg.shaderefractdiag, debug.oulg.trace and, for the cost
# decomposition of stage 02 only, debug.oulg.semradius (card regions at 40 px with no refraction).
# Nothing else is changed: shadelightglass, shadebodylift, panelblurcap, paneldim are only read.
#
# Requirements, done by you beforehand: the APK of this PR installed, its compositor v0.49.0
# (optics 28) active, and  su -c 'setprop debug.oulg.sf.shaderefract 1'  with debug.oulg.sf.srfilter
# unset or 0, followed by the usual userspace restart, so that debug.oulg.sf.clear reports o:28, sr:1
# and rf:0. Leave debug.oulg.trace at 0 (this round measures cost; no bind trace is needed: the
# execution path was proven in A2).
#
#   bash /storage/emulated/0/Download/collect-shade-refract-a3.sh        stages 01-03 (native filter)
#   bash /storage/emulated/0/Download/collect-shade-refract-a3.sh disc   stage 04 (optional): first
#       su -c 'setprop debug.oulg.sf.srfilter 1', restart the userspace, check rf:1, then run this.
#       Afterwards set debug.oulg.sf.srfilter back to 0 (or clear it) and restart again.
set -euo pipefail
download=/storage/emulated/0/Download
mode=${1:-native}
name="OULG_SHADE_REFRACT_A3_${mode^^}_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
keep() { su -c "getprop $1"; }
trace=$(keep debug.oulg.trace)
switch=$(keep debug.oulg.shaderefract)
radius=$(keep debug.oulg.shaderefractradius)
diag=$(keep debug.oulg.shaderefractdiag)
semradius=$(keep debug.oulg.semradius)
rec=
cleanup() {
    if [[ -n "$rec" ]]; then su -c 'pkill -2 screenrecord' || true; fi
    su -c 'cmd statusbar collapse' > /dev/null 2>&1 || true
    su -c "setprop debug.oulg.trace '$trace'" || true
    su -c "setprop debug.oulg.shaderefract '$switch'" || true
    su -c "setprop debug.oulg.shaderefractradius '$radius'" || true
    su -c "setprop debug.oulg.shaderefractdiag '$diag'" || true
    su -c "setprop debug.oulg.semradius '$semradius'" || true
    rm -rf "$work"
}
trap cleanup EXIT
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi

{
    printf 'mode=%s\n' "$mode"
    su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode='
    for prop in debug.oulg.sf.optics debug.oulg.sf.clear debug.oulg.sfrefract \
                debug.oulg.shaderefract debug.oulg.shaderefractdiag debug.oulg.shaderefractradius \
                debug.oulg.sf.shaderefract debug.oulg.sf.srfilter debug.oulg.sf.srband debug.oulg.sf.sramp \
                debug.oulg.sf.srbody debug.oulg.sf.sredge debug.oulg.sf.srcore debug.oulg.sf.srdim \
                debug.oulg.sf.srlight debug.oulg.panelblurcap debug.oulg.paneldim debug.oulg.semradius \
                debug.oulg.shadetone debug.oulg.shadelightglass debug.oulg.shadebodylift debug.oulg.trace; do
        printf '%s=%s\n' "$prop" "$(keep $prop)"
    done
    su -c 'getprop | grep -E "oulg_build|oulg_health"' || true
    su -c 'wm size; wm density'
} > "$work/identity.txt"
su -c "logcat -d -b all" | grep -E 'OULG_SF' | grep -E 'SF_BUILD|OPTICS|SHADE_REFRACT|CLEAR|traceOn|REWRITE' | tail -200 \
    > "$work/00_compositor.log" || true
clear_state=$(keep debug.oulg.sf.clear)
optics=$(sed -n 's/.*,o:\([0-9]*\),.*/\1/p' <<< ",$clear_state,")
filter=$(sed -n 's/.*,rf:\([0-9]*\),.*/\1/p' <<< ",$clear_state,")
case ",$clear_state," in *,sr:1,*) ;; *) optics=0 ;; esac
want_filter=0; [[ "$mode" == disc ]] && want_filter=1
if [[ -z "$optics" || "$optics" -lt 28 || "$filter" != "$want_filter" ]]; then
    printf '%s\n' "O compositor não está no estado deste modo (debug.oulg.sf.clear='$clear_state')." \
        "Esperado: o:28 ou maior, sr:1 e rf:$want_filter. Ajuste debug.oulg.sf.shaderefract/srfilter," \
        "reinicie o userspace e rode de novo."
    cp "$work/identity.txt" "$download/${name}_preflight.txt"; exit 1
fi

# Restores a property to what it was; an empty original is written as empty and a refusal is ignored.
put() { su -c "setprop $1 '$2'" > /dev/null 2>&1 || true; }
stamp=
start_log() { stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"'); }
save_log() { su -c "logcat -d -T '$stamp' -s OULG:I OULG_SF:I" > "$work/$1.log" || true; }
# One condition, set live: off | plain40 (card regions at 40 px, no refraction) | auto | <radius>.
condition() {
    case "$1" in
        off)     put debug.oulg.semradius "$semradius"; su -c 'setprop debug.oulg.shaderefract 0' ;;
        plain40) su -c 'setprop debug.oulg.shaderefract 0'; su -c 'setprop debug.oulg.semradius 40' ;;
        auto)    put debug.oulg.semradius "$semradius"; su -c 'setprop debug.oulg.shaderefractradius 0'
                 su -c 'setprop debug.oulg.shaderefract 1' ;;
        *)       put debug.oulg.semradius "$semradius"; su -c "setprop debug.oulg.shaderefractradius $1"
                 su -c 'setprop debug.oulg.shaderefract 1' ;;
    esac
    sleep 1
}
# One controlled snapshot: open, settle (panel ramp ~80 ms, policy sample 900 ms), screen and
# SurfaceFlinger state (blur regions and their radii) while open, close.
snapshot() {
    su -c 'cmd statusbar expand-notifications' > /dev/null
    sleep 2
    su -c "screencap -p /data/local/tmp/oulg_$1.png"
    su -c "cat /data/local/tmp/oulg_$1.png" > "$work/$1.png"
    su -c "rm -f /data/local/tmp/oulg_$1.png"
    su -c 'dumpsys SurfaceFlinger' > "$work/${1}_sf.txt"
    su -c 'cmd statusbar collapse' > /dev/null
    sleep 1
}
video_start() {
    if [[ "$1" == v ]]; then
        su -c "screenrecord --size 720x1560 --bit-rate 2500000 --time-limit 170 /data/local/tmp/oulg_$2.mp4" > /dev/null 2>&1 &
        rec=$!
    fi
}
video_end() {
    if [[ -n "$rec" ]]; then
        su -c 'pkill -2 screenrecord' || true
        wait "$rec" 2>/dev/null || true
        rec=
        sleep 1
        su -c "cat /data/local/tmp/oulg_$1.mp4" > "$work/$1.mp4" || true
        su -c "rm -f /data/local/tmp/oulg_$1.mp4" || true
    fi
}
# One measured block: the same five openings, SystemUI gfxinfo and SurfaceFlinger timestats reset
# before and dumped after, so every block stands alone.
block() {
    condition "$2"
    su -c 'dumpsys gfxinfo com.android.systemui reset' > /dev/null
    su -c 'dumpsys SurfaceFlinger --timestats -disable -clear' > /dev/null 2>&1 || true
    su -c 'dumpsys SurfaceFlinger --timestats -enable' > /dev/null 2>&1 || true
    for _ in 1 2 3 4 5; do
        su -c 'cmd statusbar expand-notifications' > /dev/null
        sleep 2
        su -c 'cmd statusbar collapse' > /dev/null
        sleep 1.5
    done
    su -c 'dumpsys gfxinfo com.android.systemui framestats' > "$work/$1_gfx.txt"
    su -c 'dumpsys SurfaceFlinger --timestats -dump' > "$work/$1_sftimestats.txt" 2>&1 || true
    su -c 'dumpsys SurfaceFlinger --timestats -disable' > /dev/null 2>&1 || true
    summarize "$1" "$2"
}
# First (global) value of each counter; the per-layer sections repeat the names further down.
summarize() {
    local g="$work/$1_gfx.txt" s="$work/$1_sftimestats.txt"
    first() { grep -m1 -E "$1" "$2" | sed 's/.*[:=] *//' || true; }
    printf '%-14s %-8s frames=%s gpu50=%s gpu90=%s gpu95=%s gpu99=%s slowUI=%s slowDraw=%s | sf frames=%s missed=%s client=%s frame=%s re=%s\n' \
        "$1" "$2" "$(first '^Total frames rendered' "$g")" "$(first '^50th gpu' "$g")" "$(first '^90th gpu' "$g")" \
        "$(first '^95th gpu' "$g")" "$(first '^99th gpu' "$g")" "$(first '^Number Slow UI thread' "$g")" \
        "$(first '^Number Slow issue draw' "$g")" "$(first '^totalFrames' "$s")" "$(first '^missedFrames' "$s")" \
        "$(first '^clientCompositionFrames' "$s")" "$(first '^averageFrameDuration' "$s")" \
        "$(first '^averageRenderEngineTiming' "$s")" >> "$work/summary.txt"
}

su -c 'setprop debug.oulg.trace 0'
su -c 'setprop debug.oulg.shaderefractdiag 0'

if [[ "$mode" == disc ]]; then
    printf '\n== 04_disc ==\n%s\n%s\n' \
        'Filtragem do A2 (B-spline + disco de 32 amostras, região 12 px). Deixe na tela o MESMO app parado' \
        'das etapas 01/02. O script captura e mede sozinho; não toque na tela.'
    printf '%s\n' 'Enter para iniciar.'
    read -r
    start_log
    condition auto; snapshot 04_disc_on
    condition off; snapshot 04_disc_off
    for round in 1 2; do
        block "04_r${round}_off" off
        block "04_r${round}_disc" auto
    done
    save_log 04_disc
else
    printf '\n== 01_paths ==\n%s\n%s\n%s\n' \
        'Comparação visual dos caminhos. Abra um app PARADO com estruturas grandes, transições de cor,' \
        'linhas e objetos reconhecíveis (foto ou página) e deixe-o na tela. O script abre a central sozinho' \
        'em: sem refração, nativa no raio do painel (auto), 24 px, 12 px, e uma vez com o diagnóstico (só resolução).'
    printf '%s\n' 'Enter para iniciar (v + Enter: com vídeo da comparação manual ao final).'
    read -r want
    start_log
    condition off;  snapshot 01_off
    condition auto; snapshot 01_auto
    condition 24;   snapshot 01_r24
    condition 12;   snapshot 01_r12
    condition auto; su -c 'setprop debug.oulg.shaderefractdiag 1'; sleep 1
    snapshot 01_auto_diag
    su -c 'setprop debug.oulg.shaderefractdiag 0'; sleep 1
    printf '%s\n' 'Comparação manual: abra a central e compare. Cada Enter (no Termux) passa à próxima condição:' \
        'sem refração -> auto -> 24 px -> 12 px -> sem refração ... ; f + Enter encerra a etapa.'
    video_start "$want" 01_paths
    conditions=(off auto 24 12)
    i=0
    while :; do
        c=${conditions[$((i % 4))]}
        condition "$c"
        printf '%s %s\n' "$(su -c 'date "+%H:%M:%S.%3N"')" "$c" >> "$work/01_paths_sequence.txt"
        printf 'Condição: %s\n' "$c"
        read -r key
        [[ "$key" == f ]] && break
        i=$((i + 1))
    done
    video_end 01_paths
    save_log 01_paths

    printf '\n== 02_cost ==\n%s\n%s\n' \
        'Desempenho controlado, sem trace, o MESMO app parado. Quatro condições alternadas duas vezes, cinco' \
        'aberturas cada: sem refração, regiões de 40 px sem refração (semradius 40, restaurado ao final), nativa auto, nativa 12 px.'
    printf '%s\n' 'Enter para iniciar (cerca de 3 minutos; não toque na tela).'
    read -r
    start_log
    for round in 1 2; do
        block "02_r${round}_off" off
        block "02_r${round}_plain40" plain40
        block "02_r${round}_auto" auto
        block "02_r${round}_r12" 12
    done
    condition off
    save_log 02_cost

    printf '\n== 03_moving ==\n%s\n%s\n' \
        'Conteúdo em movimento: deixe um vídeo tocando (ou um feed rolando) atrás. Refração nativa, raio auto.' \
        'Abra a central, role, expanda e recolha um grupo, feche. Repita duas vezes; observe estabilidade e contraste.'
    printf '%s\n' 'Enter para iniciar (v + Enter: com vídeo).'
    read -r want
    condition auto
    start_log
    su -c 'dumpsys gfxinfo com.android.systemui reset' > /dev/null
    su -c 'dumpsys SurfaceFlinger --timestats -disable -clear' > /dev/null 2>&1 || true
    su -c 'dumpsys SurfaceFlinger --timestats -enable' > /dev/null 2>&1 || true
    video_start "$want" 03_moving
    printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar a etapa.'
    read -r
    video_end 03_moving
    su -c 'dumpsys gfxinfo com.android.systemui framestats' > "$work/03_moving_gfx.txt"
    su -c 'dumpsys SurfaceFlinger --timestats -dump' > "$work/03_moving_sftimestats.txt" 2>&1 || true
    su -c 'dumpsys SurfaceFlinger --timestats -disable' > /dev/null 2>&1 || true
    summarize 03_moving auto
    save_log 03_moving
fi

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
[[ -f "$work/summary.txt" ]] && cat "$work/summary.txt"
