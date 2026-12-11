#!/data/data/com.termux/files/usr/bin/bash
# PR235 round R5 (final, short), unlocked Shade only: opening contrast over intermediate/light backdrops, the panel dim's onset
# (paneldimramp 240 vs 0) and the structure suppression (sf.srstruct, compiled: you restart, never this script). Manual (Enter per step, p skips), no UI automation,
# no settings import, no app launched, no restart. Properties restored on exit; files in Download.
set -uo pipefail
D=/storage/emulated/0/Download
EXPECTED='hu:1,kg:1,hl:0.300,kl:0.350,o:29,t:3,sr:1,rf:0,rm:1'
PKG=io.github.igorcv88.oneuiliquidglass
[[ -w "$D" ]] || { echo "Sem acesso a $D. Execute termux-setup-storage."; exit 1; }
[[ "$0" -ef "$D/collect-shade-r5.sh" ]] || cp -- "$0" "$D/collect-shade-r5.sh" || exit 1
[[ $(su -c 'id -u') == 0 ]] || { echo 'Root indisponível.'; exit 1; }
W=$(mktemp -d) || exit 1
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$D/OULG_PR235_SHADE_R5_$STAMP.tar.gz"
R="/data/local/tmp/oulg_pr235r5_${STAMP}_$$"
T=debug.oulg.trace
# Live keys this collector changes (all restored on exit). sf.srstruct is compiled: set it in the app and restart userspace
# yourself before running; this script only reads it.
KEYS="paneldimramp shadestructpanel"
get(){ su -c "getprop '$1'"; }
setp(){ su -c "setprop '$1' '$2'"; }
declare -A ORIG
ORIGT=$(get "$T")
[[ "$ORIGT" =~ ^[01]?$ ]] || { echo 'Propriedades iniciais inesperadas; nenhuma alterada.'; rm -rf "$W"; exit 1; }
for k in $KEYS; do
  ORIG[$k]=$(get "debug.oulg.$k")
  # Values written by us are numeric or empty. Refuse unexpected input rather than interpolate it.
  [[ "${ORIG[$k]}" =~ ^[0-9]{0,4}([.][0-9]{1,4})?$ ]] || { echo "Valor inicial inesperado em $k; nenhuma alterada."; rm -rf "$W"; exit 1; }
