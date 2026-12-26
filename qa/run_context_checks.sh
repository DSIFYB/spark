#!/usr/bin/env bash
# ContextBuilder is pure Kotlin; android.jar is compile-time only for other classes in Data.kt.
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
KOTLIN="$TOOLCHAIN/compiler"
SDK="$TOOLCHAIN/sdk"
JSON="${LUMEN_ORG_JSON_JAR:-$PWD/.tmp/org.json-20250107.jar}"
mkdir -p .tmp
if [[ ! -s "$JSON" ]]; then
  curl -fsSLo "$JSON" https://repo.maven.apache.org/maven2/org/json/json/20250107/json-20250107.jar
fi
SRC=../app/src/main/java/dev/lumen/chat
java -cp "$KOTLIN/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 1.8 \
  -classpath "$KOTLIN/stdlib.jar:$JSON:$SDK/android-35/android.jar" \
  jvm/ContextChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" -d .tmp/context.jar
java -cp ".tmp/context.jar:$KOTLIN/stdlib.jar:$JSON" dev.lumen.chat.ContextChecksKt
