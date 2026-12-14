#!/data/data/com.termux/files/usr/bin/sh
# OneUILiquidGlass — InstallerX Revived diagnostic collection (P0B dialogs + P1 main interface).
#
# One run, four stages, each started and ended by Enter only (no end timers). Inside a stage you never
# come back to Termux: screenshots and compositor snapshots are taken automatically when the module
# reports a state worth capturing (IX_SHOT / IX_SF lines: a window added, a layout settled, each step of
# the experimental region), plus a sparse heartbeat. Logs are the module's own lines only (tag OULG,
# metadata, never notification or app text).
#
# Changes made, all restored on exit (normal, error or Ctrl-C):
#   debug.oulg.ixprobe=1   probe hooks in the InstallerX process (read when the process starts)
#   debug.oulg.ixregion    "cycle" during stage 1 only: the EXPERIMENTAL optical region (see below)
#   InstallerX is force-stopped twice (start, end) so the probe loads and unloads. Nothing else of
#   InstallerX, InxLocker, SystemUI or the compositor is touched; no optical parameter is changed.
#
# EXPERIMENTAL REGION (stage 1 only, isolated, reversible): on each InstallerX dialog the module steps
# through native -> veil -> body -> optic -> restored, 3 s each (~12 s), then puts the dialog back
# exactly as it was. Keep the first dialog still for ~15 s when the stage tells you.
#
# Output: /sdcard/Download/OULG_IX_PROBE_<ts>.tar.gz (split into .part-aa, .part-ab ... of 28 MB when
# larger). Screens can show personal content (app names, file names): do not publish the raw archive.
#
# Requirements: root (su); LSPosed scope of the module must include the InstallerX Revived package
# used, and the module build from the probe PR installed. No reboot of the device or system_server is
# requested or performed.
#
# Usage: sh collect-installerx-probe.sh            (test build com.rosan.installer.x.revived.test)
#        sh collect-installerx-probe.sh --producao  (release build com.rosan.installer.x.revived)

set -u

TS="$(date +%Y%m%d_%H%M%S)"
NAME="OULG_IX_PROBE_${TS}"
OUT="/sdcard/Download/${NAME}"
ARCHIVE="/sdcard/Download/${NAME}.tar.gz"
PART_BYTES=$((28 * 1024 * 1024))
SHOT_BUDGET_KB=$((30 * 1024))      # PNGs per stage (region steps may use 20 MB more)
SF_MAX=24                          # compositor snapshots per stage
HEARTBEAT_S=12
# InstallerX package: the test build by default; "--producao" (or IX_PACKAGE=...) selects another.
IX_TEST="com.rosan.installer.x.revived.test"
IX_PROD="com.rosan.installer.x.revived"
IX="${IX_PACKAGE:-$IX_TEST}"
case "${1:-}" in
    --producao|--production|--prod) IX="$IX_PROD" ;;
    --teste|--test|"") ;;
    *) echo "uso: sh collect-installerx-probe.sh [--teste | --producao]"; exit 64 ;;
esac
case "$IX" in
    "$IX_TEST"|"$IX_PROD") ;;
    *) echo "pacote nao suportado pela sondagem: $IX (use $IX_TEST ou $IX_PROD)"; exit 64 ;;
esac
OULG="io.github.igorcv88.oneuiliquidglass"
TAGS="OULG:I OULG_MARK:I"
mkdir -p "$OUT" || { echo "nao consigo escrever em $OUT"; exit 1; }

root() { su -c "$*"; }
uptime_s() { cut -d ' ' -f 1 /proc/uptime; }

# ---------------------------------------------------------------- properties (snapshot + restore)
PROPS="debug.oulg.ixprobe debug.oulg.ixregion"
for p in $PROPS; do echo "$p=$(getprop "$p")" >> "$OUT/props-orig.txt"; done
RESTORED=0
WPID=""; LPID=""
stop_bg() {
    [ -n "$WPID" ] && { touch "$OUT/.stop"; kill "$WPID" 2>/dev/null; WPID=""; }
    [ -n "$LPID" ] && { kill "$LPID" 2>/dev/null; root "pkill -f 'logcat -v threadtime -v uptime -s OULG'" 2>/dev/null; LPID=""; }
}
restore() {
    [ "$RESTORED" = 1 ] && return
    RESTORED=1
    stop_bg
    while IFS= read -r line; do
        k="${line%%=*}"; v="${line#*=}"
        root "setprop $k '$v'" 2>/dev/null
    done < "$OUT/props-orig.txt"
    root "am force-stop $IX" 2>/dev/null
    echo "[restaurado] propriedades: $(tr '\n' ' ' < "$OUT/props-orig.txt"); InstallerX encerrado (sem sondagem no proximo inicio)."
}
trap 'restore; exit 130' INT TERM
trap restore EXIT

