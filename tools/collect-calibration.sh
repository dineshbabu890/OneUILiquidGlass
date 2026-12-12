#!/data/data/com.termux/files/usr/bin/bash
# Calibration round (docs/calibration-round.md): a passive, manual collector. It changes NOTHING: no
# setprop, no app launch, no shade or heads-up action, no restart. You set the properties of the stage
# you are validating yourself, before running it (section 5 of the doc). Three stages, each started and
# ended with Enter:
#   1 central    the shade open over a backdrop you make change: dark to light, light to dark, and a
#                mid tone (stage 1: shadelightadapt 0/1 on the same content)
#   2 popup      heads-ups arriving over dark, light and moving content (stage 2: hupolicy 0/1)
#   3 transicao  a heads-up pulled into the shade, then a notification tapped open from the shade
# After the Enter that starts a stage you have ESPERA seconds (default 8) to switch to your app; the
# stage records the screen (if you accept) until you come back to Termux and press Enter.
#
#   bash /storage/emulated/0/Download/collect-calibration.sh
#   ESPERA=12 bash /storage/emulated/0/Download/collect-calibration.sh
#
# Output: /storage/emulated/0/Download/OULG_CALIBRATION_<adapt>_<hupolicy>_<date>.tar.gz
set -euo pipefail
download=/storage/emulated/0/Download
espera=${ESPERA:-8}
keep() { su -c "getprop $1"; }
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi

adapt=$(keep debug.oulg.shadelightadapt); hupol=$(keep debug.oulg.hupolicy)
name="OULG_CALIBRATION_adapt${adapt:-1}_hu${hupol:-0}_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
rec=
cleanup() {
    if [[ -n "$rec" ]]; then su -c 'pkill -2 screenrecord' > /dev/null 2>&1 || true; fi
    rm -rf "$work"
}
trap cleanup EXIT

clear_state=$(keep debug.oulg.sf.clear)
diag=$(keep debug.oulg.sf.srdiag)
printf '%s\n' "debug.oulg.sf.clear=$clear_state" "debug.oulg.sf.srdiag=${diag:-vazio (0)}"
if [[ "${diag:-0}" == 1 ]]; then
    printf '%s\n' "Aviso: sf.srdiag=1 compila o diagnóstico; a validação final deve ser feita com ele vazio ou 0."
fi
{
    su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' || true
    for prop in debug.oulg.sf.optics debug.oulg.sf.clear debug.oulg.sf.srdiag debug.oulg.shaderefract \
                debug.oulg.shaderefractdiag debug.oulg.shaderefractradius debug.oulg.sf.srfilter \
                debug.oulg.sf.srlong debug.oulg.sf.srrim debug.oulg.sf.srdim debug.oulg.panelblurcap \
                debug.oulg.paneldim debug.oulg.shadelightglass debug.oulg.shadebodylift \
                debug.oulg.shadelinegain debug.oulg.shadediffuse debug.oulg.shadediffreach debug.oulg.trace \
                debug.oulg.shadelightadapt debug.oulg.hupolicy debug.oulg.popuplock debug.oulg.lightglass \
                debug.oulg.sf.hclift debug.oulg.sf.hcneutral debug.oulg.sf.huclear; do
        printf '%s=%s\n' "$prop" "$(keep $prop)"
    done
    su -c 'getprop | grep -E "oulg_build|oulg_health"' || true
} > "$work/identity.txt"
su -c "logcat -d -b all" | grep -E 'OULG_SF' | grep -E 'SF_BUILD|OPTICS|SHADE_REFRACT|CLEAR' | tail -100 \
    > "$work/00_compositor.log" || true

printf 'Gravar vídeo em cada etapa? [S/n] '
read -r video
stage() {
    local id=$1 what=$2 stamp
    printf '\n%s\n' "Etapa $id ($what). Enter para iniciar; depois você tem ${espera}s para ir ao seu app."
    read -r _
    for ((i = espera; i > 0; i--)); do printf '\r  começa em %2ds ' "$i"; sleep 1; done
    printf '\r  gravando. Volte ao Termux e tecle Enter para encerrar a etapa.\n'
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
    if [[ "$video" != [nN]* ]]; then
        su -c "screenrecord --size 720x1560 --bit-rate 4000000 --time-limit 170 /data/local/tmp/oulg_calib_$id.mp4" > /dev/null 2>&1 &
        rec=$!
    fi
    read -r _
    if [[ -n "$rec" ]]; then
        su -c 'pkill -2 screenrecord' > /dev/null 2>&1 || true
        wait "$rec" 2> /dev/null || true; rec=
        sleep 1
        su -c "cat /data/local/tmp/oulg_calib_$id.mp4" > "$work/0${id}_$what.mp4" || true
        su -c "rm -f /data/local/tmp/oulg_calib_$id.mp4" || true
    fi
    su -c "logcat -d -T '$stamp' -s OULG:I OULG_SF:I" > "$work/0${id}_$what.log" 2>&1 || true
    printf '%s\n' "  etapa $id salva: $(grep -c SHADE_POLICY_SAMPLE "$work/0${id}_$what.log" || true) amostras da central," \
        "  $(grep -c HU_POLICY_SAMPLE "$work/0${id}_$what.log" || true) do pop-up, $(grep -c BODY_LIFT "$work/0${id}_$what.log" || true) BODY_LIFT."
}
stage 1 central
stage 2 popup
stage 3 transicao

printf 'Observações (uma linha, opcional): '
read -r note
printf '%s\n' "$note" > "$work/notes.txt"
tar -czf "$download/$name.tar.gz" -C "$work" .
printf '%s\n' "Salvo: $download/$name.tar.gz"
