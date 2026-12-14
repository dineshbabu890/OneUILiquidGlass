#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail
pkg=com.rosan.installer.x.revived.test
out=/storage/emulated/0/Download/IX_GLASS_$(date +%Y%m%d_%H%M%S)
mkdir -p "$out"
root() { su -c "$*"; }
prop=debug.oulg.ixprobe
region=debug.oulg.ixregion
root "pm path $pkg" | grep '^package:'
[[ $(root 'getprop debug.oulg.ixtarget') != release ]] || { echo 'ixtarget=release. Teste cancelado.'; exit 1; }
old=$(root "getprop $prop")
prev=$(root "getprop $region")
[[ $old$prev =~ ^[a-zA-Z0-9._-]*$ ]] || exit 1
if [[ ${1:-} == --ativar ]]; then
    root "setprop $prop glass && am force-stop $pkg"
    echo 'Vidro ativado no InstallerX .test até mudar a propriedade ou reiniciar o aparelho.'
    exit
fi
restore() {
    root "setprop $region '$prev' && setprop $prop '$old' && am force-stop $pkg" || {
        echo 'Falha ao restaurar as propriedades.' >&2; return 1; }
    echo "Propriedades originais restauradas. Somente $pkg foi encerrado."
}
trap restore EXIT
trap 'exit 130' INT TERM
mark() {
    local stamp
    stamp=$(root 'cat /proc/uptime')
    echo "$1 ${stamp%% *}" >> "$out/marks.txt"
    root "log -t IX_MARK '${out##*/}-$1'"
}
launch() {
    root "am force-stop $pkg && setprop $prop $1 && monkey -p $pkg -c android.intent.category.LAUNCHER 1" > "$out/launch-$1.txt"
}
pidcheck() {
    pid=$(root "pidof $pkg")
    [[ $pid =~ ^[0-9]+$ ]] || { echo "PID inesperado $pid"; exit 1; }
    echo "$pkg $pid" >> "$out/pids.txt"
}
step() {
    read -r -p "$1 [Enter] "
}
step 'Feche operações pendentes no InstallerX de teste. Iniciar validação?'
mark begin
root "setprop $region native"
launch validate
step 'Volte ao Termux após abrir a tela inicial do InstallerX de teste.'
pidcheck
root "logcat -d -v threadtime --pid=$pid -s OULG:I IX_MARK:I" > "$out/start.txt"
grep -F 'event=IX_PROBE ready=1' "$out/start.txt" || { echo 'Módulo ausente no PID alvo.'; exit 1; }
echo 'Abra um APK no InstallerX de teste. Mantenha o diálogo aberto, sem confirmar.'
echo 'Pressione VOLUME PARA BAIXO uma vez em cada fase após estabilizar. Aguarde a vibração antes de avançar.'
echo 'Ordem: original, transparência, corpo, borda, óptica completa. Depois da quinta vibração volte ao Termux.'
for phase in native veil body edge optic; do
    root "setprop $region $phase"
    mark "$phase"
    # Stop only this reader after a physical key press. No automatic transition.
    root 'dir=$(mktemp -d /data/local/tmp/ix.XXXXXXXX) || exit 1
        mkfifo "$dir/key" || exit 1
        getevent -ql > "$dir/key" &
        reader=$!
        result=1
        while IFS= read -r line; do
            case "$line" in *KEY_VOLUMEDOWN*DOWN*) result=0; break;; esac
        done < "$dir/key"
        kill "$reader" || result=1
        rm "$dir/key"
        rmdir "$dir"
        exit "$result"'
    root "dumpsys SurfaceFlinger" | gzip > "$out/$phase.sf.gz"
    root "screencap -p" > "$out/$phase.png"
    root 'cmd vibrator_manager synced oneshot 100' || echo 'Vibração indisponível. Verifique o Termux.'
done
mark end
root 'logcat -d -v threadtime -s IX_MARK:I OULG:I' | awk -v key="${out##*/}" '
index($0,key "-begin"){active=1;beginSeen=1}
active{print}
index($0,key "-end"){exitSeen=1;active=0}
END{if (!exitSeen || !beginSeen) exit 1}' > "$out/optics.log"
step 'Feche o diálogo e volte ao Termux para comparar a fluidez.'
for mode in 0 glass; do
    launch "$mode"
    step "Modo $mode. Após carregar, volte para iniciar a medição."
    pidcheck
    mark "start-$mode"
    root "dumpsys gfxinfo $pkg reset" > "$out/reset-$mode.txt"
    step 'Role a mesma lista, abra o mesmo menu e volte. Retorne ao Termux.'
    root "dumpsys gfxinfo $pkg framestats" > "$out/frames-$mode.txt"
    mark "end-$mode"
    grep -E 'Total frames rendered|Janky frames|percentile' "$out/frames-$mode.txt" || echo 'Sem resumo gfxinfo'
done
restore
trap - EXIT
tar -czf "$out.tar.gz" -C "${out%/*}" "${out##*/}"
echo "$out.tar.gz"
