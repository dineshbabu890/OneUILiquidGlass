#!/data/data/com.termux/files/usr/bin/bash
# PR235 R5b (panel structure tag fix): ONE run, ONE fixed configuration chosen in the app beforehand, one stage per pending
# function (BLUR, CONTRAST incl. HDR, PERF only if the blur worked). Manual: Enter starts/ends a stage, p skips. No UI
# automation, no setprop except trace (restored), no import, no restart. Files in Download.
set -uo pipefail
D=/storage/emulated/0/Download
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1,st:1'
PKG=io.github.igorcv88.oneuiliquidglass
NAME=collect-shade-r5b.sh
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR235_R5b_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr235r5b_${STAMP}_$$"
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
mark(){ printf '%s %s\n' "$(date -Iseconds)" "$1" >> "$W/timeline.txt"; su -c "/system/bin/log -t OULG_CAL '$1'" 2>/dev/null || true; }
snapshot(){ { date -Iseconds; su -c 'getprop' | grep -E '\[debug\.oulg\.|oulg_build|oulg_health|ro.build.fingerprint|ro.build.version.release|ro.product.model|ro.build.version.incremental'; } > "$1"; }
# SurfaceFlinger's view of the open shade (blur regions, corner radii): the backend half of the panel tag.
sfdump(){
  local dest=$1
  su -c 'dumpsys SurfaceFlinger' 2>/dev/null | grep -n -i -E '^\+ |Layer \[|NotificationShade|blur|corner' | head -n 3000 > "$dest" || true
  su -c 'dumpsys SurfaceFlinger' 2>/dev/null | grep -i -E 'missed frame|GPU|composition' | head -n 40 > "$dest.frames" || true
}
{
  printf 'expected_sf_clear=%s\n' "$EXPECTED"
  su -c "dumpsys package '$PKG'" | grep -E 'versionName=|versionCode=|lastUpdateTime=' || true
  apk=$(su -c "pm path '$PKG'" | sed -n 's/^package://p' | head -n1)
  [[ -z "$apk" ]] || su -c "sha256sum '$apk'" || true
  su -c 'pidof surfaceflinger; pidof com.android.systemui' || true
  printf 'boot_id='; su -c 'cat /proc/sys/kernel/random/boot_id' || true
  printf 'sf_clear=%s\n' "$(get debug.oulg.sf.clear)"
} > "$W/identity.txt" 2>&1
snapshot "$W/props-before.txt"
# Whole OULG buffers BEFORE any filter: startup lines (SF_BUILD, SHADE_STRUCT_OPTICS, PANEL_STRUCT_FIELD/ABI, TUNING).
su -c 'logcat -d -b all -v threadtime -s OULG_SF:V OULG:V' > "$W/startup-all.log" 2>/dev/null || true
grep -E 'SF_BUILD|SHADE_STRUCT_OPTICS|PANEL_STRUCT|TUNING |CLEAR|OPTICS' "$W/startup-all.log" | tail -n 400 > "$W/startup-key.log" || true
{
 while read -r key expected; do
   value=$(get "debug.oulg.$key")
   if [[ -z "$value" ]]; then state=UNSET; elif [[ "$value" == "$expected" ]]; then state=MATCH; else state=CHECK; fi
   printf '%-20s expected=%-6s raw=%-10s %s\n' "$key" "$expected" "${value:-<empty>}" "$state"
 done <<'PROPS'
panelblurcap 40
shaderefractradius 20
sf.srstruct 0.85
sf.srstructreach 64
sf.srstructlo 0.08
sf.srstructtaps 4
sf.srstructdiag 0
shadestructpanel 1
paneldim 0.17
paneldimramp 240
shadehdr 1
shaderefract 1
sf.shaderefract 1
PROPS
} > "$W/reference-check.txt"
cat "$W/identity.txt" "$W/reference-check.txt"
echo '(raw vazio = valor do app; o efetivo fica na linha TUNING do log)'
if [[ $(get debug.oulg.sf.clear) != "$EXPECTED" || $(get debug.oulg.sf.srdiag) == 1 || $(get debug.oulg.shaderefractdiag) == 1 ]]; then
  echo 'Compositor sem st:1 ou com diagnóstico ligado. Nada alterado; envie o arquivo.'; mark PREFLIGHT_FAIL; exit 2
