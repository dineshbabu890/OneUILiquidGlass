#!/data/data/com.termux/files/usr/bin/bash
# Shade refraction, stage A2 (docs/shade-refraction.md, "Stage A2"): four manual stages, each started
# and ended with Enter. No interaction timers and no touches: where a capture must be identical across
# conditions (01 proof, 02/03 controlled comparison) the script opens and closes the shade itself with
# `cmd statusbar expand-notifications` / `collapse`, waits a fixed settle and captures. Never restarts
# SurfaceFlinger or the userspace. The only properties written are the module's live switches
# debug.oulg.shaderefract, debug.oulg.shaderefractdiag and debug.oulg.trace, all restored on exit.
# Optional per-stage video (v + Enter) in stages 01 and 04, 720 px wide, ended with Enter.
#
# Requirements, done by you beforehand: the APK of this PR installed, its compositor v0.48.0 (optics 27)
# active, and
#   su -c 'setprop debug.oulg.sf.shaderefract 1'  (and, for the compositor's own per-draw bind trace,
#   su -c 'setprop debug.oulg.trace 1' too)  followed by the usual userspace restart,
# so that debug.oulg.sf.clear reports o:27 and sr:1. Without both the script stops before any stage.
# shadelightglass=0.06 and shadebodylift=0.10 are read, not changed: keep them for comparability.
# Run from Termux:  bash /storage/emulated/0/Download/collect-shade-refract-a2.sh
set -euo pipefail
download=/storage/emulated/0/Download
name="OULG_SHADE_REFRACT_A2_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trace=$(su -c 'getprop debug.oulg.trace')
switch=$(su -c 'getprop debug.oulg.shaderefract')
diag=$(su -c 'getprop debug.oulg.shaderefractdiag')
rec=
cleanup() {
    if [[ -n "$rec" ]]; then su -c 'pkill -2 screenrecord' || true; fi
    su -c 'cmd statusbar collapse' > /dev/null 2>&1 || true
    su -c "setprop debug.oulg.trace '$trace'" || true
    su -c "setprop debug.oulg.shaderefract '$switch'" || true
    su -c "setprop debug.oulg.shaderefractdiag '$diag'" || true
    rm -rf "$work"
}
trap cleanup EXIT
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi

{
    su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode='
    for prop in debug.oulg.sf.optics debug.oulg.sf.clear debug.oulg.sfrefract \
                debug.oulg.shaderefract debug.oulg.shaderefractdiag debug.oulg.shaderefractradius \
                debug.oulg.sf.shaderefract debug.oulg.sf.srband debug.oulg.sf.sramp debug.oulg.sf.srbody \
                debug.oulg.sf.sredge debug.oulg.sf.srcore debug.oulg.sf.srdim debug.oulg.sf.srlight \
                debug.oulg.panelblurcap debug.oulg.paneldim debug.oulg.semradius debug.oulg.shadetone \
                debug.oulg.shadelightglass debug.oulg.shadebodylift debug.oulg.trace; do
        printf '%s=%s\n' "$prop" "$(su -c "getprop $prop")"
    done
    su -c 'getprop | grep -E "oulg_build|oulg_health"' || true
    su -c 'wm size; wm density'
} > "$work/identity.txt"
# The compositor logs its build, optics and compiled programs once, at its start: read the whole buffer.
su -c "logcat -d -b all" | grep -E 'OULG_SF' | grep -E 'SF_BUILD|OPTICS|SHADE_REFRACT|CLEAR|SF_LIFT|traceOn|REWRITE' | tail -200 \
    > "$work/00_compositor.log" || true
clear_state=$(su -c 'getprop debug.oulg.sf.clear')
optics=$(sed -n 's/.*,o:\([0-9]*\),.*/\1/p' <<< ",$clear_state,")
case ",$clear_state," in
    *,sr:1,*) ;;
    *) optics=0 ;;
esac
if [[ -z "$optics" || "$optics" -lt 27 ]]; then
    printf '%s\n' "O compositor não confirma o material refrativo com optics 27 (debug.oulg.sf.clear='$clear_state')." \
        "Instale o compositor deste PR, defina debug.oulg.sf.shaderefract=1, reinicie o userspace e rode de novo."
    cp "$work/identity.txt" "$download/${name}_preflight.txt"; exit 1
fi

