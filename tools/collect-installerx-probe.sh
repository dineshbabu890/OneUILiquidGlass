#!/data/data/com.termux/files/usr/bin/bash
# PR 245 — InstallerX operation dialogs: which installer opens, by which route, and whether the
# OULG glass ran there. Termux + root (su). No reboot, no system_server restart, no logcat -c.
#
#   collect-installerx-probe.sh              diagnóstico: 4 etapas (APK, APKM, XAPK, livre)
#   collect-installerx-probe.sh --ativar     só ativa o vidro no .test (sem coleta)
#   collect-installerx-probe.sh --desativar  desliga o vidro (debug.oulg.ixprobe vazio)
#
# Em cada pergunta: Enter avança, s + Enter pula a etapa, q + Enter encerra (restaura tudo).
# Só metadados: URIs viram esquema://autoridade/…extensão; nenhum nome de arquivo, caminho,
# texto de notificação ou valor de extra é gravado.
set -uo pipefail
TEST=com.rosan.installer.x.revived.test
PROD=com.rosan.installer.x.revived
PROP=debug.oulg.ixprobe
REGION=debug.oulg.ixregion
TARGET=debug.oulg.ixtarget
BUDGET=$((26 * 1024 * 1024))   # PNGs; o .tar.gz final fica abaixo de 30 MB
STAMP=$(date +%Y%m%d_%H%M%S)
out=/storage/emulated/0/Download/IX_ROUTE_$STAMP

fail() { echo "ERRO: $*" >&2; exit 1; }
root() { su -c "$*" </dev/null; }

# One read source for the whole run. A failed read is reported, never taken as "quit".
exec 3</dev/tty || fail 'terminal indisponível (/dev/tty); rode no Termux em primeiro plano'
ask() {   # $1 prompt; returns 0 = Enter, 1 = s (skip); q exits through finish
    local answer
    printf '\n%s\n[Enter] continuar | s pular | q sair > ' "$1"
    if ! IFS= read -r answer <&3; then
        echo 'ERRO: leitura do terminal falhou (EOF). Encerrando com restauração.' >&2
        exit 1
    fi
    case "$answer" in
        q|Q) echo 'Encerrado pelo usuário.'; exit 0 ;;
        s|S) return 1 ;;
        *) return 0 ;;
    esac
}

command -v su >/dev/null || fail 'su ausente'
root true || fail 'root negado'

verified() {   # setprop and read back; both failures are reported
    local got
    root "setprop $1 '$2'" || { echo "setprop $1 falhou" >&2; return 1; }
    got=$(root "getprop $1") || { echo "getprop $1 falhou" >&2; return 1; }
    [[ "$got" == "$2" ]] || { echo "$1 lido '$got', esperado '$2'" >&2; return 1; }
}

stop_pkg() {   # force-stop and confirm no process is left
    local rc=0 msg
    msg=$(root "am force-stop $1" 2>&1) || rc=$?
    if ((rc)) || [[ $msg == *Failure* || $msg == *Error* ]]; then
        echo "force-stop $1 falhou (rc=$rc) $msg" >&2; return 1
    fi
    if root "pidof $1" >/dev/null 2>&1; then echo "$1 continua ativo" >&2; return 1; fi
    return 0
}

old_prop=$(root "getprop $PROP") || fail "getprop $PROP"
old_region=$(root "getprop $REGION") || fail "getprop $REGION"
target=$(root "getprop $TARGET") || fail "getprop $TARGET"
[[ $old_prop$old_region$target =~ ^[a-zA-Z0-9._-]*$ ]] || fail 'valores de propriedade inesperados'
root "pm path $TEST" | grep -q '^package:' || fail 'InstallerX .test ausente'

case "${1:-}" in
    --ativar)
        verified "$PROP" glass || fail 'ativação não confirmada'
        stop_pkg "$TEST" || fail 'vidro configurado, mas o .test não encerrou; feche-o manualmente'
        echo "Vidro ativo nos diálogos de operação de $TEST (alvo: ${target:-test}). Sem coleta."
        exit 0 ;;
    --desativar)
        verified "$PROP" '' || fail 'desativação não confirmada'
        stop_pkg "$TEST" || echo 'Aviso: .test não encerrou; o vidro sai no próximo início do processo.' >&2
        echo 'Vidro desligado.'
        exit 0 ;;
    '') ;;
    *) fail "opção desconhecida: $1" ;;
esac

mkdir -p "$out" || fail 'Download indisponível'
exec 2> >(tee -a "$out/errors.txt" >&2)
status() { echo "$*" | tee -a "$out/status.txt"; }

worker=""
stop_watch() {
    [[ -n $worker ]] || return 0
    rm -f "$out/.running"
    wait "$worker" || echo 'observador de foco terminou com erro' >&2
    worker=""
}

