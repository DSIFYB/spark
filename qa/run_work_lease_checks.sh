#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
mkdir -p .tmp
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 1.8 -classpath "$TC/compiler/stdlib.jar" \
 jvm/WorkLeaseChecks.kt ../app/src/main/java/dev/lumen/chat/WorkExecutionLease.kt -d .tmp/work-lease.jar
java -cp ".tmp/work-lease.jar:$TC/compiler/stdlib.jar" dev.lumen.chat.WorkLeaseChecksKt
