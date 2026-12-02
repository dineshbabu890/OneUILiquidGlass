#!/data/data/com.termux/files/usr/bin/bash
# OULG PR217 R15 — cópia LOCAL e PRIVADA dos APKs do editor (Dressroom) e do plugin AOD, para
# análise do caminho de medição do Stretch no editor (ClockStretchData). Sem ADB: root via su.
# Não publique o resultado: são binários da Samsung, só para análise privada do proprietário.
set -u
for c in su sha256sum zip; do command -v "$c" >/dev/null || { echo "Falta comando: $c"; exit 1; }; done
su -c 'id -u' | grep -qx 0 || { echo 'Root indisponível para o Termux.'; exit 1; }
DEST="$HOME/storage/downloads"; [[ -d "$DEST" && -w "$DEST" ]] || DEST="$HOME"
OUT="$DEST/OULG_EditorAPKs_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT"
for pkg in com.samsung.android.app.dressroom com.samsung.android.app.aodservice; do
  mkdir -p "$OUT/$pkg"
  su -c "/system/bin/dumpsys package $pkg" | grep -E 'versionName=|versionCode=' | head -4 > "$OUT/$pkg/version.txt"
  su -c "/system/bin/pm path $pkg" | tr -d '\r' | sed -n 's/^package://p' | while read -r apk; do
    [[ "$apk" == /* && "$apk" != *"'"* ]] || continue
    name=$(basename "$apk")
    su -c "cat '$apk'" > "$OUT/$pkg/$name" && echo "copiado $pkg/$name"
  done
done
(cd "$OUT" && find . -type f -name '*.apk' -exec sha256sum {} \; > SHA256SUMS)
(cd "$DEST" && zip -qr "$(basename "$OUT").zip" "$(basename "$OUT")") && rm -rf "$OUT"
echo "Pronto: $DEST/$(basename "$OUT").zip (privado; envie só na conversa de análise)."
