#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
SRC=../app/src/main/java/dev/lumen/chat
mkdir -p .tmp
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 \
 -classpath "$TC/compiler/stdlib.jar:$TC/sdk/android-35/android.jar" \
 jvm/BehaviorPreferencesChecks.kt "$SRC/BehaviorPreferences.kt" -d .tmp/behavior.jar
java -cp ".tmp/behavior.jar:$TC/compiler/stdlib.jar:$TC/sdk/android-35/android.jar" dev.lumen.chat.BehaviorPreferencesChecksKt
