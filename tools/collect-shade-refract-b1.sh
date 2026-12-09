#!/data/data/com.termux/files/usr/bin/bash
# Shade refraction, stage B1 (docs/shade-refraction.md, section 9): a passive, manual collector.
#
# It changes NOTHING: no setprop, no app launch, no shade opening or closing, no restart. You set the
# configuration yourself (commands in section 9.4 of the doc), stay in the app you chose, and the script
# only records what is on screen. Three stages, each started and ended with Enter:
#   1 parado     the shade open and still, over your app
#   2 movimento  the shade over moving content: scroll, expand/collapse a group, open/close
#   3 livre      any other backdrop you want to show (light, colourful, dark)
# After the Enter that starts a stage you have ESPERA seconds (default 8) to switch to your app; the
# stage then records the screen (optional) and takes a screenshot every 4 s until you come back to
# Termux and press Enter. Stage 2 also resets, then dumps, SystemUI's gfxinfo and SurfaceFlinger's
# timestats (passive counters; nothing is driven).
#
#   bash /storage/emulated/0/Download/collect-shade-refract-b1.sh
#   ESPERA=12 bash /storage/emulated/0/Download/collect-shade-refract-b1.sh
#
# The folder and archive name carry the active configuration read from debug.oulg.sf.clear and the
# sr* properties (for example OULG_SHADE_B1_o29_long2.0_rim0.5_r0_...), so runs of different
# configurations never mix. Output: /storage/emulated/0/Download/<name>.tar.gz
set -euo pipefail
download=/storage/emulated/0/Download
espera=${ESPERA:-8}
keep() { su -c "getprop $1"; }
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi

clear_state=$(keep debug.oulg.sf.clear)
field() { sed -n "s/.*,$1:\([0-9.]*\),.*/\1/p" <<< ",$clear_state,"; }
optics=$(field o); filter=$(field rf); rim_on=$(field rm); sr=$(field sr)
long=$(keep debug.oulg.sf.srlong); rim=$(keep debug.oulg.sf.srrim)
radius=$(keep debug.oulg.shaderefractradius); switch=$(keep debug.oulg.shaderefract)
# Unset compositor properties mean the library's defaults (optics 29: srlong 2.0, srrim 0.5).
label="o${optics:-x}_long${long:-2.0}_rim${rim:-0.5}_r${radius:-0}"
[[ "$switch" == 1 ]] || label="${label}_moduleOFF"
name="OULG_SHADE_B1_${label}_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
rec=
shots=
cleanup() {
    if [[ -n "$rec" ]]; then su -c 'pkill -2 screenrecord' > /dev/null 2>&1 || true; fi
    if [[ -n "$shots" ]]; then kill "$shots" 2> /dev/null || true; fi
    rm -rf "$work"
}
trap cleanup EXIT

printf '%s\n' "Configuração ativa: $label" \
    "  debug.oulg.sf.clear=$clear_state" \
    "  módulo: shaderefract=${switch:-vazio} shaderefractradius=${radius:-vazio (0 = AUTO)}"
if [[ "$sr" != 1 || -z "$optics" || "$optics" -lt 29 ]]; then
    printf '%s\n' "Aviso: o compositor não está em optics 29 com sr:1 (veja a seção 9.4). A coleta segue, mas" \
        "o nome registra o estado real."
fi
rim_wanted=$(awk -v r="${rim:-0.5}" 'BEGIN { print (r + 0 > 0) ? 1 : 0 }')
if [[ "$filter" == 0 && "$rim_wanted" == 1 && "$rim_on" != 1 ]]; then
    printf '%s\n' "Aviso: srrim=$rim, mas sf.clear não publica rm:1 (falta reiniciar o userspace?)."
fi

