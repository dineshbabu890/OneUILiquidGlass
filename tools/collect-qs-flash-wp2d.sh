#!/data/data/com.termux/files/usr/bin/bash
# WP2-D: causal diagnosis of the central QS grid flash (INVESTIGACAO.md §0.2-0.4, HANDOFF_NEON.md §3.1).
# Diagnostic only: no APK, no compositor build, no preset change. One session, run in three steps
# (the same command each time); two userspace restarts through the app's own helper
# (oulg-live.sh restart rewrite = clear shader cache, restart, re-inject the installed library):
#   1 prepare     identity, live helper status, Perfetto sources and preflight; sets
#                 debug.oulg.sf.debug=1 (tag tint, read at shader compile); restart 1.
#   2 tint        verifies restart 1 and the tint programs; arm T (gesture) with Perfetto without ring,
#                 video, logcat incl. OULG_SF; restores debug.oulg.sf.debug; restart 2.
#   3 production  verifies restart 2 and the restoration; arm P (same gesture, production programs);
#                 final identity, property diff, archive in Download.
# A userspace restart kills Termux: state and data live in $S (root) until the archive is written.
# `bash collect-qs-flash-wp2d.sh restore` restores every saved property at any point.
set -uo pipefail
D=/storage/emulated/0/Download
NAME=collect-qs-flash-wp2d.sh
PKG=io.github.igorcv88.oneuiliquidglass
S=/data/local/tmp/oulg_wp2d
PT=/data/misc/perfetto-traces
LIB=/data/misc/surfaceflinger/liboulg_sf.so
DUMP=/data/misc/surfaceflinger/oulg_shaders.txt
PROPS="debug.oulg.sf.debug debug.oulg.qslayers debug.oulg.trace debug.oulg.detailprobe debug.oulg.sf.norewrite debug.oulg.sfrefract"

[[ -w "$D" ]] || { echo 'Sem acesso ao Download (termux-setup-storage).'; exit 1; }
[[ "$0" -ef "$D/$NAME" ]] || cp -- "$0" "$D/$NAME" || exit 1
[[ $(su -c 'id -u' 2>/dev/null) == 0 ]] || { echo 'Root indisponível.'; exit 1; }

r(){ su -c "$1"; }
get(){ su -c "getprop '$1'"; }
rd(){ su -c "cat '$S/$1' 2>/dev/null"; }
wr(){ printf '%s' "$2" | su -c "cat > '$S/$1'"; }
say(){ printf '%s\n' "$*"; }
# The su child runs as root: kill -0 from the Termux user fails with EPERM, so ask bash's job table.
alive(){ jobs -rp | grep -qx "$1"; }
mark(){ local m="$1"; r "printf '%s boot=%s %s\n' \"\$(date '+%Y-%m-%dT%H:%M:%S.%N%z')\" \"\$(cut -d' ' -f1 /proc/uptime)\" '$m' >> '$S/timeline.txt'; /system/bin/log -t OULG_CAL 'WP2D $m'"; }
ask(){ printf '%s ' "$1"; local a; read -r a || exit 1; REPLY_KEY=$a; }
sf_pid(){ r 'pidof surfaceflinger' | cut -d' ' -f1; }
sf_start(){ r "cut -d' ' -f22 /proc/$1/stat"; }
lib_inode_mapped(){ r "grep -m1 'liboulg_sf.so' /proc/$1/maps" | tr -s ' ' | cut -d' ' -f5; }
lib_inode_file(){ r "stat -c %i '$LIB'"; }
live_helper(){ r "ls /data/user/0/$PKG/files/*/oulg-live.sh 2>/dev/null | head -n1"; }

