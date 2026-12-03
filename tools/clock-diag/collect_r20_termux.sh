#!/data/data/com.termux/files/usr/bin/bash
# OULG R20 — coleta focada: estabilidade da data, expansão até o topo liberado, redimensionamento
# livre no editor, capacidade e região semântica das notificações (rosto/objeto nativos da Samsung),
# auditoria de luminância e resultado persistente da sonda do Depth de paisagem (VexFwk).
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
WORK=$(mktemp -d "$HOME/.oulg_r20.XXXXXXXX") || exit 1
D="$WORK/diagnostico"; mkdir -p "$D/logs"
OUT="$DEST/OULG_Clock_R20_${STAMP}.zip"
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
  # R20: se a SystemUI tem a permissão, e se concedida (a resposta conclusiva vem do próprio sistema).
  echo "== systemui BIND_BROKER_SERVICE"
  root "/system/bin/dumpsys package com.android.systemui" | grep -E 'vexfwk.*BIND_BROKER_SERVICE' | head -4 || :
  echo "== vexfwk service component"
  root "/system/bin/dumpsys package com.samsung.android.vexfwk.service" | grep -E 'Service|exported|permission=' | head -12 || :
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
stage D4_DATE '1/5 — No app, Data: Tamanho = 70%, Peso = 600, Data translúcida = 1. Bloqueie e desperte 10x (2–3 s entre cada); troque o papel de parede uma vez; no editor da Samsung troque a fonte do relógio, salve; desperte 3x. Depois desligue a Data no app e desperte 1x. Anote se a data encolhe a cada despertar, se pisca sem estilo no primeiro quadro e se volta exatamente ao original da Samsung.'
stage L4_EXPANSION '2/5 — Depth ON, Ocultar o cadeado = 1, Posição vertical = 100%. Expansão = 0%, desperte 2x; 50%, desperte 2x; 100%, desperte 2x. Anote a altura dos números em cada valor (com 100% os números devem ocupar a altura liberada acima, sem corte).'
stage E4_EDITOR '3/5 — Depth ON, Data em 70% e cadeado oculto no app. Abra o editor da Samsung, toque no relógio e redimensione livremente: o mais largo e o mais alto que conseguir. Salve, volte à tela de bloqueio e desperte 3x. Anote se o gesto é fluido como com as personalizações desligadas, os limites que encontrou e se o sujeito fica na frente dos números depois de salvar.'
stage N4_NOTIF '4/5 — Depth ON, Adaptativo. Para cada foto (pessoa de camisa fechada, pessoa de camisa aberta, animal, objeto/carro, paisagem sem sujeito): com 1, depois 2, depois 5 notificações, bloqueie e desperte 2x. Anote se o primeiro cartão aparece inteiro com a prateleira de excedentes, se rosto/pescoço/gola (ou peito na camisa aberta, ou cabeça do animal) ficam livres e se, na paisagem, as notificações ficam na posição normal da Samsung.'
stage O4_OPTICS '5/5 — Depth ON, uma foto de PAISAGEM como fotografia única. Desperte 5x com o botão lateral e anote se há clarão ou descida brusca da data/relógio ao acender. Depois compare o brilho da foto no bloqueio com a galeria.'
mark COLLECTION_END
COMPLETE=yes
