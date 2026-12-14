#!/data/data/com.termux/files/usr/bin/bash
# PR 245. Manual owner comparison, no graphics benchmark.
set -uo pipefail
pkg=com.rosan.installer.x.revived.test
prop=debug.oulg.ixprobe
region=debug.oulg.ixregion
out=/storage/emulated/0/Download/IX_OWNER_$(date +%Y%m%d_%H%M%S)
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
worker=""
stop_watch() {
    if [[ -n $worker ]]; then
        rm -f "$out/running"
        wait "$worker" || echo "Falha no observador de janela" >&2
        worker=""
    fi
}
finish() {
    local rc=$? key val
    trap - EXIT INT TERM
    stop_watch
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
# Read the focused window's session PID, owner UID and ActivityRecord in the same dump.
# Sampling never starts, advances or ends a user step.
watch_owner() {
    local name=$1 sample=0
    while [[ -f "$out/running" ]] && kill -0 "$$" 2>/dev/null; do
        ((sample+=1))
        printf 'sample=%s %s\n' "$sample" "$(date '+%H:%M:%S.%3N')"
        root 'dumpsys window' | awk '
        /mCurrentFocus=Window\{/ {split($0,b,"Window[{]");split(b[2],c," ");focus[c[1]]=1}
        /Window #[0-9]+ Window\{/ {split($0,b,"Window[{]");split(b[2],c," ");id=c[1]}
        id!="" && /mSession=Session\{/ {split($0,b,"Session[{]");split(b[2],c," ");split(c[2],p,":");pid[id]=p[1]}
        id!="" && /mOwnerUid=/ {for(i=1;i<=NF;i++) if($i~/^(mOwnerUid|package)=/) own[id]=own[id]" "$i}
        id!="" && /mActivityRecord=ActivityRecord\{/ {for(i=1;i<=NF;i++) if($i~/^[a-zA-Z0-9_.]+\/[a-zA-Z0-9_.$]+$/) act[id]=$i}
        END {for(k in focus) print "focus="k,"pid="pid[k],own[k],"activity="act[k]}' || echo "Falha em dumpsys window" >&2
        root 'dumpsys activity activities' | awk '
        /topResumedActivity=|mResumedActivity:|ResumedActivity:/ {for(i=1;i<=NF;i++)if($i~/^[a-zA-Z0-9_.]+\/[a-zA-Z0-9_.$]+$/)print "resumed="$i}
        /\* Hist #[0-9]+: ActivityRecord/ {top=($0~/[Ii]nstaller/)}
        top && /app=ProcessRecord/ {print "process=" $0;top=0}' || echo 'Falha em dumpsys activity' >&2
        root 'ps -A -o PID,NAME' | awk '/[Ii]nstaller|[Pp]ackage[Ii]nstaller/{print "candidate="$0}' || echo 'Falha em ps' >&2
        sleep .6
    done
}
ask 'Feche operações pendentes no InstallerX .test. Prepare o APKM problemático e um APK de controle. Use o mesmo gerenciador de arquivos de sempre.' || exit 0
trap finish EXIT
trap 'exit 130' INT TERM
stop_test || fail 'não foi possível encerrar .test'
verified "$region" optic && verified "$prop" glass || fail 'configuração do vidro'
for file in APKM APK; do
    ask "Iniciar $file? Após Enter, abra como de costume, sem trocar o aplicativo padrão. Mantenha o diálogo visível enquanto observa fundo, divisórias e texto. Cancele e volte ao Termux." || exit 0
    mark "$file-begin"
    touch "$out/running" || fail 'marcador de leitura'
    watch_owner "$file" > "$out/$file-owner.txt" &
    worker=$!
    ask "Capturando $file. Pressione Enter somente após cancelar o diálogo." || exit 0
    stop_watch
    mark "$file-end"
    # No PID filter. Keep only IX events and component names, never URI paths.
    root 'logcat -d -b main -b system -b events -v threadtime -s IX_MARK:I OULG:I ActivityTaskManager:I wm_create_activity:I wm_set_resumed_activity:I wm_resume_activity:I am_proc_start:I "*:S"' |
        awk -v k="${out##*/}-$file" '
        index($0,k "-begin"){active=1;seen=1}
        active && (/IX_MARK/ || /event=IX_/) {print;nextLine=1}
        active && !nextLine && /wm_create_activity|wm_resume_activity|wm_set_resumed_activity|ActivityTaskManager.*START |am_proc_start/ {
            if(match($0,/[a-zA-Z0-9_.]+\/[a-zA-Z0-9_.$]+/)) print $1,$2,$6,substr($0,RSTART,RLENGTH)
        }
        {nextLine=0}
        index($0,k "-end"){active=0;done=1}
        END{if (!seen || !done) exit 1}' > "$out/$file.log" || fail 'logcat ou marcadores incompletos'
    sort -u "$out/$file-owner.txt" | grep -E '^(focus|resumed)=' || echo 'Sem foco identificado, confira os eventos.' >&2
    grep -E 'IX_OWNER|IX_FINAL' "$out/$file.log" || echo 'Sem registro do módulo para esta etapa.'
done
