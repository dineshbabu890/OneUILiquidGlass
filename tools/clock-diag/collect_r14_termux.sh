#!/data/data/com.termux/files/usr/bin/bash
# PR217 R14 — Termux local com root; sem ADB, sem logcat -c, sem wake lock.
# Base: coletor v3 da rodada 13. Só metadados OULG_CLOCK; nenhuma captura de tela ou pixel.
# O snapshot do provider via root continua recusado (ACL inalterada); as flags efetivas aparecem
# em CLOCK_MATERIAL_PROFILE (SystemUI) e CLOCK_EDITOR_CONFIG (Dressroom).
set -u
PKG=io.github.igorcv88.oneuiliquidglass
HERE=$(cd -- "$(dirname -- "$0")" && pwd)
for c in su zip unzip sha256sum; do command -v "$c" >/dev/null || { echo "Falta comando: $c"; exit 1; }; done
if ! su -c 'id -u' | grep -qx 0; then echo 'Root indisponível para o Termux. Autorize su no mecanismo de root e tente novamente.'; exit 1; fi
STAMP=$(date +%Y%m%d_%H%M%S)
DEST="$HOME/storage/downloads"
[[ -d "$DEST" && -w "$DEST" ]] || DEST="$HOME"
WORK=$(mktemp -d "$HOME/.oulg_r14.XXXXXXXX") || exit 1
D="$WORK/diagnostico"; mkdir -p "$D"
OUT="$DEST/OULG_Clock_R14_$STAMP.zip"
COMPLETE=no; LOG_MODE=''
if [[ -d "$HERE/handoff" ]]; then cp -R "$HERE/handoff/." "$WORK/"; else echo 'Pacote de contexto não encontrado ao lado do script; ZIP conterá somente diagnóstico.' | tee -a "$D/status.txt"; fi
root() { su -c "$1"; }
mark() {
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S %z')" "$1" | tee -a "$D/timeline.txt"
}
finish() {
  trap - EXIT INT TERM
  rm -f "$WORK/installed.apk"
  printf 'coleta_completa=%s\n' "$COMPLETE" >> "$D/status.txt"
  printf 'linhas_OULG_CLOCK_nos_dumps_com_repeticoes=%s\n' "$(awk '/ OULG_CLOCK[[:space:]]*:/{n++} END{print n+0}' "$D"/logcat_*.log 2>/dev/null || true)" >> "$D/status.txt"
  if [[ "$COMPLETE" != yes ]]; then OUT="${OUT%.zip}_INCOMPLETO.zip"; fi
  if (cd "$WORK" && zip -qr "$OUT" .) && unzip -tq "$OUT" >/dev/null; then
    rm -rf "$WORK"
    printf '\nZIP pronto: %s\n' "$OUT"
  else
    printf '\nFalha ao compactar. Dados preservados em: %s\n' "$WORK" >&2
  fi
}
trap finish EXIT
trap 'exit 130' INT TERM
snapshot() {
  local name="$1"
  {
    echo "== $name $(date -Is)"
    echo '== processos'
    root 'echo systemui=$(pidof com.android.systemui) dressroom=$(pidof com.samsung.android.app.dressroom)'
    echo '== snapshot do módulo'
    root "/system/bin/content query --uri content://$PKG.config/v1/snapshot" || echo 'SNAPSHOT_FAILED'
    echo '== wallpaper (campos selecionados)'
    root '/system/bin/dumpsys wallpaper' | grep -iE 'mWallpaperComponent|mWhich|wallpaperId|mSceneId|mWallpaperType|mWpType|custompack|UnifiedWallpaperService' | head -100 || true
    echo '== AOD'
    for k in aod_show_lockscreen_wallpaper aod_mode aod_tap_to_show; do printf '%s=' "$k"; root "/system/bin/settings get system $k"; done
  } > "$D/state_${name}.txt" 2>&1
}
# Capturas finitas em primeiro plano; nenhuma dependência de PID ou marcador.
# Não limpar o buffer: os dumps podem conter eventos históricos e repetidos.
log_command() {
  case "$1" in
    main_system) root "/system/bin/logcat -d -b main -b system -v threadtime -s OULG_CLOCK:V" ;;
    default) root "/system/bin/logcat -d -v threadtime -s OULG_CLOCK:V" ;;
    main) root "/system/bin/logcat -d -b main -v threadtime -s OULG_CLOCK:V" ;;
  esac
}
dump_logs() {
  local name="$1" mode rc
  local -a modes=(main_system default main)
  [[ -z "$LOG_MODE" ]] || modes=("$LOG_MODE" main_system default main)
  for mode in "${modes[@]}"; do
    printf '%s dump=%s mode=%s\n' "$(date -Is)" "$name" "$mode" >> "$D/logcat_attempts.txt"
    log_command "$mode" > "$D/logcat_${name}.log" 2> "$D/logcat_${name}_${mode}.err"
    rc=$?
    printf 'exit=%s\n' "$rc" >> "$D/logcat_attempts.txt"
    if [[ "$rc" -eq 0 ]] && ! grep -qiE 'permission denied|unable to open log|failed to open|inaccessible or not found' "$D/logcat_${name}_${mode}.err"; then
      LOG_MODE="$mode"
      printf 'dump=%s mode=%s\n' "$name" "$mode" >> "$D/status.txt"
      return 0
    fi
    mv "$D/logcat_${name}.log" "$D/logcat_${name}_${mode}_partial.log"
    cat "$D/logcat_${name}_${mode}.err" >&2
  done
  echo "Falha na leitura direta de logcat: $name" | tee -a "$D/status.txt"
  return 1
}
{
  echo '== identidade root'; root 'id; /system/bin/id -Z; /system/bin/getenforce'
  echo '== buffer'; root '/system/bin/logcat -b main -b system -g'
} > "$D/root_probe.txt" 2>&1
if ! dump_logs initial; then
  cat "$D/root_probe.txt" >&2
  exit 1