finish() {
    local rc=$? ok=1
    trap - EXIT INT TERM
    stop_watch
    if verified "$REGION" "$old_region"; then status "$REGION restaurado ($old_region)"; else ok=0; fi
    if verified "$PROP" "$old_prop"; then status "$PROP restaurado ($old_prop)"; else ok=0; fi
    if stop_pkg "$TEST"; then status "$TEST encerrado (aplica a configuração restaurada)"
    else status "$TEST não encerrou; feche-o manualmente"; ok=0; fi
    ((ok)) || rc=1
    if tar -czf "$out.tar.gz" -C "${out%/*}" "${out##*/}"; then
        echo; cat "$out/summary.txt" 2>/dev/null
        echo; echo "Arquivo: $out.tar.gz ($(du -k "$out.tar.gz" | cut -f1) KB)"
    else
        echo "Falha no tar. Dados em $out" >&2; rc=1
    fi
    exit "$rc"
}
trap finish EXIT
trap 'exit 130' INT TERM

mark() {   # boot-relative time from /proc/uptime (root) + wall clock + logcat marker
    local up
    up=$(root 'cat /proc/uptime') || fail 'leitura de /proc/uptime'
    echo "$1 ${up%% *} $(date '+%m-%d %H:%M:%S.%3N')" >> "$out/marks.txt"
    root "log -t IX_MARK 'IX_ROUTE_$STAMP-$1'" || fail "marcador $1"
}

# ---------------------------------------------------------------- environment (metadata only)
{
    echo "run=$STAMP"
    echo "props: $PROP='$old_prop' $REGION='$old_region' $TARGET='$target'"
    for p in "$TEST" "$PROD" io.github.chimio.inxlocker io.github.igorcv88.oneuiliquidglass; do
        v=$(root "dumpsys package $p" | awk -F= '/versionName=/{print $2; exit}') || v=''
        echo "package $p version=${v:-ausente}"
    done
    # System resolution per format, without any app's remembered choice (who can receive it).
    for spec in 'apk application/vnd.android.package-archive' 'apkm application/vnd.apkm' \
                'xapk application/xapk-package-archive' 'apks application/octet-stream'; do
        set -- $spec
        echo "resolve .$1 type=$2:"
        root "cmd package query-activities --brief -a android.intent.action.VIEW -t $2 -d content://probe.invalid/p.$1" \
            | sed 's/^/  /' || echo "  query-activities falhou" >&2
    done
} > "$out/environment.txt"

ask "Feche operações pendentes do InstallerX. Tenha à mão: um .apk, um .apkm e um .xapk (e opcionalmente .apks, atualização ou desinstalação). Use o gerenciador de arquivos de sempre, sem trocar o app padrão." || exit 0

stop_pkg "$TEST" || fail "não foi possível encerrar $TEST"
verified "$REGION" optic || fail "$REGION"
verified "$PROP" validate || fail "$PROP"
status "vidro em modo validate no próximo início do $TEST (alvo: ${target:-test})"

# Screenshot once per new focused InstallerX window, after the enter animation settles.
watch_focus() {
    local stage=$1 seen="" n=0 line id pkg used
    while [[ -f "$out/.running" ]]; do
        line=$(root 'dumpsys window' | grep -m1 'mCurrentFocus=') || { echo 'dumpsys window falhou' >&2; sleep 1; continue; }
        id=$(sed -n 's/.*Window{\([0-9a-f]*\) .*/\1/p' <<< "$line")
        pkg=$(sed -n 's/.*Window{[0-9a-f]* u[0-9]* \([^/ }]*\).*/\1/p' <<< "$line")
        if [[ -n $id && ( $pkg == "$TEST" || $pkg == "$PROD" ) && " $seen " != *" $id "* ]]; then
            seen="$seen $id"
            sleep .8
            used=$(du -cb "$out"/*.png 2>/dev/null | awk 'END{print $1+0}')
            if (( n < 3 && used < BUDGET )); then
                ((n+=1))
                if root "screencap -p /data/local/tmp/ix_$STAMP.png" && root "cat /data/local/tmp/ix_$STAMP.png" > "$out/$stage-$n.png"; then
                    echo "shot=$stage-$n.png focus=$id package=$pkg $(date '+%H:%M:%S.%3N')" >> "$out/focus.txt"
                else
                    echo "screencap falhou ($stage-$n)" >&2
                fi
                root "rm -f /data/local/tmp/ix_$STAMP.png" || echo 'limpeza de screencap falhou' >&2
            else
                echo "focus=$id package=$pkg sem captura (limite) $(date '+%H:%M:%S.%3N')" >> "$out/focus.txt"
            fi
        fi
        sleep .4
    done
}

# Lines between the stage markers; every URI reduced to scheme://authority/…extension.
extract() {
    local stage=$1
    root 'logcat -d -b main -b system -b events -v threadtime' | awk -v k="IX_ROUTE_$STAMP-$stage" '
    function red(s,   out, uri, pre, scheme, auth, low, ext) {
        out = ""
        while (match(s, /(content|file):\/\/[^}\],]*/)) {
            # Names may hold spaces: the URI ends at "}", "]", "," or the next " key=" token.
            uri = substr(s, RSTART, RLENGTH); pre = substr(s, 1, RSTART - 1); s = substr(s, RSTART + RLENGTH)
            if (match(uri, / [a-zA-Z_]+=/)) { s = substr(uri, RSTART) s; uri = substr(uri, 1, RSTART - 1) }
            sub(/ +$/, "", uri)
            scheme = substr(uri, 1, index(uri, ":") - 1)
            auth = substr(uri, length(scheme) + 4); sub(/[\/?#].*/, "", auth); sub(/.*@/, "", auth)
            low = tolower(uri); sub(/[?#].*/, "", low); ext = ""
            if (low ~ /\.apk\.1$/) ext = ".apk.1"
            else if (match(low, /\.(apkm|apks|xapk|apk)$/)) ext = substr(low, RSTART)
            out = out pre scheme "://" auth "/…" ext (s ~ /^[ }\],]/ || s == "" ? "" : " ")
        }
        return out s
    }
    index($0, k "-begin") { on = 1; begin = 1 }
    on && (/IX_MARK/ || / OULG +: .*event=IX_/ || /IntentAnalyzer|InstallerRedirect|InstallerPackages|ComponentResolver|InxLocker/ \
           || /ActivityTaskManager: START / || /wm_create_activity|am_proc_start|wm_set_resumed_activity/) { print red($0) }
    index($0, k "-end") { on = 0; end = 1 }
    END { if (!begin || !end) exit 1 }' > "$out/$stage.log" || { echo "logcat ou marcadores incompletos em $stage" >&2; return 1; }
}

