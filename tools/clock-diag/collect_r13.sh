#!/usr/bin/env bash
# OULG clock — diagnostic collection for round 13 (run on a PC with adb, device connected).
# Collects only OULG_CLOCK metadata (no images, no notification text) from EVERY process
# (SystemUI and Dressroom), plus build, wallpaper and settings state.
# Usage: bash collect_r13.sh   (follow the prompts; Ctrl+C ends each logging step)
set -u
OUT="OULG_Clock_R13_$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT"
PKG=io.github.igorcv88.oneuiliquidglass

echo "== build" | tee "$OUT/state.txt"
APK=$(adb shell pm path $PKG | head -1 | sed 's/package://' | tr -d '\r')
adb pull "$APK" "$OUT/installed.apk" >/dev/null
unzip -p "$OUT/installed.apk" oulg/build-id.txt >> "$OUT/state.txt"; echo >> "$OUT/state.txt"
sha256sum "$OUT/installed.apk" >> "$OUT/state.txt"
adb shell dumpsys package $PKG | grep -E "versionName|versionCode" >> "$OUT/state.txt"
rm -f "$OUT/installed.apk"

echo "== processes" >> "$OUT/state.txt"
adb shell 'echo systemui=$(pidof com.android.systemui) dressroom=$(pidof com.samsung.android.app.dressroom)' >> "$OUT/state.txt"

echo "== module snapshot (flags and clock parameters)" >> "$OUT/state.txt"
adb shell content query --uri content://$PKG.config/v1/snapshot >> "$OUT/state.txt" 2>&1

echo "== wallpaper / AOD settings (ids, types, no image)" >> "$OUT/state.txt"
adb shell dumpsys wallpaper | grep -iE "mWallpaperComponent|mWhich|wallpaperId|mSceneId|type|custompack|Unified" | head -60 >> "$OUT/state.txt"
for k in aod_show_lockscreen_wallpaper aod_mode aod_tap_to_show; do
  echo "$k=$(adb shell settings get system $k)" >> "$OUT/state.txt"
done

step() {
  echo
  echo ">>> $1"
  echo "    (o log está gravando; faça o passo e depois aperte Ctrl+C)"
  adb logcat -c
  adb logcat -v threadtime -s OULG_CLOCK:V > "$OUT/$2.log"
}
trap 'true' INT
step "1) Tela bloqueada, Depth DESLIGADO, vidro ligado, fonte Apple: apague e acenda a tela 3x; espere 10 s em repouso; mude Refração 0% -> 100% -> 200% no app; volte ao lock." step1_material
step "2) Fonte Samsung, mesmo teste do passo 1 (apagar/acender 3x, repouso 10 s)." step2_samsung_font
step "3) Depth LIGADO com o relógio sobre o sujeito: bloqueie, espere 10 s; desligue o Depth e espere 10 s." step3_depth
step "4) Editor: segure na tela bloqueada, abra o editor, mova/redimensione o relógio, troque a fonte, Cancelar; abra de novo e Salvar." step4_editor
step "5) AOD ligado: apague a tela, espere 10 s, acorde." step5_aod
trap - INT
echo
echo "Pronto: pasta $OUT (compacte e envie). Contém só metadados OULG_CLOCK, sem imagens."
