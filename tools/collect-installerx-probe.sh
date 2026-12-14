#!/data/data/com.termux/files/usr/bin/bash
# PR 245. Four manual, separately reset samples. No package operations or automatic advancement.
set -uo pipefail
pkg=com.rosan.installer.x.revived.test
prop=debug.oulg.ixprobe
region=debug.oulg.ixregion
out=/storage/emulated/0/Download/IX_DIALOG_$(date +%Y%m%d_%H%M%S)
root() { su -c "$*" </dev/null; }
ask() {
    printf '\n%s\n[Enter] continuar | q + Enter sair > ' "$1"
    local answer
    IFS= read -r answer </dev/tty && [[ "$answer" != [qQ] ]]
}
fail() { echo "ERRO: $*" >&2; exit 1; }
old=$(root "getprop $prop") || fail "getprop $prop"
prev=$(root "getprop $region") || fail "getprop $region"
target=$(root 'getprop debug.oulg.ixtarget') || fail 'getprop ixtarget'
[[ $old$prev$target =~ ^[a-zA-Z0-9._-]*$ && $target != release ]] || fail 'Alvo ou propriedades incompatíveis'
root "pm path $pkg" | grep '^package:' || fail 'InstallerX .test ausente'
mkdir -p "$out" || fail 'Download indisponível'
exec 2> >(tee -a "$out/errors.txt" >&2)
verified() {
    local got
    root "setprop $1 '$2'" || return 1
    got=$(root "getprop $1") || return 1
    [[ "$got" == "$2" ]]
}
stop_test() {
    local rc=0 msg left
    msg=$(root "am force-stop $pkg" 2>&1) || rc=$?
    printf 'force-stop rc=%s %s\n' "$rc" "$msg" >> "$out/status.txt"
    if ((rc)) || [[ $msg == *Failure* || $msg == *Failed* || $msg == *Error* ]]; then
        echo "Falha no force-stop de .test (rc=$rc) $msg" >&2
        return 1
    fi
    left=$(root "ps -A -o NAME") || return 1
    if grep -Fxq "$pkg" <<< "$left"; then echo '.test continua ativo' >&2; return 1; fi
    return 0
}
if [[ ${1:-} == --ativar ]]; then
    verified "$prop" glass || fail 'ativação não confirmada'
    stop_test || fail 'Vidro configurado, encerramento não confirmado'
    echo 'Vidro ativado somente nos diálogos do .test.'
    exit 0
fi
finish() {
    local rc=$? key val
    trap - EXIT INT TERM
    for key in "$region" "$prop"; do
        val=$prev
        [[ $key != "$prop" ]] || val=$old
        if verified "$key" "$val" || verified "$key" "$val"; then
            echo "$key restaurado e conferido ($val)" | tee -a "$out/status.txt"
        else
            echo "Não foi possível restaurar $key para '$val'" | tee -a "$out/status.txt" >&2
            rc=1
        fi
    done
    if stop_test; then echo 'Processo .test encerrado.' | tee -a "$out/status.txt"
    else echo 'Encerramento do .test não confirmado.' | tee -a "$out/status.txt" >&2; rc=1; fi
    tar -czf "$out.tar.gz" -C "${out%/*}" "${out##*/}" || fail "Falha no tar. Dados em $out"
    echo "$out.tar.gz"
    exit "$rc"
}
mark() {
    local up
    up=$(root 'cat /proc/uptime') || fail uptime
    echo "$1 ${up%% *} $(date '+%m-%d %H:%M:%S')" >> "$out/marks.txt"
    root "log -t IX_MARK '${out##*/}-$1'" || fail marcador
}
ask 'Feche operações pendentes. Separe um APK e um APKM. Use os mesmos arquivos, gerenciador e tema nos dois modos. Não confirme instalação.' || exit 0
trap finish EXIT
trap 'exit 130' INT TERM
verified "$region" optic || fail 'ixregion'
for mode in 0 glass; do
    stop_test || fail 'não foi possível isolar o processo'
    verified "$prop" "$mode" || fail 'ixprobe'
    arm=A
    [[ $mode == 0 ]] || arm=B
    mark "$arm-launch"
    root "monkey -p $pkg -c android.intent.category.LAUNCHER 1" > "$out/$arm-launch.txt" || fail 'abertura do .test'
    ask "$arm ($mode). Após a tela inicial carregar, volte ao Termux. Confira que a tela inicial está nativa." || exit 0
    pid=$(root "pidof $pkg") || fail PID
    [[ $pid =~ ^[0-9]+$ ]] || fail 'PID inválido'
    echo "$arm $pid" >> "$out/status.txt"
    for file in APK APKM; do
        name=$arm-$file
        root "dumpsys gfxinfo $pkg reset" > "$out/$name-reset.txt" || fail 'reset gfxinfo'
        mark "$name-begin"
        ask "$name. Abra o $file no .test. Espere estabilizar, observe o fundo e os botões, cancele e volte ao Termux." || exit 0
        mark "$name-end"
        [[ $(root "pidof $pkg") == "$pid" ]] || fail 'O processo mudou durante a amostra'
        root "dumpsys gfxinfo $pkg framestats" > "$out/$name-gfx.txt" || fail 'gfxinfo'
        root 'logcat -d -v threadtime -s OULG:I IX_MARK:I "*:S"' |
            awk -v k="${out##*/}-$name" -v pid="$pid" '
                index($0,k "-begin"){seen=1;active=1}
                active && ($3==pid && /event=IX_/ || /IX_MARK/){print}
                index($0,k "-end"){active=0;done=1}
                END{if (!seen || !done) exit 1}' > "$out/$name.log" || fail 'logcat ou marcadores ausentes'
        awk -v name="$name" '/Total frames rendered:|Janky frames:|99th percentile:/{print name,$0} /99th percentile:/{exit}' "$out/$name-gfx.txt" | tee -a "$out/summary.txt"
        if [[ $arm == B ]] && ! grep -q 'IX_FINAL .*fills=[1-9]' "$out/$name.log"; then
            echo "$name sem confirmação do vidro. Não usar como amostra B válida." | tee -a "$out/status.txt" >&2
        fi
        printf 'Observação opcional sobre %s [Enter] > ' "$name"
        IFS= read -r note </dev/tty || exit 1
        echo "$name $note" >> "$out/notes.txt"
    done
done