conclude() {
    local stage=$1 log="$out/$1.log" who route glass inx
    who=$(grep -oE "($TEST|$PROD)/[A-Za-z0-9_.\$]+" "$log" | sort -u | tr '\n' ' ')
    if grep -q "wm_create_activity.*$TEST/" "$log"; then route=".test"
    elif grep -q "wm_create_activity.*$PROD/" "$log"; then route="PRODUÇÃO"
    elif grep -qE "wm_set_resumed_activity.*($TEST|$PROD)/" "$log"; then route="InstallerX já aberto (sem nova activity)"
    else route="nenhum InstallerX"; fi
    if grep -q 'event=IX_FINAL' "$log"; then glass=$(grep -o 'event=IX_FINAL.*' "$log" | tail -1)
    elif grep -q 'event=IX_PROBE ready=0' "$log"; then glass='módulo carregado e recusado (pacote não é o alvo)'
    elif grep -q 'event=IX_PROBE ready=1' "$log"; then glass='módulo carregado, nenhum diálogo concluído'
    else glass='nenhuma linha OULG (processo fora do escopo LSPosed, ou já em execução antes da etapa)'; fi
    inx=$(grep -o 'route decision=.*\|routed from=.*' "$log" | sort -u)
    {
        echo "== $stage"
        echo "alvo efetivo: $route"
        echo "componentes: ${who:-nenhum}"
        grep -o 'START u0 {[^}]*}[^(]*' "$log" | grep -E "$TEST|$PROD" | sed 's/^/start: /' | sort -u
        if [[ -n $inx ]]; then sed 's/^/InxLocker: /' <<< "$inx"
        else echo 'InxLocker: sem linha de rota (sem interceptação, versão antiga ou log de depuração desligado)'; fi
        echo "OULG: $glass"
        [[ -f "$out/focus.txt" ]] && grep "^shot=$stage-" "$out/focus.txt" | sed 's/^/captura: /'
        echo
    } >> "$out/summary.txt"
}

n=0
for spec in 'APK:um .apk' 'APKM:um .apkm' 'XAPK:um .xapk' 'LIVRE:um .apks, uma atualização ou uma desinstalação'; do
    stage=${spec%%:*}; what=${spec#*:}; ((n+=1))
    ask "Etapa $n/4 ($stage): pronto para abrir $what?" || { printf '== %s: pulada\n\n' "$stage" >> "$out/summary.txt"; continue; }
    mark "$stage-begin"
    touch "$out/.running" || fail 'arquivo de controle'
    watch_focus "$stage" &
    worker=$!
    while ! ask "Abra $what como de costume. Mantenha o diálogo visível ~2 s (captura automática), cancele e volte ao Termux. Enter encerra a etapa."; do
        echo 'A etapa já começou: encerre-a com Enter (q encerra tudo).'
    done
    stop_watch
    mark "$stage-end"
    extract "$stage" && conclude "$stage"
    awk -v s="== $stage" '$0==s{p=1} p' "$out/summary.txt"
done
