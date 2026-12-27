#!/usr/bin/env bash
set -euo pipefail
T=${LUMEN_TOOLCHAIN:?}
BT="$T/sdk/android-15"
out=$(realpath "${1:?files test output}")
b=$(mktemp -d)
trap 'rm -rf "$b"' EXIT
export GAME_PASS=$(openssl rand -hex 16)
for a in qa other;do
 keytool -genkeypair -alias "$a" -keyalg RSA -keysize 2048 -storetype PKCS12 -keystore "$b/key.p12" -storepass:env GAME_PASS -validity 365 -dname "CN=QA $a"
done
cp="$T/compiler/stdlib.jar"
if [[ -n ${2:-} ]]; then
 app=$(realpath "$2")
 args=("-Xfriend-paths=$app")
 cp="$cp:$app"
else
 args=(app/src/main/java/dev/lumen/chat/GameSignature.kt)
fi
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" "${args[@]}" qa/460/Sign.kt -d "$b/qa.jar"
file="$out/Game-v2.apk"
java -cp "$cp:$b/qa.jar" dev.lumen.chat.SignKt "$b/key.p12" "$out/Game-unsigned.apk" "$file"
"$BT/apksigner" verify --verbose "$file"
"$BT/zipalign" -c -P 16 4 "$file"
cmp "$out/Game.html" <(unzip -p "$file" assets/game.html)
"$BT/aapt" dump badging "$file" > "$out/manifest.txt"
grep -E "^package:|^launchable-activity:" "$out/manifest.txt"
if grep -q '^uses-permission:' "$out/manifest.txt";then exit 1;fi
if [[ -f "$out/ids.txt" ]]; then
 mapfile -t ids < "$out/ids.txt"
 test "${ids[0]}" != "${ids[1]}"
 grep -F "package: name='dev.monolith.offline.p${ids[0]}'" "$out/manifest.txt"
 "$BT/aapt" dump badging "$out/Other-unsigned.apk" > "$b/other.txt"
 grep -F "package: name='dev.monolith.offline.p${ids[1]}'" "$b/other.txt"
 grep -F "launchable-activity: name='dev.monolith.offline.demo.Offline'" "$out/manifest.txt"
 echo 'PASS independent project package IDs and activity'
fi
if [[ -f "$out/Edited-unsigned.apk" ]];then
 java -cp "$cp:$b/qa.jar" dev.lumen.chat.SignKt "$b/key.p12" "$out/Edited-unsigned.apk" "$out/Edited-v2.apk"
 python3 -B qa/460/device_exports.py "$file" "$out/Edited-v2.apk"
fi
