#!/system/bin/sh
# Lock screen clock (Depth) collection, manual stages. Nothing runs by itself: each stage starts
# and ends with Enter. No automatic key presses, no timers. Video only in the optional stage 2,
# started and ended by you (at most 30 s, 540p, ~4 MB). Package well under 30 MB.
# Root, from Termux:  su -c 'sh /sdcard/Download/collect-lock-clock.sh'
# Changes nothing persistent: debug.oulg.trace is set to 1 during the capture and restored.
set -u

if [ "$(id -u)" != 0 ]; then
    printf 'Rode como root: su -c '\''sh /sdcard/Download/collect-lock-clock.sh'\''\n' >&2
    exit 1
fi

STAMP=$(date '+%Y%m%d_%H%M%S')
NAME="OULG_CLOCK_${STAMP}"
OUT_ROOT=/sdcard/Download
OUT="$OUT_ROOT/$NAME"
mkdir -p "$OUT" || exit 1
LOG_PID=
REC_PID=
TRACE_BEFORE=$(getprop debug.oulg.trace)
LOG_CAP=$((24 * 1024 * 1024))

mark() {
    printf '%s %s\n' "$1" "$(date '+%s.%N')" >> "$OUT/markers.txt"
    /system/bin/log -p i -t OULG_CLOCK "MARK $1" 2>/dev/null || true
    printf '[%s] %s\n' "$(date '+%H:%M:%S')" "$1"
}

identity() {
    printf 'SystemUI PID=%s\n' "$(pidof com.android.systemui)"
    dumpsys package io.github.igorcv88.oneuiliquidglass | grep -E 'versionName=|lastUpdateTime=' | head -2
    logcat -d -v epoch -s OULG:I 2>/dev/null | grep -E 'event=MODULE_(LOADED|IDENTITY)' | tail -2
}

# Stage: Enter starts, Enter ends; "x" + Enter while it runs marks "I saw the failure now".
stage() {
    printf '\n== %s ==\n%s\nEnter para INICIAR.' "$1" "$2"
    read -r _
    mark "${1}_START"
    printf 'Rodando. Viu o erro? digite x + Enter na hora. Enter (vazio) para FINALIZAR.\n'
    while read -r k; do
        [ -z "$k" ] && break
        mark "${1}_FAILURE_SEEN"
    done
    mark "${1}_END"
}

stop_video() {
    if [ -n "$REC_PID" ]; then
        kill -2 "$REC_PID" 2>/dev/null || true
        wait "$REC_PID" 2>/dev/null || true
        REC_PID=
    fi
}

finish() {
    trap - EXIT HUP INT TERM
    stop_video
    mark CAPTURE_END
    sleep 1
    if [ -n "$LOG_PID" ]; then kill "$LOG_PID" 2>/dev/null || true; wait "$LOG_PID" 2>/dev/null || true; fi
    setprop debug.oulg.trace "$TRACE_BEFORE"
    SIZE=$(stat -c %s "$OUT/clock.log" 2>/dev/null || echo 0)
    if [ "$SIZE" -gt "$LOG_CAP" ]; then
        tail -c "$LOG_CAP" "$OUT/clock.log" > "$OUT/clock.tmp" && mv "$OUT/clock.tmp" "$OUT/clock.log"
        printf 'clock.log truncated to the last %s bytes (was %s)\n' "$LOG_CAP" "$SIZE" >> "$OUT/environment.txt"
    fi
    identity > "$OUT/module_identity_after.txt" 2>&1
    tar -czf "$OUT.tar.gz" -C "$OUT_ROOT" "$NAME" 2>/dev/null || true
    printf '\nPronto. Envie: %s (%s bytes)\n' "$OUT.tar.gz" "$(stat -c %s "$OUT.tar.gz" 2>/dev/null)"
}
trap finish EXIT HUP INT TERM

{
    printf 'Lock clock / %s\n' "$(date '+%Y-%m-%d %H:%M:%S %z')"
    getprop | grep -E '^\[debug\.oulg\.|ro\.build\.fingerprint'
} > "$OUT/environment.txt"
identity > "$OUT/module_identity_before.txt" 2>&1

setprop debug.oulg.trace 1
# Clock lines only (the OULG tag of notifications made the earlier packages huge).
logcat -v epoch -T 1 -s OULG_CLOCK:I AndroidRuntime:E > "$OUT/clock.log" 2>/dev/null &
LOG_PID=$!

stage STRESS "Faça o seu teste normal: bloquear, acender, desbloquear, puxar a central, notificações.
Sem vídeo. Pode durar o quanto quiser."

printf '\n== VIDEO (opcional) ==\nQuer gravar um trecho curto do erro? digite v + Enter. Só Enter pula.\n'
read -r want
if [ "$want" = v ]; then
    printf 'Enter para INICIAR a gravação (máx. 30 s).'
    read -r _
    screenrecord --time-limit 30 --size 540x1170 --bit-rate 1000000 "$OUT/erro.mp4" > /dev/null 2>&1 &
    REC_PID=$!
    mark VIDEO_START
    printf 'Gravando. x + Enter marca o erro; Enter (vazio) PARA.\n'
    while read -r k; do
        [ -z "$k" ] && break
        mark VIDEO_FAILURE_SEEN
    done
    stop_video
    mark VIDEO_END
fi
