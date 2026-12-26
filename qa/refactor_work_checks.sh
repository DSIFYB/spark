#!/usr/bin/env bash
# Run against compiled app.jar, or prepend freshly compiled changed Kotlin sources.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "$1")"
MODE="${2:---compiled}"
C="$T/compiler"
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
SRC=app/src/main/java/dev/lumen/chat
FRIEND="$APP"
if [[ "$MODE" == --source ]]; then
    FILES=("$SRC"/{WorkRunner,WorkService,WorkCodingPolicy,CodingToolProtocol,CodingTerminal,CodingWorkspace,WorkResultProjection}.kt)
    java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
     -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
     "${FILES[@]}" -d "$OUT/overlay.jar"
    CP="$OUT/overlay.jar:$CP"
    FRIEND="$APP,$OUT/overlay.jar"
fi
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$FRIEND" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/refactor_work_checks.kt -d "$OUT/check.jar"
java -Xmx768m -cp "$OUT/check.jar:$CP" dev.lumen.chat.Refactor_work_checksKt
