#!/usr/bin/env bash
set +x
set -Eeuo pipefail
umask 077
export LC_ALL=C
SCRIPT_ID=TemporalFractions_build_v20261215T033143Z
PROJECT="$(cd "${1:?source directory required}" && pwd)"
MODE="${2:-focused}"
case "$MODE" in focused|full|skip|release) ;; *) echo "Invalid test mode" >&2; exit 2;; esac
STATE="${TF_TOOLCHAIN_CACHE:-$HOME/.temporal_fractions_build}"
DOC=/storage/emulated/0/Documents
OUT="${TF_APK_DIR:-$DOC/apk}"
LOGDIR="${TF_LOG_DIR:-$DOC/log}"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
ID=cc0.temporalfractions.a0he7vjet48
CERT_SHA=a37c5a1856e278dcbc5398bbee989e57e1e97c5467afc526ab5928f48adcfb60
MIN_VERSION=26110520
VERSION_CODE="$(( $(date -u +%s) / 60 ))"
VENDOR="$STATE/vendor/WavPack-5.8.1"
EXPECTED_VENDOR=4827b9889665b937b6ed71b9c6c0123152cd7a02
fail(){ printf "BUILD FAILED: %s\n" "$*" >&2; exit 1; }
mkdir -p "$OUT" "$LOGDIR"
[[ -w "$OUT" && -w "$LOGDIR" ]] || fail "Output directories not writable"
WORK="$(mktemp -d "$HOME/.tf-build.XXXXXXXX")"
TEMP_APK=""
cleanup(){ rc=$?; trap - EXIT; [[ -z "$TEMP_APK" ]] || rm -f -- "$TEMP_APK"; rm -rf -- "$WORK"; exit "$rc"; }
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
strict_stage(){
    local stage="$1" report rc
    shift
    report="$WORK/$stage.log"
    if ! "$@" 2>&1 | tee "$report"; then fail "$stage failed; see terminal log"; fi
    if grep -Eiq '(^|[[:space:]:])(warning(\[[^]]+\])?:|w:|error(\[[^]]+\])?:|fatal error:)|(^|[[:space:]])[0-9]+ warnings? (generated|emitted)|Failed to load native library|UnsatisfiedLinkError|NoClassDefFoundError|Exception in thread|malformed kotlin\.metadata|maximum supported version|^Note:.*(deprecated|unchecked|unsafe)' "$report"; then
        fail "$stage emitted unresolved compiler/toolchain diagnostics; APK delivery withheld"
    else
        rc=$?
        [[ "$rc" == 1 ]] || fail "Could not inspect $stage diagnostics"
    fi
}
printf "%s\nTest mode: %s\nVersion code: %s\n" "$SCRIPT_ID" "$MODE" "$VERSION_CODE"
[[ "$VERSION_CODE" =~ ^[0-9]+$ && "$VERSION_CODE" -gt "$MIN_VERSION" && "$VERSION_CODE" -le 2100000000 ]] || fail "Invalid update version code"
for exe in aapt2 kotlinc java javac jar apksigner keytool zip unzip zipalign clang rustc git openssl sha256sum find sort sed awk grep cmp tee; do
    command -v "$exe" >/dev/null || fail "Missing $exe; run the separate toolchain setup"
done
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
JAR="${ANDROID_JAR:-}"
if [[ -z "$JAR" ]]; then
    for sdk in "$SDK" "${PREFIX:-/nonexistent}/share/android-sdk" "$HOME/android-sdk"; do
        [[ -d "$sdk/platforms" ]] || continue
        JAR="$(find "$sdk/platforms" -mindepth 2 -maxdepth 2 -name android.jar -type f | sort -V | tail -n1)"
        [[ -z "$JAR" ]] || break
    done