done
MUTATED=0; LOGJOB=; VIDJOB=; CURRENT=; SAVED=0
mkdir -p "$W"; su -c "mkdir -p '$R'" || { rm -rf "$W"; exit 1; }
cp "$D/collect-shade-r5.sh" "$W/collector.sh"
stop_owned(){
  local kind=$1 sig=$2 pid
  pid=$(su -c "cat '$R/$kind.pid' 2>/dev/null" 2>/dev/null) || return 0
  [[ "$pid" =~ ^[0-9]+$ ]] || return 0
  # Verify the owned process still has this command (avoid PID reuse).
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
cleanup(){
  local rc=$?; trap - EXIT INT TERM HUP
  stop_video
  if [[ -n "$LOGJOB" ]]; then stop_owned logcat TERM; wait "$LOGJOB" 2>/dev/null || true; fi
  if (( MUTATED )); then
    : > "$W/restore.txt"
    for k in $KEYS; do
      setp "debug.oulg.$k" "${ORIG[$k]}" || echo "Falha ao restaurar $k" >> "$W/errors.log"
      printf '%s original=%q final=%q\n' "$k" "${ORIG[$k]}" "$(get "debug.oulg.$k")" >> "$W/restore.txt"
    done
    setp "$T" "$ORIGT" || echo 'Falha ao restaurar trace' >> "$W/errors.log"
    printf 'trace original=%q final=%q\n' "$ORIGT" "$(get "$T")" >> "$W/restore.txt"
  fi
  su -c "rm -rf '$R'" >/dev/null 2>&1 || true
  if tar -czf "$OUT" -C "$W" .; then
    echo "Arquivo salvo: $OUT"; rm -rf "$W"
  else echo "Falha ao compactar. Dados preservados em $W"; fi
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP
mark(){ local msg=$1; printf '%s %s\n' "$(date -Iseconds)" "$msg" >> "$W/timeline.txt"; su -c "/system/bin/log -t OULG_CAL '$msg'" 2>/dev/null || true; }
snapshot(){
  local dest=$1
  { date -Iseconds; su -c 'getprop' | grep -E '\[debug\.oulg\.|oulg_build|oulg_health|ro.build.fingerprint|ro.build.version.release|ro.product.model|ro.build.version.incremental'; } > "$dest"
}
{
  printf 'expected_sf_clear=%s\n' "$EXPECTED"
  su -c "dumpsys package '$PKG'" | grep -E 'versionName=|versionCode=|firstInstallTime=|lastUpdateTime=|codePath=' || true
  su -c "pm path '$PKG'" || true
  apk=$(su -c "pm path '$PKG'" | sed -n 's/^package://p' | head -n1)
  if [[ -n "$apk" ]]; then su -c "sha256sum '$apk'" || true; fi
  su -c 'pidof surfaceflinger; pidof com.android.systemui' || true
  printf 'boot_id='; su -c 'cat /proc/sys/kernel/random/boot_id' || true
} > "$W/identity.txt" 2>&1
snapshot "$W/props-before.txt"
su -c 'logcat -d -b all -s OULG_SF:V OULG:V' 2>/dev/null | grep -E 'SF_BUILD|OPTICS|SHADE_REFRACT|CLEAR|COMPILE|oulg_build|oulg_health|TUNING|CONFIG' | tail -250 > "$W/compositor-history.log" || true
# Compare raw properties; empty does NOT prove the effective value (app prefs/defaults may apply).
{
 while read -r key expected; do
   value=$(get "debug.oulg.$key")
   if [[ -z "$value" ]]; then state=UNSET; elif [[ "$value" == "$expected" ]]; then state=MATCH; else state=CHECK; fi
   printf '%-25s expected=%-8s raw=%-12s %s\n' "$key" "$expected" "${value:-<empty>}" "$state"
 done <<'PROPS'
panelblurcap 34
paneldim 0.17
paneldimramp 240
sf.srstruct 0.85
sf.srstructreach 48
sf.srstructlo 0.08
sf.srstructtaps 8
sf.srstructdiag 0
shadestructpanel 1
shadelightglass 0.05
shadebodylift 0.15
shadelinegain 1.23
shadediffuse 0.10
shadediffreach 48
shadetone 3
shaderefract 1
shaderefractradius 0
sf.shaderefract 1
sf.srfilter 0
sf.srlong 2.0
sf.srrim 0.5
sf.srdim 0.08
sf.srdiag 0
shaderefractdiag 0
shadebodyneutralgain 1
shadebodychromagain 1
shadeedgeneutralgain 1
shadeedgechromagain 1
shadeinkprefer 1
shaderegionfade 1
textswap 1
sfrefract 1
PROPS
} > "$W/reference-check.txt"
for f in "$D/OneUILiquidGlass-ajustes (2).json" "$D/OneUILiquidGlass-ajustes (2)(1).json"; do
  [[ ! -f "$f" ]] || cp -- "$f" "$W/${f##*/}"
done
cat "$W/identity.txt"; cat "$W/reference-check.txt"
printf '\nCompositor atual: %s\nlightglass atual (raw): %s\n' "$(get debug.oulg.sf.clear)" "$(get debug.oulg.lightglass)"
CLEAR=$(get debug.oulg.sf.clear)
STRUCT=0
if [[ "$CLEAR" == "$EXPECTED,st:1" ]]; then STRUCT=1
elif [[ "$CLEAR" != "$EXPECTED" ]]; then CLEAR=bad; fi
if [[ "$CLEAR" == bad || $(get debug.oulg.sf.srdiag) == 1 || $(get debug.oulg.shaderefractdiag) == 1 ]]; then
  echo 'Identidade/diagnóstico incompatível. Nenhuma propriedade alterada; envie o arquivo de preflight.'; exit 2
fi
DIAG=0; [[ $(get debug.oulg.sf.srstructdiag) == 1 ]] && DIAG=1
printf 'struct_compiled=%s struct_diag_raw=%s\n' "$STRUCT" "$DIAG" >> "$W/identity.txt"
if (( ! STRUCT )); then
  printf '\nA supressão de estruturas NÃO está compilada (sf.clear sem st:1). As etapas de contraste/dim rodam;\nas de blur serão puladas. Para incluí-las: no app, Vidro > Supressão de estruturas no blur = 0,85,\ninstale/teste o compositor pelo app, reinicie o userspace você mesmo e rode este script de novo.\n'
fi
if ! grep -q 'versionName=' "$W/identity.txt"; then echo 'APK do módulo não identificado. Envie preflight.'; exit 2; fi
printf '\nUse somente notificações de teste (sem conteúdo sensível): as gravações e o trace guardam a tela.\nConfira acima que versionName termina com o HEAD do PR235 indicado no PR (+g<sha>), que há notificações e que o painel está fechado. [Enter=sim, p=parar] '
read -r answer || exit 1
[[ "$answer" != [pP]* ]] || exit 0
printf 'Gravação de tela por etapa? [Enter=sim, n=não] '; read -r answer || exit 1
VIDEO=1; [[ "$answer" != [nN]* ]] || VIDEO=0
MUTATED=1
setp "$T" 1 || exit 1
su -c "echo \$\$ > '$R/logcat.pid'; exec /system/bin/logcat -T 1 -v threadtime -s OULG:V OULG_SF:V OULG_CAL:V" > "$W/trace.log" 2> "$W/logcat-errors.log" & LOGJOB=$!
mark 'SESSION_BEGIN'
stage(){
 # stage ID "key=value ..." instructions. Keys not named: paneldimramp 240, shadestructpanel 1.
 local id=$1 values=$2 instructions=$3 answer kv k v
 CURRENT=$id
 printf '\n=== %s | %s ===\n%s\n' "$id" "$values" "$instructions"
 printf 'Enter inicia imediatamente; p pula. Depois vá ao app, faça a sequência e volte ao Termux para encerrar. '
 read -r answer || exit 1
 if [[ "$answer" == [pP]* ]]; then mark "SKIP_$id"; return 0; fi
 for k in $KEYS; do
   case $k in paneldimramp) v=240;; shadestructpanel) v=1;; esac
   for kv in $values; do [[ "${kv%%=*}" == "$k" ]] && v=${kv#*=}; done
   [[ "$v" =~ ^[0-9]{1,4}([.][0-9]{1,2})?$ ]] || { echo "Valor inválido $k=$v"; exit 1; }
   setp "debug.oulg.$k" "$v" || exit 1
   [[ $(get "debug.oulg.$k") == "$v" ]] || { echo "Falha ao aplicar $k=$v."; exit 1; }
 done
 snapshot "$W/$id.props.txt"
 mark "BEGIN_${id} ${values// /_}"
 if (( VIDEO )) && [[ "$id" != BENCH* ]]; then
   su -c "echo \$\$ > '$R/screenrecord.pid'; exec /system/bin/screenrecord --size 720x1560 --bit-rate 6000000 --time-limit 180 '$R/$id.mp4'" > "$W/$id.screenrecord.log" 2>&1 & VIDJOB=$!
 fi
 printf 'Coleta ativa. Enter encerra somente quando você terminar.\n'
 read -r answer || exit 1
 mark "END_$id"
 stop_video
 snapshot "$W/$id.end-props.txt"
 printf 'Observação opcional (Enter pula): '; read -r answer || exit 1
 printf '%s\n' "$answer" > "$W/$id.notes.txt"
 CURRENT=
}
GREY='Aberturas DIRETAS (central fechada antes de cada uma) sobre fundos intermediários: use os mesmos fundos cinza/médios das gens 23/27/15 do R5 (luma ~0,40-0,52). 5 aberturas, ~3 s abertas cada. Observe a cor do texto dos cartões no primeiro quadro e se ela muda depois. Volte ao Termux.'
LIGHT='Aberturas DIRETAS sobre um app claro/quase branco (por exemplo Configurações no tema claro do app, ou página branca). 5 aberturas, no mesmo ritmo; observe se o painel inteiro pisca/escurece de uma vez ao abrir. Volte ao Termux.'
stage R5_direct_grey "" "$GREY"
stage R5_direct_light "paneldimramp=240" "$LIGHT"
stage R5_direct_light_step "paneldimramp=0" "$LIGHT (Referência: dim em degrau, comportamento do R4.)"
stage R5_direct_light_repeat "paneldimramp=240" "$LIGHT"
stage R5_dynamic "" 'Uma sessão: abra a central sobre fundo escuro e, com ela aberta, faça o fundo passar escuro -> intermediário -> claro -> intermediário (como na gen18: vídeo/slides atrás), ~5 s em cada. Feche. Repita 2 vezes. Volte ao Termux.'
BLUR='Mesmas notificações. Abra a central sobre, em ordem: (1) relógio grande em tela cheia (app Relógio), (2) app com texto pequeno, (3) imagem de manchas coloridas, (4) grade OULG_refraction_grid.png, (5) vídeo em movimento. ~3 s cada; observe relógio/texto entre e atrás dos cartões e a continuidade painel/cartão. Volte ao Termux.'
if (( STRUCT )); then
  stage R5_blur_panel_and_cards "shadestructpanel=1" "$BLUR"
  stage R5_blur_cards_only "shadestructpanel=0" "$BLUR (Referência: supressão só nos cartões.)"
  stage R5_blur_panel_and_cards_repeat "shadestructpanel=1" "$BLUR Depois abra o Quick Settings e volte à central uma vez."
  if (( DIAG )); then
    stage R5_struct_diag "shadestructpanel=1" 'Diagnóstico compilado (srstructdiag 1): abra a central sobre o relógio grande e sobre a grade. Azul no painel = painel reconhecido; vermelho = peso da supressão. Abra o Quick Settings uma vez. Volte ao Termux.'
  fi
  # SystemUI frame stats only; the operator's cost is in SurfaceFlinger's GPU work, not measured here.
  setp "$T" 0 || exit 1
  for b in on off on2; do
    v=1; [[ $b == off ]] && v=0
    su -c 'dumpsys gfxinfo com.android.systemui reset' >/dev/null 2>&1 || true
    stage BENCH_struct_panel_$b "shadestructpanel=$v" 'Sem gravação. Sobre o relógio grande, abra e feche a central 10 vezes no mesmo ritmo. Volte ao Termux.'
    su -c 'dumpsys gfxinfo com.android.systemui' > "$W/BENCH_struct_panel_$b.gfxinfo.txt" 2>&1 || true
  done
else
  mark SKIP_BLUR_NOT_COMPILED
fi
mark SESSION_END
printf '\nObservações gerais (opcional): '; read -r note || note=''; printf '%s\n' "$note" > "$W/notes.txt"