identity(){ # $1 = file name under $S
  r "{ date -Iseconds; echo; dumpsys package '$PKG' | grep -E 'versionName=|versionCode=|lastUpdateTime='
       apk=\$(pm path '$PKG' | sed -n 's/^package://p' | head -n1); [ -n \"\$apk\" ] && sha256sum \"\$apk\"
       echo; echo boot_id=\$(cat /proc/sys/kernel/random/boot_id)
       for n in surfaceflinger com.android.systemui zygote64 traced traced_probes; do p=\$(pidof \$n | cut -d' ' -f1); echo \"proc \$n pid=\$p start=\$( [ -n \"\$p\" ] && cut -d' ' -f22 /proc/\$p/stat)\"; done
       sp=\$(pidof surfaceflinger | cut -d' ' -f1); echo; echo '# liboulg mapped in surfaceflinger:'; grep -m1 liboulg_sf.so /proc/\$sp/maps
       echo \"lib_file_inode=\$(stat -c %i '$LIB')\"; sha256sum '$LIB'
       echo; echo '# oulg_build / oulg_struct / oulg_health:'; cat /data/misc/surfaceflinger/oulg_build /data/misc/surfaceflinger/oulg_struct /data/misc/surfaceflinger/oulg_health 2>&1
       echo; echo '# live install:'; cat /data/local/tmp/oulg/live.prop 2>&1
       echo; getprop | grep -E '^\[(debug\.oulg\.|ro\.build\.fingerprint|ro\.build\.version\.(release|incremental|sdk)|ro\.product\.model|persist\.sys\.sf\.)'
       echo; echo \"brightness=\$(settings get system screen_brightness) mode=\$(settings get system screen_brightness_mode) night=\$(cmd uimode night 2>/dev/null)\"
       echo; dumpsys thermalservice 2>/dev/null | grep -m3 -E 'Thermal Status|mStatus'; } > '$S/$1' 2>&1"
}
props_snapshot(){ r "getprop | grep '^\[debug\.oulg\.' | sort > '$S/$1'"; }

save_originals(){
  r "mkdir -p '$S/orig'"
  for p in $PROPS; do r "getprop '$p' > '$S/orig/$p'"; done
}
orig(){ rd "orig/$1"; }
restore_prop(){ local v; v=$(orig "$1"); r "setprop '$1' '$v'"; [[ $(get "$1") == "$v" ]]; }

# ---------------------------------------------------------------- Perfetto
query_sources(){ r "/system/bin/perfetto --query > '$S/perfetto-sources.txt' 2>&1"; }
has_source(){ r "grep -Fq '$1' '$S/perfetto-sources.txt'"; }
write_cfg(){ # $1 variant (1 full, 2 default sub-configs, 3 no layers/transactions), $2 file under $S
  local v=$1 f="$S/$2" c
  c='buffers { size_kb: 65536 fill_policy: DISCARD }
buffers { size_kb: 262144 fill_policy: DISCARD }
write_into_file: true
file_write_period_ms: 500
flush_period_ms: 1000
max_file_size_bytes: 3000000000
data_sources { config { name: "linux.ftrace" target_buffer: 0 ftrace_config {
  atrace_categories: "gfx"
  atrace_categories: "view"
  atrace_categories: "input"
  atrace_apps: "com.android.systemui"
  buffer_size_kb: 4096
  drain_period_ms: 100
} } }
'
  has_source android.surfaceflinger.frametimeline && c+='data_sources { config { name: "android.surfaceflinger.frametimeline" target_buffer: 0 } }
'
  has_source android.log && c+='data_sources { config { name: "android.log" target_buffer: 0 android_log_config {
  log_ids: LID_DEFAULT
  log_ids: LID_SYSTEM
  filter_tags: "OULG"
  filter_tags: "OULG_SF"
  filter_tags: "OULG_CAL"
} } }
'
  if (( v < 3 )) && has_source android.surfaceflinger.layers; then
    if (( v == 1 )); then c+='data_sources { config { name: "android.surfaceflinger.layers" target_buffer: 1 surfaceflinger_layers_config {
  mode: MODE_ACTIVE
  trace_flags: TRACE_FLAG_COMPOSITION
  trace_flags: TRACE_FLAG_HWC
  trace_flags: TRACE_FLAG_BUFFERS
} } }
'; else c+='data_sources { config { name: "android.surfaceflinger.layers" target_buffer: 1 } }
'; fi
  fi
  if (( v < 3 )) && has_source android.surfaceflinger.transactions; then
    if (( v == 1 )); then c+='data_sources { config { name: "android.surfaceflinger.transactions" target_buffer: 1 surfaceflinger_transactions_config { mode: MODE_ACTIVE } } }
