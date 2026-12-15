#!/usr/bin/env bash
set -Eeuo pipefail
SCRIPT_ID=TemporalFractions_run_v20261215T033143Z
PROJECT="$(cd "${1:?source directory}" && pwd)"
MODE="${2:-focused}"
DOC=/storage/emulated/0/Documents
mkdir -p "$DOC/apk" "$DOC/log"
WORK="$(mktemp -d "$HOME/.tf-launch.XXXXXXXX")"
trap 'rc=$?; rm -rf -- "$WORK"; exit "$rc"' EXIT
LOG="$DOC/log/TemporalFractions_terminal_v$(date -u +%Y%m%dT%H%M%SZ)_pid$$.log"
export TF_APK_RESULT_FILE="$WORK/result"
printf "Full terminal log: %s\n" "$LOG"
if (
    set -Eeuo pipefail
    echo "$SCRIPT_ID"
    if command -v curl >/dev/null && curl --head --fail --silent --show-error --connect-timeout 5 --max-time 10 https://github.com >/dev/null 2>&1; then
        if ! bash "$PROJECT/setup_v20261214T190022Z.sh"; then echo "Setup failed; attempting offline preflight with existing tools"; fi
    else echo "Network unavailable or curl missing; attempting offline preflight"; fi
    bash "$PROJECT/build_v20261215T033143Z.sh" "$PROJECT" "$MODE"
) 2>&1 | tee "$LOG"; then
    [[ -s "$TF_APK_RESULT_FILE" ]] || { echo "Build result missing" >&2; exit 1; }
    APK="$(cat "$TF_APK_RESULT_FILE")"
    [[ -s "$APK" ]] || { echo "Verified APK missing" >&2; exit 1; }
    if command -v termux-open >/dev/null; then
        termux-open --content-type application/vnd.android.package-archive "$APK" || echo "Installer launch failed; verified APK retained."
    else echo "termux-open unavailable; install the verified APK manually."; fi
else rc=$?; printf "Build failed: %s. Log: %s\n" "$rc" "$LOG" >&2; exit "$rc"; fi
