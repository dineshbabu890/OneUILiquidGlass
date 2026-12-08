#!/data/data/com.termux/files/usr/bin/bash
# Shade refraction, stage A (docs/shade-refraction.md): four manual stages, each started and ended
# with Enter; no timers, no automatic touches, no SurfaceFlinger or userspace restart. The only
# property this script writes is the module's live switch debug.oulg.shaderefract (and the trace),
# both restored on exit. Optional per-stage video (v + Enter), 720 px wide, ended with Enter.
# Requirements, done by you beforehand: the APK of this PR installed, its compositor active, and
#   su -c 'setprop debug.oulg.sf.shaderefract 1'  followed by the usual userspace restart,
# so that debug.oulg.sf.clear ends with sr:1. Without sr:1 the script stops before any stage.
# Run from Termux:  bash /storage/emulated/0/Download/collect-shade-refract-a.sh
set -euo pipefail
download=/storage/emulated/0/Download
name="OULG_SHADE_REFRACT_A_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trace=$(su -c 'getprop debug.oulg.trace')
switch=$(su -c 'getprop debug.oulg.shaderefract')
rec=
cleanup() {
    if [[ -n "$rec" ]]; then su -c 'pkill -2 screenrecord' || true; fi
    su -c "setprop debug.oulg.trace '$trace'" || true
    su -c "setprop debug.oulg.shaderefract '$switch'" || true
    rm -rf "$work"
}
trap cleanup EXIT
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi

{
    su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode='
    for prop in debug.oulg.sf.optics debug.oulg.sf.clear debug.oulg.sfrefract debug.oulg.shaderefract \
                debug.oulg.shaderefractradius debug.oulg.sf.shaderefract debug.oulg.sf.srband debug.oulg.sf.sramp \
                debug.oulg.sf.srbody debug.oulg.sf.sredge debug.oulg.sf.srcore debug.oulg.sf.srdim debug.oulg.sf.srlight \
                debug.oulg.panelblurcap debug.oulg.paneldim debug.oulg.semradius debug.oulg.shadetone; do
        printf '%s=%s\n' "$prop" "$(su -c "getprop $prop")"
    done
    su -c 'wm size; wm density'
} > "$work/identity.txt"
su -c "logcat -d -s OULG_SF:I" | grep -E 'SF_BUILD|OPTICS|CLEAR_OPTICS|SHADE_REFRACT_OPTICS|REWRITE_EXTRA_IMAGE' | tail -40 > "$work/00_compositor.log" || true
clear_state=$(su -c 'getprop debug.oulg.sf.clear')
case ",$clear_state," in
    *,sr:1,*) ;;
    *) printf '%s\n' "O compositor não confirma o material refrativo (debug.oulg.sf.clear='$clear_state')." \
           "Defina debug.oulg.sf.shaderefract=1, reinicie o userspace como de costume e rode de novo."
       cp "$work/identity.txt" "$download/${name}_preflight.txt"; exit 1 ;;
esac

begin() {
    printf '\n== %s ==\n%s\n' "$1" "$2"
    stage="$1"
    su -c "setprop debug.oulg.shaderefract $3"
    printf '%s\n' 'Prepare o fundo, depois Enter para iniciar (v + Enter: iniciar com vídeo).'
    read -r want
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
    su -c 'setprop debug.oulg.trace 1'
    su -c 'dumpsys gfxinfo com.android.systemui reset' > /dev/null
    if [[ "$want" == v ]]; then
        su -c "screenrecord --size 720x1560 --bit-rate 2500000 --time-limit 120 /data/local/tmp/oulg_$stage.mp4" > /dev/null 2>&1 &
        rec=$!
    fi
}
end() {
    printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar a etapa.'
    read -r
    if [[ -n "$rec" ]]; then
        su -c 'pkill -2 screenrecord' || true
        wait "$rec" 2>/dev/null || true
        rec=
        sleep 1
        su -c "cat /data/local/tmp/oulg_$stage.mp4" > "$work/$stage.mp4" || true
        su -c "rm -f /data/local/tmp/oulg_$stage.mp4" || true
    fi
    su -c "setprop debug.oulg.trace '$trace'"
    su -c "logcat -d -T '$stamp' -s OULG:I OULG_SF:I" > "$work/$stage.log"
    su -c 'dumpsys gfxinfo com.android.systemui' > "$work/${stage}_gfx.txt"
}

begin 01_off_bright 'Referência (refração desligada). Abra um app CLARO e parado. Abra a central três vezes, observe sem tocar, feche.' 0
end
begin 02_on_bright 'Refração ligada, o MESMO app claro e parado. Abra a central três vezes, observe corpo, contorno e texto, feche.' 1
end
begin 03_on_dynamic 'Refração ligada sobre conteúdo em movimento (vídeo). Abra a central, role, expanda e recolha um grupo, feche. Repita duas vezes.' 1
end
begin 04_on_dark 'Refração ligada sobre um app ESCURO ou intermediário. Abra a central três vezes, observe, feche.' 1
end

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
