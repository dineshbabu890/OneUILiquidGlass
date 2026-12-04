#!/data/data/com.termux/files/usr/bin/bash
# R25: stretch, composição e paisagem. Root via su, sem ADB.
set -u -o pipefail
umask 077
for cmd in su zip unzip gzip awk sed stat sha256sum tail; do
    command -v "$cmd" >/dev/null || { echo "Falta comando: $cmd"; exit 1; }
done
root() { su -c "$1"; }
[[ $(root 'id -u') == 0 ]] || { echo 'Autorize root para o Termux.'; exit 1; }
dest="$HOME/storage/downloads"
[[ -d "$dest" && -w "$dest" ]] || { echo 'Execute termux-setup-storage antes da coleta.'; exit 1; }
redact='s#(content://|file://|/storage/|/sdcard/|/data/)[^] ,;})"]*#<path>#g'
[[ $(printf 'x content://a/b) /data/c]\n' | sed -E "$redact") == 'x <path>) <path>]' ]] || exit 1
work=$(mktemp -d "$HOME/.oulg_r25.XXXXXXXX") || exit 1
stamp=$(date +%Y%m%d_%H%M%S)
out="$dest/OULG_Clock_R25_$stamp.zip"
complete=no
empty=no
finish() {
    trap - EXIT INT TERM
    printf 'etapas_concluidas=%s logs_vazios=%s\n' "$complete" "$empty" >> "$work/status.txt"
    [[ $complete == yes && $empty == no ]] || out="${out%.zip}_INCOMPLETO.zip"
    if (cd "$work" && shopt -s nullglob && sha256sum ./*.txt ./*.gz > manifest.sha256 &&
        zip -q "$out" ./*.txt ./*.gz manifest.sha256) && unzip -tq "$out" >/dev/null; then
        if [[ $(stat -c %s "$out") -le 30000000 ]]; then
            echo "ZIP pronto em Download: $out"
            rm -r "$work"
        else
            full="${out%.zip}_FULL_LOCAL.zip"
            mv "$out" "$full" || { echo "Falha ao mover ZIP completo; preservado: $out"; return; }
            small="${out%.zip}_INCOMPLETO_RESUMO.zip"
            mkdir "$work/resumo"
            cp "$work"/*.txt "$work/resumo/"
            printf 'Limite de 30 MB excedido; logs completos preservados no ZIP local. Resumo: últimas 3000 linhas por etapa.\n' >> "$work/resumo/status.txt"
            for f in "$work"/*.gz; do
                [[ -f $f ]] || continue
                gzip -dc "$f" | tail -n 3000 | gzip -c > "$work/resumo/${f##*/}"
            done
            if (cd "$work/resumo" && shopt -s nullglob && sha256sum ./*.txt ./*.gz > manifest.sha256 &&
                zip -q "$small" ./*.txt ./*.gz manifest.sha256) && unzip -tq "$small" >/dev/null &&
                [[ $(stat -c %s "$small") -le 30000000 ]]; then
                echo "ZIP resumido: $small"
            else
                echo "Resumo não validado; não envie como coleta completa." >&2
            fi
            echo "ZIP completo preservado: $full; dados também em $work"
        fi
    else
        echo "Falha no ZIP; dados preservados em $work" >&2
    fi
}
trap finish EXIT
trap 'exit 130' INT TERM
{
    echo 'collector=R25'
    root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint'
    root '/system/bin/dumpsys package io.github.igorcv88.oneuiliquidglass' | awk '/versionCode=|versionName=/ { print; if (++n == 2) exit }'
} > "$work/device.txt" 2>/dev/null
pattern='CLOCK_(MATERIAL_PROFILE|LUMA_AUDIT|LOCK_LAYOUT_AUDIT|LOCK_ICON|POSITION|DATE|VISUAL_COMPOSITION|STRETCH_(SAVE|BUDGET|AREA|SOLVE)|CAPTURE|DEPTH_CACHE|DEPTH_(PRODUCER|MASK|MODE|CLIP|FALLBACK_NATIVE|GUARD|SOLVER)|SCENE|NOTIF_ANCHOR|WALLPAPER_SAVED|BACKDROP_READY|BACKDROP_REJECTED|PRODUCER_STATUS|WAKE_LATENCY|SHADER_APPLIED)'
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
            '$1 + 0 >= start && $1 + 0 <= end && ((/OULG_CLOCK:/ && $0 ~ pattern) || (/ScrimController/ && /updateScrimColor/))' \
        | sed -E "$redact" | gzip -c > "$work/$name.log.gz"; then
        if [[ $(gzip -dc "$work/$name.log.gz" | awk 'END {print NR}') == 0 ]]; then
            empty=yes
            echo "$name: nenhum evento relevante no intervalo" | tee -a "$work/status.txt"
        fi
    else
        empty=yes
        echo "$name: falha ao coletar logcat" | tee -a "$work/status.txt"
    fi
}
stage STRETCH '1/3 — Com cadeado oculto, topo 100% e data 70%, alterne expansão 25 → 100 → 60 → 100%. Bloqueie/desbloqueie uma vez em cada 100%. Confira a data próxima ao topo, numerais uniformes e limite inferior. Alterne cadeado ON/OFF uma vez.'
stage PAISAGEM '2/3 — Sem reaplicar o wallpaper do mar, teste Paisagem e Automático. Desperte duas vezes, deixando a tela acesa por alguns segundos. Capture a crista das montanhas e confira a suavidade. Se não ocluir, não remova a imagem ainda: registre primeiro.'
stage ROTACAO '3/3 — Reaplique a mesma imagem se necessário; compare com a captura anterior. Faça uma troca de wallpaper rotativo e teste Sujeito, Paisagem e uma notificação. Verifique retorno do editor e oclusão correta por cena.'
complete=yes
