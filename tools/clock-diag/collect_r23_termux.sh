#!/data/data/com.termux/files/usr/bin/bash
# Depth R23. Root via su, sem ADB. Coleta apenas metadados da segmentação e da composição.
set -u -o pipefail
umask 077
for cmd in su zip unzip gzip awk sed; do
    command -v "$cmd" >/dev/null || { echo "Falta comando: $cmd"; exit 1; }
done
root() { su -c "$1"; }
[[ $(root 'id -u') == 0 ]] || { echo 'Autorize root para o Termux.'; exit 1; }
dest="$HOME/storage/downloads"
[[ -d "$dest" && -w "$dest" ]] || { echo 'Execute termux-setup-storage antes da coleta.'; exit 1; }
redact='s#(content://|file://|/storage/|/sdcard/|/data/)[^] ,;})"]*#<path>#g'
[[ $(printf 'x content://a/b) /data/c]\n' | sed -E "$redact") == 'x <path>) <path>]' ]] || exit 1
work=$(mktemp -d "$HOME/.oulg_r23.XXXXXXXX") || exit 1
stamp=$(date +%Y%m%d_%H%M%S)
out="$dest/OULG_Clock_R23_$stamp.zip"
complete=no
empty=no
finish() {
    trap - EXIT INT TERM
    printf 'etapas_concluidas=%s logs_vazios=%s\n' "$complete" "$empty" >> "$work/status.txt"
    [[ $complete == yes && $empty == no ]] || out="${out%.zip}_INCOMPLETO.zip"
    if (cd "$work" && shopt -s nullglob && zip -q "$out" ./*.txt ./*.gz) && unzip -tq "$out" >/dev/null; then
        echo "ZIP pronto em Download: $out"
        rm -r "$work"
    else
        echo "Falha no ZIP; dados preservados em $work" >&2
    fi
}
trap finish EXIT
trap 'exit 130' INT TERM
{
    root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint'
    root '/system/bin/dumpsys package io.github.igorcv88.oneuiliquidglass' | awk '/versionCode=|versionName=/ { print; if (++n == 2) exit }'
} > "$work/device.txt" 2>/dev/null
pattern='CLOCK_(DEPTH_(PRODUCER|MASK|MODE|CLIP|FALLBACK_NATIVE|GUARD)|SCENE|NOTIF_ANCHOR|WALLPAPER_SAVED|BACKDROP_READY)'
stage() {
    local name=$1 instructions=$2 start end
    printf '\n%s\nPressione Enter para começar.\n' "$instructions"
    read -r || exit 130
    start=$(date +%s.%N)
    echo "$name START $start" >> "$work/timeline.txt"
    printf 'Volte ao Termux e pressione Enter ao terminar.\n'
    read -r || exit 130
    end=$(date +%s.%N)
    echo "$name END $end" >> "$work/timeline.txt"
    if root '/system/bin/logcat -d -b main -b system -v epoch' 2>/dev/null \
        | awk -v start="$start" -v end="$end" -v pattern="$pattern" \
            '$1 + 0 >= start && $1 + 0 <= end && /OULG_CLOCK:/ && $0 ~ pattern' \
        | sed -E "$redact" | gzip -c > "$work/$name.log.gz"; then
        if [[ $(gzip -dc "$work/$name.log.gz" | awk 'END {print NR}') == 0 ]]; then
            empty=yes
            echo "$name: nenhum evento de Depth no intervalo" | tee -a "$work/status.txt"
        fi
    else
        empty=yes
        echo "$name: falha ao coletar logcat" | tee -a "$work/status.txt"
    fi
}
stage MODOS '1/3 — Use a foto original do mar com a crista passando pela parte inferior dos números. Ligue Depth e teste Sujeito → Paisagem → Automático → Paisagem. Desperte uma vez por modo e compare a mesma área dos números.'
stage CENAS '2/3 — Use uma foto só de montanhas com a crista cruzando o relógio. Teste Paisagem e Automático. Em seguida, salve uma foto de interior sem céu e teste Paisagem.'
stage TROCA '3/3 — Troque de uma foto com montanhas para uma sem céu numa coleção rotativa e desperte o aparelho em cada uma. Com uma notificação visível, confira o vidro, a altura, a data e a posição Adaptativa.'
complete=yes