fi
grep -q 'versionName=' "$W/identity.txt" || { echo 'APK do módulo não identificado. Envie o arquivo.'; exit 2; }
printf '\nUse só notificações de teste. Confira versionName (+g<sha> do PR) e a configuração fixa acima. Central fechada. [Enter=sim, p=parar] '
read -r answer || exit 1; [[ "$answer" != [pP]* ]] || exit 0
MUTATED=1
su -c "setprop '$T' 1" || exit 1
su -c "echo \$\$ > '$R/logcat.pid'; exec /system/bin/logcat -T 1 -v threadtime -s OULG:V OULG_SF:V OULG_CAL:V" > "$W/trace.log" 2> "$W/logcat-errors.log" & LOGJOB=$!
mark SESSION_BEGIN
stage(){
 # stage ID video(0/1) instructions
 local id=$1 video=$2 text=$3 answer
 CURRENT=$id
 printf '\n=== %s ===\n%s\nEnter inicia; p pula. Faça a sequência inteira e volte ao Termux só no fim. ' "$id" "$text"
 read -r answer || exit 1
 if [[ "$answer" == [pP]* ]]; then mark "SKIP_$id"; CURRENT=; return 1; fi
 mark "BEGIN_$id"
 if (( video )); then
   su -c "echo \$\$ > '$R/screenrecord.pid'; exec /system/bin/screenrecord --size 720x1560 --bit-rate 6000000 --time-limit 180 '$R/$id.mp4'" > "$W/$id.screenrecord.log" 2>&1 & VIDJOB=$!
 fi
 # Event-driven SF snapshot: once the shade is acquired (and tagged, if it gets tagged) and settled.
 ( timeout 170 tail -n0 -F "$W/trace.log" 2>/dev/null | grep -m1 -E 'event=PANEL_STRUCT .*tagged=true|event=SHADE_ACQUIRE ' >/dev/null && sleep 1.5 && sfdump "$W/$id.sf-open.txt"; dumpsys_display "$W/$id.display.txt" ) & WATCHJOB=$!
 printf 'Coleta ativa. Enter encerra quando terminar.\n'
 read -r answer || exit 1
 mark "END_$id"; stop_watch; stop_video
 snapshot "$W/$id.end-props.txt"
 printf 'Observação (Enter pula): '; read -r answer || exit 1
 printf '%s\n' "$answer" > "$W/$id.notes.txt"
 CURRENT=; return 0
}
dumpsys_display(){ su -c 'dumpsys display' 2>/dev/null | grep -i -E 'hdr|sdr' | head -n 60 > "$1" || true; }
stage BLUR 1 'Abra a central UMA vez sobre a imagem padrão (relógio grande/texto/manchas), mesma posição e zoom do pacote anterior. Deixe estável ~3 s, feche.'
stage CONTRAST 1 'Na ordem, sem voltar ao Termux: (1) abertura direta sobre o fundo cinza intermediário, ~3 s, feche; (2) abertura direta sobre fundo branco, ~3 s, feche (observe se o painel pisca); (3) abra sobre o vídeo de luminância e deixe ele passar escuro->claro->escuro, feche; (4) abra UMA vez sobre o vídeo HDR (o mesmo do problema fundo escuro + letra preta), ~3 s, feche.'
TAGGED=0; grep -q 'event=PANEL_STRUCT .*tagged=true' "$W/trace.log" && TAGGED=1
printf '\nMarcação do painel no log: %s\nO blur do painel suprimiu o relógio/texto (s/n)? ' "$([[ $TAGGED == 1 ]] && echo presente || echo AUSENTE)"
read -r ok || exit 1; printf 'tagged_in_log=%s user_blur_ok=%s\n' "$TAGGED" "$ok" > "$W/blur-verdict.txt"
if [[ $TAGGED == 1 && "$ok" == [sS]* ]]; then
  su -c "setprop '$T' 0" || exit 1
  sfdump "$W/PERF.sf-before.txt"
  su -c 'dumpsys gfxinfo com.android.systemui reset' >/dev/null 2>&1 || true
  if stage PERF 0 'Sem gravação. Sobre a imagem padrão, abra e feche a central 10 vezes no mesmo ritmo do baseline.'; then
    su -c 'dumpsys gfxinfo com.android.systemui' > "$W/PERF.gfxinfo.txt" 2>&1 || true
    sfdump "$W/PERF.sf-after.txt"
  fi
else mark SKIP_PERF_BLUR_NOT_CONFIRMED; fi
mark SESSION_END
