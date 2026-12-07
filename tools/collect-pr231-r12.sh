#!/system/bin/sh
# PR 231, round 12: lock screen clock (Samsung clock blur) and notification arrival on the lock screen.
# Root, from Termux:  su -c 'sh /sdcard/Download/collect-pr231-r12.sh'
# Changes nothing persistent: debug.oulg.trace is set to 1 during the capture and restored.
# Posts 3 test notifications from the shell package (title "OULG R12 n"); clear them afterwards.
set -u

if [ "$(id -u)" != 0 ]; then
    printf 'Rode como root: su -c '\''sh /sdcard/Download/collect-pr231-r12.sh'\''\n' >&2
    exit 1
fi

STAMP=$(date '+%Y%m%d_%H%M%S')
NAME="OULG_PR231_R12_${STAMP}"
OUT_ROOT=/sdcard/Download
OUT="$OUT_ROOT/$NAME"
mkdir -p "$OUT" || exit 1
LOG_PID=
REC_PID=
TRACE_BEFORE=$(getprop debug.oulg.trace)

mark() {
    printf '%s %s\n' "$1" "$(date '+%s.%N')" >> "$OUT/markers.txt"
    /system/bin/log -p i -t OULG_R12_TEST "$1" 2>/dev/null || true
    printf '[%s] %s\n' "$(date '+%H:%M:%S')" "$1"
}

identity() {
    PID=$(pidof com.android.systemui)
    printf 'SystemUI PID=%s\n' "$PID"
    dumpsys package io.github.igorcv88.oneuiliquidglass | grep -E 'codePath=|versionName=|lastUpdateTime=' | head -3
    logcat -d -v epoch -s OULG:I 2>/dev/null | grep -E 'event=MODULE_(LOADED|IDENTITY)' | tail -4
}

finish() {
    trap - EXIT HUP INT TERM
    mark CAPTURE_END
    if [ -n "$REC_PID" ]; then wait "$REC_PID" 2>/dev/null || true; fi
    sleep 1
    if [ -n "$LOG_PID" ]; then kill "$LOG_PID" 2>/dev/null || true; wait "$LOG_PID" 2>/dev/null || true; fi
    setprop debug.oulg.trace "$TRACE_BEFORE"
    # Only the module, the test markers and crashes go in the package: the full buffer passed 100 MB.
    grep -E "OULG|AndroidRuntime|FATAL" "$OUT/full.tmp" > "$OUT/live.log" 2>/dev/null
    rm -f "$OUT/full.tmp"
    identity > "$OUT/module_identity_after.txt" 2>&1
    {
        for E in MODULE_LOADED MODULE_IDENTITY CLOCK_SAMSUNG_BLUR CLOCK_DATE_NATIVE_COLOR CLOCK_PATH_BODY_INSTALL \
                 CLOCK_PATH_BODY_CLEAR CLOCK_GLASS_MATERIAL CLOCK_DEPTH_BLUR_PROBE OPTICS OPTICS_FINAL \
                 POPUP_CONTRAST SHADE_TONE_APPLY GLASS_APPLIED LIFECYCLE ROW_FRAME KG_WAKE_FRAME; do
            printf '%s=%s\n' "$E" "$(grep -c "event=$E \|: $E " "$OUT/live.log" 2>/dev/null)"
        done
        printf 'nativeBlur=true: %s\n' "$(grep -c 'nativeBlur=true' "$OUT/live.log" 2>/dev/null)"
    } > "$OUT/status.txt"
    tar -czf "$OUT.tar.gz" -C "$OUT_ROOT" "$NAME" 2>/dev/null || true
    printf '\nPronto. Envie: %s\n' "$OUT.tar.gz"
    printf 'Limpe as notificações "OULG R12" da central.\n'
}
trap finish EXIT HUP INT TERM

{
    printf 'PR231 R12 / %s\n' "$(date '+%Y-%m-%d %H:%M:%S %z')"
    getprop | grep -E '^\[debug\.oulg\.|ro\.build\.fingerprint'
    cat /data/misc/surfaceflinger/oulg_build 2>/dev/null
} > "$OUT/environment.txt"
cat /data/misc/surfaceflinger/oulg_build > "$OUT/sf_identity.txt" 2>/dev/null
identity > "$OUT/module_identity_before.txt" 2>&1
logcat -d -v epoch 2>/dev/null | grep -E "OULG|AndroidRuntime|FATAL" > "$OUT/history.log"

setprop debug.oulg.trace 1
logcat -v epoch -T 1 > "$OUT/full.tmp" 2>/dev/null &
LOG_PID=$!

printf '\nRoteiro (o script conduz tudo; não desbloqueie até o fim):\n'
printf '  1. a tela apaga e acende sozinha na tela de bloqueio\n'
printf '  2. fique parado 8 s olhando o relógio (data e dígitos)\n'
printf '  3. chegam 3 notificações, uma a cada 8 s; não toque\n'
printf '  4. a tela apaga e acende mais 3 vezes (relógio a cada despertar); não toque\n'
printf '  5. depois disso, puxe a central uma vez e solte (10 s)\n'
printf 'Começa em 5 s.\n'
sleep 5

mark LOCK
input keyevent 223
sleep 3
screenrecord --time-limit 75 --size 720x1560 --bit-rate 4000000 "$OUT/lock.mp4" > "$OUT/record.log" 2>&1 &
REC_PID=$!
sleep 1
mark VIDEO_START
mark WAKE
input keyevent 224
sleep 8
mark CLOCK_IDLE_END

N=1
while [ "$N" -le 3 ]; do
    mark "NOTIFY_$N"
    cmd notification post -t "OULG R12 $N" "oulg_r12_$N" "Teste de chegada no bloqueio $N" > /dev/null 2>&1 \
        || mark "NOTIFY_${N}_FAILED"
    sleep 8
    N=$((N + 1))
done

C=1
while [ "$C" -le 3 ]; do
    mark "SLEEP_$C"
    input keyevent 223
    sleep 3
    mark "WAKE_$C"
    input keyevent 224
    sleep 6
    C=$((C + 1))
done

mark PULL_WINDOW_START
sleep 10
mark PULL_WINDOW_END
wait "$REC_PID" 2>/dev/null || true
REC_PID=
mark VIDEO_END