mark() {
    u="$(uptime_s)"
    echo "$1 $2 boottime=$u wall=$(date -Iseconds)" >> "$OUT/marks.txt"
    root "log -t OULG_MARK '$1 $2 boottime=$u'" 2>/dev/null
}

identity() {
    {
        echo "=== $(date -Iseconds) boottime=$(uptime_s)"
        apk="$(root "pm path $OULG" 2>/dev/null | head -n 1 | sed 's/^package://')"
        echo "oulg_apk=$apk"
        echo "oulg_sha256=$(root "sha256sum '$apk'" 2>/dev/null | cut -d ' ' -f 1)"
        root "dumpsys package $OULG" 2>/dev/null | grep -m 2 -E "versionCode|versionName"
        echo "installerx_package=$IX"
        ixapk="$(root "pm path $IX" 2>/dev/null | head -n 1 | sed 's/^package://')"
        echo "installerx_apk=$ixapk"
        echo "installerx_sha256=$(root "sha256sum '$ixapk'" 2>/dev/null | cut -d ' ' -f 1)"
        root "dumpsys package $IX" 2>/dev/null | grep -m 2 -E "versionCode|versionName"
        echo "sf_build=$(root 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)"
        echo "sf.optics=$(getprop debug.oulg.sf.optics) sfrefract=$(getprop debug.oulg.sfrefract) sf.clear=$(getprop debug.oulg.sf.clear)"
        echo "disable_window_blurs=$(settings get global disable_window_blurs 2>/dev/null)"
        echo "sf_blur_supported=$(getprop ro.surface_flinger.supports_background_blur) disableBlur=$(getprop persist.sysui.disableBlur)"
        echo "display=$(root 'wm size' 2>/dev/null | tr '\n' ' ') density=$(root 'wm density' 2>/dev/null | tr '\n' ' ')"
        echo "night=$(root 'cmd uimode night' 2>/dev/null)"
        for p in $PROPS; do echo "$p=$(getprop "$p")"; done
    } > "$1"
}

# ---------------------------------------------------------------- captures
shot() {
    # $1 stage dir, $2 tag (reason), $3 1 = region step (own budget)
    d="$1/shots"; mkdir -p "$d"
    used="$(du -sk "$d" 2>/dev/null | cut -f 1)"; used="${used:-0}"
    limit=$SHOT_BUDGET_KB; [ "$3" = 1 ] && limit=$((SHOT_BUDGET_KB + 20 * 1024))
    [ "$used" -ge "$limit" ] && { echo "skip-budget $2" >> "$1/shots.txt"; return; }
    b="$(uptime_s)"
    f="$d/s_${b}_$2.png"
    root "screencap -p '$f'" 2>/dev/null
    [ -s "$f" ] || { echo "fail $2 boottime=$b" >> "$1/shots.txt"; return; }
    h="$(md5sum "$f" | cut -d ' ' -f 1)"
    if [ "$h" = "$(cat "$1/.lasthash" 2>/dev/null)" ] && [ "$3" != 1 ]; then
        rm -f "$f"; echo "same $2 boottime=$b" >> "$1/shots.txt"; return
    fi
    echo "$h" > "$1/.lasthash"
    echo "shot $(basename "$f") boottime=$b reason=$2" >> "$1/shots.txt"
}

sf_snapshot() {
    # $1 stage dir, $2 tag
    n="$(ls "$1/sf" 2>/dev/null | grep -c '^sf_')"
    [ "$n" -ge "$SF_MAX" ] && { echo "skip-sf $2" >> "$1/shots.txt"; return; }
    mkdir -p "$1/sf"
    b="$(uptime_s)"
    root "dumpsys SurfaceFlinger" > "$1/sf/sf_${b}_$2.txt" 2>/dev/null
    grep -n -i -E "blur|Dim Layer|installer\.x\.revived|cornerRadius|backgroundBlurRadius" "$1/sf/sf_${b}_$2.txt" \
        > "$1/sf/blur_${b}_$2.txt" 2>/dev/null
    gzip -f "$1/sf/sf_${b}_$2.txt"
    root "dumpsys window windows" 2>/dev/null | gzip > "$1/sf/win_${b}_$2.txt.gz"
    echo "sf sf_${b}_$2 boottime=$b" >> "$1/shots.txt"
}

