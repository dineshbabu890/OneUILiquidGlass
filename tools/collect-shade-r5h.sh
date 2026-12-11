#!/data/data/com.termux/files/usr/bin/bash
# PR235 R5h: ONE run, ONE configuration fixed in the app beforehand (panelblurcap 40, the SoundCloud reproduction),
# one test of the spatial contrast in three stages. No compositor change, no install, no restart, no video.
#   Preflight checks the compositor in THIS SurfaceFlinger (v0.53.0, context operator: strength 0.600 reach 96
#             lo 0.080 taps 8, 9 reads), the APK hash, and reads the module's EFFECTIVE values (TUNING); it overrides
#             nothing.
#   CONTRAST  the original SoundCloud cover: SHADE_ACQUIRE_CHOICE (basis), SHADE_SPATIAL / SHADE_SPATIAL_REGION
#             (per card: mean, p10, p90, light/dark basis, margins, step), SHADE_CARD_DEPARTURE.
#   CONTROL   homogeneous light app, then homogeneous dark app: the common decision must be the one it was before
#             (no departure on a uniform backdrop).
#   MEDIA     media card over its art and the footer pills (Configurações/Limpar): MEDIA_AREAS, OWN_FILL_INK,
#             OWN_FILL_SCOPE.
# Optional: system screenshots (power + volume down) taken during a stage are copied (at most 3 per stage).
# Manual: Enter starts/ends a stage, p skips. No UI automation, no timed ends, no setprop except trace (restored),
# no setting changed mid-run. Files in Download.
set -uo pipefail
D=/storage/emulated/0/Download
SHOTS=/storage/emulated/0/DCIM/Screenshots
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1'
SF_VERSION=v0.53.0
PKG=io.github.igorcv88.oneuiliquidglass
NAME=collect-shade-r5h.sh
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR235_R5h_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr235r5h_${STAMP}_$$"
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
panelblurcap 40
shaderefract true
paneldim 0.17
paneldimramp 240
shadehdr true
textswap true
shadecap 0.55
shadelift 0.45
veilmax 0.25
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
KEYS='SHADE_OPEN_BEGIN|SHADE_ACQUIRE|SHADE_ACQUIRE_CHOICE|SHADE_SPATIAL|SHADE_SPATIAL_REGION|SHADE_CARD_DEPARTURE|SHADE_POLICY_SAMPLE|SHADE_OPTICAL_REVISION|SHADE_PALETTE_COMMIT|SHADE_PALETTE_HOLD|MEDIA_AREAS|MEDIA_INK|MEDIA_ART_LUMA|OWN_FILL_INK|OWN_FILL_SCOPE|OPENING_OPTICS|FIRST_VISIBLE_MATERIAL|PANEL_DIM|SHADE_OPEN_END'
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
 # Screenshots taken by the user during the stage (newest 3).
 su -c "[ -d '$SHOTS' ] && find '$SHOTS' -maxdepth 1 -type f -newer '$R/$id.since' 2>/dev/null" | sort | tail -n 3 | while read -r f; do
   su -c "cat '$f'" > "$W/$id.$(basename "$f")" 2>>"$W/errors.log" || true
 done
 awk -v b="BEGIN_$id" -v e="END_$id" 'index($0,b){on=1} index($0,e){on=0} on' "$W/trace.log" | grep -a -E "event=($KEYS) " > "$W/$id.key.log" || true
 grep -o -E 'event=[A-Z_]+' "$W/$id.key.log" | sort | uniq -c > "$W/$id.counts.txt" || true
 {
   printf 'openings=%s\n' "$(grep -c 'event=SHADE_OPEN_BEGIN ' "$W/$id.key.log")"
   printf 'choice basis: '; grep -o -E 'event=SHADE_ACQUIRE_CHOICE .*' "$W/$id.key.log" | grep -o -E 'proposed=[^ ]+|basis=[a-z]+|lightBasis=[^ ]+|darkBasis=[^ ]+' | tr '\n' ' '; echo
   printf 'spatial source: '; grep -o -E 'event=SHADE_SPATIAL .*' "$W/$id.key.log" | grep -o -E 'source=[a-z]+[^ ]*' | sort | uniq -c | tr '\n' ' '; echo
   printf 'departures: '; grep -o -E 'event=SHADE_SPATIAL .*' "$W/$id.key.log" | grep -o -E 'departures=[0-9]+' | sort | uniq -c | tr '\n' ' '; echo
   printf 'region steps: '; grep -o -E 'step=[a-z:A-Z]+' "$W/$id.key.log" | sort | uniq -c | tr '\n' ' '; echo
   printf 'card departures applied: %s\n' "$(grep -c 'event=SHADE_CARD_DEPARTURE ' "$W/$id.key.log")"
   printf 'geometry holds: %s\n' "$(grep -c 'reason=geometryMoving' "$W/$id.key.log")"
   printf 'media areas: '; grep -o -E 'event=MEDIA_AREAS .*' "$W/$id.key.log" | grep -o -E 'decision=[A-Za-z_]+' | sort | uniq -c | tr '\n' ' '; echo
   printf 'own fill: '; grep -o -E 'event=OWN_FILL_INK .*' "$W/$id.key.log" | grep -o -E 'layer=[^ ]+|decision=[A-Za-z_]+' | paste -d' ' - - | sort | uniq -c | tr '\n' ' '; echo
 } > "$W/$id.summary.txt"
 cat "$W/$id.counts.txt" "$W/$id.summary.txt"
 printf '\n%s: o texto ficou legível em todos os cartões, sem trocar sozinho de cor nem piscar (s/n)? ' "$id"
 read -r answer || exit 1; printf 'user_ok=%s\n' "$answer" > "$W/$id.verdict.txt"
 printf 'Observação (Enter pula): '; read -r answer || exit 1
 printf '%s\n' "$answer" > "$W/$id.notes.txt"
 return 0
}
stage CONTRAST 'Abra o SoundCloud com a MESMA capa da reprodução (tela do player). Com o SoundCloud tocando: (1) abra a central direto pelo topo, mantenha aberta ~5 s olhando os cartões de notificação sob a capa; feche. (2) Repita uma vez. (3) Abra mais uma vez e role a lista de notificações um pouco para cima e para baixo; aguarde ~3 s parado; feche. Se quiser, tire uma captura de tela com a central aberta (máx. 3).'
stage CONTROL 'Controle: (1) num app de fundo BRANCO homogêneo (ex.: Configurações em tema claro), abra a central, ~3 s, feche; (2) num app de fundo PRETO homogêneo (ex.: Configurações em tema escuro ou tela preta), abra, ~3 s, feche. A aparência deve ser a mesma das rodadas anteriores (nenhum cartão diferente dos outros).'
stage MEDIA 'Com o SoundCloud tocando sobre a capa: abra a central e role até ver o cartão de mídia e os botões do rodapé (Configurações de notificação / Limpar). Observe ~3 s o texto do cartão de mídia sobre a arte e os rótulos dos botões do rodapé; feche. Se quiser, tire uma captura de tela (máx. 3).'
mark SESSION_END
