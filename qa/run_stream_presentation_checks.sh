#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp/widget-stream
python3 inline_regression_fixture.py .tmp/widget-stream
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$TC/compiler/stdlib.jar" \
 jvm/StreamPresentationChecks.kt "$SRC/StreamPresentation.kt" "$SRC/WidgetProtocol.kt" -d .tmp/stream-presentation.jar
java -cp ".tmp/stream-presentation.jar:$TC/compiler/stdlib.jar" dev.lumen.chat.StreamPresentationChecksKt .tmp/widget-stream/circle.html
