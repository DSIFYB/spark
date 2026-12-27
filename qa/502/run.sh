#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
J="$(realpath "${1:?candidate app.jar}")";T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
O="$(mktemp -d)";trap 'rm -rf "$O"' EXIT
C="$J:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar";for v in vendor/*.jar; do C+=":$PWD/$v"; done
sha256sum "$J"
java -Xmx512m -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$J" -classpath "$C" qa/502/PolishChecks.kt qa/jvm/SparkGestureNavigationChecks.kt -d "$O/checks.jar"
java -cp "$O/checks.jar:$C" dev.lumen.chat.PolishChecksKt
java -cp "$O/checks.jar:$C" dev.lumen.chat.SparkGestureNavigationChecksKt
python3 qa/gesture_navigation_source_checks.py
