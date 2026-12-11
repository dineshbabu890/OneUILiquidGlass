#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
download=/storage/emulated/0/Download
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi
previous=$(su -c 'getprop debug.oulg.qslayers')
if [[ -n "$previous" ]]; then
    printf '%s\n' 'Desarme o isolamento anterior antes de iniciar esta coleta.'
    exit 1
fi
work=$(mktemp -d)
cleanup() { su -c 'setprop debug.oulg.qslayers ""' || true; rm -rf "$work"; }
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' > "$work/identity.txt"

capture() {
    local stage=$1 mask=$2 note=$3 answer stamp
    printf '\n%s\n%s\n' "$note" 'Com QS fechado, Enter para armar ou p + Enter para pular.'
    read -r answer
    [[ "$answer" != p ]] || return 0
    mkdir -p "$work/$stage"
    su -c "setprop debug.oulg.qslayers container@1312x1372:$mask"
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
    if [[ "$mask" == 128 ]]; then
        printf '%s\n' 'Nesta etapa opcional, use o procedimento de reaplicação do compositor enquanto a propriedade está armada. Se não puder recompilar sem reboot, feche QS e encerre a etapa; ausência de verde sem compilação é inconclusiva.'
    fi
    printf '%s\n' 'Abra QS e o submenu Wi-Fi. Com o submenu parado, faça um print pelos botões físicos. Depois feche QS, volte ao Termux e pressione Enter.'
    read -r
    su -c "logcat -d -T '$stamp' -s OULG:I OULG_SF:I" > "$work/$stage/logcat.txt"
    su -c 'setprop debug.oulg.qslayers ""'
}

capture 01_atual 32 'Referência com a composição atual. Use o mesmo fundo nas etapas.'
capture 02_agsl 8 'Prova AGSL. Procure um traço magenta fino no meio das bordas superior e inferior.'
capture 03_sf_isolado 33 'Perfil 3 retirado só no submenu. O blur permanece. Compare com a primeira etapa.'
if [[ ${1:-} == --legacy ]]; then
    capture 04_agsl_25 16 'AGSL de Optics 25, com os uniforms gravados por draw. Compare com a primeira etapa.'
fi
if [[ ${1:-} == --sf-proof ]]; then
    capture 04_sf_proof 128 'Prova SF. Esta etapa só é conclusiva se o compositor recompilou o programa com a propriedade armada. Procure o traço verde.'
fi
out="$download/OULG_QS_COMPOSITION_$(date +%Y%m%d_%H%M%S).tar.gz"
tar -czf "$out" -C "$work" .
printf 'Arquivo: %s\n' "$out"
printf '%s\n' 'Envie o arquivo e os prints na ordem das etapas executadas.'