stamp=
start_log() { stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"'); }
save_log() { su -c "logcat -d -T '$stamp' -s OULG:I OULG_SF:I" > "$work/$1.log" || true; }
# One controlled shade snapshot: open, settle (panel blur ramp ~80 ms, policy sample 900 ms), capture
# the screen and SurfaceFlinger's layer/HWC state while open, close.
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
# Fixed workload for the controlled comparison: the same eight openings in both conditions.
workload() {
    su -c 'dumpsys gfxinfo com.android.systemui reset' > /dev/null
    su -c 'dumpsys SurfaceFlinger --timestats -disable -clear' > /dev/null 2>&1 || true
    su -c 'dumpsys SurfaceFlinger --timestats -enable' > /dev/null 2>&1 || true
    for _ in 1 2 3 4 5 6 7 8; do
        su -c 'cmd statusbar expand-notifications' > /dev/null
        sleep 2
        su -c 'cmd statusbar collapse' > /dev/null
        sleep 1.5
    done
    su -c 'dumpsys gfxinfo com.android.systemui framestats' > "$work/${1}_gfx.txt"
    su -c 'dumpsys SurfaceFlinger --timestats -dump' > "$work/${1}_sftimestats.txt" 2>&1 || true
    su -c 'dumpsys SurfaceFlinger --timestats -disable' > /dev/null 2>&1 || true
}

printf '\n== 01_proof ==\n%s\n%s\n' \
    'Prova de execução. Abra um app CLARO e PARADO com detalhe fino (texto, linhas) e deixe-o na tela.' \
    'O script abre a central três vezes sozinho: diagnóstico, refração ligada, refração desligada.'
printf '%s\n' 'Enter para iniciar (v + Enter: com vídeo da exploração manual ao final).'
read -r want
start_log
su -c 'setprop debug.oulg.trace 1'
su -c 'setprop debug.oulg.shaderefract 1'; su -c 'setprop debug.oulg.shaderefractdiag 1'; sleep 1
snapshot 01_proof_diag
su -c 'setprop debug.oulg.shaderefractdiag 0'; sleep 1
snapshot 01_proof_on
su -c 'setprop debug.oulg.shaderefract 0'; sleep 1
snapshot 01_proof_off
su -c 'setprop debug.oulg.shaderefract 1'; su -c 'setprop debug.oulg.shaderefractdiag 1'
printf '%s\n' 'Diagnóstico ligado. Explore à vontade: abra a central, role, expanda e recolha um grupo, feche devagar.' \
    'Cartões refrativos: vermelho na borda, grade verde (curva onde refrata), azul no deslocamento.' \
    'Volte ao Termux e pressione Enter para encerrar a etapa.'
video_start "$want" 01_proof
read -r
video_end 01_proof
su -c 'setprop debug.oulg.shaderefractdiag 0'
su -c "setprop debug.oulg.trace '$trace'"
save_log 01_proof

printf '\n== 02_off_ctrl ==\n%s\n' \
    'Comparação controlada, refração DESLIGADA, trace desligado. Deixe na tela um app PARADO (o mesmo para 02 e 03).'
printf '%s\n' 'Enter para iniciar (o script abre e fecha a central oito vezes; não toque na tela).'
read -r
su -c 'setprop debug.oulg.trace 0'
su -c 'setprop debug.oulg.shaderefract 0'; sleep 1
start_log
workload 02_off_ctrl
save_log 02_off_ctrl

printf '\n== 03_on_ctrl ==\n%s\n' 'Comparação controlada, refração LIGADA, o MESMO app parado. Não toque na tela.'
printf '%s\n' 'Enter para iniciar.'
read -r
su -c 'setprop debug.oulg.shaderefract 1'; sleep 1
start_log
workload 03_on_ctrl
save_log 03_on_ctrl
su -c "setprop debug.oulg.trace '$trace'"

printf '\n== 04_on_trace ==\n%s\n%s\n' \
    'Refração ligada, trace ligado, sobre um app ESCURO ou em movimento (vídeo).' \
    'Abra a central, role, expanda e recolha um grupo, feche. Repita duas vezes.'
printf '%s\n' 'Enter para iniciar (v + Enter: com vídeo).'
read -r want
start_log
su -c 'setprop debug.oulg.trace 1'
video_start "$want" 04_on_trace
printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar a etapa.'
read -r
video_end 04_on_trace
su -c "setprop debug.oulg.trace '$trace'"
save_log 04_on_trace
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/04_on_trace_gfx.txt"

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
