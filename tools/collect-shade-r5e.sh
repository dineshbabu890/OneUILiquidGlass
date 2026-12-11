#!/data/data/com.termux/files/usr/bin/bash
# PR235 R5e: ONE run, ONE configuration fixed in the app beforehand, four stages (BLUR, OPENING, EXIT, SHADE_COLOR).
#   Preflight checks the compositor in THIS SurfaceFlinger (v0.53.0, context operator: strength 0.600 reach 96
#             lo 0.080 taps 12, 13 reads), the APK hash, and reads the module's EFFECTIVE values (TUNING) and
#             their provenance (TUNING_SOURCE: key=value@app|prop|default[/prop=raw]); it overrides nothing.
#             The card radius is matched to the panel by rule while the operator is compiled: a saved manual
#             card radius is reported (radii=matched-structure), never rewritten.
#   BLUR      one opening over the clock pattern with an ordinary card crossing the clock, stable hold, scroll.
#             A SurfaceFlinger dump is taken once the panel tag has been the current state for >= 1 s; the
#             routes must say radii=matched or matched-structure (no SHADE_RADII_MISMATCH).
#   OPENING   direct openings from apps over intermediate grey, white and black (no stop in between):
#             OPENING_OPTICS (decision vs first drawn card, capture age, dim coupled to the native reveal,
#             dim whole time, card level), SHADE_OPEN_BEGIN preview age and preValid, capture skips.
#   EXIT      one slow closing over a bright app with a reversal, then one over a dark app, in the same stage:
#             SHADE_EXIT_MILESTONE (per card at shown .5/.25/.1/.02/0: requested and sent alpha, region,
#             panel colour), SHADE_EXIT_DIM (panel dim converging to the cards' level), GLASS_RELEASED.
#   SHADE_COLOR no video, no screenshot. Shade opened on the home screen and kept open while an app that switches
#             the display to Display P3 comes to the front, then (if possible) back to sRGB, shade still open.
#             The physical mode is sampled read-only from SurfaceFlinger's Wide-Color section every ~2 s;
#             SHADE_COLOR_WATCH / SHADE_COLOR_RECONCILE / MATERIAL_ROUTE / P3_EDGE_DRAW_STATE record the route.
# Manual: Enter starts/ends a stage, p skips. No UI automation, no timed ends, no setprop except trace (restored),
# no import, no restart, no setting changed mid-run. Files in Download; video at 3 Mb/s keeps the archive small.
set -uo pipefail
D=/storage/emulated/0/Download
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1'
SF_VERSION=v0.53.0
PKG=io.github.igorcv88.oneuiliquidglass
NAME=collect-shade-r5e.sh
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR235_R5e_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr235r5e_${STAMP}_$$"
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
sf.srstructtaps 12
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
[[ "$STRUCT" == *"pid=$SFPID "*"strength=0.600 reach=96.0 lo=0.080 rule=context taps=12 reads=13 pattern=rings3"*"diag=0"* ]] || fail="$fail struct_constants"
[[ $(get debug.oulg.sf.srdiag) == 1 || $(get debug.oulg.shaderefractdiag) == 1 ]] && fail="$fail diagnostic_on"
grep -q 'versionName=' "$W/identity.txt" || fail="$fail apk"
if [[ -n "$fail" ]]; then
  echo "Pré-condição falhou:$fail. Nada alterado; envie o arquivo."; mark "PREFLIGHT_FAIL$fail"; exit 2
fi
printf '\nUse só notificações de teste. Configuração fixa conferida acima (compositor %s, contexto, 12 amostras, alcance 96). Central fechada. [Enter=sim, p=parar] ' "$SF_VERSION"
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
stage BLUR 1 1 'Sobre a imagem padrão do relógio grande (mesma posição e zoom), com uma notificação comum (sem cartão de mídia) cruzando o relógio: abra a central UMA vez pelo topo, direto nas notificações. Deixe parada ~4 s. Depois role devagar para cima e para baixo, passando os cartões sobre o relógio (~5 s). Feche.'
VALID=0; ls "$W"/BLUR.sf-tagged-*.verdict.txt >/dev/null 2>&1 && grep -q 'valid=1' "$W"/BLUR.sf-tagged-*.verdict.txt && VALID=1
awk '/BEGIN_BLUR/{on=1} /END_BLUR/{on=0} on && /event=PANEL_STRUCT /{ if (match($0,/gate=[A-Za-z]+/)) g[substr($0,RSTART+5,RLENGTH-5)]++ } END{for(k in g) printf "%s=%d\n",k,g[k]}' "$W/trace.log" > "$W/BLUR.gates.txt" 2>/dev/null || true
awk '/BEGIN_BLUR/{on=1} /END_BLUR/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_REFRACT_ROUTE|SHADE_RADII_MISMATCH|SHADE_RADII_MATCHED) ' > "$W/BLUR.route.log" || true
grep -o -E 'regionPx=[0-9]+|radii=[a-z]+|panelRadius=[0-9]+' "$W/BLUR.route.log" | sort | uniq -c > "$W/BLUR.radii.txt" || true
for f in "$W"/BLUR.sf-tagged-*.full.txt; do [[ -e "$f" ]] || continue
  grep -o -i -E 'blurRadius[=: ]+[0-9.]+|backgroundBlurRadius[=: ]+[0-9.]+' "$f" | sort | uniq -c > "${f%.full.txt}.radii.txt" || true; done
