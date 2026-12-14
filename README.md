# Temporal Fractions

A native, offline Android countdown timer based on precise subdivisions of fixed astronomical reference intervals. Built in Kotlin with a Termux-first, no-Gradle toolchain.

## Features

- Day: 86,400 seconds; mean synodic month: 29.5305888531 days; December-solstice year: 365.24274049 days.
- Dyadic (`1/2ⁿ`) and triadic (`1/3ⁿ`) subdivisions with a scrollable fraction ruler.
- Countdown timers begin immediately when started; they do not synchronize to an astronomical event or cycle boundary.
- Exact Android alarm scheduling, reboot restoration, saved presets, and persistent run records.
- User-selected audio: Android-supported media, WAV, and WavPack (`.wv`) through a native JNI decoder.
- Connected Audio Only: long-press the red headphones icon on Home to toggle restricted playback to eligible wired, USB, or Bluetooth audio outputs, with fail-closed routing checks. A normal tap displays the gesture hint.
- Audio test and a dedicated Home-screen Diagnostics button with copyable timer and audio routing information.
- Pure black and pure red interface across the editor, ruler, controls, icons, and custom app dialogs. Selected indicators are outlined, never solid red.

## Tested status

The November 4, 2026 device tests confirmed app startup, timer expiration, playback through Bluetooth earbuds, blocking playback without eligible earbuds, and stopping playback when the earbuds disconnected mid-session. The last on-device playback-tested source version is `20261104T213805Z`. The latest locally packaged palette revision `20261104T222055Z` corrects filled indicators and replaces gray native dialogs with black/red custom dialogs. It is not yet independently runtime-tested or published to GitHub; the prior black/red palette revision is `20261104T220602Z`. WavPack, USB, analog routing, long-form playback, reboot restoration, and background behavior require further device testing.

## Development and release builds

The countdown deadline policy is implemented in Rust (see [reconciliation details](docs/COUNTDOWN_RECONCILIATION.md)); the Kotlin adapter integrates the Android framework. WavPack's existing C/JNI bridge is unchanged.

- `setup_v20261214T190022Z.sh`: online dependency preparation.
- `build_v20261214T210000Z.sh`: offline canonical ARM64 APK build, mandatory alignment and signing verification.
- `run_v20261214T210000Z.sh`: Termux launcher with full terminal logging and verified-only installer launch.
- `tests/`: Rust countdown decision tests and existing Kotlin fraction tests.

Development launcher accepts `focused` (default), `full` (currently the same complete automated suites), and `skip` (still compiles current sources). For a disposable direct-source build of the latest dev branch, use the reusable command in [TERMUX_COMMAND.txt](TERMUX_COMMAND.txt). It records the checked-out commit, runs the launcher, exports the verified APK and cleans up the checkout.

The build requires the existing verified signing pair in Documents/pem/ (TemporalFractions_private_key.pem and TemporalFractions_certificate.pem); the private key is unencrypted and should not be shared or committed. Existing GitHub Actions secrets APK_KEYSTORE_BASE64 and APK_KEYSTORE_PASSWORD provide the same identity for main-only release builds. No automatic replacement key is generated. The expected certificate is verified before compilation and after signing. The installed version code baseline is 26110520; new builds use UTC Unix minutes and check against the accessible installed APK version. Target SDK remains 35; min SDK 31.

The main workflow prepares the toolchain, archives the exact triggering revision's production inputs (excluding tests and setup), invokes the same offline build and retains verified APK, checksum and log artifacts. No automatic branch promotion or publication occurs.

The initial integrated dev build (d6d0605ae8526cb3946f1e051492643084e5d749) passed all nine countdown tests, all three JNI contract tests and the Kotlin fraction/timestamp tests on Termux. Native and JVM compilation completed, but the PATH-selected D8 invocation failed while looking for an unrelated R8 checksum file in Documents/txt. Revision ee22a8e697b8154015ec7321741588af25cd094e produced a signed, alignment- and identity-verified APK on Termux (20261214T053351Z), but D8 9.2.4 emitted Kotlin 2.5 metadata incompatibility warnings and Kotlin attempted to load an incompatible Jansi native library. It is not a clean build. The toolchain setup now selects the latest numerical stable R8 release published in Google Maven, validates the publisher SHA-256 checksum or SHA-1 when SHA-256 is unavailable, and caches the standalone JAR under its own SHA-256. An existing shared-storage JAR is reused only if it matches the publisher checksum. The offline build verifies the cached SHA-256 and exact D8 version, disables Kotlin's color-dependent native console probe and treats compiler/toolchain diagnostic warnings as build failures before APK delivery. It does not suppress warnings. Both Termux and GitHub Actions use the same prepared R8 cache contract. The subsequent build at revision 36c9ada66e2f0d6e04cb57eda22e56d539476eff succeeded on Termux (APK TemporalFractions_v20261214T192726Z_pid28199.apk, versionCode 29954607). Publisher-verified R8 9.6.1, Kotlin 2.5.0, all focused automated build-time tests, warning checks, signature, APK alignment and identity passed. On-device application behavior remained unverified.

