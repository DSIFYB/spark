#!/usr/bin/env bash
# Static distribution gate. This is not a device launch or a UI test.
set -euo pipefail
APK="$(realpath "${1:?Usage: check_apk.sh apk-file}")"
BUILD_TOOLS="${LUMEN_BUILD_TOOLS:-/tmp/lumen-toolchain/sdk/android-15}"
SHA="$(sha256sum "$APK")"
EXPECTED_PACKAGE="${LUMEN_EXPECTED_PACKAGE:-dev.lumen.chat.preview}"
EXPECTED_VERSION="${LUMEN_EXPECTED_VERSION:-1.4.3-beta}"
EXPECTED_VERSION_CODE="${LUMEN_EXPECTED_VERSION_CODE:-29}"
# SHA-256 from the verified 0.2.0 public signing certificate, not a private key.
EXPECTED_CERT="${LUMEN_EXPECTED_CERT:-e9c844427a3cb54db7c39eee4cf35f1dcef93e99eacf5022b0d364520d27d5c4}"
LAUNCH_CLASS="${LUMEN_LAUNCH_CLASS:-dev.lumen.chat.MainActivity}"
cd "$(dirname "$0")"
mkdir -p .tmp
cert_log="$("$BUILD_TOOLS/apksigner" verify --verbose --print-certs "$APK")"
printf '%s\n' "$cert_log"
grep -Fqx "Signer #1 certificate SHA-256 digest: $EXPECTED_CERT" <<<"$cert_log"
grep -Fqx "Number of signers: 1" <<<"$cert_log"
if [[ "$EXPECTED_VERSION_CODE" -ge 10 ]]; then
  "$BUILD_TOOLS/zipalign" -c -P 16 4 "$APK"
else
  "$BUILD_TOOLS/zipalign" -c 4 "$APK"
fi
unzip -tq "$APK"
"$BUILD_TOOLS/aapt" dump badging "$APK" | tee .tmp/badging.txt
grep -Fq "package: name='$EXPECTED_PACKAGE'" .tmp/badging.txt
grep -Fq "versionName='$EXPECTED_VERSION'" .tmp/badging.txt
grep -Fq "versionCode='$EXPECTED_VERSION_CODE'" .tmp/badging.txt
grep -Fq "launchable-activity: name='$LAUNCH_CLASS'" .tmp/badging.txt
grep -q "uses-permission: name='android.permission.INTERNET'" .tmp/badging.txt
grep -qx "sdkVersion:'26'" .tmp/badging.txt
"$BUILD_TOOLS/aapt" dump xmltree "$APK" AndroidManifest.xml > .tmp/manifest.txt
grep -Eq 'android:allowBackup.*0x0$' .tmp/manifest.txt
grep -Eq 'android:usesCleartextTraffic.*0x0$' .tmp/manifest.txt
if [[ "$EXPECTED_VERSION_CODE" -ge 3 ]]; then
  for component in WorkspaceActivity GeometryActivity; do
    awk -v component="dev.lumen.chat.$component" '
      /E: activity/ {inside=0}
      /android:name/ && index($0,component) {inside=1}
      inside && /android:exported.*0x0$/ {found=1}
      END{exit !found}
    ' .tmp/manifest.txt
  done
fi
if [[ "$EXPECTED_VERSION_CODE" -ge 5 ]]; then
  allowed="INTERNET|FOREGROUND_SERVICE|FOREGROUND_SERVICE_DATA_SYNC|POST_NOTIFICATIONS|WAKE_LOCK"
  for required in INTERNET FOREGROUND_SERVICE FOREGROUND_SERVICE_DATA_SYNC POST_NOTIFICATIONS WAKE_LOCK; do
    grep -Fxq "uses-permission: name='android.permission.$required'" .tmp/badging.txt
  done
  awk '/E: service/ {inside=0} /android:name/ && /dev.lumen.chat.GenerationService/ {inside=1} inside && /android:exported.*0x0$/ {exported=1} inside && /android:stopWithTask.*0x0$/ {stop=1} inside && /android:foregroundServiceType.*0x1$/ {type=1} END{exit !(exported && stop && type)}' .tmp/manifest.txt
