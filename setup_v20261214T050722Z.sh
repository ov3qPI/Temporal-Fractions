#!/usr/bin/env bash
set -Eeuo pipefail
SCRIPT_ID=TemporalFractions_setup_v20261214T050722Z
STATE="${TF_TOOLCHAIN_CACHE:-$HOME/.temporal_fractions_build}"
mkdir -p "$STATE/vendor"
WORK="$(mktemp -d "$HOME/.tf-setup.XXXXXXXX")"
trap 'rc=$?; rm -rf -- "$WORK"; exit "$rc"' EXIT
printf "%s\n" "$SCRIPT_ID"
if [[ -n "${PREFIX:-}" && -x /system/bin/pm ]]; then
    pkg update -y
    pkg install -y openjdk-21 kotlin rust clang aapt aapt2 d8 apksigner openssl git curl zip unzip coreutils
    if ! command -v zipalign >/dev/null; then
        if apt-cache show zipalign >/dev/null 2>&1; then pkg install -y zipalign; else echo "zipalign not supplied by configured Termux repositories" >&2; fi
    fi
    SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
    if ! find "$SDK/platforms" "${PREFIX}/share/android-sdk/platforms" -name android.jar -type f 2>/dev/null | grep -q android.jar; then
        if apt-cache show android-sdk >/dev/null 2>&1; then pkg install -y android-sdk;
        elif command -v sdkmanager >/dev/null; then sdkmanager "platforms;android-35";
        elif [[ -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]]; then "$SDK/cmdline-tools/latest/bin/sdkmanager" "platforms;android-35";
        else echo "No Android SDK platform installer available; restore API 35 android.jar" >&2; fi
    fi
fi
VENDOR="$STATE/vendor/WavPack-5.8.1"
EXPECTED=4827b9889665b937b6ed71b9c6c0123152cd7a02
if [[ ! -e "$VENDOR" ]]; then
    git clone --depth 1 --branch 5.8.1 https://github.com/dbry/WavPack.git "$WORK/wavpack"
    [[ "$(git -C "$WORK/wavpack" rev-parse HEAD)" == "$EXPECTED" ]] || { echo "Unexpected WavPack source revision" >&2; exit 1; }
    mv "$WORK/wavpack" "$VENDOR"
fi
[[ "$(git -C "$VENDOR" rev-parse HEAD)" == "$EXPECTED" ]] || { echo "Existing vendor cache has unexpected revision; inspect before replacing" >&2; exit 1; }
echo "Toolchain setup completed; offline build performs independent preflight."
