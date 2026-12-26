#!/usr/bin/env bash
set -euo pipefail
critic="$(cd "$(dirname "$0")" && pwd)"
if [[ -f "$critic/../../build-cli.sh" ]]; then default_lab="$(cd "$critic/../.." && pwd)"; else default_lab="$critic/../spark_micro_ui"; fi
lab="$(realpath "${SPARK_UI_LAB:-$default_lab}")"
old="$(realpath "${2:-$lab/../spark_runtime_lab/out/Spark-2.7.0-runtime-beta.apk}")"
apk="$(realpath "$1")"
tools="$(realpath "${LUMEN_TOOLCHAIN:-$lab/../spark-toolchain}")/sdk/android-15"
sha256sum "$old" "$apk"
[[ "$(sha256sum "$old" | cut -d' ' -f1)" == 949a1cd8ff48067750a9382f7bc307a011dc70b347fe613a919fa8678d028b5b ]]
unzip -tq "$apk"
cert() { "$tools/apksigner" verify --verbose --print-certs "$1"; }
new_cert=$(cert "$apk")
old_cert=$(cert "$old")
[[ "$new_cert" == *'Verified using v2 scheme (APK Signature Scheme v2): true'* ]]
[[ "$new_cert" == *'Verified using v3 scheme (APK Signature Scheme v3): true'* ]]
for c in "$new_cert" "$old_cert"; do
  [[ "$c" == *'Signer #1 certificate SHA-256 digest: e9c844427a3cb54db7c39eee4cf35f1dcef93e99eacf5022b0d364520d27d5c4'* ]]
  [[ "$c" == *'Number of signers: 1'* ]]
done
"$tools/zipalign" -c -P 16 4 "$apk"
badging=$("$tools/aapt2" dump badging "$apk")
[[ "$badging" == *"name='dev.lumen.chat.preview' versionCode='47' versionName='2.7.1-ui-beta'"* ]]
[[ "$badging" == *"minSdkVersion:'26'"* && "$badging" == *"targetSdkVersion:'34'"* ]]
diff -u <("$tools/aapt2" dump badging "$old" | grep '^uses-permission' | sort) <(printf '%s\n' "$badging" | grep '^uses-permission' | sort)
printf '%s\n' "$badging" | grep -E '^package:|^minSdkVersion:|^targetSdkVersion:|^native-code:'
worker=$("$tools/aapt" dump xmltree "$apk" AndroidManifest.xml | grep -A3 'QuickJsSandboxService')
[[ "$worker" == *'android:exported(0x01010010)=(type 0x12)0x0'* ]]
[[ "$worker" == *'android:isolatedProcess(0x010103a9)=(type 0x12)0xffffffff'* ]]
[[ "$worker" == *':quickjs_sandbox'* ]]
python3 - "$apk" "$old" <<'PY'
import sys,zipfile,re
with zipfile.ZipFile(sys.argv[1]) as z, zipfile.ZipFile(sys.argv[2]) as old:
    names=z.namelist(); assert len(names)==len(set(names)), 'duplicate archive names'
    assert all(not re.search(r'\.(?:keystore|jks|pem|p12|pfx)$|(^|[/_.-])(?:api.?key|secret|passwd|password)([/_.-]|$)',n,re.I) for n in names)
    assert sorted(n for n in names if n.startswith('lib/')) == sorted(n for n in old.namelist() if n.startswith('lib/'))
    for abi in ('arm64-v8a','x86_64'):
        for lib in ('libspark_calculator_jni.so','libspark_quickjs_jni.so'):
            name=f'lib/{abi}/{lib}'; assert z.read(name)==old.read(name), name
    dex=b''.join(z.read(n) for n in names if re.fullmatch(r'classes\d*\.dex',n))
    for c in ('PublicPageReader','NativeQuickJs','QuickJsSandboxService','SparkActivityTrail','SparkActivityTrailView','SmoothReplyReveal','ReplyRevealPreferences','SparkSettingsControls','SparkTimerReceiptCard','MarkdownTableView'):
        assert f'Ldev/lumen/chat/{c};'.encode() in dex, c
    print('PASS APK: v2/v3 and same certificate, unchanged permissions/ABI bytes and isolated worker; expected UI + runtime classes packaged')
PY
python3 "$critic/FontFootprint.py" "$apk" "$old"