## In-app development self-tests

Open Diagnostics → RUN SELF-TESTS in a development APK (including skip-mode builds). This runs the existing fraction and timestamp assertions, simulated clock/boot/permission histories and alarm callbacks through the actual Rust JNI/controller and a uniquely named real SQLite database. A short, silent probe uses the same Android AlarmManager/PendingIntent transport with a separate, non-exported receiver and URI namespace; it checks delivery and a single fired transition, with a 30-second timeout. Exact-alarm access or unknown boot identity may make the live probe NOT TESTED. Reports distinguish PASS, FAIL, and NOT TESTED and can be copied. Countdown tests never launch playback or write production timer records or system settings. Physical clock changes, actual reboot, and OS permission revocation/restoration remain explicitly NOT TESTED. No test classes or receiver are compiled into a release APK; a generated empty diagnostics-action registry preserves normal diagnostics.

This development checkpoint retains the Kotlin Android adapter because the existing Activity, SQLiteOpenHelper and BroadcastReceiver use JVM framework APIs; implementing those test integrations directly in Rust or Go would require additional JNI lifecycle and object bindings. Deadline decisions remain in the existing Rust implementation. All existing build-time tests are retained. The installed development APK at c240f8ec81982a600a0dedfaa8dd6945f18816ae (version 20261214T205135Z, versionCode 29954691) passed all 13 available countdown tests, with 0 failures and 3 correctly identified physical conditions NOT TESTED. A real exact alarm was accepted once, 9 ms after its deadline. Release exclusion still requires a full release build.

## Audio regression development checkpoint

The production audio service delegates route eligibility, authorization state, playback-generation checks, preview arbitration, focus-loss classification and WavPack drain arithmetic to a primitive-only Rust JNI module. It rechecks generation inside posted focus/routing callbacks, waits for MediaPlayer seek completion and rechecks the route before unmuting, and includes silent primer frames in AudioTrack drain completion. The Android media lifecycle remains Kotlin; Rust/Go alternatives would require additional JNI object, listener and lifecycle bindings for the existing Android service and media objects. The existing C decoder and Java declarations are unchanged.

The same development RUN SELF-TESTS control now adds known-value WavPack fixtures, malformed/unsupported/corrupted-input and buffer tests, Rust audio-policy checks and silent real WavPackStreamer/MediaPlayer probes. Fixtures were encoded using FFmpeg from synthetic PCM; no external media is used. Actual audio backend probes yield when production playback is active; they do not request focus, change device settings, modify user timers, or play nonzero samples. Unrestricted probes are omitted when Connected Audio Only is enabled. A restricted WavPack probe stays muted and authorizes its stream only after a real eligible route is observed. The live MediaPlayer probe uses a separate muted backend, not the production service. Actual competing timer sessions, system focus loss, actual restricted MediaPlayer seek/unmute and acoustic/hardware disconnect behavior remain NOT TESTED. The new tests and all fixture bytes are excluded from release inputs; native policy host tests run in focused/full. New Android build and on-device audio tests remain unverified.

## Licensing

Original Temporal Fractions source, Android resources, scripts, and documentation are dedicated under **CC0 1.0 Universal**; see [LICENSE](LICENSE) and [the CC0 legal code](https://creativecommons.org/publicdomain/zero/1.0/legalcode).

WavPack is BSD-3-Clause and copyright its respective authors. The Kotlin standard library is Apache-2.0; see [third-party notices](docs/THIRD_PARTY_LICENSES.txt). The WavPack upstream license is copied into the APK during the build.

## Safety and reliability

Audio routing checks aim to prevent speaker fallback but hardware and Android routing transitions cannot be guaranteed acoustically silent in every circumstance. Always test with your device and headphones before relying on alarms for important alerts. This project does not request Internet or location permission at runtime.
