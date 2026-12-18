#!/data/data/com.termux/files/usr/bin/bash
# InstallerX operation dialogs (PR 245/246): which installer opens, by which route, which build
# OULG identified, and whether the glass ran. Termux + root (su). No reboot, no system_server
# restart, no logcat -c.
#
#   collect-installerx-probe.sh [--alvo prod|test] [--modo validate|glass|app] [--etapas]
#       padrão: uma coleta só (faça tudo e volte ao Termux uma vez); --etapas: roteiro guiado antigo
#   collect-installerx-probe.sh [--alvo prod|test] --ativar     override de depuração: vidro no alvo
#   collect-installerx-probe.sh [--alvo prod|test] --desativar  remove o override (vale o switch do app)
#
# Uso normal: o switch "Diálogos do InstallerX" no app do OULG, sem propriedades.
# --modo validate (padrão): fases manuais e instrumentação de diagnóstico.
# --modo glass: só o vidro, sem instrumentação pesada (comparação de fluidez).
# --modo app: nenhuma propriedade; confirma que o switch do app decide sozinho (IX_GATE source=settings).
#
# Alvo padrão: prod (InstallerX oficial, com.rosan.installer.x.revived). test = ".test".
# Só o pacote do alvo é encerrado. O ".test" não precisa estar instalado para validar a produção.
# Em cada pergunta: Enter avança, s + Enter pula a etapa, q + Enter encerra (restaura tudo).
# Nenhuma etapa avança sozinha; capturas automáticas ocorrem dentro da etapa em curso.
# Só metadados: URIs viram esquema://autoridade/…extensão; nenhum nome de arquivo, caminho,
# texto de notificação ou valor de extra é gravado.
set -uo pipefail
TEST=com.rosan.installer.x.revived.test
PROD=com.rosan.installer.x.revived
OULG=io.github.igorcv88.oneuiliquidglass
INXLOCKER=io.github.chimio.inxlocker
PROP=debug.oulg.ixprobe
REGION=debug.oulg.ixregion
TARGET=debug.oulg.ixtarget
BUDGET=$((26 * 1024 * 1024))   # PNGs; o .tar.gz final fica abaixo de 30 MB
STAMP=$(date +%Y%m%d_%H%M%S)
out=/storage/emulated/0/Download/IX_ROUTE_$STAMP

fail() { echo "ERRO: $*" >&2; exit 1; }
root() { su -c "$*" </dev/null; }

alvo=prod action=collect modo=validate etapas=0
while (($#)); do
    case "$1" in
        --alvo) [[ ${2:-} == prod || ${2:-} == test ]] || fail '--alvo prod|test'; alvo=$2; shift 2 ;;
        --modo) [[ ${2:-} == validate || ${2:-} == glass || ${2:-} == app ]] || fail '--modo validate|glass|app'; modo=$2; shift 2 ;;
        --etapas) etapas=1; shift ;;
        --ativar) action=on; shift ;;
        --desativar) action=off; shift ;;
        *) fail "opção desconhecida: $1" ;;
    esac
done
if [[ $alvo == prod ]]; then PKG=$PROD; TARGET_VALUE=release; else PKG=$TEST; TARGET_VALUE=''; fi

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

stop_pkg() {   # force-stop exactly one package and confirm no process of it is left
    local rc=0 msg
    msg=$(root "am force-stop $1" 2>&1) || rc=$?
    if ((rc)) || [[ $msg == *Failure* || $msg == *Error* ]]; then
        echo "force-stop $1 falhou (rc=$rc) $msg" >&2; return 1
    fi
    sleep .3
    if root "pidof $1" >/dev/null 2>&1; then echo "$1 continua ativo após force-stop" >&2; return 1; fi
    return 0
}

old_prop=$(root "getprop $PROP") || fail "getprop $PROP"
old_region=$(root "getprop $REGION") || fail "getprop $REGION"
old_target=$(root "getprop $TARGET") || fail "getprop $TARGET"
[[ $old_prop$old_region$old_target =~ ^[a-zA-Z0-9._-]*$ ]] || fail 'valores de propriedade inesperados'
root "pm path $PKG" | grep -q '^package:' || fail "alvo $PKG não instalado"

