#!/usr/bin/env bash
# Sign only the audited game fixture with an ephemeral SDK test key.
set -euo pipefail
out=$(realpath "${1:?directory from qa/410/run.sh}")
BT=${LUMEN_TOOLCHAIN:?}/sdk/android-15
b=$(mktemp -d)
trap 'rm -rf "$b"' EXIT
cmp "$out/Game.html" <(unzip -p "$out/Game-unsigned.apk" assets/game.html)
"$BT/zipalign" -P 16 4 "$out/Game-unsigned.apk" "$b/aligned.apk"
export DEMO_PASS=$(openssl rand -hex 16)
keytool -genkeypair -alias game -keyalg RSA -keystore "$b/demo.p12" -storepass:env DEMO_PASS -validity 365 -dname 'CN=Monolith QA'
"$BT/apksigner" sign --ks "$b/demo.p12" --ks-pass env:DEMO_PASS --out "$out/Game-test.apk" "$b/aligned.apk"
"$BT/apksigner" verify --verbose "$out/Game-test.apk"
"$BT/zipalign" -c -P 16 4 "$out/Game-test.apk"
"$BT/aapt" dump badging "$out/Game-test.apk" > "$out/package.txt"
grep "launchable-activity: name='dev.monolith.offline.demo.Offline'" "$out/package.txt"
! grep -q '^uses-permission:' "$out/package.txt" || exit 1
cmp "$out/Game.html" <(unzip -p "$out/Game-test.apk" assets/game.html)
echo 'PASS offline shell, exact bundled HTML, test signature, no Android permissions'
