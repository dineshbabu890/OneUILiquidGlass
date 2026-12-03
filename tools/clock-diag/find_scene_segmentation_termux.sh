#!/data/data/com.termux/files/usr/bin/bash
# OULG R17 — fase P0 do item 3: quem, no aparelho, separa céu / paisagem / pessoa (efeito de clima).
# Só metadados: pacotes, nomes e tamanhos de entradas de modelo/biblioteca, serviços/providers
# declarados, e linhas de log das tags candidatas durante a aplicação de um efeito de clima.
# Nenhum APK, imagem, pixel ou conteúdo de foto é copiado. Root via su, sem ADB. Privado.
set -u -o pipefail
umask 077
for c in su unzip zip grep sed awk; do command -v "$c" >/dev/null || { echo "Falta comando: $c"; exit 1; }; done
root() { su -c "$1"; }
root 'id -u' | grep -qx 0 || { echo 'Autorize root para o Termux e tente novamente.'; exit 1; }
DEST="$HOME/storage/downloads"; [[ -d "$DEST" && -w "$DEST" ]] || DEST="$HOME"
WORK=$(mktemp -d "$HOME/.oulg_p0.XXXXXXXX") || exit 1
OUT="$DEST/OULG_R17_P0_Segmentacao_$(date +%Y%m%d_%H%M%S).zip"
trap 'rm -rf "$WORK"' EXIT
PKGS='wallpaper|weather|visual|vision|aicore|vexfwk|scene|segment|photoeditor|deepsky|galaxyai|intelligence|dressroom|aodservice|livefx|effect'
MODEL='\.(tflite|dlc|snf|bin|onnx|ort|model|nb|pb|caffemodel|mnn|tnn|serialized)$'
HINT='(sky|seg|scene|depth|weather|matt|semantic|layer|portrait|human|background|parse|vex|snpe|qnn|hta|npu)'
REDACT='s#(content://|file://|/storage/|/sdcard/)[^] ,;})"]*#<path>#g'

root '/system/bin/pm list packages -f' | tr -d '\r' | grep -iE "$PKGS" | sort > "$WORK/packages.txt"
echo "pacotes candidatos: $(wc -l < "$WORK/packages.txt")"
: > "$WORK/entries.txt"
# fd 3: su may read stdin and would eat the package list.
while IFS= read -r line <&3; do
  apk=${line#package:}; pkg=${apk##*=}; apk=${apk%=*}
  [[ $apk == /* && $apk != *"'"* ]] || continue
  dir=$(dirname "$apk")
  {
    echo "== $pkg $apk"
    root "/system/bin/dumpsys package $pkg" | grep -E 'versionName=|versionCode=' | head -2
    # Listing only (names and sizes): the APK itself never leaves the device.
    root "cat '$apk'" | { cat > "$WORK/tmp.apk"; unzip -l "$WORK/tmp.apk" 2>/dev/null; } \
      | awk '{print $1, $4}' | grep -iE "$MODEL|lib/.*$HINT|assets/.*$HINT" | head -80
    rm -f "$WORK/tmp.apk"
    # Split APKs and on-disk models/libraries next to the base APK.
    root "ls -lR '$dir' 2>/dev/null" | grep -iE "$MODEL|\.so$|split_" | awk '{print $5, $NF}' | head -40
  } >> "$WORK/entries.txt" 2>&1
  {
    echo "== $pkg"
    root "/system/bin/dumpsys package $pkg" | grep -iE 'Service|Provider|authority|permission' \
      | grep -iE "$HINT|weather|effect|ai|vision|segment" | sed -E "$REDACT" | head -60
  } >> "$WORK/components.txt" 2>&1
done 3< "$WORK/packages.txt"
# Vendor/system model stores (names only).
for d in /system/etc /vendor/etc /vendor/lib64 /system/lib64 /product/etc /system_ext/etc /vendor/firmware; do
  root "find '$d' -maxdepth 3 -type f 2>/dev/null" | grep -iE "$MODEL" | grep -iE "$HINT" | head -60
done > "$WORK/system_models.txt" 2>&1
root '/system/bin/service list' | grep -iE 'vex|vision|aicore|segment|scene|weather|visual' > "$WORK/binder_services.txt" 2>&1

printf '\nAgora aplique um efeito de CLIMA a um wallpaper (Galaxy AI / Wallpaper e estilo).\nPressione Enter ANTES de aplicar.\n'; read -r || exit 130
root '/system/bin/logcat -c' || :
date +%s.%N > "$WORK/weather_start.txt"
printf 'Aplique o efeito, espere terminar, volte e pressione Enter.\n'; read -r || exit 130
root '/system/bin/logcat -d -b main -b system -v epoch' \
  | grep -iE 'segment|sky|weather|vexfwk|vex_|depth|layer|matting|semantic|tflite|snpe|qnn|npu|wallpaper' \
  | sed -E "$REDACT" | head -4000 > "$WORK/weather_logcat.txt"
root '/system/bin/dumpsys activity processes' | grep -iE 'ProcessRecord\{' | grep -iE "$PKGS" | sed -E "$REDACT" > "$WORK/processes_after.txt"
(cd "$WORK" && zip -q -r "$OUT" . -x tmp.apk) && echo "ZIP pronto: $OUT (privado)."
