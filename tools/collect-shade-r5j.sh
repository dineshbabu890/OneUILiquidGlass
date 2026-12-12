#!/data/data/com.termux/files/usr/bin/bash
# PR236 R5j: ONE run, ONE configuration fixed in the app beforehand (the approved R5g one: panelblurcap 50,
# plus shadeveilshare 0.50, the R5j default), ONE functional contrast stage. No compositor change, no setting changed, no userspace restart, no video.
# Usage: bash collect-shade-r5j.sh <sha256 of the installed base.apk, as given with the build>
#   Preflight checks the installed APK (hash and versionName), the compositor in THIS SurfaceFlinger (v0.53.0,
#             context operator: strength 0.600 reach 96 lo 0.080 taps 8, 9 reads), and reads the module's
#             EFFECTIVE values (TUNING); it overrides nothing.
#   CONTRAST  one short sequence in the same session: the colourful wallpaper of the 21:20 captures (lock
#             screen and home), SoundCloud original cover, quick app switch + opening, one scroll over a changing list, light and dark controls,
#             media card and footer. SHADE_ACQUIRE_CHOICE / SHADE_SPATIAL (one basis per generation: stack or
#             whole, with share=), SHADE_PLATE (per-card text plate: alpha, colour, margin, time from opening), MEDIA_INK,
#             MEDIA_ART_LUMA, OWN_FILL_INK, OPENING_OPTICS, FIRST_VISIBLE_MATERIAL.
# Optional: system screenshots (power + volume down) taken during the stage are copied (at most 6).
# Manual: Enter starts/ends the stage, p skips. No UI automation, no timed ends, no setprop except trace
# (restored). Files in Download.
set -uo pipefail
D=/storage/emulated/0/Download
SHOTS=/storage/emulated/0/DCIM/Screenshots
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1'
SF_VERSION=v0.53.0
PKG=io.github.igorcv88.oneuiliquidglass
NAME=collect-shade-r5j.sh
WANT_APK=${1:-}
[[ "$WANT_APK" =~ ^[0-9a-f]{64}$ ]] || { echo "Uso: bash $NAME <sha256 do APK entregue>"; exit 1; }
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR236_R5j_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr236r5j_${STAMP}_$$"
T=debug.oulg.trace
get(){ su -c "getprop '$1'"; }
ORIGT=$(get "$T")
[[ "$ORIGT" =~ ^[01]?$ ]] || { echo 'trace inicial inesperado; nada alterado.'; rm -rf "$W"; exit 1; }
MUTATED=0; LOGJOB=
su -c "mkdir -p '$R'" || { rm -rf "$W"; exit 1; }
cp "$D/$NAME" "$W/collector.sh"
stop_owned(){
  local kind=$1 sig=$2 pid
  pid=$(su -c "cat '$R/$kind.pid' 2>/dev/null" 2>/dev/null) || return 0
  [[ "$pid" =~ ^[0-9]+$ ]] || return 0
  su -c "if [ -r /proc/$pid/cmdline ] && tr '\\000' ' ' </proc/$pid/cmdline | grep -q '/system/bin/$kind'; then kill -$sig $pid; fi; rm -f '$R/$kind.pid'" >/dev/null 2>&1 || true
}
cleanup(){
  local rc=$?; trap - EXIT INT TERM HUP
  if [[ -n "$LOGJOB" ]]; then stop_owned logcat TERM; wait "$LOGJOB" 2>/dev/null || true; fi
  if (( MUTATED )); then
    su -c "setprop '$T' '$ORIGT'" || echo 'Falha ao restaurar trace' >> "$W/errors.log"
  fi
  printf 'trace original=%q final=%q mutated=%s\n' "$ORIGT" "$(get "$T")" "$MUTATED" > "$W/restore.txt"
  su -c "rm -rf '$R'" >/dev/null 2>&1 || true
  if tar -czf "$OUT" -C "$W" .; then echo "Arquivo salvo: $OUT ($(du -h "$OUT" | cut -f1))"; rm -rf "$W"
  else echo "Falha ao compactar. Dados preservados em $W"; fi
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP
mark(){ printf '%s %s\n' "$(date -Iseconds)" "$1" >> "$W/timeline.txt"; su -c "/system/bin/log -t OULG_CAL '$1'" 2>/dev/null || true; }
snapshot(){ { date -Iseconds; su -c 'getprop' | grep -E '\[debug\.oulg\.|ro.build.fingerprint|ro.build.version.release|ro.product.model|ro.build.version.incremental'; } > "$1"; }
{
  printf 'expected_sf_clear=%s expected_sf_version=%s\n' "$EXPECTED" "$SF_VERSION"
  su -c "dumpsys package '$PKG'" | grep -E 'versionName=|versionCode=|lastUpdateTime=' || true
  apk=$(su -c "pm path '$PKG'" | sed -n 's/^package://p' | head -n1)
  [[ -z "$apk" ]] || su -c "sha256sum '$apk'" || true
  printf 'sf_pid=%s systemui_pid=%s\n' "$(su -c 'pidof surfaceflinger')" "$(su -c 'pidof com.android.systemui')"
  printf 'boot_id='; su -c 'cat /proc/sys/kernel/random/boot_id' || true
  printf 'sf_clear=%s\n' "$(get debug.oulg.sf.clear)"
  printf 'oulg_build: '; su -c 'cat /data/misc/surfaceflinger/oulg_build' 2>&1 || true
  printf 'oulg_struct: '; su -c 'cat /data/misc/surfaceflinger/oulg_struct' 2>&1 || true
} > "$W/identity.txt" 2>&1
snapshot "$W/props-before.txt"
su -c 'logcat -d -b all -v threadtime -s OULG_SF:V OULG:V' > "$W/startup-all.log" 2>/dev/null || true
grep -a -E 'SF_BUILD|SHADE_STRUCT_OPTICS|PANEL_STRUCT|TUNING |TUNING_SOURCE|CONFIG_RECEIVED' "$W/startup-all.log" | tail -n 400 > "$W/startup-key.log" || true
cat "$W/identity.txt"
SFPID=$(su -c 'pidof surfaceflinger' | cut -d ' ' -f 1)
BUILD=$(su -c 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)
STRUCT=$(su -c 'cat /data/misc/surfaceflinger/oulg_struct' 2>/dev/null)
fail=
[[ $(get debug.oulg.sf.clear) == "$EXPECTED" ]] || fail="$fail sf.clear"
[[ "$BUILD" == *"pid=$SFPID "*"version=$SF_VERSION "* ]] || fail="$fail compositor_build(not $SF_VERSION in this SurfaceFlinger)"
[[ "$STRUCT" == *"pid=$SFPID "*"strength=0.600 reach=96.0 lo=0.080 rule=context taps=8 reads=9 pattern=rings3"*"diag=0"* ]] || fail="$fail struct_constants"
[[ $(get debug.oulg.sf.srdiag) == 1 || $(get debug.oulg.shaderefractdiag) == 1 ]] && fail="$fail diagnostic_on"
grep -q 'versionName=' "$W/identity.txt" || fail="$fail apk"
grep -q "^$WANT_APK " "$W/identity.txt" || fail="$fail apk_hash(instalado difere do entregue)"
if [[ -n "$fail" ]]; then
  echo "Pré-condição falhou:$fail. Nada alterado; envie o arquivo."; mark "PREFLIGHT_FAIL$fail"; exit 2
fi
printf '\nUse só notificações de teste (e a do SoundCloud). Compositor %s conferido. Central fechada. [Enter=sim, p=parar] ' "$SF_VERSION"
read -r answer || exit 1; [[ "$answer" != [pP]* ]] || exit 0
MUTATED=1
su -c "setprop '$T' 1" || exit 1
su -c "echo \$\$ > '$R/logcat.pid'; exec /system/bin/logcat -T 1 -v threadtime -s OULG:V OULG_SF:V OULG_CAL:V" > "$W/trace.log" 2> "$W/logcat-errors.log" & LOGJOB=$!
mark SESSION_BEGIN
tuning(){ { [[ "$ORIGT" != 1 ]] || grep -a 'event=TUNING ' "$W/startup-all.log"; grep -a 'event=TUNING ' "$W/trace.log"; } 2>/dev/null | tail -n 1; }
sources(){ { grep -a 'event=TUNING_SOURCE ' "$W/startup-all.log"; grep -a 'event=TUNING_SOURCE ' "$W/trace.log"; } 2>/dev/null | tail -n 1; }
for _ in $(seq 40); do [[ -n "$(tuning)" ]] && break; sleep 0.25; done
if [[ -z "$(tuning)" ]]; then
  printf '\nPuxe a barra de status uma vez e feche; depois Enter. '; read -r _ || exit 1
  for _ in $(seq 40); do [[ -n "$(tuning)" ]] && break; sleep 0.25; done
fi
LINE=$(tuning); printf '%s\n' "$LINE" > "$W/tuning-effective.txt"
sources > "$W/tuning-source.txt"
eff(){ grep -o -E "(^| )$1=[^ ]+" <<<"$LINE" | head -n1 | cut -d= -f2; }
mism=
[[ -n "$LINE" ]] || mism=" TUNING_ausente"
while read -r key want; do
  got=$(eff "$key"); printf '%-18s chosen=%-6s effective=%s\n' "$key" "$want" "${got:-<ausente>}" >> "$W/tuning-check.txt"
  [[ -z "$LINE" || "$got" == "$want" ]] || mism="$mism $key=$got(escolhido $want)"
done <<'CHOSEN'
panelblurcap 50
shaderefract true
paneldim 0.17
paneldimramp 240
shadehdr true
textswap true
shadecap 0.55
shadelift 0.45
veilmax 0.25
shadeveilshare 0.5
shadelightglass 0.05
shadebodylift 0.15
shadelightadapt true
mediaart 0.7
headertone false
CHOSEN
cat "$W/tuning-check.txt"
if [[ -n "$mism" ]]; then
  mark "TUNING_MISMATCH$mism"
  printf '\nATENÇÃO: valores efetivos diferentes da configuração fixada:%s\nNada foi alterado. Corrija no app e reexecute (p), ou Enter para coletar registrando a diferença. ' "$mism"
  read -r answer || exit 1; [[ "$answer" != [pP]* ]] || exit 0
else mark TUNING_MATCH; fi
KEYS='SHADE_OPEN_BEGIN|SHADE_ACQUIRE|SHADE_ACQUIRE_CHOICE|SHADE_SPATIAL|SHADE_PLATE|SHADE_POLICY_SAMPLE|SHADE_OPTICAL_REVISION|SHADE_PALETTE_COMMIT|SHADE_PALETTE_HOLD|MEDIA_INK|MEDIA_ART_LUMA|OWN_FILL_INK|OWN_FILL_SCOPE|OPENING_OPTICS|FIRST_VISIBLE_MATERIAL|PANEL_DIM|SHADE_OPEN_END'
stage(){
 # stage ID instructions
 local id=$1 text=$2 answer
 printf '\n=== %s ===\n%s\nEnter inicia; p pula. Faça a sequência inteira e volte ao Termux só no fim. ' "$id" "$text"
 read -r answer || exit 1
 if [[ "$answer" == [pP]* ]]; then mark "SKIP_$id"; return 1; fi
 su -c "touch '$R/$id.since'"
 mark "BEGIN_$id"
 printf 'Coleta ativa. Enter encerra quando terminar.\n'
 read -r answer || exit 1
 mark "END_$id"
 snapshot "$W/$id.end-props.txt"
 su -c "[ -d '$SHOTS' ] && find '$SHOTS' -maxdepth 1 -type f -newer '$R/$id.since' 2>/dev/null" | sort | tail -n 6 | while read -r f; do
   su -c "cat '$f'" > "$W/$id.$(basename "$f")" 2>>"$W/errors.log" || true
 done
 awk -v b="BEGIN_$id" -v e="END_$id" 'index($0,b){on=1} index($0,e){on=0} on' "$W/trace.log" | grep -a -E "event=($KEYS) " > "$W/$id.key.log" || true
 grep -o -E 'event=[A-Z_]+' "$W/$id.key.log" | sort | uniq -c > "$W/$id.counts.txt" || true
 {
   printf 'openings=%s\n' "$(grep -c 'event=SHADE_OPEN_BEGIN ' "$W/$id.key.log")"
   printf 'basis: '; grep -o -E 'event=SHADE_SPATIAL .*' "$W/$id.key.log" | grep -o -E 'why=[a-z]+|source=[a-zA-Z]+|basis=[a-z]+' | paste -d' ' - - - | sort | uniq -c | tr '\n' ' '; echo
   printf 'share: '; grep -o -E 'event=SHADE_SPATIAL .*' "$W/$id.key.log" | grep -o -E 'share=[0-9.]+' | sort | uniq -c | tr '\n' ' '; echo
   printf 'materials: '; grep -o -E 'event=SHADE_SPATIAL .*' "$W/$id.key.log" | grep -o -E 'material=[^ ]+' | sort | uniq -c | tr '\n' ' '; echo
   printf 'plates applied: %s  cleared: %s\n' "$(grep 'event=SHADE_PLATE ' "$W/$id.key.log" | grep -vc 'cleared')" "$(grep -c 'event=SHADE_PLATE .*cleared' "$W/$id.key.log")"
   printf 'plate alpha (max per colour): '; grep -o -E 'event=SHADE_PLATE .*' "$W/$id.key.log" | grep -o -E 'alpha=[0-9.]+ plate=[a-z]+' | sort -t= -k2 -n | awk '{c[$2]=$1} END{for(k in c)printf "%s %s  ",k,c[k]}'; echo
   printf 'media ink: '; grep -o -E 'event=MEDIA_INK .*' "$W/$id.key.log" | grep -o -E 'decision=[A-Za-z_]+ from=[A-Za-z_]+' | sort | uniq -c | tr '\n' ' '; echo
   printf 'own fill: '; grep -o -E 'event=OWN_FILL_INK .*' "$W/$id.key.log" | grep -o -E 'decision=[A-Za-z_]+' | sort | uniq -c | tr '\n' ' '; echo
 } > "$W/$id.summary.txt"
 cat "$W/$id.counts.txt" "$W/$id.summary.txt"
 printf '\n%s: cartões sem véu escurecendo tudo, texto com a MESMA cor e legível (placa só atrás do texto onde o fundo é claro), sem troca tardia nem piscar (s/n)? ' "$id"
 read -r answer || exit 1; printf 'user_ok=%s\n' "$answer" > "$W/$id.verdict.txt"
 printf 'Observação (Enter pula): '; read -r answer || exit 1
 printf '%s\n' "$answer" > "$W/$id.notes.txt"
 return 0
}
stage CONTRAST 'Sequência única, sem fechar o Termux no meio:
 (0) Papel de parede COLORIDO das capturas de 21:20: na tela de bloqueio, puxe a central (~3 s, captura de tela); desbloqueie, na tela inicial abra a central (~3 s, captura de tela); feche.
 (1) SoundCloud tocando com a MESMA capa da reprodução original (tela do player): abra a central direto pelo topo, ~4 s olhando os cartões sob a capa; feche.
 (2) Troca rápida: alterne para outro app pelo gesto/recentes e abra a central imediatamente; feche.
 (3) Abra e role a lista de notificações para cima e para baixo uma vez (lista variando); pare ~2 s; feche.
 (4) Controles: num app de fundo BRANCO homogêneo abra ~2 s e feche; num de fundo PRETO homogêneo abra ~2 s e feche.
 (5) Com o SoundCloud tocando: abra, role até o cartão de mídia e os botões do rodapé, ~3 s; feche.
Capturas de tela opcionais (máx. 6), só onde houver algo a mostrar.'
mark SESSION_END