case $action in
    on)
        verified "$TARGET" "$TARGET_VALUE" || fail 'alvo não confirmado'
        verified "$PROP" glass || fail 'ativação não confirmada'
        stop_pkg "$PKG" || fail "vidro configurado, mas $PKG não encerrou; feche-o manualmente"
        echo "Vidro ativo nos diálogos de operação de $PKG. Sem coleta."
        exit 0 ;;
    off)
        verified "$PROP" '' || fail 'remoção do override não confirmada'
        stop_pkg "$PKG" || echo "Aviso: $PKG não encerrou; vale no próximo início do processo." >&2
        echo 'Override removido. Vale o switch "Diálogos do InstallerX" do app do OULG.'
        exit 0 ;;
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
    if verified "$REGION" "$old_region"; then status "$REGION restaurado ('$old_region')"; else ok=0; fi
    if verified "$PROP" "$old_prop"; then status "$PROP restaurado ('$old_prop')"; else ok=0; fi
    if verified "$TARGET" "$old_target"; then status "$TARGET restaurado ('$old_target')"; else ok=0; fi
    if stop_pkg "$PKG"; then status "$PKG encerrado (aplica a configuração restaurada)"
    else status "$PKG não encerrou; feche-o manualmente"; ok=0; fi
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

# Every dumpsys pipeline reads to the end: an early exit (grep -m1, awk exit) closes the pipe and
# dumpsys reports "Failed to write while dumping service …: Broken pipe".
pkg_field() { root "dumpsys package $1" | awk -F= -v k="$2" '!f && $0 ~ "^ *"k"=" {print $2; f=1}' | awk '{print $1}'; }

# ---------------------------------------------------------------- environment (metadata only)
{
    echo "run=$STAMP alvo=$alvo ($PKG)"
    echo "props originais: $PROP='$old_prop' $REGION='$old_region' $TARGET='$old_target'"
    for p in "$PROD" "$TEST" "$INXLOCKER" "$OULG"; do
        if root "pm path $p" | grep -q '^package:'; then
            echo "package $p versionName=$(pkg_field "$p" versionName) versionCode=$(pkg_field "$p" versionCode) lastUpdateTime=$(root "dumpsys package $p" | awk -F= '!f && /lastUpdateTime=/{print $2; f=1}')"
        else
            echo "package $p ausente"
        fi
    done
    # Installed build identity: base.apk SHA-256 and, when unzip exists, the dex CRC32/size the
    # OULG tables key on. The official 26.09 online APK is fe7ac473…ae85b (workflow run 49312381841).
    apk=$(root "pm path $PKG" | sed -n 's/^package://p' | grep '/base.apk$' | head -1)
    echo "alvo base.apk sha256=$(root "sha256sum '$apk'" | awk '{print $1}')"
    if command -v unzip >/dev/null; then
        root "cat '$apk'" > "$out/.alvo.apk" && unzip -v "$out/.alvo.apk" 'classes*.dex' \
            | awk '$NF ~ /^classes[0-9]*\.dex$/ {print "dex " $NF " crc=" $7 " size=" $1}'
        rm -f "$out/.alvo.apk"
    else
        echo "dex: unzip ausente no Termux (pkg install unzip); o OULG registra o resultado em IX_NAMES/IX_PROBE"
    fi
    # Installed OULG identity, to compare with oulgNonce in IX_NAMES (code actually loaded by LSPosed).
    oapk=$(root "pm path $OULG" | sed -n 's/^package://p' | grep '/base.apk$' | head -1)
    if [[ -n $oapk ]]; then
        echo "OULG base.apk sha256=$(root "sha256sum '$oapk'" | awk '{print $1}')"
        if command -v unzip >/dev/null; then
            root "cat '$oapk'" > "$out/.oulg.apk" && unzip -p "$out/.oulg.apk" oulg/build-info.txt \
                | grep -E '^(commit|versionName|versionCode|nonce)=' | sed 's/^/OULG instalado /'
            rm -f "$out/.oulg.apk"
        fi
    fi
    # System resolution per format, without any app's remembered choice (who can receive it).
    for spec in 'apk application/vnd.android.package-archive' 'apkm application/vnd.apkm' \
                'xapk application/xapk-package-archive' 'apks application/octet-stream'; do
        set -- $spec
        echo "resolve .$1 type=$2:"
        root "cmd package query-activities --brief -a android.intent.action.VIEW -t $2 -d content://probe.invalid/p.$1" \
            | sed 's/^/  /' || echo "  query-activities falhou" >&2
    done
} > "$out/environment.txt"

