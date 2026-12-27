#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T=${LUMEN_TOOLCHAIN:?}
A=$T/sdk/android-35/android.jar
B=$(mktemp -d)
trap 'rm -rf "$B"' EXIT
java com.sun.tools.javac.Main -source 8 -target 8 -bootclasspath "$A" -d "$B" Offline.java
java -cp "$T/r8.jar" com.android.tools.r8.D8 --min-api 26 --lib "$A" --output "$B" "$B"/dev/monolith/offline/demo/*.class
"$T/sdk/android-15/aapt2" link -I "$A" --manifest AndroidManifest.xml -o "$B/base.apk"
unzip -p "$B/base.apk" AndroidManifest.xml > "$B/manifest.bin"
dest=../app/src/main/assets/monolith
mkdir -p "$dest"
base64 "$B/manifest.bin" > "$dest/manifest.b64"
base64 "$B/classes.dex" > "$dest/runtime.b64"
(cd "$dest" && sha256sum *.b64)
