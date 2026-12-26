#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark143-answer.XXXXXX")";trap 'rm -rf "$TEMP"' EXIT
SRC=../app/src/main/java/dev/lumen/chat
CP="$TC/compiler/stdlib.jar:$TC/sdk/android-35/android.jar"
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
 "$SRC"/{WorkAnswerMarkup,WorkAnswerRenderer,MarkdownTables,MarkdownTableView,SparkDateSeries,MathRender,NativeMath,SparkLocale}.kt \
 jvm/WorkAnswer143Checks.kt -d "$TEMP/checks.jar"
java -cp "$TEMP/checks.jar:$CP" dev.lumen.chat.WorkAnswer143ChecksKt
