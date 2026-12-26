#!/usr/bin/env bash
# Native production parser/render compile plus bounded no-network table fixtures.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
S=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$TC/sdk/android-35/android.jar:$TC/compiler/stdlib.jar" -d .tmp/spark-markdown-table.jar "$S"/{MarkdownTables,MarkdownTableView,SparkDateSeries,SparkLocale,MathRender,NativeMath}.kt jvm/MarkdownTableChecks.kt
java -cp ".tmp/spark-markdown-table.jar:$TC/sdk/android-35/android.jar:$TC/compiler/stdlib.jar" dev.lumen.chat.MarkdownTableChecksKt