watcher() {
    # $1 stage dir: follows the stage log, captures on IX_SHOT / IX_SF, heartbeat when idle.
    log="$1/logcat.txt"; last=0; beat="$(date +%s)"
    while [ ! -e "$OUT/.stop" ]; do
        n="$(wc -l < "$log" 2>/dev/null)"; n="${n:-0}"
        if [ "$n" -gt "$last" ]; then
            sed -n "$((last + 1)),${n}p" "$log" | grep -E "event=IX_(SHOT|SF) " | while IFS= read -r l; do
                reason="$(echo "$l" | sed -n 's/.*reason=\([^ ]*\).*/\1/p' | tr -c 'A-Za-z0-9_-' '_' | cut -c 1-40)"
                case "$l" in
                    *event=IX_SF*) region=0; case "$reason" in region*) region=1 ;; esac
                        shot "$1" "$reason" "$region"; sf_snapshot "$1" "$reason" ;;
                    *) shot "$1" "$reason" 0 ;;
                esac
                beat="$(date +%s)"
            done
            last="$n"
        fi
        now="$(date +%s)"
        if [ $((now - beat)) -ge "$HEARTBEAT_S" ]; then shot "$1" heartbeat 0; beat="$now"; fi
        sleep 0.3
    done
}

summary() {
    l="$1/logcat.txt"
    {
        echo "probe_ready=$(grep -c 'event=IX_PROBE ready=1' "$l")"
        echo "abi_ready=$(grep -c 'event=IX_ABI ready=true' "$l") abi_failed=$(grep -c 'event=IX_ABI .*ready=false' "$l")"
        echo "windows_added=$(grep -c 'event=IX_WINDOW .*event=add' "$l") dialogs=$(grep -c 'event=IX_DIALOG .*event=show' "$l")"
        echo "tree_dumps=$(grep -c 'event=IX_TREE ' "$l") nodes=$(grep -c 'event=IX_NODE ' "$l")"
        echo "frames=$(grep -c 'event=IX_FRAME ' "$l") ops=$(grep -c 'event=IX_OP ' "$l") rn=$(grep -c 'event=IX_RN ' "$l")"
        echo "blur_tx=$(grep -c 'event=IX_BLUR_TX ' "$l") region_steps=$(grep -c 'event=IX_REGION_PHASE ' "$l")"
        echo "errors=$(grep -c -E 'event=IX_[A-Z_]*FAILED' "$l") log_cap=$(grep -c 'event=IX_LOG_CAP' "$l")"
        echo "shots=$(grep -c '^shot ' "$1/shots.txt" 2>/dev/null) sf=$(grep -c '^sf ' "$1/shots.txt" 2>/dev/null)"
    } > "$1/summary.txt"
    cat "$1/summary.txt"
}

stage() {
    # $1 id, $2 region value, $3 instruction
    echo ""
    echo "================================================================"
    echo "ETAPA $1"
    echo "$3"
    printf "[Enter] iniciar  |  p + [Enter] pular > "
    read -r a
    case "$a" in p|P) echo "PULADA $1" >> "$OUT/stages.txt"; return 0 ;; esac
    d="$OUT/$1"; mkdir -p "$d"; rm -f "$OUT/.stop"
    root "setprop debug.oulg.ixregion '$2'"
    identity "$d/identity.txt"
    root "logcat -c" 2>/dev/null
    root "logcat -v threadtime -v uptime -s $TAGS" > "$d/logcat.txt" 2>/dev/null &
    LPID=$!
    sleep 0.5
    mark BEGIN "$1"
    watcher "$d" &
    WPID=$!
    echo ""
    echo "  >> Faca agora todas as acoes desta etapa no aparelho. Nao precisa voltar ao Termux."
    printf "  >> Ao terminar, volte aqui e pressione [Enter] para encerrar a etapa $1 > "
    read -r _
    mark END "$1"
    sleep 1.2
    stop_bg
    root "setprop debug.oulg.ixregion ''"
    summary "$d"
    gzip -f "$d/logcat.txt"
    rm -f "$d/.lasthash"
    echo "CONCLUIDA $1" >> "$OUT/stages.txt"
}

# ---------------------------------------------------------------- preflight
echo "OneUILiquidGlass / InstallerX probe -> $OUT"
root "id" 2>/dev/null | grep -q "uid=0" || { echo "root (su) necessario"; exit 1; }
echo "Pacote InstallerX: $IX"
root "pm path $IX" 2>/dev/null | grep -q '^package:' || {
    echo "$IX nao esta instalado. Use --producao para $IX_PROD (ou --teste para $IX_TEST)."; exit 3; }
