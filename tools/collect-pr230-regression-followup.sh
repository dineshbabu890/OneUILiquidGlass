#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
download=/storage/emulated/0/Download
name="OULG_PR230_FOLLOWUP_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trace=$(su -c 'getprop debug.oulg.trace')
cleanup() {
    su -c "setprop debug.oulg.trace '$trace'" || true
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

begin() {
    printf '\n%s\n' "$2" 'Pressione Enter para iniciar.'
    read -r
    stage="$1"
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
}
end() {
    printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar.'
    read -r
    su -c "logcat -d -T '$stamp' -s OULG:I ActivityTaskManager:I" > "$work/$stage.log"
}

begin 01_qs_perf 'Na Home, repita a mesma sequência de QS usada como referência e feche o painel. Sem gravação ou trace.'
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/01_before.txt"
end
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/01_after.txt"

begin 02_qs_details 'Abra Brilho diretamente e feche. Abra Som e feche. Abra Brilho, feche e reabra. Confira fundos e sliders. Verifique também o vidro em Wi-Fi e Bluetooth.'
end

begin 03_shade 'Abra a Shade sobre o fundo que mostrou o flicker leve. Repita o gesto e a expansão de grupos apenas até conferir o comportamento.'
su -c 'setprop debug.oulg.trace 1'
end
su -c "setprop debug.oulg.trace '$trace'"

begin 04_connectivity 'Com o Settings no escopo do LSPosed, desligue e ligue Bluetooth pelo tile e feche o diálogo. Repita com Wi-Fi quando nenhuma rede conhecida se conectar.'
end

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