'; else c+='data_sources { config { name: "android.surfaceflinger.transactions" target_buffer: 1 } }
'; fi
  fi
  printf '%s' "$c" | su -c "cat > '$f'"
}
perf_start(){ # $1 cfg under $S, $2 trace path, $3 status file under $S; returns 0 once tracing started
  local i
  r "rm -f '$2'"
  su -c "echo \$\$ > '$S/perfetto.pid'; exec /system/bin/perfetto --txt -c '$S/$1' -o '$2'" > /dev/null 2>"$TMPDIR/perf.err" &
  PERFJOB=$!
  for i in $(seq 1 40); do # readiness poll (<= 10 s), not a stage timer
    grep -qE 'Connected to the Perfetto traced service|starting tracing' "$TMPDIR/perf.err" 2>/dev/null && { cat "$TMPDIR/perf.err" | su -c "cat > '$S/$3'"; return 0; }
    alive "$PERFJOB" || break
    sleep 0.25
  done
  cat "$TMPDIR/perf.err" | su -c "cat > '$S/$3'"; perf_stop "$3"; return 1
}
perf_stop(){ # $1 status file under $S
  [[ -n "${PERFJOB:-}" ]] || return 0
  local pid; pid=$(rd perfetto.pid)
  [[ "$pid" =~ ^[0-9]+$ ]] && r "grep -q perfetto /proc/$pid/cmdline 2>/dev/null && kill -INT $pid" >/dev/null 2>&1
  wait "$PERFJOB" 2>/dev/null; PERFJOB=
  cat "$TMPDIR/perf.err" 2>/dev/null | su -c "cat > '$S/$1'"
}
preflight(){
  local v t="$PT/oulg_wp2d_preflight.pftrace"
  for v in 1 2 3; do
    write_cfg "$v" "preflight$v.cfg"
    if perf_start "preflight$v.cfg" "$t" "preflight$v.status"; then
      sleep 1; perf_stop "preflight$v.status"
      if [[ $(r "stat -c %s '$t' 2>/dev/null || echo 0") -gt 0 ]]; then r "rm -f '$t'"; echo "$v"; return 0; fi
    fi
  done
  r "rm -f '$t'"; echo 0; return 1
}

# ---------------------------------------------------------------- arm (gesture capture)
VIDJOB=; LOGJOB=; PERFJOB=; ARM=
stop_owned(){ local pid; pid=$(rd "$1.pid"); [[ "$pid" =~ ^[0-9]+$ ]] && r "grep -q '$1' /proc/$pid/cmdline 2>/dev/null && kill -$2 $pid" >/dev/null 2>&1; }
arm_stop(){
  [[ -n "$VIDJOB" ]] && { stop_owned screenrecord INT; wait "$VIDJOB" 2>/dev/null; VIDJOB=; }
  [[ -n "${PERFJOB:-}" ]] && perf_stop "$ARM/perfetto.status"
  [[ -n "$LOGJOB" ]] && { stop_owned logcat TERM; wait "$LOGJOB" 2>/dev/null; LOGJOB=; }
  if [[ -n "$ARM" ]]; then
    for p in debug.oulg.qslayers debug.oulg.trace debug.oulg.detailprobe; do restore_prop "$p" || say "FALHA ao restaurar $p"; done
  fi
}
trap 'arm_stop' EXIT
trap 'exit 130' INT; trap 'exit 143' TERM HUP

gesture_text(){
  cat <<'TXT'

GESTO (idêntico nos dois braços; mesmo fundo estático, app e brilho da coleta 090750):
  1. Abra direto o Control Center (QS). Fique parado ~1 s. Não entre em Wi-Fi/Bluetooth.
  2. Expanda a grade central DEVAGAR até o clarão aparecer. Segure ~2 s.
  3. Reverta devagar até o clarão sumir (1ª borda). Segure ~2 s.
  4. Expanda de novo através do clarão e continue devagar até a grade inteira,
     passando pelo ponto em que o brilho volta ao normal (2ª borda). Segure ~2 s no fim.
  5. Se o gesto permitir, volte devagar da grade inteira até abaixo do 1º ponto,
     cruzando as duas bordas no sentido inverso. Segure ~2 s.
  6. Recolha e feche o QS. Volte ao Termux e pressione Enter.
  Total previsto: 25–60 s (o vídeo para sozinho em 180 s).
TXT
}