else
  allowed="INTERNET"
fi
if [[ "$EXPECTED_VERSION_CODE" -ge 10 ]]; then
  allowed="$allowed|RECEIVE_BOOT_COMPLETED"
  grep -Fxq "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'" .tmp/badging.txt
  for component in ArenaActivity WorkActivity AgentWeatherActivity RouteActivity; do
    awk -v component="dev.lumen.chat.$component" '
      /E: activity/ {inside=0}
      /android:name/ && index($0,component) {inside=1}
      inside && /android:exported.*0x0$/ {found=1}
      END{exit !found}
    ' .tmp/manifest.txt
  done
  awk '/E: service/ {inside=0} /android:name/ && /dev.lumen.chat.WorkService/ {inside=1} inside && /android:exported.*0x0$/ {exported=1} inside && /android:stopWithTask.*0x0$/ {stop=1} inside && /android:foregroundServiceType.*0x1$/ {type=1} END{exit !(exported && stop && type)}' .tmp/manifest.txt
  awk '/E: service/ {inside=0} /android:name/ && /dev.lumen.chat.AgentWeatherJobService/ {inside=1} inside && /android:exported.*0x0$/ {exported=1} inside && /android:permission.*android.permission.BIND_JOB_SERVICE/ {perm=1} END{exit !(exported && perm)}' .tmp/manifest.txt
fi
permission_pattern="^uses-permission: name='android\.permission\.($allowed)'$"
if [[ "$EXPECTED_VERSION_CODE" -ge 19 ]]; then
  awk '/E: activity/ {inside=0} /android:name/ && /dev.lumen.chat.AgentMemoryActivity/ {inside=1} inside && /android:exported.*0x0$/ {found=1} END{exit !found}' .tmp/manifest.txt
  if [[ "$EXPECTED_VERSION_CODE" -eq 19 ]]; then
    grep -Fxq "uses-permission: name='com.android.alarm.permission.SET_ALARM'" .tmp/badging.txt
    permission_pattern="^uses-permission: name='(android\.permission\.($allowed)|com\.android\.alarm\.permission\.SET_ALARM)'$"
  else
    allowed="$allowed|SCHEDULE_EXACT_ALARM|FOREGROUND_SERVICE_SYSTEM_EXEMPTED|VIBRATE"
    for required in SCHEDULE_EXACT_ALARM FOREGROUND_SERVICE_SYSTEM_EXEMPTED VIBRATE; do
      grep -Fxq "uses-permission: name='android.permission.$required'" .tmp/badging.txt
    done
    permission_pattern="^uses-permission: name='android\.permission\.($allowed)'$"
    for component in SparkAlarmActivity SparkAlarmReceiver SparkAlarmRestoreReceiver; do
      awk -v component="dev.lumen.chat.$component" '
        /E: activity|E: receiver|E: service/ {inside=0}
        /android:name/ && index($0,component) {inside=1}
        inside && /android:exported.*0x0$/ {private=1}
        inside && /android:directBootAware.*0xffffffff$/ {boot=1}
        END{exit !(private && boot)}' .tmp/manifest.txt
    done
    awk '/E: service|E: receiver|E: activity/ {inside=0} /android:name/ && /dev.lumen.chat.SparkAlarmPlaybackService/ {inside=1} inside && /android:exported.*0x0$/ {private=1} inside && /android:directBootAware.*0xffffffff$/ {boot=1} inside && /android:foregroundServiceType.*0x400$/ {type=1} END{exit !(private && boot && type)}' .tmp/manifest.txt
  fi
