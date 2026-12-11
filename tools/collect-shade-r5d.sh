#!/data/data/com.termux/files/usr/bin/bash
# PR235 R5d: ONE run, ONE configuration fixed in the app beforehand, one stage per pending function.
#   Preflight reads the module's EFFECTIVE values (the TUNING line the trace switch makes it log) and reports
#             every difference from the chosen configuration (panel 50, card automatic); it overrides nothing.
#   BLUR      one opening over the clock pattern with an ordinary card crossing the clock (no media card over it),
#             stable hold, then scroll. A SurfaceFlinger dump is taken automatically once the panel tag has been
#             the current state (gate=open tagged=true, shade expanded) for >= 1 s; the card regions' radii are
#             read from the dump and from SHADE_REFRACT_ROUTE (radii=matched, no SHADE_RADII_MISMATCH).
#   CONTRAST  one session: direct openings over the intermediate grey and over white, the luminance video
#             dark->light->dark with the shade open, a dark media card and the footer buttons visible.
# No HDR or PERF stage (unchanged). Manual: Enter starts/ends a stage, p skips. No UI automation, no timers, no
# setprop except trace (restored), no import, no restart. Files in Download.
set -uo pipefail
D=/storage/emulated/0/Download
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1'
SF_VERSION=v0.52.0
PKG=io.github.igorcv88.oneuiliquidglass
NAME=collect-shade-r5d.sh
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR235_R5d_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr235r5d_${STAMP}_$$"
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
grep -a -E 'SF_BUILD|SHADE_STRUCT_OPTICS|PANEL_STRUCT|TUNING |CLEAR|OPTICS' "$W/startup-all.log" | tail -n 400 > "$W/startup-key.log" || true
{
 while read -r key expected; do
   value=$(get "debug.oulg.$key")
   if [[ -z "$value" ]]; then state=UNSET; elif [[ "$value" == "$expected" ]]; then state=MATCH; else state=CHECK; fi
   printf '%-20s expected=%-6s raw=%-10s %s\n' "$key" "$expected" "${value:-<empty>}" "$state"
 done <<'PROPS'
sf.srstruct 0.85
sf.srstructreach 64
sf.srstructlo 0.08
sf.srstructtaps 8
sf.srstructdiag 0
sf.shaderefract 1
PROPS
 echo '(module values: the effective ones are in the TUNING line and in SHADE_REFRACT_ROUTE regionPx/panelRadius)'
 echo 'chosen: panelblurcap=50 shaderefractradius=0 (automatic = panel 50) shaderefract=1 paneldim=0.17 paneldimramp=240 shadehdr=1'
} > "$W/reference-check.txt"
cat "$W/identity.txt" "$W/reference-check.txt"
SFPID=$(su -c 'pidof surfaceflinger' | cut -d ' ' -f 1)
BUILD=$(su -c 'cat /data/misc/surfaceflinger/oulg_build' 2>/dev/null)
STRUCT=$(su -c 'cat /data/misc/surfaceflinger/oulg_struct' 2>/dev/null)
fail=
[[ $(get debug.oulg.sf.clear) == "$EXPECTED" ]] || fail="$fail sf.clear"
[[ "$BUILD" == *"pid=$SFPID "*"version=$SF_VERSION "* ]] || fail="$fail compositor_build(not $SF_VERSION in this SurfaceFlinger)"
[[ "$STRUCT" == *"pid=$SFPID "*"strength=0.850 reach=64.0 lo=0.080"*"taps=8 reads=9 pattern=rings"*"diag=0"* ]] || fail="$fail struct_constants"
[[ $(get debug.oulg.sf.srdiag) == 1 || $(get debug.oulg.shaderefractdiag) == 1 ]] && fail="$fail diagnostic_on"
grep -q 'versionName=' "$W/identity.txt" || fail="$fail apk"
if [[ -n "$fail" ]]; then
  echo "Pré-condição falhou:$fail. Nada alterado; envie o arquivo."; mark "PREFLIGHT_FAIL$fail"; exit 2
fi
printf '\nUse só notificações de teste. Configuração fixa conferida acima (compositor %s, 8 amostras, alcance 64). Central fechada. [Enter=sim, p=parar] ' "$SF_VERSION"
read -r answer || exit 1; [[ "$answer" != [pP]* ]] || exit 0
MUTATED=1
su -c "setprop '$T' 1" || exit 1
su -c "echo \$\$ > '$R/logcat.pid'; exec /system/bin/logcat -T 1 -v threadtime -s OULG:V OULG_SF:V OULG_CAL:V" > "$W/trace.log" 2> "$W/logcat-errors.log" & LOGJOB=$!
mark SESSION_BEGIN
# The module logs TUNING whenever its effective line changes; the trace switch above is part of it. Wait (bounded,
# event-driven) for that line; if SystemUI drew nothing, one pull of the status bar makes it read its tuning.
# If the trace was already on, the line does not change: the last TUNING in the buffer read before is the current one.
tuning(){ { [[ "$ORIGT" != 1 ]] || grep -a 'event=TUNING ' "$W/startup-all.log"; grep -a 'event=TUNING ' "$W/trace.log"; } 2>/dev/null | tail -n 1; }
for _ in $(seq 40); do [[ -n "$(tuning)" ]] && break; sleep 0.25; done
if [[ -z "$(tuning)" ]]; then
  printf '\nPuxe a barra de status uma vez e feche; depois Enter. '; read -r _ || exit 1
  for _ in $(seq 40); do [[ -n "$(tuning)" ]] && break; sleep 0.25; done
