#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
download=/storage/emulated/0/Download
name="OULG_CONNECTIVITY_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trace=$(su -c 'getprop debug.oulg.trace')
detailprobe=$(su -c 'getprop debug.oulg.detailprobe')
cleanup() {
    su -c "setprop debug.oulg.trace '$trace'; setprop debug.oulg.detailprobe '$detailprobe'" || true
    rm -rf "$work"
}
trap cleanup EXIT
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi
for prop in debug.oulg.trace debug.oulg.detailprobe debug.oulg.qslayers; do
    value=$(su -c "getprop $prop")
    if [[ -n "$value" && "$value" != 0 ]]; then
        printf '%s\n' "Desative $prop antes de medir."
        exit 1
    fi
done
su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' > "$work/identity.txt"

printf '%s\n' 'Para testar os seletores, confirme Configurações no escopo do LSPosed e reinicie o processo antes de começar.'

begin() {
    printf '\n%s\n' "$2" 'Enter para iniciar ou p + Enter para pular.'
    local reply
    read -r reply
    if [[ "$reply" == p ]]; then return 1; fi
    stage="$1"
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
}
end() {
    printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar.'
    read -r
    su -c "logcat -d -T '$stamp' -s OULG:I ActivityTaskManager:I" > "$work/$stage.log"
}

compose() {
    if begin "$1" "$2"; then
        su -c 'setprop debug.oulg.trace 1 && setprop debug.oulg.detailprobe 1'
        end
        su -c "setprop debug.oulg.trace '$trace' && setprop debug.oulg.detailprobe '$detailprobe'"
    fi
}

compose 01_compose_wifi 'Abra o submenu Wi-Fi no Quick Settings. Aguarde a expansão. Observe vidro e borda, feche e reabra uma vez. Feche QS e volte ao Termux.'
compose 02_compose_bluetooth 'Abra o submenu Bluetooth no Quick Settings. Aguarde a expansão. Observe vidro e borda, feche e reabra uma vez. Feche QS e volte ao Termux.'
if begin 03_native_wifi 'Provoque o seletor nativo de Wi-Fi com o tile direto, quando nenhuma rede conhecida conectar automaticamente. Deixe a lista aparecer, feche o seletor e volte ao Termux.'; then end; fi
if begin 04_native_bluetooth 'Desligue e religue Bluetooth usando o tile direto, sem abrir o submenu. Deixe a lista do seletor aparecer, feche e volte ao Termux.'; then end; fi

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