fi
if grep '^uses-permission:' .tmp/badging.txt | grep -Eqv "$permission_pattern"; then
  echo 'FAIL: Unexpected runtime permissions' >&2
  exit 1
fi
unzip -Z1 "$APK" > .tmp/entries.txt
grep -qx 'classes.dex' .tmp/entries.txt
if [[ "$EXPECTED_VERSION_CODE" -ge 10 ]]; then
  python3 - "$APK" <<'PY_NATIVE'
import sys, zipfile, hashlib
expected={
 'lib/arm64-v8a/libspark_calculator_jni.so':'c792595cd14a680315597b83ecae0d5a8afca76887d4b5a3786b2f249f50def3',
 'lib/x86_64/libspark_calculator_jni.so':'4873a0b9dcc2822b61dd3e027cadb4e9685b9f49f77f70276fb83fa81c28334e',
}
with zipfile.ZipFile(sys.argv[1]) as z:
 for name,want in expected.items():
  assert z.getinfo(name).compress_type==zipfile.ZIP_STORED, name
  assert hashlib.sha256(z.read(name)).hexdigest()==want, name
print("PASS: verified Android Rust calculator for ARM64 and x86_64.")
PY_NATIVE
fi
# Manifest badging can name a class that was never packaged. Confirm the DEX definition.
dex_dir="$(mktemp -d "$PWD/.tmp/dex.XXXXXX")"
trap 'rm -rf "$dex_dir"' EXIT
unzip -jq "$APK" 'classes*.dex' -d "$dex_dir"
want_beta=0
[[ "$EXPECTED_VERSION_CODE" -ge 3 ]] && want_beta=1
if ! { for dex in "$dex_dir"/classes*.dex; do "$BUILD_TOOLS/dexdump" -d "$dex"; done; } |
  awk -v want_beta="$want_beta" '
    /Class descriptor/ {in_lumen=($0 ~ /Ldev\/lumen\/chat\/MainActivity;/); in_settings=0}
    in_lumen && /name *:/ {in_settings=($0 ~ /\047(openSettings|openConnection)\047$/)}
    in_lumen && in_settings && /PasswordTransformationMethod.*getInstance/ {masked=1}
    in_lumen && in_settings && /EditText.*setSaveEnabled/ {without_saved_state=1}
    /Class descriptor.*Ldev\/lumen\/chat\/WorkspaceActivity;/ {workspace=1}
    /Class descriptor.*Ldev\/lumen\/chat\/GeometryActivity;/ {geometry=1}
    END{exit !(masked && without_saved_state && (!want_beta || (workspace && geometry)))}
  '; then
  echo 'FAIL: MainActivity, key field flags or new screen classes not packaged' >&2
  exit 1
fi
grep -qx 'assets/fonts/golos.ttf' .tmp/entries.txt
grep -qx 'assets/fonts/source-serif.ttf' .tmp/entries.txt
grep -qx 'assets/fonts/OFL-Source-Serif-4.txt' .tmp/entries.txt
grep -qx 'assets/fonts/OFL-Golos-Text.txt' .tmp/entries.txt
grep -qx 'assets/com/tom_roush/pdfbox/resources/glyphlist/glyphlist.txt' .tmp/entries.txt
if [[ "$EXPECTED_VERSION_CODE" -ge 3 ]]; then
  for asset in assets/math/katex.min.js assets/math/katex.min.css assets/math/render.js \
    assets/math/fonts/KaTeX_Main-Regular.woff2 assets/third-party/KaTeX-LICENSE.txt; do
    grep -Fqx "$asset" .tmp/entries.txt
  done
fi
if grep -Eiq '(^|/)(keystore|secrets|local\.properties|\.env)(\.|$)' .tmp/entries.txt; then
  echo 'FAIL: Unexpected credential/build-local entry in package' >&2
  exit 1
fi
printf '\nPASS: APK signing, alignment, ZIP integrity, preview signing continuity, Android entries, permissions and asset integrity.\n%s\n' "$SHA"