fi
LINE=$(tuning); printf '%s\n' "$LINE" > "$W/tuning-effective.txt"
eff(){ grep -o -E "(^| )$1=[^ ]+" <<<"$LINE" | head -n1 | cut -d= -f2; }
mism=
[[ -n "$LINE" ]] || mism=" TUNING_ausente"
while read -r key want; do
  got=$(eff "$key"); printf '%-20s chosen=%-6s effective=%s\n' "$key" "$want" "${got:-<ausente>}" >> "$W/tuning-check.txt"
  [[ -z "$LINE" || "$got" == "$want" ]] || mism="$mism $key=$got(escolhido $want)"
done <<'CHOSEN'
panelblurcap 50
shaderefractradius 0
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
 # stage ID video(0/1) watch(0/1) instructions
 local id=$1 video=$2 watch=$3 text=$4 answer
 CURRENT=$id
 printf '\n=== %s ===\n%s\nEnter inicia; p pula. Faça a sequência inteira e volte ao Termux só no fim. ' "$id" "$text"
 read -r answer || exit 1
 if [[ "$answer" == [pP]* ]]; then mark "SKIP_$id"; CURRENT=; return 1; fi
 mark "BEGIN_$id"
 if (( video )); then
   su -c "echo \$\$ > '$R/screenrecord.pid'; exec /system/bin/screenrecord --size 720x1560 --bit-rate 6000000 --time-limit 180 '$R/$id.mp4'" > "$W/$id.screenrecord.log" 2>&1 & VIDJOB=$!
 fi
 if (( watch )); then watch_tag "$id" & WATCHJOB=$!; fi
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
awk '/BEGIN_BLUR/{on=1} /END_BLUR/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_REFRACT_ROUTE|SHADE_RADII_MISMATCH) ' > "$W/BLUR.route.log" || true
grep -o -E 'regionPx=[0-9]+|radii=[a-z]+|panelRadius=[0-9]+' "$W/BLUR.route.log" | sort | uniq -c > "$W/BLUR.radii.txt" || true
for f in "$W"/BLUR.sf-tagged-*.full.txt; do [[ -e "$f" ]] || continue
  grep -o -i -E 'blurRadius[=: ]+[0-9.]+|backgroundBlurRadius[=: ]+[0-9.]+' "$f" | sort | uniq -c > "${f%.full.txt}.radii.txt" || true; done
RMIS=$(grep -c 'SHADE_RADII_MISMATCH' "$W/BLUR.route.log" 2>/dev/null); RMATCH=$(grep -c 'radii=matched' "$W/BLUR.route.log" 2>/dev/null)
printf '\nDump com a marcação estável: %s\nGates: %s\nRotas com radii=matched: %s; SHADE_RADII_MISMATCH: %s\nO painel e os cartões esconderam o relógio, sem descontinuidade na borda do cartão nem manchas (s/n)? ' \
  "$([[ $VALID == 1 ]] && echo VÁLIDO || echo AUSENTE)" "$(tr '\n' ' ' < "$W/BLUR.gates.txt")" "${RMATCH:-0}" "${RMIS:-0}"
read -r ok || exit 1; printf 'snapshot_valid=%s radii_matched_routes=%s radii_mismatch=%s user_blur_ok=%s\n' "$VALID" "${RMATCH:-0}" "${RMIS:-0}" "$ok" > "$W/blur-verdict.txt"
stage CONTRAST 1 0 'Na ordem, sem voltar ao Termux: (1) abertura direta sobre o fundo cinza intermediário, ~3 s, feche; (2) abertura direta sobre fundo branco, ~3 s, feche; (3) com uma mídia de capa escura tocando, abra sobre o vídeo de luminância e deixe a central aberta enquanto ele passa escuro->claro->escuro, com o cartão de mídia e os botões do rodapé (Configurações / Limpar) visíveis; depois feche.'
awk '/BEGIN_CONTRAST/{on=1} /END_CONTRAST/{on=0} on' "$W/trace.log" | grep -a -E 'event=(SHADE_ACQUIRE_CHOICE|SHADE_ACQUIRE|SHADE_POLICY_SAMPLE|SHADE_OPTICAL_REVISION|SHADE_PALETTE_COMMIT|PANEL_DIM|MEDIA_INK|MEDIA_ART_LUMA|OWN_FILL_INK) ' > "$W/CONTRAST.key.log" || true
grep -o -E 'event=[A-Z_]+' "$W/CONTRAST.key.log" | sort | uniq -c > "$W/CONTRAST.counts.txt" || true
cat "$W/CONTRAST.counts.txt" 2>/dev/null
mark SESSION_END