snapshot(){ # $1 arm, $2 index: lossless frame + the shade layer's real blur regions, same instant
  local d="$S/arm_$1/snap$2"
  r "mkdir -p '$d'"
  mark "SNAP_$1_$2"
  r "screencap -p '$d/screen.png'; dumpsys SurfaceFlinger > '$d/sf.txt' 2>&1
     grep -A40 'blurRegions {' '$d/sf.txt' | grep 'radius=' > '$d/blur-regions.txt'
     logcat -d -v threadtime -v usec -t 400 -s OULG:V OULG_SF:V > '$d/logcat-tail.txt' 2>&1"
  say "  snapshot $2: $(r "grep -c 'radius=' '$d/blur-regions.txt'") regiões"
}
run_arm(){ # $1 = T or P
  ARM=arm_$1; r "mkdir -p '$S/$ARM'"
  local trace="$PT/oulg_wp2d_$1.pftrace" v; v=$(rd variant)
  identity "$ARM/identity-before.txt"
  r "dumpsys SurfaceFlinger > '$S/$ARM/sf-before.txt' 2>&1; dumpsys display > '$S/$ARM/display-before.txt' 2>&1"
  r "logcat -d -v threadtime -v usec -s OULG:V OULG_SF:V OULG_CAL:V > '$S/$ARM/logcat-since-restart.txt' 2>&1"
  r "cp '$DUMP' '$S/$ARM/oulg_shaders-before.txt' 2>/dev/null"
  write_cfg "$v" "$ARM/perfetto.cfg"
  gesture_text
  [[ $1 == T ]] && say '  Braço T (tint): a grade e as cápsulas ficam magenta (FillRRect) ou ciano (clip) onde a tag
  decodificou. Observe a cor e o brilho do miolo e da borda da grade antes, durante e depois do clarão.'
  ask $'\nQS fechado, Shade fechada. Enter inicia a captura; p aborta este braço.'
  [[ "$REPLY_KEY" == [pP]* ]] && { ARM=; return 1; }
  for p in debug.oulg.qslayers:grid:32 debug.oulg.trace:0 debug.oulg.detailprobe:0; do r "setprop '${p%%:*}' '${p#*:}'"; done
  [[ $(get debug.oulg.qslayers) == grid:32 && $(get debug.oulg.trace) == 0 ]] || { say 'Falha ao armar grid:32.'; arm_stop; ARM=; return 1; }
  su -c "echo \$\$ > '$S/logcat.pid'; exec /system/bin/logcat -T 1 -v threadtime -v usec -s OULG:V OULG_SF:V OULG_CAL:V" > "$TMPDIR/arm.log" 2>/dev/null & LOGJOB=$!
  if ! perf_start "$ARM/perfetto.cfg" "$trace" "$ARM/perfetto.status"; then say 'Perfetto não iniciou; braço abortado, nada a repetir.'; arm_stop; ARM=; return 1; fi
  mark "BEGIN_ARM_$1"
  su -c "echo \$\$ > '$S/screenrecord.pid'; exec /system/bin/screenrecord --bugreport --size 720x1560 --bit-rate 8000000 --time-limit 180 '$S/$ARM/flash.mp4'" > /dev/null 2>&1 & VIDJOB=$!
  sleep 0.5; if ! alive "$VIDJOB"; then
    su -c "echo \$\$ > '$S/screenrecord.pid'; exec /system/bin/screenrecord --size 720x1560 --bit-rate 8000000 --time-limit 180 '$S/$ARM/flash.mp4'" > /dev/null 2>&1 & VIDJOB=$!
    echo 'bugreport_overlay=0' | su -c "cat >> '$S/$ARM/mode.txt'"
  else echo 'bugreport_overlay=1' | su -c "cat >> '$S/$ARM/mode.txt'"; fi
  mark "VIDEO_START_$1"
  say 'Captura ATIVA: snapshots automáticos a cada ~1,5 s (frame sem perdas + regiões de blur reais do SF).'
  say 'Faça o gesto e SEGURE cada estado (meio do arrasto, solto, expandido, rolado) por ~3 s.'
  ( n=0; while [ ! -e "$TMPDIR/snap.stop" ]; do n=$((n+1)); snapshot "$1" "$n" >/dev/null 2>&1; sleep 1.5; done ) &
  local snapper=$!
  ask $'\nDepois de fechar o QS, volte aqui e pressione Enter.'
  touch "$TMPDIR/snap.stop"; wait "$snapper" 2>/dev/null; rm -f "$TMPDIR/snap.stop"
  say "  snapshots: $(r "ls -d '$S/arm_$1'/snap* 2>/dev/null | wc -l")"
  mark "END_ARM_$1"
  arm_stop
  cat "$TMPDIR/arm.log" | su -c "cat > '$S/$ARM/arm.log'"
  r "mv '$trace' '$S/$ARM/flash.pftrace' 2>/dev/null; cp '$DUMP' '$S/$ARM/oulg_shaders-after.txt' 2>/dev/null"
  ask 'O clarão ocorreu fisicamente? (s/n)'; local seen=$REPLY_KEY
  ask 'Descreva: onde/quando surgiu e sumiu, se a 2ª borda apareceu, cores (braço T) no miolo e na borda. Enter pula.'
  printf 'flash_seen=%s\nnotes=%s\n' "$seen" "$REPLY_KEY" | su -c "cat >> '$S/$ARM/verdict.txt'"
  identity "$ARM/identity-after.txt"
  r "dumpsys SurfaceFlinger > '$S/$ARM/sf-after.txt' 2>&1; dumpsys display > '$S/$ARM/display-after.txt' 2>&1"
  arm_summary "$1"
  ARM=
}
arm_summary(){
  local a="$S/arm_$1"
  r "{ echo \"trace_bytes=\$(stat -c %s '$a/flash.pftrace' 2>/dev/null || echo 0)\"
       echo \"video_bytes=\$(stat -c %s '$a/flash.mp4' 2>/dev/null || echo 0)\"
       echo \"perfetto_status: \$(tr '\n' ' ' < '$a/perfetto.status' | tail -c 300)\"
       echo \"grid_viewport_lines=\$(grep -c 'event=QS_GRID_VIEWPORT ' '$a/arm.log')\"
       echo \"layer_isolation_armed=\$(grep -c 'QS_LAYER_ISOLATION state=armed' '$a/arm.log')\"
       echo \"sf_src_new_during_arm=\$(grep -c 'OULG_SF.*SRC n=' '$a/arm.log')\"
       echo \"sf_rewrite_during_arm=\$(grep -c 'REWRITE fragment' '$a/arm.log')\"
       echo \"families_during_arm: \$(grep -o 'family=[A-Za-z]*' '$a/arm.log' | sort | uniq -c | tr '\n' ' ')\"
       echo \"extra_image_lines=\$(grep -c 'REWRITE_EXTRA_IMAGE' '$a/arm.log' '$a/logcat-since-restart.txt' | tr '\n' ' ')\"
       echo \"tint_programs_compiled=\$(grep -c -E 'oulg_dbg = (1\\.0|\\(oulg_qt)' '$a/oulg_shaders-after.txt' 2>/dev/null)\"
       echo \"src_programs_total=\$(grep -c '^===== SRC ' '$a/oulg_shaders-after.txt' 2>/dev/null)\"
       echo \"rewrite_ok_total=\$(grep -c '^===== REWRITE_OK fragment' '$a/oulg_shaders-after.txt' 2>/dev/null)\"
     } > '$a/summary.txt' 2>&1; cat '$a/summary.txt'"
}

