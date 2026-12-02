#!/data/data/com.termux/files/usr/bin/bash
# OULG PR217 R15: coleta física com vídeo, sem ADB, sem logcat contínuo ou wake lock.
# Base: coletor de vídeo R14 do proprietário; mudança: uptime via su na timeline do Termux.
# Gravação de tela só com autorização explícita do proprietário; vídeos e logs são privados.
set -u
umask 077
PKG=io.github.igorcv88.oneuiliquidglass
BITRATE=${OULG_BITRATE:-4000000}
INTERVAL=${OULG_LOG_INTERVAL:-12}
[[ $BITRATE =~ ^[0-9]+$ && $INTERVAL =~ ^[0-9]+$ ]] && (( INTERVAL >= 5 && BITRATE >= 500000 )) || { echo 'BITRATE/INTERVAL inválidos'; exit 1; }
for c in su zip unzip sha256sum gzip awk sed grep; do command -v "$c" >/dev/null || { echo "Falta comando: $c"; exit 1; }; done
root() { su -c "$1"; }
if ! root 'id -u' | grep -qx 0; then echo 'Autorize root para Termux e tente novamente.'; exit 1; fi
DEST="$HOME/storage/downloads"
[[ -d "$DEST" && -w "$DEST" ]] || { echo 'Pasta Download não acessível. Execute termux-setup-storage separadamente.'; exit 1; }
STAMP=$(date +%Y%m%d_%H%M%S)
WORK=$(mktemp -d "$HOME/.oulg_r14_video.XXXXXXXX") || exit 1
D="$WORK/diagnostico"; V="$WORK/video"; mkdir -p "$D/logs" "$V"
R="/data/local/tmp/oulg_r14_${STAMP}_$$"
OUT="$DEST/OULG_Clock_R14_Video_${STAMP}.zip"
COMPLETE=no; RECORD_STARTED=no; RECORD_OK=no; LOG_OK=no; WORKER=''; RECJOB=''; LOG_MODE=''; FORMAT=''
START_EPOCH=''; START_LOCAL=''
# R15: /proc/uptime is not readable from the Termux UID (R14 timeline had uptime= empty); read it
# through su, the same way the root recorder does. Empty only if su fails; never invented.
uptime_now() { su -c 'cut -d " " -f 1 /proc/uptime' 2>/dev/null | tr -d '\r'; }
mark() { printf '%s epoch=%s uptime=%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S %z')" "$(date +%s.%N)" "$(uptime_now)" "$*" | tee -a "$D/timeline.txt"; }
log_command() {
  local mode=$1 fmt=$2 args=''
  case "$mode" in main_system) args='-b main -b system';; default) args='';; main) args='-b main';; esac
  root "/system/bin/logcat -d $args -v $fmt -s OULG_CLOCK:V"
}
dump_logs() {
  local name=$1 mode fmt rc raw="$D/logs/$1.tmp"
  local -a modes=(main_system default main) formats=(epoch threadtime)
  [[ -z "$LOG_MODE" ]] || modes=("$LOG_MODE" main_system default main)
  [[ -z "$FORMAT" ]] || formats=("$FORMAT" epoch threadtime)
  for mode in "${modes[@]}"; do for fmt in "${formats[@]}"; do
    printf '%s %s %s %s start\n' "$(date +%s.%N)" "$name" "$mode" "$fmt" >> "$D/logcat_attempts.txt"
    log_command "$mode" "$fmt" > "$raw" 2> "$D/logs/${name}_${mode}_${fmt}.err"; rc=$?
    printf '%s %s exit=%s\n' "$(date +%s.%N)" "$name" "$rc" >> "$D/logcat_attempts.txt"
    if (( rc == 0 )) && ! grep -qiE 'permission denied|unable to open log|failed to open|inaccessible or not found' "$D/logs/${name}_${mode}_${fmt}.err"; then
      LOG_MODE=$mode; FORMAT=$fmt
      if gzip -c "$raw" > "$D/logs/${name}_${fmt}.log.gz"; then rm -f "$raw"; return 0; fi
      return 1
    fi
  done; done
  mv "$raw" "$D/logs/${name}_partial.log" 2>/dev/null || :
  echo "Falha no snapshot $name" >> "$D/status.txt"; return 1
}
snapshot() {
  local name=$1
  {
    date -Is; echo '== processos'; root 'echo systemui=$(pidof com.android.systemui) dressroom=$(pidof com.samsung.android.app.dressroom)'
    echo '== config'; root "/system/bin/content query --uri content://$PKG.config/v1/snapshot" || echo SNAPSHOT_FAILED
    echo '== wallpaper'; root '/system/bin/dumpsys wallpaper' | grep -iE 'mWallpaperComponent|mWhich|wallpaperId|mSceneId|mWallpaperType|mWpType|custompack|UnifiedWallpaperService' | head -100 || :
    echo '== AOD'; for k in aod_show_lockscreen_wallpaper aod_mode aod_tap_to_show; do printf '%s=' "$k"; root "/system/bin/settings get system $k"; done
  } > "$D/state_${name}.txt" 2>&1
}
stop_recorder() {
  root "/system/bin/touch '$R/stop'; if [ -s '$R/pid' ]; then p=\$(cat '$R/pid'); case \"\$(tr '\\000' ' ' < /proc/\$p/cmdline 2>/dev/null)\" in *'$R/'*) kill -INT \"\$p\" 2>/dev/null || true;; esac; fi" >> "$D/recorder_control.txt" 2>&1 || :
  local i
  for ((i=0;i<25;i++)); do root "test -f '$R/done'" >/dev/null 2>&1 && return 0; sleep 1; done
  return 1
}
copy_recordings() {
  local f size bytes good=0 failed=0
  while IFS= read -r f; do
    f=${f%$'\r'}
    [[ $f =~ ^(segment_[0-9]+\.(mp4|txt)|segments.tsv|recorder_status.txt)$ ]] || continue
    if root "/system/bin/cat '$R/$f'" > "$V/$f"; then
      size=$(root "/system/bin/stat -c %s '$R/$f'" 2>/dev/null | tr -d '\r')
      bytes=$(wc -c < "$V/$f" | tr -d ' ')
      if [[ $size != "$bytes" ]]; then echo "Copia incompleta: $f" >> "$D/status.txt"; failed=1; fi
      if [[ $f == *.mp4 && $bytes =~ ^[0-9]+$ ]] && (( bytes > 1024 )) && [[ $size == "$bytes" ]]; then good=$((good+1)); fi
    else failed=1; echo "Falha ao copiar $f" >> "$D/status.txt"; fi
  done < <(root "/system/bin/ls -1 '$R'" 2>/dev/null)
  echo "segmentos_copiados=$good falha_copia=$failed" >> "$D/status.txt"
  (( good > 0 && failed == 0 ))
}
finish() {
  trap - EXIT INT TERM
  touch "$WORK/stop_logs"
  # Stop capture immediately; allow the encoder to finalize the MP4.
  if [[ $RECORD_STARTED == yes ]]; then
    stop_recorder && RECORD_STOPPED=yes || RECORD_STOPPED=no
  else RECORD_STOPPED=no; fi
  if [[ -n $WORKER ]]; then
    local i
    for ((i=0;i<20;i++)); do kill -0 "$WORKER" 2>/dev/null || break; sleep 1; done
    if kill -0 "$WORKER" 2>/dev/null; then kill "$WORKER" 2>/dev/null || :; echo 'worker de snapshots não terminou no prazo' >> "$D/status.txt"; fi
    wait "$WORKER" 2>/dev/null || :
  fi
  if [[ $RECORD_STARTED == yes ]]; then
    if [[ $RECORD_STOPPED == yes ]]; then
      [[ -z $RECJOB ]] || wait "$RECJOB" 2>/dev/null || :
      if copy_recordings; then
        if [[ -s $V/recorder_status.txt ]] && grep -q '^finished=clean$' "$V/recorder_status.txt"; then RECORD_OK=yes; fi
      fi
    else
      echo "Gravador não confirmou encerramento. Originais preservados em $R" | tee -a "$D/status.txt"
    fi
  fi
  rm -f "$WORK/installed.apk"
  # Verify at least one new clock event in the post-start window. Dumps overlap.
  if [[ -n $START_EPOCH ]]; then
    count=0
    for f in "$D"/logs/*_epoch.log.gz; do
      [[ -f $f ]] || continue
      n=$(gzip -dc "$f" | awk -v t="$START_EPOCH" '$1+0>=t && /OULG_CLOCK[[:space:]]*:/{n++} END{print n+0}')
      count=$((count+n))
    done
    for f in "$D"/logs/*_threadtime.log.gz; do
      [[ -f $f ]] || continue
      n=$(gzip -dc "$f" | awk -v t="$START_LOCAL" '($1 " " substr($2,1,8))>=t && /OULG_CLOCK[[:space:]]*:/{n++} END{print n+0}')
      count=$((count+n))
    done
    printf 'eventos_OULG_CLOCK_novos_com_repeticoes=%s\n' "$count" >> "$D/status.txt"
    (( count > 0 )) && LOG_OK=yes
  fi
  printf 'etapas_concluidas=%s\nvideo_encerrado_e_copiado=%s\nlogs_novos=%s\n' "$COMPLETE" "$RECORD_OK" "$LOG_OK" >> "$D/status.txt"
  if [[ $COMPLETE != yes || $RECORD_OK != yes || $LOG_OK != yes ]]; then OUT="${OUT%.zip}_INCOMPLETO.zip"; fi
  echo 'Compactando diagnóstico e vídeos (MP4 sem recompressão)...'
  if (cd "$WORK" && zip -q -0 -r "$OUT" .) && unzip -tq "$OUT" >/dev/null; then
    echo "ZIP pronto: $OUT"; du -h "$OUT"
    if [[ $RECORD_OK == yes ]]; then root "/system/bin/rm -rf '$R'" >/dev/null 2>&1 || :; fi
    rm -rf "$WORK"
  else
    echo "Falha no ZIP; dados preservados em $WORK e $R" >&2
  fi
}
trap finish EXIT
trap 'exit 130' INT TERM
{
  root 'id; /system/bin/id -Z; /system/bin/getenforce; /system/bin/logcat -b main -b system -g'
  root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint; /system/bin/getprop ro.build.version.sdk'
} > "$D/device.txt" 2>&1
if ! dump_logs initial; then echo 'Falha na leitura direta de logcat; veja o ZIP incompleto.'; exit 1; fi
{
  date -Is; root "/system/bin/dumpsys package $PKG" | grep -E 'versionName=|versionCode=' | head -10
  APK=$(root "/system/bin/pm path $PKG" | tr -d '\r' | sed -n 's/^package://p' | head -1)
  if [[ $APK == /* && $APK != *"'"* ]] && root "/system/bin/cat '$APK'" > "$WORK/installed.apk" && [[ -s $WORK/installed.apk ]]; then
    unzip -p "$WORK/installed.apk" oulg/build-id.txt || echo BUILD_ID_UNAVAILABLE; echo
    sha256sum "$WORK/installed.apk" | awk '{print "apk_sha256=" $1}'
  else echo APK_READ_FAILED; fi
  rm -f "$WORK/installed.apk"
} > "$D/build.txt" 2>&1
cat "$D/build.txt"
if grep -qi 'eda724bf6a' "$D/build.txt"; then
  echo 'Este é o APK anterior da rodada 13 (eda724b). Instale o novo APK antes de coletar.' | tee -a "$D/status.txt"
  exit 1
fi
snapshot initial
printf '\nGravação integral da tela (sem áudio). Evite PIN, mensagens e notificações privadas.\nO Android pode ocultar superfícies protegidas e AOD; não será contornada essa proteção.\nO vídeo roda em segmentos de até 180 s, com possíveis intervalos entre arquivos.\nEspaço livre:\n'; df -h "$HOME" "$DEST"
printf '\nConfirme que instalou o APK novo e pressione Enter para iniciar a gravação.\n'; read -r || exit 130
# Root escreve exclusivamente em /data/local/tmp. Termux recebe os arquivos por stdout após encerrar.
root "/system/bin/mkdir -p '$R' && /system/bin/chmod 700 '$R'" || exit 1
cat > "$WORK/recorder.sh" <<'ROOT_SCRIPT'
#!/system/bin/sh
PATH=/system/bin:/system/xbin
D=$1; SIZE=$2; RATE=$3
cd "$D" || exit 1
now() { date +%s.%N; }
up() { cut -d ' ' -f 1 /proc/uptime; }
printf 'segment\tevent\tepoch_seconds\tuptime_seconds\texit_code\n' > segments.tsv
n=0; failures=0; clean=yes; recorded=no
while [ ! -f stop ]; do
  n=$((n+1)); name=$(printf 'segment_%04d' "$n")
  start=$(date +%s)
  printf '%s\tSTART_REQUEST\t%s\t%s\t-\n' "$name" "$(now)" "$(up)" >> segments.tsv
  if [ -n "$SIZE" ]; then
    /system/bin/screenrecord --verbose --size "$SIZE" --bit-rate "$RATE" --time-limit 180 "$D/$name.mp4" > "$name.txt" 2>&1 &
  else
    /system/bin/screenrecord --verbose --bit-rate "$RATE" --time-limit 180 "$D/$name.mp4" > "$name.txt" 2>&1 &
  fi
  p=$!; printf '%s\n' "$p" > pid
  if [ -f stop ]; then kill -INT "$p" 2>/dev/null || true; fi
  wait "$p"; rc=$?
  rm -f pid
  printf '%s\tEND\t%s\t%s\t%s\n' "$name" "$(now)" "$(up)" "$rc" >> segments.tsv
  [ -f stop ] && break
  if [ "$rc" -ne 0 ]; then printf 'segment_error segment=%s rc=%s\n' "$name" "$rc" >> recorder_status.txt; fi
  elapsed=$(($(date +%s)-start))
  if [ "$elapsed" -lt 5 ]; then
    failures=$((failures+1)); printf 'early_exit segment=%s rc=%s\n' "$name" "$rc" >> recorder_status.txt
    if [ -n "$SIZE" ]; then SIZE=''; fi
    # If recording worked earlier, do not abandon collection during display-off.
    if [ "$failures" -ge 3 ] && [ "$recorded" = no ]; then clean=no; break; fi
    sleep 2
  else
    failures=0
    if [ -s "$name.mp4" ]; then recorded=yes; fi
  fi
done
if [ "$clean" = yes ]; then echo finished=clean >> recorder_status.txt; else echo finished=error >> recorder_status.txt; fi
touch done
ROOT_SCRIPT
root "/system/bin/cat > '$R/recorder.sh'" < "$WORK/recorder.sh" || exit 1
# Preserve aspect ratio from effective wm size; cap at 1080px width, even dimensions.
SIZE=$(root '/system/bin/wm size' | awk -F': ' '/Physical size:|Override size:/{s=$2} END{gsub(/\r/,"",s);split(s,a,"x");w=a[1]+0;h=a[2]+0;if(w>0&&h>0){if(w>1080){h=h*1080/w;w=1080} w=int(w/2)*2;h=int(h/2)*2;printf "%dx%d",w,h}}')
[[ $SIZE =~ ^[0-9]+x[0-9]+$ ]] || SIZE=''
[[ ${OULG_NATIVE_SIZE:-0} == 1 ]] && SIZE=''
mark "RECORDING_REQUEST size=${SIZE:-native} bitrate=$BITRATE"
RECORD_STARTED=yes
root "/system/bin/sh '$R/recorder.sh' '$R' '$SIZE' '$BITRATE'" > "$D/recorder_launcher.txt" 2>&1 & RECJOB=$!
# Check a live recorder, not a marker written in Termux's private directory.
ready=no
for ((i=0;i<12;i++)); do
  if root "test -s '$R/pid' && kill -0 \$(cat '$R/pid') 2>/dev/null" >/dev/null 2>&1; then ready=yes; break; fi
  root "test -f '$R/done'" >/dev/null 2>&1 && break
  sleep 1
done
if [[ $ready == yes ]]; then
  # A PID alone is not proof that the encoder can create a recording.
  ready=no
  for ((i=0;i<15;i++)); do
    if root "for f in '$R'/segment_*.mp4; do [ -s \"\$f\" ] && exit 0; done; exit 1" >/dev/null 2>&1; then ready=yes; break; fi
    root "test -f '$R/done'" >/dev/null 2>&1 && break
    sleep 1
  done
fi
if [[ $ready != yes ]]; then echo 'screenrecord não iniciou. Erros serão incluídos no ZIP.'; exit 1; fi
mark 'RECORDING_PROCESS_ACTIVE'
# Only finite logcat -d snapshots, using the validated direct read method.
(
  trap - EXIT INT TERM
  j=0
  while [[ ! -e $WORK/stop_logs ]]; do
    j=$((j+1)); dump_logs "periodic_$(printf '%05d' "$j")" || :
    for ((k=0;k<INTERVAL;k++)); do [[ ! -e $WORK/stop_logs ]] || break; sleep 1; done
  done
) & WORKER=$!
START_EPOCH=$(date +%s)
START_LOCAL=$(date '+%m-%d %H:%M:%S')
mark COLLECTION_START
stage() {
  local key=$1 desc=$2 note=''
  printf '\n%s\nPressione Enter para marcar o início (vídeo já gravando).\n' "$desc"; read -r || exit 130
  mark "${key}_START"; dump_logs "${key}_before" || :; snapshot "${key}_before"
  printf 'Faça os testes. Volte ao Termux e pressione Enter para encerrar; pode digitar uma nota curta antes do Enter.\n'
  read -r note || exit 130
  mark "${key}_END nota=$note"; dump_logs "${key}_after" || :; snapshot "${key}_after"
}
stage S1_SAMSUNG '1/5 — Samsung nativa. Depth OFF, Glass ON. Restaure perfil óptico padrão atualizado (se disponível). Teste wake 3x, repouso, refração 0/100/130/200%, céu uniforme e transição montanha/céu. Observe véu, travamento, cor única e textura ampliada. Compare Fill e Glass.'
stage S2_APPLE '2/5 — Apple personalizada. Compare Fill/Glass, número 2, peso, expansão máxima, wake e mudança de minuto se possível. Não mude outras opções ópticas sem registrar.'
stage S3_DEPTH_EDITOR '3/5 — Depth ON. No editor, mover/redimensionar, Stretch, trocar fonte/peso, cancelar e salvar. Na lock screen, observe sujeito à frente/atrás, recorte, shading e tela preta. Alterne Depth OFF/ON.'
stage S4_ROTATION '4/5 — Wallpaper rotativo. Salve com Depth ON na cena A; percorra todas as cenas disponíveis por bloqueio/despertar, idealmente A→B→C→D→A. Observe Depth, Stretch, textura e máscara em cada uma. Desligue Depth e verifique restauração em cenas subsequentes.'
stage S5_AOD_FREE '5/5 — Collapse/expand, AOD e reprodução livre. AOD OFF e ON, repouso e wake repetidos, com wallpaper se disponível. Reproduza shader monocromático, recorte deslocado ou fundo preto no estado awake. Explore outros defeitos. A gravação não termina até retornar e concluir esta etapa.'
mark COLLECTION_END
dump_logs final || :; snapshot final
COMPLETE=yes
