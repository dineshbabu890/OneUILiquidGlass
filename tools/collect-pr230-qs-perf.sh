#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

download=/storage/emulated/0/Download
name="OULG_PR230_QS_PERF_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
command -v su >/dev/null
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi

snapshot() {
    su -c 'dumpsys gfxinfo com.android.systemui framestats' > "$work/$1.txt"
}
{
    su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode='
    su -c 'getprop ro.build.display.id'
    su -c 'getprop debug.oulg.sf.optics'
} > "$work/identity.txt"
for prop in debug.oulg.trace debug.oulg.detailprobe debug.oulg.qslayers; do
    value=$(su -c "getprop $prop")
    if [[ -n "$value" && "$value" != "0" ]]; then
        printf '%s\n' "Desative $prop antes de medir."
        exit 1
    fi
done

printf '%s\n' 'Deixe o aparelho na Home e pressione Enter para registrar o estado inicial.'
read -r
snapshot before
printf '%s\n' 'Vá à Home. Abra QS, abra e feche Wi-Fi, Bluetooth, Brilho e Som, e feche QS.'     'Volte ao Termux somente ao terminar a sequência e pressione Enter.'
read -r
snapshot after
tar -czf "$download/$name.tar.gz" -C "$work" identity.txt before.txt after.txt
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
