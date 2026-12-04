#!/data/data/com.termux/files/usr/bin/bash
# R30 diagnostics. Root via Termux; --video records B, --matte includes the local alpha archive.
set -u -o pipefail
umask 077

video=no
matte=no
for arg in "$@"; do
    case $arg in
        --video) video=yes ;;
        --matte) matte=yes ;;
        *) echo 'Uso: bash collect_r30_termux.sh [--video] [--matte]'; exit 2 ;;
    esac
done
for cmd in su zip unzip gzip awk stat sha256sum tail; do
    command -v "$cmd" >/dev/null || { echo "Falta comando: $cmd"; exit 1; }
done
root() { su -c "$1"; }
[[ $(root 'id -u') == 0 ]] || { echo 'Autorize root para o Termux.'; exit 1; }
dest="$HOME/storage/downloads"
[[ -d "$dest" && -w "$dest" ]] || { echo 'Execute termux-setup-storage antes da coleta.'; exit 1; }
work=$(mktemp -d "$HOME/.oulg_r30.XXXXXXXX") || exit 1
remote=$(root '/system/bin/mktemp -d /data/local/tmp/oulg_r30.XXXXXXXX' | tr -d '\r')
[[ $remote =~ ^/data/local/tmp/oulg_r30\.[A-Za-z0-9]+$ ]] || exit 1
stamp=$(date +%Y%m%d_%H%M%S)
out="$dest/OULG_Clock_R30_$stamp.zip"
complete=no
empty=no
live_job=
video_job=
keep_remote=no
pattern='CLOCK_(LANDSCAPE_(EXPERIMENT|EXPORT)|LOADER_RESOLVED|PHASE|OWNER_ATTACH|WAKE_(LATENCY|GEOMETRY)|FONT_DATA_INTERCEPTED|PRESET_SELECTED|MATERIAL_PROFILE|LUMA_AUDIT|LOCK_LAYOUT_AUDIT|LOCK_ICON|POSITION|DATE|VISUAL_COMPOSITION|STRETCH_(SAVE|BUDGET|AREA|SOLVE|BOUNCE)|CAPTURE|DEPTH_(CACHE|PRODUCER|MASK|MODE|CONFIG|CLIP|COMPOSE|BLUR_PROBE|FALLBACK_NATIVE|GUARD|SOLVER|POLICY|APPLIED)|SCENE|NOTIF_ANCHOR|WALLPAPER_SAVED|BACKDROP_(READY|REJECTED)|PRODUCER_STATUS|SHADER_APPLIED|EDITOR_GATE|FALLBACK_NATIVE)'
# Only selected module metadata. URLs and absolute paths are stripped before any log reaches disk.
filter() {
    awk -v pattern="$pattern" '/OULG_CLOCK:/ && $0 ~ pattern {
        gsub(/(content:\/\/|file:\/\/|\/storage\/|\/sdcard\/|\/data\/)[^][ ,;})"]*/, "<path>")
        print
        fflush()
    }'
}
signal_remote() {
    local kind=$1 signal=$2
    root "if test -s '$remote/$kind.pid'; then kill -$signal \$(cat '$remote/$kind.pid') 2>/dev/null; fi" >/dev/null 2>&1 || :
}
stop_video() {
    [[ -n $video_job ]] || return 0
    signal_remote video INT
    # Wait briefly for the encoder to write the MP4 index.
    for ((i=0; i<20; i++)); do
        kill -0 "$video_job" 2>/dev/null || break
        sleep .25
    done
    printf 'VIDEO END %s\n' "$(date +%s.%N)" >> "$work/timeline.txt"
    if kill -0 "$video_job" 2>/dev/null; then
        echo 'video=encoder did not finish; original retained on device' >> "$work/status.txt"
        keep_remote=yes
        video_job=
        return 1
    fi
    wait "$video_job" 2>/dev/null || :
    video_job=
    if root "test -s '$remote/wake.mp4' && /system/bin/cat '$remote/wake.mp4'" > "$work/wake.mp4" &&
        [[ $(dd if="$work/wake.mp4" bs=1 skip=4 count=4 status=none 2>/dev/null) == ftyp ]]; then
        echo 'video=present; confirm wake is visible and check for private content before sharing' >> "$work/status.txt"
    else
        rm -f "$work/wake.mp4"
        echo 'video=unavailable; use native screen recording if it displays the lock screen' >> "$work/status.txt"
    fi
}
pack() (
    cd "$1" || exit 1
    shopt -s nullglob
    files=(./*.txt ./*.gz ./*.mp4 ./matte_*.zip)
    sha256sum "${files[@]}" > manifest.sha256 &&
        sha256sum -c --quiet manifest.sha256 &&
        zip -q "$2" "${files[@]}" manifest.sha256 &&
        unzip -tq "$2" >/dev/null
)
finish() {
    trap - EXIT INT TERM
    local small summary
    stop_video || :
    if [[ -n $live_job ]]; then
        signal_remote live TERM
        wait "$live_job" 2>/dev/null || :
    fi
    # Split only after the reader has drained; awk and logcat may buffer live input.
    local stage_name start end
    for stage_name in B A C D; do
        [[ -f $work/timeline.txt ]] || break
        start=$(awk -v name="$stage_name" '$1 == name && $2 == "START" {print $3; exit}' "$work/timeline.txt")
        [[ -n $start ]] || continue
        end=$(awk -v name="$stage_name" '$1 == name && $2 == "END" {print $3; exit}' "$work/timeline.txt")
        [[ -n $end ]] || end=$(date +%s.%N)
        awk -v start="$start" -v end="$end" '$1 + 0 >= start + 0 && $1 + 0 <= end + 0' "$work/live.log" \
            | gzip -c > "$work/$stage_name.log.gz"
        if [[ $(gzip -dc "$work/$stage_name.log.gz" | awk 'END {print NR}') == 0 ]]; then
            empty=yes
            echo "$stage_name sem eventos no intervalo" | tee -a "$work/status.txt"
        fi
    done
    gzip -c "$work/live.log" > "$work/live.log.gz"
    printf 'etapas_concluidas=%s logs_vazios=%s\n' "$complete" "$empty" >> "$work/status.txt"
    [[ $complete == yes && $empty == no ]] || out="${out%.zip}_INCOMPLETO.zip"
    if pack "$work" "$out"; then
        if [[ $(stat -c %s "$out") -le 30000000 ]]; then
            echo "ZIP em Download: $out"
        else
            mv "$out" "${out%.zip}_FULL_LOCAL.zip" || return
            echo "Coleta integral preservada: ${out%.zip}_FULL_LOCAL.zip"
            small="${out%.zip}_RESUMO.zip"
            summary="$work/resumo"
            mkdir "$summary"
            cp "$work/"*.txt "$summary/"
            for f in "$work"/matte_*.zip; do [[ -f $f ]] && cp "$f" "$summary/"; done
            echo 'Resumo sem vídeo. Últimas 3000 linhas por etapa. Consulte a coleta integral para o restante.' >> "$summary/status.txt"
            for f in "$work/"*.gz; do
                gzip -dc "$f" | tail -n 3000 | gzip -c > "$summary/${f##*/}"
            done
            if pack "$summary" "$small" && [[ $(stat -c %s "$small") -le 30000000 ]]; then
                echo "ZIP para anexar: $small"
            else
                echo 'Resumo não validado. Coleta integral preservada.' >&2
            fi
        fi
        rm -r "$work"
        if [[ $keep_remote == no ]]; then
            root "/system/bin/rm -r '$remote'" >/dev/null 2>&1 || :
        else
            echo "Cópia root do vídeo: $remote/wake.mp4"
        fi
    else
        echo "Falha ao compactar. Arquivos preservados em $work e $remote." >&2
    fi
}
trap finish EXIT
trap 'exit 130' INT TERM