identity "$OUT/identity-before.txt"
cat "$OUT/identity-before.txt"
root "setprop debug.oulg.ixprobe 1"
root "setprop debug.oulg.ixregion ''"
root "am force-stop $IX"
mkdir -p "$OUT/preflight"
root "logcat -c" 2>/dev/null
root "logcat -v threadtime -v uptime -s $TAGS" > "$OUT/preflight/logcat.txt" 2>/dev/null &
LPID=$!
root "monkey -p $IX -c android.intent.category.LAUNCHER 1" >/dev/null 2>&1
echo "Abrindo o InstallerX para verificar a sondagem (5 s)..."
sleep 5
stop_bg
if grep -q "event=IX_PROBE ready=1" "$OUT/preflight/logcat.txt"; then
    echo "OK sondagem ativa no InstallerX ($(grep -c 'event=IX_ABI ready=true' "$OUT/preflight/logcat.txt") ABI Compose resolvida(s))"
    grep -E "event=IX_ABI .*ready=false" "$OUT/preflight/logcat.txt" | head -n 3
else
    cat <<'EOF'
FALHA: o InstallerX nao carregou a sondagem (sem IX_PROBE ready=1).
 - No LSPosed, ative o escopo do modulo para o InstallerX Revived usado (pacote acima);
 - confirme que o APK instalado e o deste PR;
 - depois rode o script de novo (nao e preciso reiniciar o aparelho, so o app).
EOF
    printf "Continuar mesmo assim? [s/N] > "; read -r a; [ "$a" = s ] || [ "$a" = S ] || exit 2
fi
gzip -f "$OUT/preflight/logcat.txt"
echo "Volte para o Termux se o InstallerX ficou em primeiro plano."

# ---------------------------------------------------------------- stages
stage 1-reinstalacao cycle "Dialogo de reinstalacao, opcoes avancadas e selecao de splits.
  1. Abra um APK de um app JA INSTALADO pelo InstallerX (gerenciador de arquivos > abrir com InstallerX).
  2. Quando o dialogo aparecer, NAO toque nele por ~15 s: a REGIAO EXPERIMENTAL passa por
     native -> veil -> body -> optic -> restored (3 s cada) e volta ao original sozinha.
  3. Depois: abra as opcoes avancadas / menu estendido, role, alterne opcoes; abra a selecao de splits
     (um APKS/XAPK/APKM se tiver), marque e desmarque itens; volte; abra e feche menus.
  4. Cancele/feche sem instalar (ou instale, se quiser registrar a transicao)."

stage 2-atualizacao "" "Atualizacao, downgrade, progresso e conclusao.
  1. Abra um APK de versao MAIS NOVA de um app instalado e instale: dialogo, progresso, conclusao.
  2. Se tiver, abra um APK de versao MAIS ANTIGA (downgrade): dialogo/aviso, e cancele ou prossiga.
  3. Na tela de conclusao, interaja com os botoes (abrir/concluir)."

stage 3-desinstalacao "" "Desinstalacao e dialogos secundarios.
  1. Desinstale um app de teste pelo InstallerX (ou por Configuracoes > Apps > Desinstalar, se o
     InstallerX for o desinstalador): dialogo, confirmacao, progresso, conclusao.
  2. Abra dialogos secundarios que existirem (opcoes, avisos, erro de arquivo invalido)."

stage 4-interface "" "Interface principal, navegacao, cards e menus.
  1. Abra o InstallerX pelo icone; percorra todas as abas/paginas de configuracoes.
  2. Abra cards, listas, o historico, a edicao de configuracao; abra menus suspensos e dialogos
     de configuracao; use voltar entre paginas (animacoes de navegacao).
  3. Alterne tema claro/escuro do InstallerX se quiser registrar os dois."

# ---------------------------------------------------------------- archive
restore
identity "$OUT/identity-after.txt"
cd /sdcard/Download || exit 1
tar -czf "$ARCHIVE" "$NAME" 2>/dev/null
size="$(wc -c < "$ARCHIVE")"
if [ "$size" -gt "$PART_BYTES" ]; then
    split -b "$PART_BYTES" -d -a 2 "$ARCHIVE" "${ARCHIVE}.part-"
    rm -f "$ARCHIVE"
    echo ""
    echo "Arquivo dividido (cada parte < 30 MB):"
    ls -l "${ARCHIVE}".part-*
    echo "Para juntar: cat ${NAME}.tar.gz.part-* > ${NAME}.tar.gz"
else
    echo ""
    echo "Arquivo: $ARCHIVE ($((size / 1024 / 1024)) MB)"
fi
echo "Pasta bruta mantida em $OUT (pode apagar depois de enviar)."
