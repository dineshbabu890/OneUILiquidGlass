#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
download=/storage/emulated/0/Download
name="OULG_QS_GRID_$(date +%Y%m%d_%H%M%S)"
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi
if [[ -n "$(su -c 'getprop debug.oulg.qslayers')" ]]; then
    printf '%s\n' 'O isolamento anterior está armado. Encerre-o antes de rodar este coletor.'
    exit 1
fi
work=$(mktemp -d)
pid=
stop_video() {
    if [[ "$pid" =~ ^[0-9]+$ ]]; then su -c "kill -INT $pid" 2>/dev/null || true; fi
    pid=
}
cleanup() {
    stop_video
    su -c 'setprop debug.oulg.qslayers ""' || true
    rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' > "$work/identity.txt"
su -c 'getprop debug.oulg.sf.optics; getprop debug.oulg.sf.clear; pidof surfaceflinger' >> "$work/identity.txt"

stage() {
    local mode=$1 label=$2 answer marker video capture
    printf '\n%s\n%s\n' "$label" 'Feche QS. Enter para começar ou p + Enter para pular.'
    read -r answer
    [[ "$answer" != p ]] || return 0
    video="$download/${name}_${mode}.mp4"
    su -c "setprop debug.oulg.qslayers grid:$mode"
    marker=$(su -c 'date "+%m-%d %H:%M:%S.000"')
    su -c "exec screenrecord --bit-rate 6000000 '$video'" &
    capture=$!
    # Identify only the screenrecord started by this stage, not other recordings.
    pid=$(su -c "ps -A -o PID,ARGS | awk '\$2 ~ /(^|\/)screenrecord$/ && \$NF == \"$video\" { print \$1; exit }'" || true)
    printf '%s\n' 'Abra a imagem de referência em tela cheia. Abra QS direto, expanda a grade, feche QS e volte ao Termux. Enter encerra a etapa.'
    read -r
    if [[ -z "$pid" ]]; then
        pid=$(su -c "ps -A -o PID,ARGS | awk '\$2 ~ /(^|\/)screenrecord$/ && \$NF == \"$video\" { print \$1; exit }'" || true)
    fi
    stop_video
    wait "$capture" || true
    su -c "logcat -d -T '$marker' -s OULG:I OULG_SF:I" > "$work/$mode.log"
    su -c 'setprop debug.oulg.qslayers ""'
    printf 'Vídeo: %s\n' "$video"
}

stage 32 'Referência. Blur global, regiões locais e perfil 3 originais.'
stage 33 'Perfil 3 retirado da grade. Blur global e regiões locais preservados.'
stage 96 'Sem regiões de blur locais da grade. Blur global e AGSL preservados.'
archive="$download/$name.tar.gz"
tar -czf "$archive" -C "$work" .
printf 'Arquivo: %s\n' "$archive"
