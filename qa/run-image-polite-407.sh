#!/usr/bin/env bash
# Actual baseline failure and new worker/edit/migration, mock transports only.
set -euo pipefail
A=$(realpath "${1:?exact 4.0.6 baseline JAR}")
B=$(realpath "${2:?exact candidate JAR}")
OUT=$(realpath -m "${3:?output directory}")
PVT=${4:-}
if [[ -n "$PVT" ]]; then PVT=$(realpath "$PVT"); fi
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$OUT"
R=$(mktemp -d "$OUT/run.XXXXXXXX")
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
compile(){
 local app=$1 target=$2
 java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
   -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$app" -classpath "$app:$CP" \
   qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/ImagePolite407Checks.kt -d "$target"
}
sha256sum "$A" "$B"
compile "$A" "$R/baseline.jar"
compile "$B" "$R/candidate.jar"
java -Xmx256m -cp "$R/baseline.jar:$A:$CP" dev.lumen.chat.ImagePolite407ChecksKt baseline "$R/synthetic"
java -Xmx256m -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImagePolite407ChecksKt candidate "$R/synthetic"
# Optional manually supplied private turn tuple stays under out/, is never printed,
# and is deleted from the temporary database automatically after this check.
if [[ -n "$PVT" ]]; then
 PRIV=$(mktemp -d "$R/private.XXXXXXXX")
 trap 'rm -rf "$PRIV"' EXIT
 java -Xmx256m -cp "$R/baseline.jar:$A:$CP" dev.lumen.chat.ImagePolite407ChecksKt baseline "$PRIV" "$PVT"
 java -Xmx256m -cp "$R/candidate.jar:$B:$CP" dev.lumen.chat.ImagePolite407ChecksKt candidate "$PRIV" "$PVT"
fi
echo 'PASS actual worker/store pair, no live API'
