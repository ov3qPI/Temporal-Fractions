#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
export LC_ALL=C
SCRIPT_ID=TemporalFractions_setup_v20261214T190022Z
STATE="${TF_TOOLCHAIN_CACHE:-$HOME/.temporal_fractions_build}"
mkdir -p "$STATE/vendor" "$STATE/r8"
WORK="$(mktemp -d "$STATE/.tf-setup.XXXXXXXX")"
trap 'rc=$?; rm -rf -- "$WORK"; exit "$rc"' EXIT
printf "%s\n" "$SCRIPT_ID"
if [[ -n "${PREFIX:-}" && -x /system/bin/pm ]]; then
    pkg update -y
    pkg install -y openjdk-21 kotlin rust clang aapt aapt2 apksigner openssl git curl zip unzip coreutils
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
R8_DIR="$STATE/r8"
MAVEN=https://dl.google.com/dl/android/maven2/com/android/tools/r8
curl -fsSL --connect-timeout 15 --max-time 60 "$MAVEN/maven-metadata.xml" -o "$WORK/r8-metadata.xml"
R8_VERSION="$(grep -oE '<version>[0-9]+\.[0-9]+\.[0-9]+</version>' "$WORK/r8-metadata.xml" | sed 's/<[^>]*>//g' | sort -V | tail -n1)"
[[ "$R8_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "No stable R8 release found in Google Maven" >&2; exit 1; }
URL="$MAVEN/$R8_VERSION/r8-$R8_VERSION.jar"
if curl -fsL --connect-timeout 15 --max-time 60 "$URL.sha256" -o "$WORK/publisher-digest"; then
    HASH_TOOL=sha256sum
    EXPECTED_LENGTH=64
else
    curl -fsSL --connect-timeout 15 --max-time 60 "$URL.sha1" -o "$WORK/publisher-digest"
    HASH_TOOL=sha1sum
    EXPECTED_LENGTH=40
fi
EXPECTED_HASH="$(awk 'NR==1 {print tolower($1)}' "$WORK/publisher-digest")"
[[ "$EXPECTED_HASH" =~ ^[a-f0-9]+$ && "${#EXPECTED_HASH}" -eq "$EXPECTED_LENGTH" ]] || { echo "Invalid publisher checksum for R8 $R8_VERSION" >&2; exit 1; }
verify_r8(){ [[ -s "$1" ]] && printf '%s  %s\n' "$EXPECTED_HASH" "$1" | "$HASH_TOOL" --check --status; }
CANDIDATE=""
shopt -s nullglob
for file in "$R8_DIR"/r8-"$R8_VERSION"-*.jar "/storage/emulated/0/Documents/jar/R8_v$R8_VERSION.jar"; do
    if verify_r8 "$file"; then CANDIDATE="$file"; break; fi
done
if [[ -n "$CANDIDATE" ]]; then
    cp "$CANDIDATE" "$WORK/r8.jar"
else
    curl -fsSL --connect-timeout 15 --max-time 300 "$URL" -o "$WORK/r8.jar"
fi
verify_r8 "$WORK/r8.jar" || { echo "R8 publisher checksum mismatch" >&2; exit 1; }
unzip -tqq "$WORK/r8.jar"
if ! java -cp "$WORK/r8.jar" com.android.tools.r8.D8 --version > "$WORK/d8-version" 2>&1; then
    cat "$WORK/d8-version" >&2
    exit 1
fi
cat "$WORK/d8-version"
[[ "$(awk 'NR==1 {print $1, $2}' "$WORK/d8-version")" == "D8 $R8_VERSION" ]] || { echo "Downloaded D8 reports an unexpected version" >&2; exit 1; }
R8_SHA="$(sha256sum "$WORK/r8.jar" | awk '{print $1}')"
[[ "$R8_SHA" =~ ^[a-f0-9]{64}$ ]] || exit 1
TARGET="$R8_DIR/r8-$R8_VERSION-$R8_SHA.jar"
if ! [[ -f "$TARGET" ]] || ! cmp -s "$TARGET" "$WORK/r8.jar"; then mv -f -- "$WORK/r8.jar" "$TARGET"; fi
printf '%s %s\n' "$R8_VERSION" "$R8_SHA" > "$WORK/r8-current"
mv -f -- "$WORK/r8-current" "$R8_DIR/current"
printf 'R8 %s: publisher %s verified; cached SHA-256 %s\n' "$R8_VERSION" "$HASH_TOOL" "$R8_SHA"
echo "Toolchain setup completed; offline build performs independent preflight."