RMIS=$(grep -c 'SHADE_RADII_MISMATCH' "$W/BLUR.route.log" 2>/dev/null); RMATCH=$(grep -c -E 'radii=matched(-structure)?( |$)' "$W/BLUR.route.log" 2>/dev/null)
printf '\nDump com a marcação estável: %s\nGates: %s\nRotas com raios casados: %s; SHADE_RADII_MISMATCH: %s\nO relógio sumiu por igual (núcleo e bordas, sem efeito pérola), sem halo, descontinuidade na borda do cartão nem manchas (s/n)? ' \
  "$([[ $VALID == 1 ]] && echo VÁLIDO || echo AUSENTE)" "$(tr '\n' ' ' < "$W/BLUR.gates.txt")" "${RMATCH:-0}" "${RMIS:-0}"
read -r ok || exit 1; printf 'snapshot_valid=%s radii_matched_routes=%s radii_mismatch=%s user_blur_ok=%s\n' "$VALID" "${RMATCH:-0}" "${RMIS:-0}" "$ok" > "$W/blur-verdict.txt"
stage OPENING 1 0 'Na ordem, sem voltar ao Termux e sem mudar ajustes: (1) num app com fundo cinza intermediário, abra a central direto pelo topo, ~2 s, feche; repita mais uma vez; (2) idem sobre fundo branco, duas vezes; (3) idem sobre fundo preto, duas vezes; (4) troque de app (claro para escuro) e abra logo em seguida, uma vez. Observe só a abertura: a central deve surgir já com a aparência final, sem segunda transição.'
awk '/BEGIN_OPENING/{on=1} /END_OPENING/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_OPEN_BEGIN|SHADE_PRECAPTURE|SHADE_ACQUIRE|SHADE_ACQUIRE_CHOICE|SHADE_PALETTE_COMMIT|SHADE_PREFETCH|PANEL_PREVIEW_MISS|PANEL_DIM|PANEL_DIM_RAMP|OPENING_OPTICS|FIRST_VISIBLE_MATERIAL|CAPTURE_SKIP|CAPTURE_STATS|SHADE_OPEN_END) ' > "$W/OPENING.key.log" || true
grep -o -E 'event=[A-Z_]+' "$W/OPENING.key.log" | sort | uniq -c > "$W/OPENING.counts.txt" || true
{
  printf 'openings=%s\n' "$(grep -c 'event=OPENING_OPTICS ' "$W/OPENING.key.log")"
  printf 'coupled=%s late=%s\n' "$(grep -c 'event=OPENING_OPTICS .*coupled=true' "$W/OPENING.key.log")" "$(grep 'event=OPENING_OPTICS ' "$W/OPENING.key.log" | grep -c 'dimTarget=[1-9].*coupled=false')"
  printf 'decision: '; grep -o -E 'event=OPENING_OPTICS .*' "$W/OPENING.key.log" | grep -o -E 'decision=[a-z-]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'commitBeforeDrawn: '; grep -o -E 'commitBeforeDrawn=[a-z]+' "$W/OPENING.key.log" | sort | uniq -c | tr '\n' ' '; echo
  printf 'previewAgeMs: '; grep -o -E 'event=SHADE_OPEN_BEGIN .*' "$W/OPENING.key.log" | grep -o -E 'previewAgeMs=-?[0-9]+' | cut -d= -f2 | tr '\n' ' '; echo
  printf 'captureAgeMs: '; grep -o -E 'captureAgeMs=-?[0-9]+' "$W/OPENING.key.log" | cut -d= -f2 | tr '\n' ' '; echo
  printf 'dimWholeT: '; grep -o -E 'dimWholeT=-?[0-9]+' "$W/OPENING.key.log" | cut -d= -f2 | tr '\n' ' '; echo
  printf 'capture skips: '; grep -o -E 'event=CAPTURE_SKIP reason=[A-Za-z:]+' "$W/OPENING.key.log" | sort | uniq -c | tr '\n' ' '; echo
} > "$W/OPENING.summary.txt"
cat "$W/OPENING.counts.txt" "$W/OPENING.summary.txt" 2>/dev/null
printf '\nA central surgiu já com a aparência final, sem segunda transição nem flash (s/n)? '
read -r ok || exit 1; printf 'user_opening_ok=%s\n' "$ok" > "$W/opening-verdict.txt"
stage EXIT 1 0 'Na ordem, sem voltar ao Termux: (1) sobre um app claro, abra a central e feche-a DEVAGAR arrastando para cima; no meio do caminho, quando as notificações estiverem sumindo, volte um pouco para baixo (reversão), segure ~1 s e então feche de vez; (2) sobre um app escuro, abra e feche devagar uma vez. Observe se sobra alguma cápsula clara depois do conteúdo sumir.'
awk '/BEGIN_EXIT/{on=1} /END_EXIT/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_EXIT_MILESTONE|SHADE_EXIT_DIM|GLASS_RELEASED|PANEL_DIM|PANEL_DIM_RAMP|OPENING_OPTICS|SHADE_OPEN_BEGIN|SHADE_OPEN_END|SHADE_RADII_MATCHED|SHADE_RADII_MISMATCH) ' > "$W/EXIT.key.log" || true
grep -o -E 'event=[A-Z_]+' "$W/EXIT.key.log" | sort | uniq -c > "$W/EXIT.counts.txt" || true
{
  printf 'milestones by threshold: '; grep -o -E 'event=SHADE_EXIT_MILESTONE .*' "$W/EXIT.key.log" | grep -o -E 'below=[0-9.]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'regionA at 0.02 and 0: '; grep -E 'below=(0.02|0.0) ' "$W/EXIT.key.log" | grep -o -E 'regionA=[0-9]+' | sort | uniq -c | tr '\n' ' '; echo
  printf 'exit panel alpha: '; grep -o -E 'event=SHADE_EXIT_DIM .*panelAlpha=[a-z0-9]+' "$W/EXIT.key.log" | grep -o -E 'panelAlpha=[a-z0-9]+' | tr '\n' ' '; echo
} > "$W/EXIT.summary.txt"
cat "$W/EXIT.counts.txt" "$W/EXIT.summary.txt" 2>/dev/null
printf '\nNo fechamento claro, conteúdo e cápsula sumiram juntos, sem cápsula clara restante, sem corte nem flash (s/n)? '
read -r ok || exit 1; printf 'user_exit_ok=%s\n' "$ok" > "$W/exit-verdict.txt"
stage SHADE_COLOR 0 2 'Sem gravar a tela. Na tela inicial, abra a central direto nas notificações e MANTENHA-A aberta. Com ela aberta, abra o Instagram (ou o app que leva a tela a P3) por trás, observe as bordas dos cartões por alguns segundos; se possível, volte à tela inicial (sRGB) ainda com a central aberta e observe de novo. Só então feche. Não espere notificação para recuperar nada.'
awk '/BEGIN_SHADE_COLOR/{on=1} /END_SHADE_COLOR/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_COLOR_WATCH|SHADE_COLOR_RECONCILE|SHADE_COLOR_UNKNOWN|SHADE_COLOR_WATCH_FAILED|MATERIAL_ROUTE|P3_EDGE_ROUTE|P3_EDGE_DRAW_STATE|PREMUL_EDGE_DRAWN|GLASS_EDGE_DRAWN|HDR_EDGE_DISPLAY|HDR_EDGE_DRAWN|GLASS_RELEASED|BACKDROP_EVENT|SHADE) ' > "$W/SHADE_COLOR.key.log" || true
grep -o -E 'event=[A-Z0-9_]+' "$W/SHADE_COLOR.key.log" | sort | uniq -c > "$W/SHADE_COLOR.counts.txt" || true
{
  printf 'physical modes (SF): '; grep -a -o -E 'Current color mode: *[A-Za-z0-9_:() ]+' "$W/SHADE_COLOR.display-samples.txt" 2>/dev/null | uniq -c | tr '\n' ' '; echo
  printf 'reconciles: '; grep -o -E 'event=SHADE_COLOR_RECONCILE .*' "$W/SHADE_COLOR.key.log" | grep -o -E 'previous=-?[0-9]+ next=-?[0-9]+ changed=[a-z]+ compat=[a-z]+ routed=[0-9]+' | tr '\n' ';'; echo
  printf 'unknown=%s releases=%s\n' "$(grep -c 'event=SHADE_COLOR_UNKNOWN' "$W/SHADE_COLOR.key.log")" "$(grep -c 'event=GLASS_RELEASED' "$W/SHADE_COLOR.key.log")"
  printf 'watch: '; grep -o -E 'event=SHADE_COLOR_WATCH state=stop.*' "$W/SHADE_COLOR.key.log" | tr '\n' ';'; echo
} > "$W/SHADE_COLOR.summary.txt"
cat "$W/SHADE_COLOR.counts.txt" "$W/SHADE_COLOR.summary.txt" 2>/dev/null
printf '\nCom a central aberta, as bordas ficaram presentes o tempo todo, nos dois sentidos (SDR->P3 e de volta), sem fechar nem chegar notificação (s/n)? '
read -r ok || exit 1; printf 'user_shade_color_ok=%s\n' "$ok" > "$W/shade-color-verdict.txt"
mark SESSION_END