fi
echo 'Leitura direta do logcat concluída. Iniciando coleta.'
if ! grep -qE ' OULG_CLOCK[[:space:]]*:' "$D/logcat_initial.log"; then
  echo 'Nenhum evento OULG_CLOCK no dump inicial; os testes podem gerar novos eventos.'
fi
mark 'COLLECTION_START'
{
  echo '== build instalado'; date -Is
  root '/system/bin/getprop ro.build.fingerprint'; root '/system/bin/getprop ro.build.version.sdk'
  root "/system/bin/dumpsys package $PKG" | grep -E 'versionName=|versionCode=' | head -10
  APK=$(root "/system/bin/pm path $PKG" | tr -d '\r' | sed -n 's/^package://p' | head -1)
  if [[ "$APK" == /* && "$APK" != *"'"* ]]; then
    if root "/system/bin/cat '$APK'" > "$WORK/installed.apk" && [[ -s "$WORK/installed.apk" ]]; then
      echo '== build-id'; unzip -p "$WORK/installed.apk" oulg/build-id.txt || echo 'BUILD_ID_UNAVAILABLE'; echo
      sha256sum "$WORK/installed.apk" | awk '{print "apk_sha256=" $1}'
    else echo 'APK_READ_FAILED'; fi
    rm -f "$WORK/installed.apk"
  else echo 'APK_PATH_UNAVAILABLE'; fi
} > "$D/build.txt" 2>&1
snapshot initial
stage() {
  local key="$1" desc="$2"
  printf '\n%s\nPressione Enter para iniciar.\n' "$desc"
  read -r || exit 130
  mark "${key}_START"
  dump_logs "${key}_before" || exit 1
  snapshot "${key}_before"
  echo 'Faça os testes, volte ao Termux e pressione Enter. Não use Ctrl+C para trocar de etapa.'
  read -r || exit 130
  mark "${key}_END"
  dump_logs "${key}_after" || exit 1
  snapshot "${key}_after"
}
stage S1_GLASS 'ETAPA 1/3 — Vidro e fonte. Depth OFF, Glass ON. Fonte Samsung primeiro, depois Apple; em cada uma compare Fill e Glass, Thin e Bold, compacto e expandido. Refração 0/100/130/200% (volte à lock screen a cada ajuste). Use céu uniforme e uma foto com horizonte/linhas. Apague/acenda 5x com a mesma foto e observe quanto tempo o relógio fica nativo. Verifique a data.'
stage S2_DEPTH_EDITOR 'ETAPA 2/3 — Depth e editor. Foto estática com sujeito sobre o relógio. Depth ON: confirme oclusão e ausência de Stretch por sujeito; expansão manual. Depth OFF e ON de novo. No editor: verifique preview Glass, arraste, redimensione, troque fonte/peso, troque a foto sem salvar, cancele; reabra e salve.'
stage S3_ROTATION_AOD 'ETAPA 3/3 — Coleção A/B/C/D com sujeitos sobre o relógio, salvando no editor apenas com A visível. Depth ON. Cicle A→B→C→D→A duas voltas sem reabrir o editor; em cada cena observe logo no wake e após estabilizar (Depth, sem Stretch). Mude o minuto em uma cena. Depois AOD ON com e sem wallpaper: bloqueie, aguarde 10s, desperte (3x); teste collapse/expand. Sem wake lock.'
dump_logs final || exit 1
snapshot final
mark 'COLLECTION_END'
if grep -qE ' OULG_CLOCK[[:space:]]*:' "$D"/logcat_*_after.log "$D/logcat_final.log"; then
  printf 'observacao=Os dumps podem conter historico; correlacionar com timeline, sem garantia de cobertura integral.\n' >> "$D/status.txt"
  COMPLETE=yes
else
  echo 'Nenhum evento OULG_CLOCK nas capturas finais. ZIP incompleto; verifique a instrumentação e acesso aos buffers.' | tee -a "$D/status.txt"
  exit 1
fi
