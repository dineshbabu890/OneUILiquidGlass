#!/data/data/com.termux/files/usr/bin/bash
# PR235 R5g: ONE run, ONE configuration fixed in the app beforehand (the approved R5e one, 8 taps), three stages.
#   Preflight checks the compositor in THIS SurfaceFlinger (v0.53.0, context operator: strength 0.600 reach 96
#             lo 0.080 taps 8, 9 reads), the APK hash, and reads the module's EFFECTIVE values (TUNING); it overrides
#             nothing. No compositor install, no restart.
#   OPENING   (trace on, video) direct openings over a light app and over an intermediate one, each after ~5 s
#             of rest and right after an app switch: SHADE_OPEN_BEGIN (preview age, pre-open capture),
#             SHADE_PRECAPTURE, SHADE_ACQUIRE, PANEL_PREVIEW_MISS, OPENING_OPTICS (decision before the first draw).
#   EXIT      (trace on, video) slow closings over a light app and over an intermediate one, each with a
#             reversal, then one over a dark app (control): SHADE_EXIT_MILESTONE (requested, submitted, recorded,
#             lastRecordedAgoMs set by the draw itself, tag, tagSafe, panel applied), SHADE_EXIT_DIM (sync=preDraw).
#   BENCH     (trace restored to its original value, logcat capture stopped, no video) the clean benchmark after
#             the device has cooled: IDLE 20-30 s then SHADE (ten openings over the same app, same gesture),
#             /proc stat of SystemUI and SurfaceFlinger, gfxinfo reset before SHADE and framestats after, thermal
#             at both ends, and afterwards, from the log buffer, the passive module lines (TUNING, CAPTURE_STATS,
#             OPENING_OPTICS, SHADE_OPEN_BEGIN, SHADE_COLOR_WATCH). SurfaceFlinger timestats are not switched on
#             (that changes the device state); --latency returned only the period on this firmware (R5f) and is
#             not read again.
# Manual: Enter starts/ends a stage, p skips. No UI automation, no timed ends, no setprop except trace (restored),
# no import, no restart, no setting changed mid-run. Files in Download.
set -uo pipefail
D=/storage/emulated/0/Download
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1'
SF_VERSION=v0.53.0
PKG=io.github.igorcv88.oneuiliquidglass
NAME=collect-shade-r5g.sh
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR235_R5g_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr235r5g_${STAMP}_$$"
T=debug.oulg.trace
get(){ su -c "getprop '$1'"; }
ORIGT=$(get "$T")
[[ "$ORIGT" =~ ^[01]?$ ]] || { echo 'trace inicial inesperado; nada alterado.'; rm -rf "$W"; exit 1; }
MUTATED=0; LOGJOB=; VIDJOB=; WATCHJOB=; CURRENT=
su -c "mkdir -p '$R'" || { rm -rf "$W"; exit 1; }
cp "$D/$NAME" "$W/collector.sh"
stop_owned(){
  local kind=$1 sig=$2 pid
  pid=$(su -c "cat '$R/$kind.pid' 2>/dev/null" 2>/dev/null) || return 0
  [[ "$pid" =~ ^[0-9]+$ ]] || return 0
  su -c "if [ -r /proc/$pid/cmdline ] && tr '\\000' ' ' </proc/$pid/cmdline | grep -q '/system/bin/$kind'; then kill -$sig $pid; fi; rm -f '$R/$kind.pid'" >/dev/null 2>&1 || true
}
stop_video(){
  [[ -n "$VIDJOB" ]] || return 0
  stop_owned screenrecord INT
  wait "$VIDJOB" 2>/dev/null || true; VIDJOB=
  if [[ -n "$CURRENT" ]]; then
    su -c "cat '$R/$CURRENT.mp4'" > "$W/$CURRENT.mp4" 2>>"$W/errors.log" || true
    [[ -s "$W/$CURRENT.mp4" ]] || rm -f "$W/$CURRENT.mp4"
    su -c "rm -f '$R/$CURRENT.mp4'" >/dev/null 2>&1 || true
  fi
}
# Physical mode from SurfaceFlinger's Wide-Color section (read only), not DisplayManager's logical mode.
# A sample every ~2 s brackets a persistent missing edge; it is not frame timing.
observe(){
  local id=$1 n=0 rc
  while :; do
    n=$((n+1))
    printf '\nBEGIN_SAMPLE stage=%s n=%s wall=%s uptime=%s\n' "$id" "$n" "$(date '+%Y-%m-%dT%H:%M:%S.%3N%z')" "$(cat /proc/uptime)" >> "$W/$id.display-samples.txt"
    su -c '/system/bin/dumpsys -t 3 SurfaceFlinger' > "$W/sf-sample.tmp" 2>> "$W/errors.log"; rc=$?
    grep -a -E 'Current color mode:|DisplayRenderIntent:|DisplayHdrRenderIntent:' "$W/sf-sample.tmp" >> "$W/$id.display-samples.txt"
    printf 'END_SAMPLE rc=%s wall=%s uptime=%s\n' "$rc" "$(date '+%Y-%m-%dT%H:%M:%S.%3N%z')" "$(cat /proc/uptime)" >> "$W/$id.display-samples.txt"
    sleep 2
  done
}
stop_watch(){ [[ -z "$WATCHJOB" ]] || { kill "$WATCHJOB" 2>/dev/null; wait "$WATCHJOB" 2>/dev/null; WATCHJOB=; }; }
cleanup(){
  local rc=$?; trap - EXIT INT TERM HUP
  stop_watch; stop_video
  if [[ -n "$LOGJOB" ]]; then stop_owned logcat TERM; wait "$LOGJOB" 2>/dev/null || true; fi
  if (( MUTATED )); then
    su -c "setprop '$T' '$ORIGT'" || echo 'Falha ao restaurar trace' >> "$W/errors.log"
    printf 'trace original=%q final=%q\n' "$ORIGT" "$(get "$T")" > "$W/restore.txt"
  fi
  su -c "rm -rf '$R'" >/dev/null 2>&1 || true
  if tar -czf "$OUT" -C "$W" .; then echo "Arquivo salvo: $OUT"; rm -rf "$W"
  else echo "Falha ao compactar. Dados preservados em $W"; fi
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP
now_ms(){ date +%s%3N; }
mark(){ printf '%s %s\n' "$(date -Iseconds)" "$1" >> "$W/timeline.txt"; su -c "/system/bin/log -t OULG_CAL '$1'" 2>/dev/null || true; }
snapshot(){ { date -Iseconds; su -c 'getprop' | grep -E '\[debug\.oulg\.|oulg_build|oulg_health|ro.build.fingerprint|ro.build.version.release|ro.product.model|ro.build.version.incremental'; } > "$1"; }
# SurfaceFlinger's whole dump (the blur regions, their geometry, corner radii and owning layers live in it;
# their exact field names vary by firmware, so nothing is filtered away), plus an index of the blur lines.
sfdump(){
  local dest=$1 rc
  su -c 'dumpsys SurfaceFlinger' > "$dest.full.txt" 2>"$dest.err"; rc=$?
  grep -n -i -E 'blur|corner|NotificationShade|^\+ |Layer \[' "$dest.full.txt" | head -n 4000 > "$dest.index.txt" || true
  printf 'exit=%s bytes=%s blurLines=%s\n' "$rc" "$(wc -c < "$dest.full.txt")" "$(grep -c -i blur "$dest.full.txt")" > "$dest.meta.txt"
  return $rc
}
# The last PANEL_STRUCT line of the trace so far (the module logs one per change of state).
last_struct(){ grep -a 'event=PANEL_STRUCT ' "$W/trace.log" | tail -n 1; }
# Event-driven, after the stage starts: poll the trace (no tail -F), take the snapshot once the tag has been the
# current state for >= 1 s with the shade expanded, then check that it still is. Up to two snapshots.
watch_tag(){
  local id=$1 since=0 line prev= shot=0 before after t0
  local deadline=$(( $(now_ms) + 175000 ))
  while (( shot < 2 && $(now_ms) < deadline )); do
    line=$(last_struct)
    if [[ "$line" == *'gate=open tagged=true'*'expanded=true'* ]]; then
      if [[ "$line" != "$prev" ]]; then prev=$line; since=$(now_ms); fi
      if (( $(now_ms) - since >= 1000 )); then
        shot=$((shot + 1)); t0=$(date -Iseconds)
        before=$line
        sfdump "$W/$id.sf-tagged-$shot"; local rc=$?
        su -c 'dumpsys display' 2>/dev/null | grep -i -E 'hdr|sdr' | head -n 60 > "$W/$id.display-$shot.txt" || true
        after=$(last_struct)
        local valid=0; [[ "$after" == "$before" && $rc == 0 ]] && valid=1
        { printf 'time=%s dumpExit=%s valid=%s\n' "$t0" "$rc" "$valid"; printf 'before=%s\nafter=%s\n' "$before" "$after"; } > "$W/$id.sf-tagged-$shot.verdict.txt"
        (( valid )) && { mark "SNAPSHOT_TAGGED_VALID_$shot"; break; }
        mark "SNAPSHOT_TAGGED_INVALID_$shot"; prev=; sleep 1
      fi
    else
      prev=
    fi
    sleep 0.25
  done
}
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
# Whole OULG buffers BEFORE any filter (startup lines, if the buffer still has them: SF_BUILD, SHADE_STRUCT_OPTICS,
# PANEL_STRUCT_FIELD/ABI, TUNING). The persistent oulg_build / oulg_struct files above do not depend on it.
su -c 'logcat -d -b all -v threadtime -s OULG_SF:V OULG:V' > "$W/startup-all.log" 2>/dev/null || true
grep -a -E 'SF_BUILD|SHADE_STRUCT_OPTICS|PANEL_STRUCT|TUNING |TUNING_SOURCE|CONFIG_RECEIVED|CLEAR|OPTICS' "$W/startup-all.log" | tail -n 400 > "$W/startup-key.log" || true
{
 while read -r key expected; do
   value=$(get "debug.oulg.$key")
   if [[ -z "$value" ]]; then state=UNSET; elif [[ "$value" == "$expected" ]]; then state=MATCH; else state=CHECK; fi
   printf '%-20s expected=%-6s raw=%-10s %s\n' "$key" "$expected" "${value:-<empty>}" "$state"
 done <<'PROPS'
sf.srstruct 0.6
sf.srstructreach 96
sf.srstructlo 0.08
sf.srstructtaps 8
sf.srstructdiag 0
sf.shaderefract 1
PROPS
 echo '(module values: the effective ones are in the TUNING line and in SHADE_REFRACT_ROUTE regionPx/panelRadius)'
 echo 'chosen: panelblurcap=50, card radius = panel by rule (operator compiled), shaderefract=1 paneldim=0.17 paneldimramp=240 shadehdr=1'
} > "$W/reference-check.txt"
cat "$W/identity.txt" "$W/reference-check.txt"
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
printf '\nUse só notificações de teste. Configuração fixa conferida acima (compositor %s, contexto, 8 amostras, alcance 96). Central fechada. [Enter=sim, p=parar] ' "$SF_VERSION"
read -r answer || exit 1; [[ "$answer" != [pP]* ]] || exit 0
MUTATED=1
su -c "setprop '$T' 1" || exit 1
su -c "echo \$\$ > '$R/logcat.pid'; exec /system/bin/logcat -T 1 -v threadtime -s OULG:V OULG_SF:V OULG_CAL:V" > "$W/trace.log" 2> "$W/logcat-errors.log" & LOGJOB=$!
mark SESSION_BEGIN
# The module logs TUNING whenever its effective line changes; the trace switch above is part of it. Wait (bounded,
# event-driven) for that line; if SystemUI drew nothing, one pull of the status bar makes it read its tuning.
# If the trace was already on, the line does not change: the last TUNING in the buffer read before is the current one.
tuning(){ { [[ "$ORIGT" != 1 ]] || grep -a 'event=TUNING ' "$W/startup-all.log"; grep -a 'event=TUNING ' "$W/trace.log"; } 2>/dev/null | tail -n 1; }
sources(){ { grep -a 'event=TUNING_SOURCE ' "$W/startup-all.log"; grep -a 'event=TUNING_SOURCE ' "$W/trace.log"; } 2>/dev/null | tail -n 1; }
for _ in $(seq 40); do [[ -n "$(tuning)" ]] && break; sleep 0.25; done
if [[ -z "$(tuning)" ]]; then
  printf '\nPuxe a barra de status uma vez e feche; depois Enter. '; read -r _ || exit 1
  for _ in $(seq 40); do [[ -n "$(tuning)" ]] && break; sleep 0.25; done
fi
LINE=$(tuning); printf '%s\n' "$LINE" > "$W/tuning-effective.txt"
sources > "$W/tuning-source.txt"; cat "$W/tuning-source.txt"
eff(){ grep -o -E "(^| )$1=[^ ]+" <<<"$LINE" | head -n1 | cut -d= -f2; }
mism=
[[ -n "$LINE" ]] || mism=" TUNING_ausente"
while read -r key want; do
  got=$(eff "$key"); printf '%-20s chosen=%-6s effective=%s\n' "$key" "$want" "${got:-<ausente>}" >> "$W/tuning-check.txt"
  [[ -z "$LINE" || "$got" == "$want" ]] || mism="$mism $key=$got(escolhido $want)"
done <<'CHOSEN'
panelblurcap 50
shaderefract true
paneldim 0.17
paneldimramp 240
shadehdr true
textswap true
CHOSEN
cat "$W/tuning-check.txt"
if [[ -n "$mism" ]]; then
  mark "TUNING_MISMATCH$mism"
  printf '\nATENÇÃO: valores efetivos diferentes da configuração escolhida:%s\nNada foi alterado. Corrija no app e reexecute (p), ou Enter para coletar registrando a diferença. ' "$mism"
  read -r answer || exit 1; [[ "$answer" != [pP]* ]] || exit 0
else mark TUNING_MATCH; fi
stage(){
 # stage ID video(0/1) watch(0 none, 1 tag dump, 2 display mode samples) instructions
 local id=$1 video=$2 watch=$3 text=$4 answer
 CURRENT=$id
 printf '\n=== %s ===\n%s\nEnter inicia; p pula. Faça a sequência inteira e volte ao Termux só no fim. ' "$id" "$text"
 read -r answer || exit 1
 if [[ "$answer" == [pP]* ]]; then mark "SKIP_$id"; CURRENT=; return 1; fi
 mark "BEGIN_$id"
 if (( video )); then
   su -c "echo \$\$ > '$R/screenrecord.pid'; exec /system/bin/screenrecord --size 720x1560 --bit-rate 3000000 --time-limit 180 '$R/$id.mp4'" > "$W/$id.screenrecord.log" 2>&1 & VIDJOB=$!
 fi
 if (( watch == 1 )); then watch_tag "$id" & WATCHJOB=$!; elif (( watch == 2 )); then observe "$id" & WATCHJOB=$!; fi
 printf 'Coleta ativa. Enter encerra quando terminar.\n'
 read -r answer || exit 1
 mark "END_$id"; stop_watch; stop_video
 snapshot "$W/$id.end-props.txt"
 printf 'Observação (Enter pula): '; read -r answer || exit 1
 printf '%s\n' "$answer" > "$W/$id.notes.txt"
 CURRENT=; return 0
}
stage OPENING 1 0 'Na ordem, sem voltar ao Termux e sem mudar ajustes: (1) num app de fundo CLARO, deixe o aparelho parado ~5 s e abra a central direto pelo topo; ~2 s; feche. Repita mais uma vez; (2) idem num app de fundo INTERMEDIÁRIO (cinza), duas vezes; (3) troque de app (de um escuro para o claro) e abra a central LOGO em seguida, uma vez; (4) troque de app (de um escuro para o intermediário) e abra logo em seguida, uma vez. Observe só a abertura: a central deve surgir já com a aparência final, sem piscar nem trocar de fundo.'
awk '/BEGIN_OPENING/{on=1} /END_OPENING/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_OPEN_BEGIN|SHADE_PRECAPTURE|SHADE_ACQUIRE|SHADE_ACQUIRE_CHOICE|SHADE_PALETTE_COMMIT|SHADE_PREFETCH|PANEL_PREVIEW_MISS|PANEL_DIM|PANEL_DIM_RAMP|OPENING_OPTICS|FIRST_VISIBLE_MATERIAL|CAPTURE_SKIP|CAPTURE_STATS|SHADE_OPEN_END) ' > "$W/OPENING.key.log" || true
grep -o -E 'event=[A-Z_]+' "$W/OPENING.key.log" | sort | uniq -c > "$W/OPENING.counts.txt" || true
{
  printf 'openings=%s\n' "$(grep -c 'event=OPENING_OPTICS ' "$W/OPENING.key.log")"
  printf 'decision: '; grep -o -E 'event=OPENING_OPTICS .*' "$W/OPENING.key.log" | grep -o -E 'decision=[a-z-]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'commitBeforeDrawn: '; grep -o -E 'commitBeforeDrawn=[a-z]+' "$W/OPENING.key.log" | sort | uniq -c | tr '\n' ' '; echo
  printf 'previewAgeMs: '; grep -o -E 'event=SHADE_OPEN_BEGIN .*' "$W/OPENING.key.log" | grep -o -E 'previewAgeMs=-?[0-9]+' | cut -d= -f2 | tr '\n' ' '; echo
  printf 'preAge/preValid: '; grep -o -E 'event=SHADE_OPEN_BEGIN .*' "$W/OPENING.key.log" | grep -o -E 'preAge=-?[0-9]+ preValid=[a-z]+' | tr '\n' ',' ; echo
  printf 'precaptures=%s preview misses=%s\n' "$(grep -c 'event=SHADE_PRECAPTURE ' "$W/OPENING.key.log")" "$(grep -c 'event=PANEL_PREVIEW_MISS ' "$W/OPENING.key.log")"
  printf 'captureAgeMs: '; grep -o -E 'captureAgeMs=-?[0-9]+' "$W/OPENING.key.log" | cut -d= -f2 | tr '\n' ' '; echo
  printf 'firstDrawnT/decisionT: '; grep -o -E 'decisionT=-?[0-9]+ captureAgeMs=-?[0-9]+ firstDrawnT=-?[0-9]+' "$W/OPENING.key.log" | tr '\n' ',' ; echo
  printf 'capture skips: '; grep -o -E 'event=CAPTURE_SKIP reason=[A-Za-z:]+' "$W/OPENING.key.log" | sort | uniq -c | tr '\n' ' '; echo
} > "$W/OPENING.summary.txt"
cat "$W/OPENING.counts.txt" "$W/OPENING.summary.txt" 2>/dev/null
printf '\nNas aberturas, a central surgiu já com a aparência final, sem piscar nem trocar de fundo (s/n)? '
read -r ok || exit 1; printf 'user_opening_ok=%s\n' "$ok" > "$W/opening-verdict.txt"
stage EXIT 1 0 'Na ordem, sem voltar ao Termux: (1) sobre um app claro, abra a central e feche-a DEVAGAR arrastando para cima; quando as notificações estiverem sumindo, volte um pouco para baixo (reversão), segure ~1 s e feche de vez; (2) o mesmo sobre um app de fundo intermediário (cinza); (3) sobre um app escuro, abra e feche devagar uma vez (controle). Observe os últimos quadros: se sobra alguma cápsula clara depois do conteúdo sumir.'
awk '/BEGIN_EXIT/{on=1} /END_EXIT/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_EXIT_MILESTONE|SHADE_EXIT_DIM|GLASS_RELEASED|PANEL_DIM|PANEL_DIM_RAMP|OPENING_OPTICS|SHADE_OPEN_BEGIN|SHADE_OPEN_END|SHADE_RADII_MATCHED|SHADE_RADII_MISMATCH) ' > "$W/EXIT.key.log" || true
grep -o -E 'event=[A-Z_]+' "$W/EXIT.key.log" | sort | uniq -c > "$W/EXIT.counts.txt" || true
{
  printf 'milestones by threshold: '; grep -o -E 'event=SHADE_EXIT_MILESTONE .*' "$W/EXIT.key.log" | grep -o -E 'below=[0-9.]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'tagSafe by threshold: '; grep -o -E 'event=SHADE_EXIT_MILESTONE .*' "$W/EXIT.key.log" | awk '{b="";t="";for(i=1;i<=NF;i++){if($i~/^below=/)b=$i;if($i~/^tagSafe=/)t=$i};print b"/"t}' | sort | uniq -c | tr '\n' ' '; echo
  printf 'recorded/submitted below 0.02: '; grep -E 'below=(0.02|0.0) ' "$W/EXIT.key.log" | grep -o -E 'submitted=[0-9]+ recorded=[a-z]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'regionA at 0.02 and 0: '; grep -E 'below=(0.02|0.0) ' "$W/EXIT.key.log" | grep -o -E 'regionA=[0-9]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'exit panel alpha: '; grep -o -E 'event=SHADE_EXIT_DIM .*panelAlpha=[a-z0-9]+' "$W/EXIT.key.log" | grep -o -E 'panelAlpha=[a-z0-9]+' | tr '\n' ' '; echo
  printf 'lastRecordedAgoMs below 0.02: '; grep -E 'below=(0.02|0.0) ' "$W/EXIT.key.log" | grep -o -E 'lastRecordedAgoMs=-?[0-9]+' | sort | uniq -c | sort -rn | head -n 8 | tr '\n' ' '; echo
  printf 'panel applied vs exitVisible below 0.02: '; grep -E 'below=(0.02|0.0) ' "$W/EXIT.key.log" | grep -o -E 'panelApplied=[0-9a-f]+ exitVisible=[0-9.]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'exit dim sync: '; grep -o -E 'event=SHADE_EXIT_DIM .*' "$W/EXIT.key.log" | grep -o -E 'sync=[A-Za-z]+' | sort | uniq -c | tr '\n' ' '; echo
} > "$W/EXIT.summary.txt"
cat "$W/EXIT.counts.txt" "$W/EXIT.summary.txt" 2>/dev/null
printf '\nNo fechamento claro, conteúdo e cápsula sumiram juntos, sem cápsula clara restante, sem corte nem flash (s/n)? '
read -r ok || exit 1; printf 'user_exit_ok=%s\n' "$ok" > "$W/exit-verdict.txt"
# ---------------- BENCH: clean benchmark, nothing of the collector running in between ----------------
stop_logcat(){ [[ -z "$LOGJOB" ]] || { stop_owned logcat TERM; wait "$LOGJOB" 2>/dev/null || true; LOGJOB=; }; }
cpu(){ # $1 file: uptime and utime+stime of SystemUI and SurfaceFlinger (ticks), read only
  su -c "cat /proc/uptime; echo SYSUI \$(cat /proc/$BSYSUI/stat); echo SF \$(cat /proc/$BSF/stat)" > "$1" 2>&1
}
thermal(){ su -c 'dumpsys thermalservice' 2>/dev/null | grep -E 'Thermal Status|mValue|Temperature\{' | head -n 40 > "$1"; }
printf '\n=== BENCH ===\nBenchmark limpo: o trace volta ao valor original e a captura de log para. Antes de começar, deixe o aparelho esfriar sozinho (alguns minutos parado, tela apagada, fora do carregador se possível). Não toque em nada além do pedido.\nEnter inicia (p pula). '
read -r answer || exit 1
if [[ "$answer" != [pP]* ]]; then
  stop_logcat
  su -c "setprop '$T' '$ORIGT'" || echo 'Falha ao restaurar trace antes do BENCH' >> "$W/errors.log"
  B="$W/bench"; mkdir -p "$B"
  BSYSUI=$(su -c 'pidof com.android.systemui' | cut -d ' ' -f 1); BSF=$(su -c 'pidof surfaceflinger' | cut -d ' ' -f 1)
  { printf 'trace=%s systemui=%s sf=%s\n' "$(get "$T")" "$BSYSUI" "$BSF"; cat "$W/identity.txt"; } > "$B/identity-before.txt"
  thermal "$B/before.thermal.txt"
  su -c 'dumpsys SurfaceFlinger --list' > "$B/layers.txt" 2>/dev/null || true
  mark BENCH_BEGIN
  printf '\nIDLE: vá para a tela inicial e deixe o aparelho parado 20-30 s, tela ligada, sem tocar. Enter inicia; Enter encerra. '
  read -r _ || exit 1; cpu "$B/idle.begin.cpu.txt"; mark IDLE_BEGIN
  printf 'Medindo IDLE. Enter encerra. '; read -r _ || exit 1; cpu "$B/idle.end.cpu.txt"; mark IDLE_END
  su -c 'dumpsys gfxinfo com.android.systemui reset' > "$B/gfx-reset.txt" 2>&1 || true
  printf '\nSHADE: sobre o MESMO app da rodada anterior, com as mesmas notificações, abra e feche a central dez vezes com o mesmo gesto e ritmo. Enter inicia; Enter encerra. '
  read -r _ || exit 1; cpu "$B/shade.begin.cpu.txt"; mark SHADE_BEGIN; BSHADE=$(date '+%m-%d %H:%M:%S')
  printf 'Medindo SHADE. Enter encerra após a décima. '; read -r _ || exit 1; cpu "$B/shade.end.cpu.txt"; mark SHADE_END
  su -c 'dumpsys gfxinfo com.android.systemui framestats' > "$B/gfxinfo-framestats.txt" 2>&1 || true
  echo 'not read: --latency returned only the refresh period on this firmware (R5f); timestats would change the device state' > "$B/shade.latency.txt"
  thermal "$B/after.thermal.txt"
  { printf 'trace=%s systemui=%s sf=%s\n' "$(get "$T")" "$(su -c 'pidof com.android.systemui')" "$(su -c 'pidof surfaceflinger')"; } > "$B/identity-after.txt"
  su -c 'logcat -d -v threadtime -s OULG:V' 2>/dev/null | grep -a -E 'event=(TUNING|CAPTURE_STATS|OPENING_OPTICS|SHADE_COLOR_WATCH|SHADE_OPEN_BEGIN|SHADE_PRECAPTURE) ' | tail -n 600 > "$B/module-key.log" || true
  awk -v D="$B" '
    function load(f, k,   line,a) { while ((getline line < f) > 0) { split(line,a," ");
        if (a[1]=="SYSUI") t[k,"sysui"]=a[15]+a[16]; else if (a[1]=="SF") t[k,"sf"]=a[15]+a[16]; else if (!((k,"up") in t)) t[k,"up"]=a[1] } close(f) }
    BEGIN {
      split("idle shade", st, " ")
      for (i=1;i<=2;i++) { s=st[i]; load(D "/" s ".begin.cpu.txt", s "b"); load(D "/" s ".end.cpu.txt", s "e")
        dt=t[s "e","up"]-t[s "b","up"]; if (dt<=0) continue
        u=t[s "e","sysui"]-t[s "b","sysui"]; f=t[s "e","sf"]-t[s "b","sf"]
        printf "%s seconds=%.2f systemui_ticks=%d (%.2f%% of one core) sf_ticks=%d (%.2f%% of one core)\n", toupper(s), dt, u, u/dt, f, f/dt }
    }' > "$B/cpu-summary.txt" 2>&1
  grep -E 'Total frames rendered|Janky frames|percentile|Slow UI thread|Slow issue draw|Missed Vsync|Graphics info for pid|Window:' "$B/gfxinfo-framestats.txt" > "$B/gfx-summary.txt" 2>/dev/null || true
  printf 'bench openings decided before the first draw: '; awk -v s="$BSHADE" '($1" "substr($2,1,8))>=s' "$B/module-key.log" | grep -o -E 'commitBeforeDrawn=[a-z]+' | sort | uniq -c | tr '\n' ' '; echo; grep -o -E 'event=CAPTURE_STATS .*' "$B/module-key.log" | tail -n 4
  cat "$B/cpu-summary.txt" "$B/gfx-summary.txt"
  printf 'Observação (Enter pula): '; read -r answer || exit 1; printf '%s\n' "$answer" > "$B/notes.txt"
  mark BENCH_END
else mark SKIP_BENCH; fi
mark SESSION_END