fi
[[ -s "$JAR" ]] || fail "Android platform android.jar unavailable; prepare API 35 or newer"
ALIGN_HELP="$(zipalign -h 2>&1 || true)"
[[ "$ALIGN_HELP" == *"-P"* ]] || fail "zipalign lacks required page-alignment support; install contemporary Android build tools"
unzip -tqq "$JAR" || fail "Android SDK jar integrity check failed"
R8_DIR="$STATE/r8"
[[ -s "$R8_DIR/current" ]] || fail "Verified standalone R8 cache missing; run toolchain setup"
read -r R8_VERSION R8_SHA EXTRA < "$R8_DIR/current" || fail "Invalid R8 cache selection"
[[ "$R8_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && "$R8_SHA" =~ ^[a-f0-9]{64}$ && -z "$EXTRA" ]] || fail "Invalid R8 cache selection"
D8_JAR="$R8_DIR/r8-$R8_VERSION-$R8_SHA.jar"
[[ -s "$D8_JAR" ]] || fail "Selected R8 JAR missing: $D8_JAR"
printf '%s  %s\n' "$R8_SHA" "$D8_JAR" | sha256sum --check --status || fail "Cached R8 SHA-256 mismatch; rerun toolchain setup"
unzip -tqq "$D8_JAR" || fail "Standalone R8 JAR integrity check failed"
D8=(java -cp "$D8_JAR" com.android.tools.r8.D8)
strict_stage d8-version "${D8[@]}" --version
[[ "$(awk 'NR==1 {print $1, $2}' "$WORK/d8-version.log")" == "D8 $R8_VERSION" ]] || fail "R8 version does not match the selected stable release"
JDK="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
[[ -f "$JDK/include/jni.h" && -f "$JDK/include/linux/jni_md.h" ]] || fail "JDK JNI headers unavailable"
[[ "$(git -C "$VENDOR" rev-parse HEAD 2>/dev/null)" == "$EXPECTED_VENDOR" ]] || fail "Required WavPack source not prepared"
[[ -z "$(git -C "$VENDOR" status --porcelain --untracked-files=all)" ]] || fail "WavPack source differs from the verified upstream revision"
WLICENSE="$VENDOR/license.txt"
[[ -f "$WLICENSE" ]] || WLICENSE="$VENDOR/LICENSE"
[[ -f "$WLICENSE" && -f "$VENDOR/include/wavpack.h" ]] || fail "Incomplete WavPack source"
NATIVE_SRCS=(common_utils decorr_utils entropy_utils extra1 extra2 open_utils open_filename open_legacy open_raw pack pack_dns pack_floats pack_utils read_words tags tag_utils unpack unpack_floats unpack_seek unpack_utils write_words)
NATIVE_FILES=()
for item in "${NATIVE_SRCS[@]}"; do
    [[ -f "$VENDOR/src/$item.c" ]] || fail "Missing upstream source: $item.c"
    NATIVE_FILES+=("$VENDOR/src/$item.c")
done
for f in AndroidManifest.xml native/WavPackBridge_v20261104T222055Z.c native/countdown_reconciliation.rs native/countdown_jni.rs native/audio_policy.rs native/timer_effects.rs src/TimerEffectsNative.kt src/TimerNotifications.kt src/TemporalFractionsApplication_v20261215T033143Z.kt src/WavPackNative.java docs/LICENSE_CC0.txt docs/THIRD_PARTY_LICENSES.txt; do
    [[ -s "$PROJECT/$f" ]] || fail "Missing source: $f"
done
[[ -d "$PROJECT/res" && -d "$PROJECT/src" ]] || fail "Incomplete source tree"
if [[ "$MODE" == focused || "$MODE" == full ]]; then
    for f in tests/countdown_reconciliation_tests.rs tests/countdown_jni_tests.rs tests/audio_policy_tests.rs tests/timer_effects_tests.rs; do
        [[ -s "$PROJECT/$f" ]] || fail "Missing preflight test source: $f"
    done
fi
if [[ "$MODE" != release ]]; then
    [[ -s "$PROJECT/tests/android/CountdownSelfTests_v20261215T033143Z.kt" && -s "$PROJECT/tests/android/AudioSelfTests_v20261214T230130Z.kt" && -s "$PROJECT/tests/android/ServiceSelfTests_v20261215T033143Z.kt" && -s "$PROJECT/tests/android/AudioFixtures_v20261214T210000Z.kt" && -s "$PROJECT/tests/FractionMathTest_v20261104T222055Z.kt" ]] || fail "Development self-test inputs missing"
fi
[[ "$(sed -n 's/.*<manifest .*package="\([^"]*\)".*/\1/p' "$PROJECT/AndroidManifest.xml")" == "$ID" ]] || fail "Unexpected manifest application ID"
RUST_TARGET=aarch64-linux-android
RUST_LIBDIR="$(rustc --print target-libdir --target "$RUST_TARGET")"
compgen -G "$RUST_LIBDIR/libstd-*.rlib" >/dev/null || fail "Rust Android ARM64 standard library unavailable"
CLANG="${TF_ANDROID_CLANG:-$(command -v clang)}"
[[ -x "$CLANG" ]] || fail "Android clang unavailable"
printf '\nPreflighting signing identity\n'
if [[ -n "${TF_KEYSTORE:-}" || -n "${TF_KEYSTORE_PASSWORD_FILE:-}" ]]; then
    [[ -s "${TF_KEYSTORE:-}" && -s "${TF_KEYSTORE_PASSWORD_FILE:-}" ]] || fail "CI keystore/password file missing"
    keytool -list -storetype PKCS12 -keystore "$TF_KEYSTORE" -storepass:file "$TF_KEYSTORE_PASSWORD_FILE" -alias temporalfractions > "$WORK/keytool.txt" || fail "Keystore password or alias invalid"
    grep -q "PrivateKeyEntry" "$WORK/keytool.txt" || fail "Signing alias is not a private key entry"
    keytool -exportcert -rfc -storetype PKCS12 -keystore "$TF_KEYSTORE" -storepass:file "$TF_KEYSTORE_PASSWORD_FILE" -alias temporalfractions > "$WORK/cert.pem"
    openssl pkcs12 -in "$TF_KEYSTORE" -passin "file:$TF_KEYSTORE_PASSWORD_FILE" -nocerts -noenc | openssl pkey -pubout > "$WORK/key.pub"
    SIGN=(--ks "$TF_KEYSTORE" --ks-type PKCS12 --ks-key-alias temporalfractions --ks-pass "file:$TF_KEYSTORE_PASSWORD_FILE" --key-pass "file:$TF_KEYSTORE_PASSWORD_FILE")
else
    KEY="$DOC/pem/TemporalFractions_private_key.pem"
    CERT="$DOC/pem/TemporalFractions_certificate.pem"
    [[ -s "$KEY" && -s "$CERT" ]] || fail "Missing original PEM credentials; never generate a replacement"
    openssl pkey -in "$KEY" -passin pass: -pubout > "$WORK/key.pub" || fail "Invalid or encrypted PEM private key"
    openssl x509 -in "$CERT" -out "$WORK/cert.pem" || fail "Invalid X.509 certificate"
    openssl pkcs8 -topk8 -nocrypt -in "$KEY" -passin pass: -outform DER -out "$WORK/key.pk8"
    SIGN=(--key "$WORK/key.pk8" --cert "$WORK/cert.pem")
fi
openssl x509 -in "$WORK/cert.pem" -pubkey -noout > "$WORK/cert.pub"
cmp -s "$WORK/key.pub" "$WORK/cert.pub" || fail "Private key and certificate do not match"
ACTUAL="$(openssl x509 -in "$WORK/cert.pem" -noout -fingerprint -sha256 | cut -d= -f2 | tr -d : | tr A-F a-f)"
[[ "$ACTUAL" == "$CERT_SHA" ]] || fail "Unexpected signing certificate: $ACTUAL"
printf "Signing certificate verified: %s\n" "$ACTUAL"
if [[ -x /system/bin/pm ]]; then
    installed="$(/system/bin/pm path "$ID" | sed -n 's/^package:\(.*\/base\.apk\)$/\1/p' | head -n1 || true)"
    if [[ -n "$installed" ]]; then
        current="$(apksigner verify --print-certs "$installed")" || fail "Cannot verify installed APK"
        printf "%s\n" "$current" | grep -Fiq "certificate SHA-256 digest: $CERT_SHA" || fail "Installed signer does not match"
        installed_badging="$(aapt2 dump badging "$installed")"
        installed_code="$(printf "%s\n" "$installed_badging" | sed -n 's/^package: .*versionCode=\x27\([0-9]*\)\x27.*/\1/p')"
        [[ "$installed_code" =~ ^[0-9]+$ && "$VERSION_CODE" -ge "$installed_code" ]] || fail "Version downgrade or unreadable installed version"
    fi
fi
KOTLINC=(kotlinc -J-Dkotlin.colors.enabled=false)
strict_stage kotlin-version "${KOTLINC[@]}" -version
case "$MODE" in
    focused|full)
        [[ -f "$PROJECT/tests/countdown_reconciliation_tests.rs" && -f "$PROJECT/tests/FractionMathTest_v20261104T222055Z.kt" ]] || fail "Test sources missing"
        strict_stage countdown-test-compile rustc --edition=2021 --test "$PROJECT/tests/countdown_reconciliation_tests.rs" -o "$WORK/countdown_tests"
        "$WORK/countdown_tests"
        strict_stage jni-test-compile rustc --edition=2021 --test "$PROJECT/tests/countdown_jni_tests.rs" -o "$WORK/countdown_jni_tests"
        "$WORK/countdown_jni_tests"
        strict_stage audio-policy-test-compile rustc --edition=2021 --test "$PROJECT/tests/audio_policy_tests.rs" -o "$WORK/audio_policy_tests"
        "$WORK/audio_policy_tests"
        strict_stage timer-effects-test-compile rustc --edition=2021 --test "$PROJECT/tests/timer_effects_tests.rs" -o "$WORK/timer_effects_tests"
        "$WORK/timer_effects_tests"
        strict_stage math-test-compile "${KOTLINC[@]}" "$PROJECT/src/TimeMath_v20261104T222055Z.kt" "$PROJECT/tests/FractionMathTest_v20261104T222055Z.kt" -include-runtime -d "$WORK/math-test.jar"
        java -cp "$WORK/math-test.jar" "$ID.FractionMathTest"
        printf "Tests passed: %s (all currently available automated suites)\n" "$MODE" ;;
    skip) printf "Development tests intentionally skipped\n" ;;
    release) printf "Tests omitted by release-package design\n" ;;
esac
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/compiled" "$WORK/lib/arm64-v8a" "$WORK/assets"
printf "Building native libraries\n"
strict_stage wavpack-native "$CLANG" --target=aarch64-linux-android31 -std=c11 -D_GNU_SOURCE -D_FILE_OFFSET_BITS=64 -DHAVE___BUILTIN_CLZ=1 -O2 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections -shared -Wl,--gc-sections -Wl,--no-undefined -Wl,-z,max-page-size=16384 -I"$VENDOR/include" -I"$VENDOR/src" -I"$JDK/include" -I"$JDK/include/linux" "$PROJECT/native/WavPackBridge_v20261104T222055Z.c" "${NATIVE_FILES[@]}" -lm -o "$WORK/lib/arm64-v8a/libtemporalwavpack.so"
strict_stage countdown-native rustc --edition=2021 --crate-type=cdylib --target "$RUST_TARGET" -C opt-level=2 -C panic=abort -C "linker=$CLANG" -C link-arg=--target=aarch64-linux-android31 -C link-arg=-Wl,-z,max-page-size=16384 "$PROJECT/native/countdown_jni.rs" -o "$WORK/lib/arm64-v8a/libtemporalcountdown.so"
[[ -s "$WORK/lib/arm64-v8a/libtemporalwavpack.so" && -s "$WORK/lib/arm64-v8a/libtemporalcountdown.so" ]] || fail "Native libraries incomplete"
printf "Compiling Java and Kotlin\n"
strict_stage javac javac --release 11 -encoding UTF-8 -classpath "$JAR" -d "$WORK/classes" "$PROJECT/src/WavPackNative.java"
(cd "$WORK/classes" && jar cf "$WORK/java.jar" .)
REVISION="${TF_SOURCE_REVISION:-unavailable}"
[[ "$REVISION" =~ ^[a-f0-9]{40}$ ]] || REVISION=unavailable
printf 'package %s\nobject BuildInfo { const val SOURCE_REVISION = "%s" }\n' "$ID" "$REVISION" > "$WORK/BuildInfo.kt"
APP_MANIFEST="$PROJECT/AndroidManifest.xml"
EXTRA_SOURCES=()
if [[ "$MODE" == release ]]; then
    # Release has no self-test sources, receiver, or executable test logic.
    printf 'package %s\ninternal object DiagnosticsActions { val entries: List<Pair<String, (android.app.Activity) -> Unit>> = emptyList() }\n' "$ID" > "$WORK/DiagnosticsActions.kt"
    EXTRA_SOURCES+=("$WORK/DiagnosticsActions.kt")
else
    [[ -s "$PROJECT/tests/android/CountdownSelfTests_v20261215T033143Z.kt" ]] || fail "Development self-test sources missing"
    EXTRA_SOURCES+=("$PROJECT/tests/android/CountdownSelfTests_v20261215T033143Z.kt" "$PROJECT/tests/android/AudioSelfTests_v20261214T230130Z.kt" "$PROJECT/tests/android/AudioFixtures_v20261214T210000Z.kt" "$PROJECT/tests/android/ServiceSelfTests_v20261215T033143Z.kt" "$PROJECT/tests/FractionMathTest_v20261104T222055Z.kt")
    APP_MANIFEST="$WORK/AndroidManifest.xml"
    sed 's@</application>@<receiver android:name=".SelfTestAlarmReceiver" android:exported="false"/>\n<receiver android:name=".SelfTestPlaybackAlarmReceiver" android:exported="false"/>\n<service android:name=".SelfTestPlaybackService" android:exported="false" android:foregroundServiceType="mediaPlayback" android:stopWithTask="true"/>\n</application>@' "$PROJECT/AndroidManifest.xml" > "$APP_MANIFEST"
    [[ "$(grep -Fc 'android:name=".SelfTestAlarmReceiver" android:exported="false"' "$APP_MANIFEST")" == 1 ]] || fail "Development receiver manifest insertion failed"
    [[ "$(grep -Fc 'android:name=".SelfTestPlaybackAlarmReceiver" android:exported="false"' "$APP_MANIFEST")" == 1 && "$(grep -Fc 'android:name=".SelfTestPlaybackService" android:exported="false"' "$APP_MANIFEST")" == 1 ]] || fail "Development playback manifest insertion failed"
fi
strict_stage kotlin-app "${KOTLINC[@]}" -jvm-target 11 -no-reflect -classpath "$JAR:$WORK/classes" -include-runtime -d "$WORK/kotlin.jar" "$PROJECT/src/"*.kt "$WORK/BuildInfo.kt" "${EXTRA_SOURCES[@]}"
if [[ "$MODE" == release ]]; then
    jar tf "$WORK/kotlin.jar" > "$WORK/kotlin-entries.txt"
    if grep -Eq '/(CountdownSelfTests|SelfTestAlarmReceiver|FractionMathTest|LiveProbe|Fixture|TestResult|AudioSelfTests|AudioFixtures|AudioProbeSkipped|ServiceSelfTests|SelfTestPlayback|ServiceTestRegistry|ServiceProbeSkipped|ServiceRig)[^/]*[.]class$' "$WORK/kotlin-entries.txt"; then fail "Development test class present in release"; fi
fi
printf "Converting Java and Kotlin to DEX\n"
strict_stage dex "${D8[@]}" --min-api 31 --lib "$JAR" --output "$WORK/dex" "$WORK/kotlin.jar" "$WORK/java.jar"
[[ -s "$WORK/dex/classes.dex" ]] || fail "DEX missing"
printf "Packaging and aligning\n"
strict_stage resources aapt2 compile --dir "$PROJECT/res" -o "$WORK/compiled"
strict_stage apk-link aapt2 link -I "$JAR" --manifest "$APP_MANIFEST" --min-sdk-version 31 --target-sdk-version 35 --version-code "$VERSION_CODE" --version-name "$STAMP" -o "$WORK/base.apk" "$WORK/compiled/"*.flat
cp "$WORK/dex/"classes*.dex "$WORK/"
cp "$WLICENSE" "$WORK/assets/wavpack_license.txt"
cp "$PROJECT/docs/THIRD_PARTY_LICENSES.txt" "$WORK/assets/third_party_licenses.txt"
cp "$PROJECT/docs/LICENSE_CC0.txt" "$WORK/assets/app_license_cc0.txt"
(cd "$WORK" && zip -q -u base.apk classes*.dex lib/arm64-v8a/*.so assets/*)
strict_stage align zipalign -P 16 -f 4 "$WORK/base.apk" "$WORK/aligned.apk"
strict_stage apk-sign apksigner sign "${SIGN[@]}" --out "$WORK/signed.apk" "$WORK/aligned.apk"
printf "Verifying APK signature, alignment and identity\n"
strict_stage signature apksigner verify --verbose --print-certs "$WORK/signed.apk"
grep -Fiq "certificate SHA-256 digest: $CERT_SHA" "$WORK/signature.log" || fail "Final APK signer mismatch"
strict_stage align-verify zipalign -c -P 16 4 "$WORK/signed.apk"
badging="$(aapt2 dump badging "$WORK/signed.apk")"
printf "%s\n" "$badging" | grep -F "package: name='$ID' versionCode='$VERSION_CODE' versionName='$STAMP'" >/dev/null || fail "Final APK identity/version mismatch"
for lib in libtemporalwavpack.so libtemporalcountdown.so; do unzip -p "$WORK/signed.apk" "lib/arm64-v8a/$lib" > "$WORK/verified-$lib"; cmp -s "$WORK/verified-$lib" "$WORK/lib/arm64-v8a/$lib" || fail "Native library missing or changed: $lib"; done
APK="$OUT/TemporalFractions_v${STAMP}_pid$$.apk"
TEMP_APK="$(mktemp "$OUT/.TemporalFractions.XXXXXXXX")"
cp "$WORK/signed.apk" "$TEMP_APK"
cmp -s "$WORK/signed.apk" "$TEMP_APK" || fail "Persistent APK copy failed verification"
mv -- "$TEMP_APK" "$APK"
TEMP_APK=""
(cd "$OUT" && sha256sum "$(basename "$APK")" > "$(basename "$APK").sha256")
printf "BUILD SUCCESS: %s\n" "$APK"
if [[ -n "${TF_APK_RESULT_FILE:-}" ]]; then printf "%s\n" "$APK" > "$TF_APK_RESULT_FILE"; fi
