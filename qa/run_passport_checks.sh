#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$T/compiler"; SDK="$T/sdk/android-35/android.jar"; JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$K/stdlib.jar:$JSON:$SDK" \
 jvm/PassportChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" -d .tmp/passport.jar
java -cp ".tmp/passport.jar:$K/stdlib.jar:$JSON" dev.lumen.chat.PassportChecksKt
