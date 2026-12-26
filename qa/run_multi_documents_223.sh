#!/usr/bin/env bash
# Independent acceptance of the actual compiled app jar, mocked provider, real JVM document bytes.
set -euo pipefail
cd "$(dirname "$0")/.."
APP=$(realpath "${1:-out/work/app.jar}")
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
C="$T/compiler"
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
sha256sum "$APP"
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/MultiAcceptance.kt -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.MultiAcceptanceKt