ask "Alvo: $PKG. Feche operações pendentes do InstallerX. Tenha à mão os arquivos das etapas (APK, APKM; opcionalmente XAPK/APKS). Use o gerenciador de arquivos de sempre, sem trocar o app padrão." || exit 0

stop_pkg "$PKG" || fail "não foi possível encerrar $PKG"
verified "$TARGET" "$TARGET_VALUE" || fail "$TARGET"
verified "$REGION" optic || fail "$REGION"
case $modo in
    validate) verified "$PROP" validate || fail "$PROP"; status "vidro em modo validate no próximo início de $PKG" ;;
    glass) verified "$PROP" glass || fail "$PROP"; status "vidro sem instrumentação (glass) no próximo início de $PKG" ;;
    app) verified "$PROP" '' || fail "$PROP"; status "sem override: o switch do app decide no próximo início de $PKG" ;;
esac

# Screenshot once per new focused InstallerX window, after the enter animation settles.
watch_focus() {
    local stage=$1 seen="" n=0 line id pkg used
    while [[ -f "$out/.running" ]]; do
        line=$(root 'dumpsys window' | awk '!f && /mCurrentFocus=/ {print; f=1}')
        [[ -n $line ]] || { echo 'dumpsys window sem mCurrentFocus' >&2; sleep 1; continue; }
        id=$(sed -n 's/.*Window{\([0-9a-f]*\) .*/\1/p' <<< "$line")
        pkg=$(sed -n 's/.*Window{[0-9a-f]* u[0-9]* \([^/ }]*\).*/\1/p' <<< "$line")
        if [[ -n $id && ( $pkg == "$TEST" || $pkg == "$PROD" ) && " $seen " != *" $id "* ]]; then
            seen="$seen $id"
            sleep .8
            used=$(du -cb "$out"/*.png 2>/dev/null | awk 'END{print $1+0}')
            if (( n < SHOTS && used < BUDGET )); then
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

last() { grep -o "event=$1.*" "$2" | tail -1; }

# One explicit verdict per stage, in the order the chain can break.
conclude() {
    local stage=$1 log="$out/$1.log" who route verdict inx names
    who=$(grep -oE "($TEST|$PROD)/[A-Za-z0-9_.\$]+" "$log" | sort -u | tr '\n' ' ')
    if grep -q "wm_create_activity.*$TEST/" "$log"; then route=".test"
    elif grep -q "wm_create_activity.*$PROD/" "$log"; then route="PRODUÇÃO"
    elif grep -qE "wm_set_resumed_activity.*($TEST|$PROD)/" "$log"; then route="InstallerX já aberto (sem nova activity)"
    else route="nenhum InstallerX"; fi
    # Injection happens once per process. A process started in an earlier stage keeps its hooks and
    # logs no new IX_PROBE/IX_NAMES: its window lines (same PID) prove it is injected.
    awk '/ OULG +: .*event=IX_PROBE ready=1/ {print $3}' "$log" | sort -u >> "$out/.ready"
    awk '/ OULG +: .*event=IX_NAMES/ {line=$0; pid=$3; sub(/.*event=/, "", line); print pid "\t" line}' "$log" >> "$out/.names"
    pids=$(awk '/ OULG +: .*event=IX_(POSITION|MATERIAL|SEPARATORS|ACTION|FINAL|HOST|ABI|PROBE|GATE)/ {print $3}' "$log" | sort -u | tr '\n' ' ')
    injected="" earlier=""
    for pid in $pids; do
        if grep -qx "$pid" "$out/.ready" 2>/dev/null; then injected="$injected $pid"; fi
    done
    names=$(last IX_NAMES "$log")
    if [[ -z $names && -n $injected ]]; then
        for pid in $injected; do
            earlier=$(awk -F'\t' -v p="$pid" '$1 == p {print $2}' "$out/.names" 2>/dev/null | tail -1)
            [[ -n $earlier ]] && { names="$earlier (pid $pid, injetado numa etapa anterior)"; break; }
        done
    fi
    gate=$(last IX_GATE "$log")
    # IX_GATE is logged once per process. With the switch off nothing else is logged, so a process
    # kept from an earlier stage would look like an injection failure: reuse its decision.
    if [[ -n $gate ]]; then echo "$gate" >> "$out/.gate"
    elif [[ $route != "nenhum InstallerX" && -s "$out/.gate" ]] && ! grep -qE "am_proc_start: \[[0-9]+,[0-9]+,[0-9]+,$PKG," "$log"; then
        gate="$(tail -1 "$out/.gate") (processo de etapa anterior)"
    fi
    if grep -q 'IX_PROBE ready=0 reason=not-target' "$log"; then verdict="not-target: o processo aberto não é o alvo ($alvo)"
    elif grep -q 'IX_PROBE ready=0 reason=unmapped-build' "$log"; then verdict="unmapped-build: $(last 'IX_PROBE ready=0' "$log")"
    elif grep -q 'IX_PROBE_FAILED' "$log"; then verdict="falha de inicialização: $(last IX_PROBE_FAILED "$log")"
    elif [[ $gate == *source=settings* && $gate != *master=1\ installerx=1* ]]; then
        verdict="desligado no app: $gate"
    elif [[ $gate == *mode=off* ]]; then verdict="forçado nativo por $PROP=off"
    elif [[ -z $injected ]] && ! grep -q 'event=IX_PROBE ready=1' "$log"; then
        if [[ $route == "nenhum InstallerX" ]]; then verdict='sem InstallerX nesta etapa'
        elif [[ ($route == .test && $PKG == "$PROD") || ($route == PRODUÇÃO && $PKG == "$TEST") ]]; then
            verdict="fora do alvo: o InstallerX aberto ($route) não é o alvo do vidro ($PKG); nenhuma injeção esperada (ajuste --alvo ou o instalador selecionado no InxLocker)"
        elif [[ -n $pids ]]; then verdict="injeção anterior à coleta (pid $pids): linhas OULG presentes, IX_PROBE fora da janela"
        else verdict='falha de injeção: nenhuma linha OULG do InstallerX (fora do escopo LSPosed, ou processo iniciado antes da coleta sem log)'; fi
    elif grep -qE 'IX_(HOST|POSITION|OUTLINE|ACTION)_ABI .*(error|anchor=none)|IX_ACTION_TONE available=0' "$log"; then
        verdict="falha de resolução de símbolo (ver linhas ABI abaixo)"
    elif grep -q 'IX_FINAL .*failed=true' "$log"; then verdict="falha de aplicação visual: $(grep -o 'event=IX_FINAL.*failed=true.*' "$log" | tail -1)"
    elif grep -q 'event=IX_FINAL' "$log"; then
        # failed=false sozinho não prova material: owners=0 ou fills=0 é janela sem superfície reconhecida.
        read -r applied empty < <(grep -o 'event=IX_FINAL .*' "$log" | awk '
            { o=f=0; for (i=1;i<=NF;i++) { if ($i ~ /^owners=/) o=substr($i,8)+0; if ($i ~ /^fills=/) f=substr($i,7)+0 }
              if (o>0 && f>0) a++; else e++ }
            END { print a+0, e+0 }')
        if (( applied > 0 )); then
            verdict="aplicado em $applied janela(s)"
            (( empty > 0 )) && verdict+="; $empty janela(s) sem material (fora do escopo: Miuix ou auxiliar)"
        else
            verdict="sem material: $empty janela(s) sem superfície reconhecida (fora do escopo: Miuix ou auxiliar), nenhuma falha"
        fi
    else verdict='resolvido e pronto, nenhum diálogo concluído'; fi
    inx=$(grep -o 'route decision=.*\|routed from=.*' "$log" | sort -u)
    {
        echo "== $stage"
        echo "alvo efetivo: $route   (alvo do vidro: $PKG)"
        echo "componentes: ${who:-nenhum}"
        grep -o 'START u0 {[^}]*}[^(]*' "$log" | grep -E "$TEST|$PROD" | sed 's/^/start: /' | sort -u
        if grep -qE "START u0 \{act=android.content.pm.action.CONFIRM_(INSTALL|PERMISSIONS)[^}]*($TEST|$PROD)/com.rosan.installer.ui.activity.SessionConfirmActivity" "$log"; then
            echo 'sessão: SessionConfirmActivity no task do chamador (resultado preservado); o repasse interno a'
            echo '        InstallerActivity (singleInstance) parte do próprio InstallerX e não afeta o chamador.'
        elif grep -E "START u0 \{act=android.content.pm.action.CONFIRM_(INSTALL|PERMISSIONS)[^}]*($TEST|$PROD)/" "$log" | grep 'LAUNCH_SINGLE_INSTANCE' |
            grep -qvE "from uid [0-9]+ \(($TEST|$PROD)\)"; then
            echo 'sessão: confirmação de sessão entregue a uma activity singleInstance do InstallerX; o chamador'
            echo '        (Files by Google) pode receber RESULT_CANCELED imediato e abandonar a sessão (ver InstallerX PR #1).'
        fi
        if [[ -n $inx ]]; then sed 's/^/InxLocker: /' <<< "$inx"
        else echo 'InxLocker: sem linha de rota (sem interceptação, versão antiga ou log de depuração desligado)'; fi
        echo "OULG modo: ${names:-sem IX_NAMES}"
        [[ -n $gate ]] && echo "OULG decisão: $gate"
        [[ -n $pids ]] && echo "OULG PIDs com linhas nesta etapa: $pids"
        grep -oE 'event=IX_(HOST_ABI|OUTLINE_ABI|POSITION_ABI|ACTION_TONE|DRAW_NODE_HOOK) .*' "$log" | sort -u | sed 's/^event=/  /'
        grep -oE 'event=IX_POSITION .*' "$log" | sort -u | sed 's/^event=/janela: /'
        grep -oE 'event=IX_(ACTION|SEPARATORS|MATERIAL) .*' "$log" | sort | uniq -c | sort -rn | head -6 | sed 's/^/  /'
        echo "OULG: $verdict"
        [[ -f "$out/focus.txt" ]] && grep "^shot=$stage-" "$out/focus.txt" | sed 's/^/captura: /'
        echo
    } >> "$out/summary.txt"
}

if [[ $etapas == 1 ]]; then SHOTS=3; stages=(
    'APK:abrir um .apk (instalação nova ou atualização)'
    'APKM:abrir um .apkm'
    'VERSAO:atualização, reinstalação ou downgrade (o que tiver disponível)'
    'DESINSTALAR:desinstalar um app pelo InstallerX'
    'FILES:instalar um APK pelo Files by Google (confirmação de sessão)'
    'MIUIX:um diálogo de operação com o tema Miuix; depois abra a tela principal do InstallerX e confira que ela continua nativa'
    'XAPK_APKS:opcional: abrir um .xapk ou .apks'
)
else
    # Padrão: uma etapa só. Faça tudo o que quiser testar (instalar, atualizar, desinstalar, Files,
    # APKM/XAPK) sem voltar ao Termux entre as operações; o log separa cada diálogo.
    SHOTS=12
    stages=('COLETA:faça todas as operações que quiser testar, uma depois da outra')
fi
total=${#stages[@]} n=0
for spec in "${stages[@]}"; do
    stage=${spec%%:*}; what=${spec#*:}; ((n+=1))
    ask "Etapa $n/$total ($stage): $what. Pronto?" || { printf '== %s: pulada\n\n' "$stage" >> "$out/summary.txt"; continue; }
    mark "$stage-begin"
    touch "$out/.running" || fail 'arquivo de controle'
    watch_focus "$stage" &
    worker=$!
    while ! ask "Execute a etapa. Mantenha cada diálogo visível ~2 s (captura automática), conclua ou cancele e volte ao Termux. Enter encerra a etapa."; do
        echo 'A etapa já começou: encerre-a com Enter (q encerra tudo).'
    done
    stop_watch
    mark "$stage-end"
    extract "$stage" && conclude "$stage"
    awk -v s="== $stage" '$0==s{p=1} p' "$out/summary.txt"
done
