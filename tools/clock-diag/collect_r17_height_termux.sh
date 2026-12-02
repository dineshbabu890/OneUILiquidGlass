#!/data/data/com.termux/files/usr/bin/bash
# OULG R17 — coleta "Altura com Depth" (fase A do item 2). Sem ADB, sem vídeo, sem logcat contínuo.
# Só metadados: linhas OULG_CLOCK e as linhas de geometria do Stretch da própria Samsung
# (região, retângulos, alturas). Caminhos de arquivo/URIs são substituídos por <path>. Privado.
set -u -o pipefail
umask 077
PKG=io.github.igorcv88.oneuiliquidglass
for c in su zip unzip sha256sum gzip awk sed grep; do command -v "$c" >/dev/null || { echo "Falta comando: $c"; exit 1; }; done
root() { su -c "$1"; }
root 'id -u' | grep -qx 0 || { echo 'Autorize root para o Termux e tente novamente.'; exit 1; }
DEST="$HOME/storage/downloads"
[[ -d "$DEST" && -w "$DEST" ]] || { echo 'Pasta Download não acessível. Execute termux-setup-storage separadamente.'; exit 1; }
STAMP=$(date +%Y%m%d_%H%M%S)
WORK=$(mktemp -d "$HOME/.oulg_r17.XXXXXXXX") || exit 1
D="$WORK/diagnostico"; mkdir -p "$D/logs"
OUT="$DEST/OULG_Clock_R17_Altura_${STAMP}.zip"
COMPLETE=no
# Samsung stretch geometry (AOD in SystemUI, editor in Dressroom) and the module's own lines.
PATTERN='OULG_CLOCK|RunStretchMeasureProcessUseCase|GetClockMovableAreaRegionUseCase|ClockStretchMeasureManager|EditorStretchAreaMediatorImpl|Stretch__|ClockPositionCalculator|apply fontHeight|skip fontHeight|StretchArea|StretchClockPositionSuggester|GetObjectProcess|SribObjectCaptureImpl|ObjectBitmapRegionDetector|SaveImageMaker|init api must be called first|MultiplePreviewController'
REDACT='s#(content://|file://|/storage/|/sdcard/|/data/)[^] ,;})"]*#<path>#g'
mark() { printf '%s epoch=%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S %z')" "$(date +%s.%N)" "$*" | tee -a "$D/timeline.txt"; }
dump_logs() {
  local name=$1
  if root '/system/bin/logcat -d -b main -b system -v epoch' 2> "$D/logs/$name.err" \
      | grep -E "$PATTERN" | sed -E "$REDACT" | gzip -c > "$D/logs/$name.log.gz"; then
    printf '%s linhas=%s\n' "$name" "$(gzip -dc "$D/logs/$name.log.gz" | wc -l)" >> "$D/status.txt"
  else echo "Falha no snapshot $name" >> "$D/status.txt"; fi
}
snapshot() {
  {
    date -Is; root 'echo systemui=$(pidof com.android.systemui) dressroom=$(pidof com.samsung.android.app.dressroom)'
    echo '== config'; root "/system/bin/content query --uri content://$PKG.config/v1/snapshot" | grep -E 'surface\.clock\.|enabled' || echo SNAPSHOT_FAILED
  } > "$D/state_$1.txt" 2>&1
}
finish() {
  trap - EXIT INT TERM
  printf 'etapas_concluidas=%s\n' "$COMPLETE" >> "$D/status.txt"
  [[ $COMPLETE == yes ]] || OUT="${OUT%.zip}_INCOMPLETO.zip"
  if (cd "$WORK" && zip -q -r "$OUT" .) && unzip -tq "$OUT" >/dev/null; then
    echo "ZIP pronto: $OUT"; rm -rf "$WORK"
  else echo "Falha no ZIP; dados preservados em $WORK" >&2; fi
}
trap finish EXIT
trap 'exit 130' INT TERM
{
  root '/system/bin/wm size; /system/bin/wm density; /system/bin/getprop ro.build.fingerprint'
  for p in $PKG com.samsung.android.app.aodservice com.samsung.android.app.dressroom; do
    echo "== $p"; root "/system/bin/dumpsys package $p" | grep -E 'versionName=|versionCode=' | head -2
  done
} > "$D/device.txt" 2>&1
cat "$D/device.txt"
root '/system/bin/logcat -c' || echo 'logcat -c falhou; os snapshots trarão linhas anteriores.' >> "$D/status.txt"
snapshot initial
stage() {
  local key=$1 desc=$2 note=''
  printf '\n%s\nPressione Enter para marcar o início.\n' "$desc"; read -r || exit 130
  mark "${key}_START"; snapshot "${key}_before"
  printf 'Faça a etapa. Volte ao Termux e pressione Enter; pode digitar uma nota curta antes do Enter.\n'
  read -r note || exit 130
  mark "${key}_END nota=$note"; dump_logs "$key"; snapshot "${key}_after"
}
stage P0_SAVE_DEPTH_ON '1/6 — Depth ON. Abra Wallpaper e estilo, escolha uma FOTO com pessoa, ajuste o recorte, SALVE. Repita com outra foto. Anote se salvou, travou ou mostrou erro.'
stage H1_DEPTH_OFF '2/6 — Depth OFF. Bloqueie e desperte 2x. Anote a altura (esticado de forma adaptativa, como a Samsung).'
stage H2_DEPTH_ON '3/6 — Depth ON, expansão 100%. Bloqueie e desperte 2x. Todos os dígitos com a MESMA altura, até widgets/atalhos; sujeito à frente.'
stage H3_EXPANSION '4/6 — Depth ON. No app, Relógio > Expansão com Depth = 50%. Bloqueie e desperte 2x. Altura menor, igual em todos os dígitos.'
stage H4_EDITOR '5/6 — Depth ON. Abra o editor da lock screen, toque no relógio: o preview deve ter a mesma altura da lock screen e o sujeito à frente; mova/zoom a foto. SALVE. Desperte 2x.'
stage H5_PHOTOS '6/6 — Depth ON. Troque para 2–3 fotos com o sujeito em posições diferentes (alto, baixo, lateral). Desperte 2x em cada.'
mark COLLECTION_END
dump_logs final
COMPLETE=yes
