#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

download=/storage/emulated/0/Download
name="OULG_PR230_FOUR_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi
for prop in debug.oulg.trace debug.oulg.detailprobe debug.oulg.qslayers; do
    value=$(su -c "getprop $prop")
    if [[ -n "$value" && "$value" != "0" ]]; then
        printf '%s\n' "Desative $prop antes de medir."
        exit 1
    fi
done
su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' > "$work/identity.txt"

start() {
    printf '\n%s\n' "$2" 'Pressione Enter para iniciar.'
    read -r
    stage="$1"
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
}
finish() {
    printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar a etapa.'
    read -r
    su -c "logcat -d -T '$stamp' -s OULG:I" > "$work/$stage.log"
}

start 01_qs_performance 'Na Home, abra QS, alterne entre os mesmos submenus da medição anterior e feche QS. Compare fluidez, sem gravação.'
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/01_before.txt"
finish
su -c 'dumpsys gfxinfo com.android.systemui' > "$work/01_after.txt"

start 02_brightness_sound 'Abra Brilho e Som. Veja a superfície atrás dos controles e mova cada slider uma vez.'
finish

start 03_charging_progress 'Conecte o carregador com a tela bloqueada. Observe a parte preenchida durante a progressão, a porcentagem e as bordas.'
finish

start 04_installer 'Abra e cancele um modal de atualização. Observe o fundo, as bordas e a atenuação ao redor da janela.'
finish

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
