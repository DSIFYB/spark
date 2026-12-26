#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"
SRC=../app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-design1100.XXXXXX")"
trap 'rm -rf -- "$OUT"' EXIT
CP="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
java -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
 "$SRC"/{SparkSettingsControls,SparkAccent,SparkLocale,Reasoning,Api,ChatChromeSizing,ApiWireJson,NativeToolContract,ApiCall,ApiDeadline,ApiDiagnostics}.kt \
 jvm/DesignGeometry1100Checks.kt -d "$OUT/design.jar"
java -cp "$OUT/design.jar:$CP" dev.lumen.chat.DesignGeometry1100ChecksKt