# Keep installer diagnostics already in the buffer. Start the live reader before the test stages.
cat /dev/null > "$work/live.log"
root "echo \$\$ > '$remote/live.pid'; exec /system/bin/logcat -b main -b system -v epoch -T 1 OULG_CLOCK:I '*:S'" 2>/dev/null \
    | filter >> "$work/live.log" &
live_job=$!
root "/system/bin/logcat -d -b main -b system -v epoch OULG_CLOCK:I '*:S'" 2>/dev/null \
    | filter | awk '/installed|unavailable|CLOCK_LOADER_RESOLVED/' | gzip -c > "$work/hooks.log.gz"
{
    echo 'collector=R30'
    root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint; /system/bin/getprop ro.build.version.sdk'
    root '/system/bin/dumpsys package io.github.igorcv88.oneuiliquidglass' | awk '/versionCode=|versionName=/ && ++n <= 2 { print }'
    root 'p=$(/system/bin/pm path io.github.igorcv88.oneuiliquidglass | /system/bin/sed -n "s/^package://p" | /system/bin/head -n 1); test -n "$p" && /system/bin/sha256sum "$p"' \
        | awk 'NF >= 2 {print "apk_sha256=" $1}'
} > "$work/build.txt" 2>/dev/null

start_video() {
    echo 'Gravação sem áudio por até 110 s. Evite exibir PIN e notificações privadas.'
    root "echo \$\$ > '$remote/video.pid'; exec /system/bin/screenrecord --size 720x1560 --bit-rate 1200000 --time-limit 110 '$remote/wake.mp4'" \
        > "$work/video-status.txt" 2>&1 &
    video_job=$!
    printf 'VIDEO REQUEST %s\n' "$(date +%s.%N)" >> "$work/timeline.txt"
}
stage() {
    local name=$1 instructions=$2 start end
    printf '\n%s\nPressione Enter para começar.\n' "$instructions"
    read -r || exit 130
    start=$(date +%s.%N)
    printf '%s START %s\n' "$name" "$start" >> "$work/timeline.txt"
    if [[ $name == B && $video == yes ]]; then start_video; fi
    printf 'Volte ao Termux e pressione Enter ao terminar.\n'
    read -r || exit 130
    end=$(date +%s.%N)
    printf '%s END %s\n' "$name" "$end" >> "$work/timeline.txt"
    stop_video || :
    if [[ $matte == yes && $name != B ]]; then
        if root 'for p in /data/user/0/com.android.systemui/cache/oulg-r30-matte.zip /data/user_de/0/com.android.systemui/cache/oulg-r30-matte.zip /data/data/com.android.systemui/cache/oulg-r30-matte.zip; do if test -s "$p"; then /system/bin/cat "$p"; exit 0; fi; done; exit 1' > "$work/matte_$name.zip" &&
                unzip -tq "$work/matte_$name.zip" >/dev/null &&
                [[ $(stat -c %s "$work/matte_$name.zip") -le 5000000 ]]; then
            echo "matte_$name: export local presente; conferir maskKey e scene com log" >> "$work/status.txt"
        else
            rm -f "$work/matte_$name.zip"
            echo "matte_$name: export indisponivel" >> "$work/status.txt"
        fi
    fi
}
stage B '1/4 — Use foto ESTATICA do mar, mesmo crop, Depth Paisagem, luz 100%. Em Relógio > Diagnóstico de paisagem (R30), selecione B (R29 referência). Bloqueie, aguarde a máscara e tire uma captura B. Não altere tamanho, fonte, crop ou luz.'
stage A '2/4 — Selecione A (matte sem sombra). Volte à mesma lock screen e tire captura A. Compare o mesmo trecho da crista; não reaplique o wallpaper.'
stage C '3/4 — Selecione C (sem recorte binário do blur). Mesma foto e posição, capture C. Observe se aparecem resíduos da montanha ou se a borda muda.'
stage D '4/4 — Selecione D (recorte como sujeito). Capture D na mesma posição. Compare o contorno. Ao terminar, restaure B, a referência R29.'
complete=yes
