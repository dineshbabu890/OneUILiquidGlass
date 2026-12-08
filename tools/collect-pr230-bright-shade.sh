#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail
download=/storage/emulated/0/Download
name="OULG_PR230_FOLLOWUP_$(date +%Y%m%d_%H%M%S)"
work=$(mktemp -d)
trace=$(su -c 'getprop debug.oulg.trace')
cleanup() {
    su -c "setprop debug.oulg.trace '$trace'" || true
    rm -rf "$work"
}
trap cleanup EXIT
[[ -w "$download" ]] || { printf '%s\n' "Sem acesso a $download."; exit 1; }
target="$download/${0##*/}"
if [[ ! "$0" -ef "$target" ]]; then cp -- "$0" "$target"; fi
for prop in debug.oulg.trace debug.oulg.detailprobe debug.oulg.qslayers; do
    value=$(su -c "getprop $prop")
    if [[ -n "$value" && "$value" != 0 ]]; then
        printf '%s\n' "Desative $prop antes de medir."
        exit 1
    fi
done
su -c 'dumpsys package io.github.igorcv88.oneuiliquidglass' | grep -E 'versionName=|versionCode=' > "$work/identity.txt"

begin() {
    printf '\n%s\n' "$2" 'Enter para iniciar ou p + Enter para pular.'
    local reply
    read -r reply
    if [[ "$reply" == p ]]; then return 1; fi
    stage="$1"
    stamp=$(su -c 'date "+%m-%d %H:%M:%S.000"')
}
end() {
    printf '%s\n' 'Volte ao Termux e pressione Enter para encerrar.'
    read -r
    su -c "logcat -d -T '$stamp' -s OULG:I ActivityTaskManager:I" > "$work/$stage.log"
}

if begin 01_shade 'Abra a Shade sobre branco, cinza e escuro. Compare borda interna, contorno e tinta do texto. Observe também uma mudança real de fundo.'; then
    su -c 'setprop debug.oulg.trace 1'
    end
    su -c "setprop debug.oulg.trace '$trace'"
fi
if begin 02_qs_perf 'Repita a mesma sequência de QS da referência, sem gravação. Feche QS antes de voltar.'; then
    su -c 'dumpsys gfxinfo com.android.systemui' > "$work/02_before.txt"
    end
    su -c 'dumpsys gfxinfo com.android.systemui' > "$work/02_after.txt"
fi
if begin 03_admission 'Abra Wi-Fi e Bluetooth até o final da expansão. Abra Brilho direto, feche, abra Som, feche, abra Brilho imediatamente e reabra Brilho.'; then
    su -c 'setprop debug.oulg.trace 1'
    end
    su -c "setprop debug.oulg.trace '$trace'"
fi
if begin 04_connectivity 'Depois de reiniciar Configurações com o módulo no escopo, abra os seletores Bluetooth e Wi-Fi pelo tile. Observe cada um após o layout.'; then
    end
fi

tar -czf "$download/$name.tar.gz" -C "$work" .
printf 'Arquivo: %s\n' "$download/$name.tar.gz"
