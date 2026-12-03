#!/data/data/com.termux/files/usr/bin/bash
# OULG R21 — coleta focada: expansão salva pelo gerenciador Samsung, data centralizada, auditoria de
# luminância e contorno, Depth de paisagem (segmentação local do céu), descida das notificações e
# margem abaixo do pescoço.
# Root via su, sem ADB. Só metadados: linhas OULG_CLOCK e linhas de geometria/estado das tags
# Samsung listadas. Caminhos e URIs viram <path>. Nenhum pixel, foto, texto de notificação ou APK
# sai do aparelho. A configuração aparece nos logs do próprio módulo.
set -u -o pipefail
umask 077
PKG=io.github.igorcv88.oneuiliquidglass
for c in su zip unzip gzip awk sed grep wc; do command -v "$c" >/dev/null || { echo "Falta comando: $c"; exit 1; }; done
root() { su -c "$1"; }
root 'id -u' | grep -qx 0 || { echo 'Autorize root para o Termux e tente novamente.'; exit 1; }
DEST="$HOME/storage/downloads"
[[ -d "$DEST" && -w "$DEST" ]] || { echo 'Pasta Download não acessível. Execute termux-setup-storage separadamente.'; exit 1; }
# Sanitização: validada antes de qualquer etapa (o R17 perdeu todas as linhas por um sed inválido).
REDACT='s#(content://|file://|/storage/|/sdcard/|/data/)[^] ,;})"]*#<path>#g'
probe=$(printf 'x content://a/b) /data/c]\n' | sed -E "$REDACT") || { echo 'Expressão de sanitização inválida.'; exit 1; }
[[ $probe == 'x <path>) <path>]' ]] || { echo "Sanitização incorreta: $probe"; exit 1; }
STAMP=$(date +%Y%m%d_%H%M%S)
WORK=$(mktemp -d "$HOME/.oulg_r21.XXXXXXXX") || exit 1
D="$WORK/diagnostico"; mkdir -p "$D/logs"
OUT="$DEST/OULG_Clock_R21_${STAMP}.zip"
COMPLETE=no
EMPTY=0
PATTERN='OULG_CLOCK|OULG_| OULG *:|EditorStretchAreaMediatorImpl|Stretch__|RunStretchMeasureProcessUseCase|GetClockMovableAreaRegionUseCase|ClockStretchMeasureManager|NotifStackSizeCalc|SharedNotificationContainerInteractor|KeyguardClockPositionAlgorithm|VexFwk|vexfwk|isAvailable :|WeatherEffect|WeatherSurfaceView|WeatherWallpaperPreview|EffectPreviewController|GetObjectProcess|SribObjectCaptureImpl|init api must be called first|StretchAnimator|ClockAnimationStateManager|SemFaceDetection|wpcropfetcher'
mark() { printf '%s epoch=%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S %z')" "$(date +%s.%N)" "$*" | tee -a "$D/timeline.txt"; }
# Um snapshot só conta se o logcat, o filtro, a sanitização e a compressão funcionaram e se houver
# linhas do módulo; um log vazio é registrado como VAZIO e a coleta sai como INCOMPLETA.
dump_logs() {
  local name=$1 need=${2:-1} lines module
  if root '/system/bin/logcat -d -b main -b system -v epoch' 2> "$D/logs/$name.err" \
      | { grep -E "$PATTERN" || true; } | sed -E "$REDACT" | gzip -c > "$D/logs/$name.log.gz"; then
    lines=$(gzip -dc "$D/logs/$name.log.gz" | wc -l)
    module=$(gzip -dc "$D/logs/$name.log.gz" | grep -c 'OULG_CLOCK' || true)
    printf '%s linhas=%s modulo=%s\n' "$name" "$lines" "$module" >> "$D/status.txt"
    if (( need && module == 0 )); then echo "$name VAZIO (nenhuma linha OULG_CLOCK)" | tee -a "$D/status.txt"; EMPTY=1; fi
  else
    echo "$name FALHOU (logcat/filtro/compressão)" | tee -a "$D/status.txt"; EMPTY=1
  fi
}
state() {
  { date -Is; root 'echo systemui=$(pidof com.android.systemui) dressroom=$(pidof com.samsung.android.app.dressroom) vexfwk=$(pidof com.samsung.android.vexfwk.service)'; } > "$D/state_$1.txt" 2>&1
}
finish() {
  trap - EXIT INT TERM
  printf 'etapas_concluidas=%s logs_vazios=%s\n' "$COMPLETE" "$EMPTY" >> "$D/status.txt"
  [[ $COMPLETE == yes && $EMPTY == 0 ]] || OUT="${OUT%.zip}_INCOMPLETO.zip"
  if (cd "$WORK" && zip -q -r "$OUT" .) && unzip -tq "$OUT" >/dev/null; then
    echo "ZIP pronto: $OUT"; rm -rf "$WORK"
  else echo "Falha no ZIP; dados preservados em $WORK" >&2; fi
  [[ $EMPTY == 0 ]] || echo 'ATENÇÃO: há etapas sem linhas do módulo; veja diagnostico/status.txt.'
}
trap finish EXIT
trap 'exit 130' INT TERM
{
  root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint'
  for p in $PKG com.samsung.android.app.aodservice com.samsung.android.app.dressroom com.samsung.android.vexfwk.service; do
    echo "== $p"; root "/system/bin/dumpsys package $p" | grep -E 'versionName=|versionCode=' | head -2 || echo ausente
  done
  # Depth de paisagem: nível de proteção da permissão de bind do VexFwk e se a SystemUI a tem (só metadados).
  echo "== vexfwk permission"
  root "/system/bin/dumpsys package com.samsung.android.vexfwk.service" | grep -A3 'permission.BIND_BROKER_SERVICE' | head -8 || echo ausente
} > "$D/device.txt" 2>&1
cat "$D/device.txt"
root '/system/bin/logcat -G 16M' >/dev/null 2>&1 || :
root '/system/bin/logcat -c' || echo 'logcat -c falhou; os snapshots trarão linhas anteriores.' >> "$D/status.txt"
state initial
stage() {
  local key=$1 desc=$2 need=${3:-1} note=''
  printf '\n%s\nPressione Enter para marcar o início.\n' "$desc"; read -r || exit 130
  mark "${key}_START"; state "${key}_before"
  printf 'Faça a etapa. Volte ao Termux e pressione Enter; pode digitar uma nota curta antes do Enter.\n'
  read -r note || exit 130
  mark "${key}_END nota=$note"; dump_logs "$key" "$need"; state "${key}_after"
  root '/system/bin/logcat -c' || :
}
stage L5_EXPANSION '1/5 — Depth ON, Ocultar o cadeado = 1, Posição vertical = 100%. Expansão = 50%, desperte 2x; Expansão = 100%, desperte 3x. Anote se, em 100%, os números ficam mais altos que em 50% e ocupam o espaço liberado acima, sem corte e sem passar da área de widgets.'
stage D5_DATE '2/5 — Data: Tamanho = 70%, Peso = 600, Data translúcida = 1. Desperte 3x. Anote se a data está centrada sobre o relógio. Depois desligue a Data e desperte 1x.'
stage G5_GLASS '3/5 — Depth ON, a foto do mar (fotografia única). Desperte 3x. Anote se o contorno dos números ficou mais fino e suave, sem reflexos muito claros nem linhas escuras abruptas, e se a foto no bloqueio está mais escura que na galeria.'
stage P5_LANDSCAPE '4/5 — Depth ON, uma foto de PAISAGEM com montanhas e céu (fotografia única). Desperte 3x. Anote se o relógio fica atrás das montanhas e na frente do céu. Repita com uma foto sem céu visível e anote se o relógio fica na posição normal.'
stage N5_NOTIF '5/5 — Depth ON, Adaptativo, 2 notificações, foto de pessoa. Desperte 5x com o botão lateral. Anote se a descida dos cartões é suave e sem engasgos, se o vidro aparece junto com os cartões (sem clarão) e se há uma pequena folga abaixo do pescoço.'
mark COLLECTION_END
COMPLETE=yes
