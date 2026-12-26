#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
APP=$(realpath "${1:-../spark_301/out/work/app.jar}")
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
printf '%s  %s\n' 1914e20117776f9ca3926044f8f718097f23719da1c1d1e1c9c563973226e34d "$APP" | sha256sum -c
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/302-critic/{MaxClimatePrompt302,TraceMax302}.kt -d "$OUT/check.jar"
java -Xmx128m -cp "$OUT/check.jar:$CP" dev.lumen.chat.TraceMax302Kt
