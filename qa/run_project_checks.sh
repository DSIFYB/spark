#!/usr/bin/env bash
# Real production ChatStore via JVM-only Android filesystem shims. No API/customer data.
set -euo pipefail
cd "$(dirname "$0")"
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
K="$T/compiler"; SDK="$T/sdk/android-35/android.jar"; JSON="${LUMEN_ORG_JSON_JAR:-$T/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$K/stdlib.jar:$JSON:$SDK" \
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt jvm/ProjectChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" -d .tmp/projects.jar
java -cp ".tmp/projects.jar:$K/stdlib.jar:$JSON:$SDK" dev.lumen.chat.ProjectChecksKt
