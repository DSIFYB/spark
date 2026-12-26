#!/usr/bin/env bash
# No network/model traffic or personal data; production local store on JVM filesystem doubles.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
SRC=../app/src/main/java/dev/lumen/chat
TEMP="$(mktemp -d "${TMPDIR:-/tmp}/spark-agent-memory.XXXXXX")"
trap 'rm -rf -- "$TEMP"' EXIT
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 \
 -classpath "$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar" \
 jvm/android/Context.kt jvm/android/Cursor.kt jvm/android/Uri.kt jvm/android/AtomicFile.kt \
 jvm/AgentMemoryChecks.kt jvm/AgentStorageChecks.kt "$SRC/Data.kt" "$SRC/PartialGenerationJournal.kt" "$SRC/ChatStatePolicy.kt" "$SRC/ConfirmedFileCommit.kt" -d "$TEMP/agent-memory.jar"
CP="$TEMP/agent-memory.jar:$TC/compiler/stdlib.jar:$JSON:$TC/sdk/android-35/android.jar"
java -cp "$CP" dev.lumen.chat.AgentMemoryChecksKt
java -cp "$CP" dev.lumen.chat.AgentStorageChecksKt
python3 ui_agent_memory_checks.py
