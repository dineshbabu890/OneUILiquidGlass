#!/data/data/com.termux/files/usr/bin/bash
# R26: stretch, composição e paisagem. Root via su, sem ADB.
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
work=$(mktemp -d "$HOME/.oulg_r26.XXXXXXXX") || exit 1
stamp=$(date +%Y%m%d_%H%M%S)
out="$dest/OULG_Clock_R26_$stamp.zip"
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
    echo 'collector=R26'
    root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint'
    root '/system/bin/dumpsys package io.github.igorcv88.oneuiliquidglass' | awk '/versionCode=|versionName=/ { print; if (++n == 2) exit }'
} > "$work/device.txt" 2>/dev/null
pattern='CLOCK_(MATERIAL_PROFILE|LUMA_AUDIT|LOCK_LAYOUT_AUDIT|LOCK_ICON|POSITION|DATE|VISUAL_COMPOSITION|STRETCH_(SAVE|BUDGET|AREA|SOLVE|BOUNCE)|CAPTURE|DEPTH_CACHE|DEPTH_(PRODUCER|MASK|MODE|CONFIG|CLIP|FALLBACK_NATIVE|GUARD|SOLVER|POLICY|APPLIED)|SCENE|NOTIF_ANCHOR|WALLPAPER_SAVED|BACKDROP_READY|BACKDROP_REJECTED|PRODUCER_STATUS|WAKE_LATENCY|WAKE_GEOMETRY|SHADER_APPLIED)'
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
stage WAKE '1/3 — Foto estática, cadeado oculto e topo escolhido. Expansão 25 → 100 → 60 → 100%; aguarde estabilizar, bloqueie/desbloqueie duas vezes. Depois de um bloqueio mais longo, observe se nasce pequeno e muda de tamanho ou posição. Registre os valores reais; se possível faça vídeo separado do despertar.'
stage AUTO '2/3 — Duas fotos rotativas já conhecidas: selecione AUTOMÁTICO explicitamente. Desperte alternando as fotos, aguarde alguns segundos e volte a cada uma. Confira se a pessoa fica à frente do relógio quando cruza os numerais e se a notificação não cobre o rosto. Alterne manualmente Sujeito/Paisagem uma vez e retorne ao Automático.'
stage EDITOR '3/3 — Salve uma pequena mudança de layout no editor e confirme novo layout sem alturas antigas; retorne à configuração desejada. Confira notificação/Now Bar e tire capturas da paisagem e do obelisco com iluminação 100% para referência óptica (sem exigir correção óptica nesta rodada).'
complete=yes