{
    printf 'label=%s\nespera=%s\n' "$label" "$espera"
    su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' || true
    for prop in debug.oulg.sf.optics debug.oulg.sf.clear debug.oulg.sfrefract debug.oulg.shaderefract \
                debug.oulg.shaderefractradius debug.oulg.shaderefractdiag debug.oulg.sf.shaderefract \
                debug.oulg.sf.srfilter debug.oulg.sf.srlong debug.oulg.sf.srrim debug.oulg.sf.srband \
                debug.oulg.sf.sramp debug.oulg.sf.srbody debug.oulg.sf.srdim debug.oulg.sf.srlight \
                debug.oulg.panelblurcap debug.oulg.paneldim debug.oulg.semradius debug.oulg.shadetone \
                debug.oulg.shadelightglass debug.oulg.shadebodylift debug.oulg.shadediffuse debug.oulg.trace; do
        printf '%s=%s\n' "$prop" "$(keep $prop)"
    done
    su -c 'getprop | grep -E "oulg_build|oulg_health"' || true
    su -c 'wm size; wm density' || true
} > "$work/identity.txt"
su -c "logcat -d -b all" | grep -E 'OULG_SF' | grep -E 'SF_BUILD|OPTICS|SHADE_REFRACT|CLEAR|REWRITE' | tail -200 \
    > "$work/00_compositor.log" || true

printf 'Gravar vídeo em cada etapa? [s/N] '
read -r video
stamp=
stage() {
    local id=$1 what=$2
    printf '\n%s\n' "Etapa $id ($what). Enter para iniciar; depois você tem ${espera}s para ir ao seu app."
    read -r _
    for ((i = espera; i > 0; i--)); do printf '\r  começa em %2ds ' "$i"; sleep 1; done
    printf '\r  gravando. Volte ao Termux e tecle Enter para encerrar a etapa.\n'
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
    if [[ "$id" == 2 ]]; then
        su -c 'dumpsys gfxinfo com.android.systemui reset' > /dev/null 2>&1 || true
        su -c 'dumpsys SurfaceFlinger --timestats -clear -enable' > /dev/null 2>&1 || true
    fi
    if [[ "$video" == [sS]* ]]; then
        su -c "screenrecord --size 720x1560 --bit-rate 2500000 --time-limit 170 /data/local/tmp/oulg_b1_$id.mp4" > /dev/null 2>&1 &
        rec=$!
    fi
    (n=0; while :; do
        n=$((n + 1))
        su -c "screencap -p /data/local/tmp/oulg_b1_${id}_$n.png" > /dev/null 2>&1 || true
        su -c "cat /data/local/tmp/oulg_b1_${id}_$n.png" > "$work/0${id}_shot_$(printf %02d $n).png" 2> /dev/null || true
        su -c "rm -f /data/local/tmp/oulg_b1_${id}_$n.png" > /dev/null 2>&1 || true
        if (( n == 2 )); then su -c 'dumpsys SurfaceFlinger' > "$work/0${id}_sf.txt" 2> /dev/null || true; fi
        sleep 4
    done) &
    shots=$!
    read -r _
    kill "$shots" 2> /dev/null || true; wait "$shots" 2> /dev/null || true; shots=
    if [[ -n "$rec" ]]; then
        su -c 'pkill -2 screenrecord' > /dev/null 2>&1 || true
        wait "$rec" 2> /dev/null || true; rec=
        sleep 1
        su -c "cat /data/local/tmp/oulg_b1_$id.mp4" > "$work/0${id}_$what.mp4" || true
        su -c "rm -f /data/local/tmp/oulg_b1_$id.mp4" || true
    fi
    if [[ "$id" == 2 ]]; then
        su -c 'dumpsys gfxinfo com.android.systemui' > "$work/02_gfxinfo.txt" 2>&1 || true
        su -c 'dumpsys SurfaceFlinger --timestats -dump' > "$work/02_sftimestats.txt" 2>&1 || true
        su -c 'dumpsys SurfaceFlinger --timestats -disable' > /dev/null 2>&1 || true
    fi
    su -c "logcat -d -T '$stamp' -s OULG:I OULG_SF:I" > "$work/0${id}_$what.log" 2>&1 || true
    printf '%s\n' "  etapa $id salva ($(ls "$work" | grep -c "^0${id}_shot") capturas)."
}
stage 1 parado
stage 2 movimento
stage 3 livre

printf 'Observações (uma linha, opcional): '
read -r note
printf '%s\n' "$note" > "$work/notes.txt"
tar -czf "$download/$name.tar.gz" -C "$work" .
printf '%s\n' "Salvo: $download/$name.tar.gz"
