#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass exact app.jar}")
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
CP="$A:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar:vendor/okhttp-4.12.0.jar:vendor/okio-jvm-3.6.0.jar:vendor/jsoup-1.24.1.jar"
if [[ $# -ge 2 ]]; then O=$(realpath "$2"); CP="$O:$CP"; FRIEND="$O,$A";sha256sum "$O";else FRIEND="$A";fi
sha256sum "$A"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$FRIEND" -classpath "$CP" qa/native-chart/NativeChartChecks.kt -d "$TMP/check.jar"
java -Xmx192m -cp "$TMP/check.jar:$CP" dev.lumen.chat.NativeChartChecksKt