# ---------------------------------------------------------------- restart through the app's helper
LIVE=
live_ready(){
  LIVE=$(live_helper)
  [[ -n "$LIVE" ]] || { say 'oulg-live.sh não encontrado (abra o app uma vez para extrair o pacote sfhook).'; return 1; }
  local st; st=$(r "sh '$LIVE' status" 2>&1); printf '%s\n' "$st" | su -c "cat > '$S/live-status-$(date +%H%M%S).txt'"
  grep -q '^legacy_conflict=0' <<<"$st" || { say 'Módulo legado oulg_sf ativo: reinício automático recusado. Nada alterado.'; return 1; }
  grep -q '^fingerprint_ok=1' <<<"$st" && grep -q '^installed_ok=1' <<<"$st" || { say 'Live helper: fingerprint/instalação não confirmados. Nada alterado.'; return 1; }
  if ! grep -q '^selftest_ok=1' <<<"$st"; then
    say 'Selftest do injetor ausente; executando (processo descartável, sem reinício)...'
    r "sh '$LIVE' selftest" > /dev/null 2>&1; r "sh '$LIVE' status" | grep -q '^selftest_ok=1' || { say 'Selftest falhou. Nada alterado.'; return 1; }
  fi
  return 0
}
restart_to(){ # $1 = stage to record before the restart
  local p; p=$(sf_pid)
  wr pre_restart_sf "$p:$(sf_start "$p")"; wr stage "$1"; r sync
  mark "RESTART_REQUEST $1"
  local out; out=$(r "sh '$LIVE' restart rewrite" 2>&1)
  printf '%s\n' "$out" | su -c "cat > '$S/restart-$1.txt'"
  if ! grep -q '^restart=started' <<<"$out"; then say "Reinício recusado: $out"; return 1; fi
  say ''
  say 'Reinício iniciado: a interface vai reiniciar e o Termux será fechado.'
  say 'Quando voltar: desbloqueie, NÃO abra Shade nem QS, abra o Termux e rode de novo:'
  say "  bash $D/$NAME"
  return 0
}
verify_restart(){ # $1 expected tint (1|0); prints problems, returns 1 on any
  local ok=0 p s pre lib0 lib1
  p=$(sf_pid); s=$(sf_start "$p"); pre=$(rd pre_restart_sf)
  [[ "$(r 'cat /proc/sys/kernel/random/boot_id')" == "$(rd boot_id)" ]] || { say 'boot_id mudou: houve reboot completo (props debug perdidas).'; ok=1; }
  [[ -n "$p" && "$p:$s" != "$pre" ]] || { say 'SurfaceFlinger não reiniciou.'; ok=1; }
  lib0=$(rd lib_inode); lib1=$(lib_inode_mapped "$p")
  [[ -n "$lib1" && "$lib1" == "$lib0" ]] || { say "liboulg não mapeada ou outra biblioteca (inode $lib1 vs $lib0)."; ok=1; }
  [[ $(get debug.oulg.sfrefract) == 1 ]] || { say 'debug.oulg.sfrefract != 1 (injeção não confirmada).'; ok=1; }
  [[ $(get sys.boot_completed) == 1 && -n "$(r 'pidof com.android.systemui')" ]] || { say 'Sistema ainda não pronto; aguarde e rode de novo.'; ok=1; }
  r "grep -q 'src=$(rd src_id)' /data/misc/surfaceflinger/oulg_build" || { say 'oulg_build com src diferente da linha de base.'; ok=1; }
  [[ $(get debug.oulg.sf.debug) == "$1" || ( $1 == 0 && $(get debug.oulg.sf.debug) == "$(orig debug.oulg.sf.debug)" ) ]] || { say 'debug.oulg.sf.debug inesperado.'; ok=1; }
  return $ok
}

