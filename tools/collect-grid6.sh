#!/data/data/com.termux/files/usr/bin/bash
# Local only. Run with bash in Termux. Never restart a service from this script.
set -eu
D=/storage/emulated/0/Download
[[ -w $D && $(su -c id) == uid=0* ]] || exit 1
[[ "$0" -ef "$D/collect-grid6.sh" ]] || cp "$0" "$D/collect-grid6.sh"
X=debug.oulg.sf.qsxfade
F=debug.oulg.sf.xfadediag
T=debug.oulg.trace
get(){ su -c "getprop $1"; }
put(){ su -c "setprop $1 '$2'" && [[ $(get "$1") == "$2" ]]; }
x=$(get "$X"); f=$(get "$F"); t=$(get "$T")
[[ $x =~ ^0?$ && $f =~ ^[01]?$ && $t =~ ^[01]?$ && -z $(get debug.oulg.qslayers) ]] || { echo 'Desative overrides de QS antes do teste.'; exit 1; }
N=OULG_GRID6_$(date +%Y%m%d_%H%M%S)
W=$(mktemp -d)
R=/data/local/tmp/${N}_$$
su -c "mkdir '$R'"
job=; snap=; dirty=0
stop(){
  local j=$1 sig=$2 name=$3 p
  [[ -n $j ]] || return 0
  p=$(su -c "cat '$R/$name.pid'" 2>/dev/null || true)
  if [[ $p =~ ^[0-9]+$ ]] && [[ $(su -c "cat /proc/$p/comm" 2>/dev/null) == "$name" ]]; then
    su -c "kill -$sig $p" || true
    wait "$j" || true
  fi
}
restore(){
  put "$X" "$x" || echo "ERRO ao restaurar $X"
  put "$F" "$f" || echo "ERRO ao restaurar $F"
  put "$T" "$t" || echo "ERRO ao restaurar $T"
}
finish(){
  set +e
  stop "$snap" TERM getevent
  stop "$job" INT screenrecord
  if ((dirty)); then restore; fi
  if ((dirty)); then echo 'Reinicie o compositor pelo app para remover o shader de teste e os hooks.'; fi
  if tar czf "$D/$N.tar.gz" -C "$W" .; then rm -rf "$W"; echo "$D/$N.tar.gz"; else echo "$W"; fi
  su -c "rm -rf '$R'"
}
trap finish EXIT
trap 'exit 130' INT TERM HUP
enter(){ read -r -p "$1 [Enter] " _; }
pid(){ su -c 'pidof surfaceflinger'; }
restart(){
  local old=$(pid)
  enter 'No app OULG reinicie o compositor, aguarde a interface voltar e retorne'
  [[ $(pid) != "$old" ]] || { echo 'PID não mudou.'; exit 1; }
}
echo 'Use o APK do PR com o compositor correspondente. Salve o trabalho aberto. A tela pode apagar durante cada reinício. Use fundo fixo sem dados pessoais.'
enter 'A e B exigem reinício manual do compositor, seguido de outro para restaurar'
dirty=1
put "$T" 1
put "$F" 1
for arm in A B; do
  if [[ $arm == A ]]; then put "$X" 0; else put "$X" grid6; fi
  restart
  sf=$(pid)
  base=/data/misc/surfaceflinger
  su -c "cat $base/oulg_xfade" > "$W/$arm.marker"
  grep -q "installed=1 .*pid=$sf$" "$W/$arm.marker" || { echo 'Probe não armado.'; exit 1; }
  su -c "cat $base/oulg_build $base/oulg_health" > "$W/$arm.identity"
  enter "$arm — inicie o vídeo, abra QS, expanda devagar até o clarão, role e recolha. Repita no mesmo fundo. Limite Android 3 min"
  su -c "echo \$\$ > $R/screenrecord.pid; exec /system/bin/screenrecord --bit-rate 16000000 $R/$arm.mp4" &
  job=$!
  enter 'Volte após o gesto para encerrar o vídeo'
  stop "$job" INT screenrecord; job=
  su -c "cat $R/$arm.mp4" > "$D/$N-$arm.mp4"
  [[ -s "$D/$N-$arm.mp4" ]]
  su -c "logcat -d -v monotonic -s OULG:V OULG_SF:V" | grep -E 'QS_GRID_VIEWPORT|SF_XFADE|SF_COMPILE' > "$W/$arm.log" || true
  for state in normal clara; do
    enter "Snapshot $state — abra a grade, mantenha a posição $state e pressione volume baixo uma vez"
    su -c "echo \$\$ > $R/getevent.pid; exec /system/bin/getevent -ql" > "$W/events" 2>/dev/null &
    snap=$!
    while ! grep -q 'KEY_VOLUMEDOWN.*DOWN' "$W/events" 2>/dev/null; do
      kill -0 "$snap" 2>/dev/null || { echo 'getevent indisponível'; exit 1; }
      sleep 0.1
    done
    stop "$snap" TERM getevent; snap=
    rm -f "$W/events"
    su -c "screencap -p" > "$W/$arm-$state.png"
    su -c 'dumpsys SurfaceFlinger' | grep -iE 'blurRegion|143\.875' > "$W/$arm-$state.txt" || true
    printf '\a'
    enter 'Volte ao Termux após o sinal para concluir'
  done
  [[ $(pid) == "$sf" ]] || exit 1
done
restore
restart
dirty=0
