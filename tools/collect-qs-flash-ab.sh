#!/system/bin/sh
# OULG — Coleta complementar A/B para isolamento do clarão central no QS.
# Execução no Termux (com su), avanço manual por Enter, arquivo consolidado em /sdcard/Download.

set -u

TS="$(date +%Y%m%d_%H%M%S)"
OUT_DIR="/data/local/tmp/oulg_qs_ab_${TS}"
TAR_OUT="/sdcard/Download/OULG_QS_AB_${TS}.tar.gz"

mkdir -p "$OUT_DIR"

log_mark() {
    su -c "log -t OULG_DIAG '$1'"
    printf "%s %s\n" "$(date '+%F %T %z')" "$1" >> "$OUT_DIR/timeline.txt"
}

step() {
    NUM="$1"
    LABEL="$2"
    PROP_VAL="$3"
    printf "\n========================================\n"
    printf "ETAPA %s: %s\n" "$NUM" "$LABEL"
    printf "debug.oulg.qslayers = '%s'\n" "$PROP_VAL"
    printf "========================================\n"
    su -c "setprop debug.oulg.qslayers '$PROP_VAL'"
    log_mark "BEGIN_${NUM} ${LABEL} qslayers=${PROP_VAL:-none}"
    printf "Feche e reabra o QS, observe se o clarão central aparece (ou some) e pressione ENTER..."
    read -r _
    log_mark "END_${NUM} ${LABEL}"
}

printf "Iniciando coleta A/B do clarão central no QS...\n"
su -c "setprop debug.oulg.trace 1"
su -c "setprop debug.oulg.qslayers ''"
su -c "logcat -c"

su -c "logcat -v threadtime -s OULG:V OULG_DIAG:V OULG_SF:V" > "$OUT_DIR/qs_ab.log" 2>&1 &
LOG_PID=$!

cleanup() {
    su -c "setprop debug.oulg.qslayers ''"
    su -c "setprop debug.oulg.trace 0"
    kill "$LOG_PID" 2>/dev/null || true
}
trap cleanup EXIT

log_mark "START"

step 1 "Baseline (todas as 3 camadas ativas: Compose + AGSL + Compositor)" ""
step 2 "Sem Compositor profile 3 (all:1 — restam Compose + AGSL)" "all:1"
step 3 "Sem AGSL (all:2 — restam Compose + Compositor)" "all:2"
step 4 "Sem Compose outline (all:4 — restam AGSL + Compositor)" "all:4"
step 5 "Somente Compositor (all:6 — Compose e AGSL desligados)" "all:6"

su -c "setprop debug.oulg.qslayers ''"
log_mark "FINISH"

kill "$LOG_PID" 2>/dev/null || true
sleep 1

tar -czf "$TAR_OUT" -C "$OUT_DIR" .
printf "\nArquivo consolidado salvo em: %s\n" "$TAR_OUT"
