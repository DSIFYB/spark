#!/usr/bin/env bash
set -euo pipefail
A=$(realpath "${1:?pass first style app.jar}")
B=$(realpath "${2:?pass final style app.jar}")
shift 2
cd "$(dirname "$0")/../.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
TMP=$(mktemp -d);trap 'rm -rf "$TMP"' EXIT
base="../spark_astra/app/src/main/java/dev/lumen/chat/InlineWidgetMarkup.kt"
sha256sum "$A" "$B" "$base"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$T/compiler/stdlib.jar" "$base" -d "$TMP/baseline.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$T/compiler/stdlib.jar" qa/visual-style/ShellEquivalence.kt -d "$TMP/check.jar"
java -Xmx96m -cp "$TMP/check.jar:$T/compiler/stdlib.jar" dev.lumen.chat.ShellEquivalenceKt "$TMP/baseline.jar" "$A" "$B" "$@"
