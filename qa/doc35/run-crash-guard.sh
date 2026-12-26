#!/usr/bin/env bash
set -euo pipefail
J=$(realpath "${1:?pass exact app.jar}")
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
CP="$J:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$J" -classpath "$CP" qa/doc35/{OptionalChartGuardChecks,CrashReceipt35Checks}.kt -d "$TMP/checks.jar"
java -Xlog:class+init=info:file="$TMP/init.log" -cp "$TMP/checks.jar:$CP" dev.lumen.chat.OptionalChartGuardChecksKt ordinary
! grep -E 'Initializing.*dev/lumen/chat/NativeChartProtocol' "$TMP/init.log"
echo 'PASS plain user turns never initialize native chart protocol'
java -cp "$TMP/checks.jar:$CP" dev.lumen.chat.OptionalChartGuardChecksKt chart
java -cp "$TMP/checks.jar:$CP" dev.lumen.chat.CrashReceipt35ChecksKt
