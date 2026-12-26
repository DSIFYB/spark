#!/usr/bin/env bash
# Independent package-only verification: no build, no access to signing key.
set -euo pipefail
cd "$(dirname "$0")/.."
apk="$(realpath "$1")"; sha="$2"
tools="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")/sdk/android-15"
printf '%s  %s\n' "$sha" "$apk" | sha256sum -c
unzip -tq "$apk"
badging=$("$tools/aapt2" dump badging "$apk")
printf '%s\n' "$badging" | grep -E '^package:|^minSdkVersion:|^targetSdkVersion:|^native-code:'
[[ "$badging" == *"name='dev.lumen.chat.preview' versionCode='45' versionName='2.6.1-beta'"* ]]
[[ "$badging" == *"minSdkVersion:'26'"* && "$badging" == *"targetSdkVersion:'34'"* ]]
expected='e9c844427a3cb54db7c39eee4cf35f1dcef93e99eacf5022b0d364520d27d5c4'
report=$("$tools/apksigner" verify --verbose --print-certs "$apk")
printf '%s\n' "$report" | grep -E 'Verified using v[23] scheme|certificate SHA-256 digest|Number of signers'
[[ "$report" == *"Signer #1 certificate SHA-256 digest: $expected"* ]]
[[ "$report" == *"Verified using v2 scheme (APK Signature Scheme v2): true"* ]]
[[ "$report" == *"Number of signers: 1"* ]]
"$tools/zipalign" -c -P 16 4 "$apk"
entries=$(unzip -Z1 "$apk")
for required in AndroidManifest.xml classes.dex lib/arm64-v8a/libspark_calculator_jni.so lib/x86_64/libspark_calculator_jni.so; do
  grep -Fxq -- "$required" <<< "$entries"
done
if grep -Ei '\.(keystore|jks|pem|p12|pfx)$|(^|[/_.-])(api.?key|secret|passwd|password)([/_.-]|$)' <<< "$entries"; then
 echo 'FAIL suspicious private key/secret filename in package' >&2; exit 1
fi
echo 'PASS actual signed APK integrity, version/package/SDK, prior certificate continuity, zip alignment, two calculator ABIs; no key-like packaged filenames.'
# Verify integration output actually contains the changed Kotlin class descriptors.
# This is a package sanity check, not execution on Android.
python3 - "$apk" <<'PYDEX'
import sys,zipfile
classes=['CitationSelectableTextView','CitationChipSpan','ExportStaging','DocumentPreviewViewport','AgentAlarmContextKt','AlarmTurnJournal','WeatherFetchLease','CodingToolProtocol','WorkHistoryState','SparkCompactNavigation','SparkComposerDock']
with zipfile.ZipFile(sys.argv[1]) as z:
  ds={n:z.read(n) for n in z.namelist() if n.startswith('classes') and n.endswith('.dex')}
  for c in classes:
    found=[n for n,b in ds.items() if ('Ldev/lumen/chat/'+c+';').encode() in b]
    assert found,c
    print('PACKAGED DEX',c,':',','.join(found))
  print('PASS all changed feature class descriptors present in signed APK; runtime Android not tested')
PYDEX
printf '%s  %s\n' "$sha" "$apk" | sha256sum -c
