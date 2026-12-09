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

begin 01_shade_static 'Abra a Shade sobre um fundo parado. Observe sem tocar e depois expanda e recolha um grupo. Confira corpo, contorno, tint e texto.'
su -c 'setprop debug.oulg.trace 1'
end
su -c "setprop debug.oulg.trace '$trace'"

begin 02_shade_dynamic 'Abra a Shade sobre um conteúdo que alterna do escuro ao claro e volta ao escuro. Confira legibilidade e se a mudança de material é gradual.'
su -c 'setprop debug.oulg.trace 1'
end
su -c "setprop debug.oulg.trace '$trace'"

begin 03_qs_admission 'Abra Wi-Fi e Bluetooth e observe o material após a expansão. Abra Brilho duas vezes, depois Som como controle. Feche QS ao terminar.'
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/03_before.txt"
end
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/03_after.txt"

begin 04_connectivity 'Com Configurações no escopo do LSPosed, abra o seletor Bluetooth pelo tile. Confira se aparece Wi-Fi equivalente quando não houver rede conhecida.'
end

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