# ---------------------------------------------------------------- stages
stage_prepare(){
  r "mkdir -p '$S'" || exit 1
  [[ -z "$(rd stage)" ]] || return 0
  local sd so st sp
  sd=$(get debug.oulg.sf.debug); so=$(get debug.oulg.qslayers); st=$(get debug.oulg.trace)
  [[ "$sd" =~ ^0?$ && "$so" =~ ^0?$ && "$st" =~ ^[01]?$ ]] || { say "Diagnóstico anterior ativo (sf.debug='$sd' qslayers='$so' trace='$st'). Nada alterado."; exit 1; }
  sp=$(sf_pid)
  r "grep -q liboulg_sf.so /proc/$sp/maps" || { say 'liboulg_sf.so não está carregada no SurfaceFlinger. Nada alterado.'; exit 1; }
  [[ "$(lib_inode_mapped "$sp")" == "$(lib_inode_file)" ]] || { say 'A biblioteca instalada difere da carregada: reiniciar mudaria a referência. Nada alterado.'; exit 1; }
  live_ready || exit 1
  local stamp; stamp=$(date +%Y%m%d_%H%M%S)
  wr stamp "$stamp"; wr boot_id "$(r 'cat /proc/sys/kernel/random/boot_id')"; wr lib_inode "$(lib_inode_file)"
  wr src_id "$(r "sed -n 's/.* src=\([0-9a-f]*\).*/\1/p' /data/misc/surfaceflinger/oulg_build | head -n1")"
  r "cp '$D/$NAME' '$S/collector.sh'"
  save_originals; props_snapshot props-baseline.txt; identity identity-baseline.txt
  r "dumpsys display > '$S/display-baseline.txt' 2>&1"
  r "cp '$DUMP' '$S/oulg_shaders-baseline.txt' 2>/dev/null; df -h /data > '$S/df.txt' 2>&1"
  query_sources
  say 'Fontes Perfetto:'; for s in linux.ftrace android.surfaceflinger.layers android.surfaceflinger.transactions android.surfaceflinger.frametimeline android.log; do has_source $s && say "  ok  $s" || say "  --  $s"; done
  say 'Preflight do Perfetto (alguns segundos)...'
  local v; v=$(preflight); wr variant "$v"
  case "$v" in
    1) say 'Perfetto: configuração completa (layers MODE_ACTIVE + composição/HWC/buffers, transações, sem ring).';;
    2) say 'Perfetto: layers/transações com configuração padrão do firmware (sem flags extras).';;
    3) say 'AVISO: sem layers/transações. Geometria efetiva do SurfaceFlinger NÃO será registrada.'; ask 'Enter continua assim; p encerra sem alterar nada.'; [[ "$REPLY_KEY" == [pP]* ]] && { r "rm -rf '$S'"; exit 0; };;
    *) say 'Perfetto não iniciou com nenhuma configuração. Nada alterado. Saída do Perfetto:'
       r "tail -n 5 '$S/preflight1.status' '$S/preflight3.status'"
       r "mkdir -p '$D/oulg_wp2d_preflight_fail'; cp '$S'/preflight* '$S/perfetto-sources.txt' '$D/oulg_wp2d_preflight_fail/' 2>/dev/null; rm -rf '$S'"
       say "Diagnóstico salvo em $D/oulg_wp2d_preflight_fail/"; exit 1;;
  esac
  say ''
  say 'Etapa 1/3 pronta. Próximo: debug.oulg.sf.debug=1 e reinício 1 (lido na compilação dos shaders).'
  ask 'Enter aplica e reinicia; p encerra sem alterar nada.'
  [[ "$REPLY_KEY" == [pP]* ]] && { r "rm -rf '$S'"; exit 0; }
  r "setprop debug.oulg.sf.debug 1"; [[ $(get debug.oulg.sf.debug) == 1 ]] || { say 'Falha ao definir sf.debug.'; exit 1; }
  restart_to restart1_sent || { restore_prop debug.oulg.sf.debug; wr stage ''; r "rm -rf '$S'"; exit 1; }
  exit 0
}
stage_tint(){
  say 'Etapa 2/3: verificando o reinício 1...'
  verify_restart 1 || { say 'Corrija e rode de novo, ou rode: bash '"$D/$NAME"' restore'; exit 1; }
  mark RESTART1_VERIFIED; wr stage tint_ready
  run_arm T || { say 'Braço T não executado. Rode de novo para tentar outra vez, ou restore.'; exit 1; }
  local n; n=$(r "grep -c -E 'oulg_dbg = (1\\.0|\\(oulg_qt)' '$S/arm_T/oulg_shaders-after.txt' 2>/dev/null")
  [[ "${n:-0}" -gt 0 ]] || say 'AVISO: nenhum programa com tint encontrado no dump (o braço T pode não ter efeito).'
  wr stage tint_done
  restore_prop debug.oulg.sf.debug || { say 'Falha ao restaurar sf.debug.'; exit 1; }
  say ''
  say "Etapa 2/3 concluída. debug.oulg.sf.debug restaurado para '$(orig debug.oulg.sf.debug)'."
  ask 'Enter faz o reinício 2 (programas de produção); p deixa para depois (rode o script de novo).'
  [[ "$REPLY_KEY" == [pP]* ]] && exit 0
  live_ready || exit 1
  restart_to restart2_sent || exit 1
  exit 0
}
stage_production(){
  say 'Etapa 3/3: verificando o reinício 2 e a restauração...'
  verify_restart 0 || { say 'Corrija e rode de novo, ou rode: bash '"$D/$NAME"' restore'; exit 1; }
  mark RESTART2_VERIFIED; wr stage production_ready
  run_arm P || { say 'Braço P não executado. Rode de novo para tentar outra vez.'; exit 1; }
  local n; n=$(r "grep -c -E 'oulg_dbg = (1\\.0|\\(oulg_qt)' '$S/arm_P/oulg_shaders-after.txt' 2>/dev/null")
  [[ "${n:-0}" -eq 0 ]] || say 'AVISO: ainda há programas com tint no dump de produção.'
  finish
}
finish(){
  for p in $PROPS; do restore_prop "$p" >/dev/null || true; done
  props_snapshot props-final.txt; identity identity-final.txt
  r "diff '$S/props-baseline.txt' '$S/props-final.txt' > '$S/props-diff.txt'; echo rc=\$? >> '$S/props-diff.txt'"
  r "{ for p in $PROPS; do printf '%s original=%s final=%s\n' \"\$p\" \"\$(cat '$S/orig/'\$p)\" \"\$(getprop \$p)\"; done; } > '$S/restore.txt'"
  say ''; r "cat '$S/restore.txt'"; say "diff de debug.oulg.* (linha de base vs final): $(r "tail -n1 '$S/props-diff.txt'")"
  wr stage done
  local out; out="$D/OULG_QS_FLASH_WP2D_$(rd stamp).tar.gz"
  say "Compactando para $out (os traces podem ser grandes)..."
  if su -c "tar -czf - -C '$S' ." > "$out" && gzip -t "$out" 2>/dev/null; then
    say "Arquivo salvo: $out ($(stat -c %s "$out") bytes)"; r "rm -rf '$S'; rm -f '$PT'/oulg_wp2d_*.pftrace"
  else say "Falha ao compactar. Dados preservados em $S."; fi
  exit 0
}
do_restore(){
  r "[ -d '$S/orig' ]" || { say 'Nenhum estado salvo.'; exit 0; }
  for p in $PROPS; do restore_prop "$p" && say "ok $p='$(get "$p")'" || say "FALHA $p"; done
  say 'Propriedades restauradas. Se o tint estiver compilado (braço T feito sem o reinício 2), os programas'
  say 'só voltam à produção no próximo reinício.'
  ask 'Enter executa o reinício de restauração agora (oulg-live.sh restart rewrite); p não reinicia.'
  [[ "$REPLY_KEY" == [pP]* ]] && exit 0
  live_ready && r "sh '$LIVE' restart rewrite"
  exit 0
}

TMPDIR=${TMPDIR:-/data/data/com.termux/files/usr/tmp}; mkdir -p "$TMPDIR"
[[ "${1:-}" == restore ]] && do_restore
[[ "${1:-}" == status ]] && { r "cat '$S/stage' 2>/dev/null; echo; ls -la '$S' 2>/dev/null"; exit 0; }
case "$(rd stage)" in
  '') stage_prepare;;
  restart1_sent|tint_ready) stage_tint;;
  tint_done) live_ready && restart_to restart2_sent; exit 0;;
  restart2_sent|production_ready) stage_production;;
  done) finish;;
  *) say "Estado desconhecido: $(rd stage)"; exit 1;;
esac
