#!/usr/bin/env bash
# Real ChatStore/Data and JVM Android filesystem doubles; no API or device required.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 \
 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar" \
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt \
 jvm/CalculatorChatValueChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" -d .tmp/calculator-chat-value.jar
java -cp ".tmp/calculator-chat-value.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar" dev.lumen.chat.CalculatorChatValueChecksKt
