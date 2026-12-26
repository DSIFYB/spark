#!/usr/bin/env bash
# Actual app-owned atomic store on a private JVM filesystem double.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-skill-qa.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/SkillStoreChecks.kt app/src/main/java/dev/lumen/chat/SkillStore.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.SkillStoreChecksKt
