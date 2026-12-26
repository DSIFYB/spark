#!/usr/bin/env bash
# JVM regression and in-memory fake HTTP wire check; no external API request or API key.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 1.8 \
  -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar" \
  jvm/ChatCapabilitiesChecks.kt "$SRC/ChatCapabilities.kt" "$SRC/WidgetProtocol.kt" "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" "$SRC/Api.kt" "$SRC/ApiCall.kt" "$SRC/ApiDeadline.kt" "$SRC/ApiDiagnostics.kt" "$SRC/ApiWireJson.kt" "$SRC/NativeToolContract.kt" "$SRC/Reasoning.kt" -d .tmp/chat-capabilities.jar
java -cp ".tmp/chat-capabilities.jar:$TC/compiler/stdlib.jar:$JSON" dev.lumen.chat.ChatCapabilitiesChecksKt
