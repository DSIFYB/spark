#!/usr/bin/env bash
# Exact baseline and optional source overlay/JAR; synthetic files only.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
J="$(realpath "${1:?compiled production jar required}")"
MODE="${2:?baseline or candidate}"; D="$(mktemp -d)"; trap 'rm -rf "$D"' EXIT
USEXML=none
CP="$J:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
friend="$J"
ANDROID=(qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt)
if [[ -n "${SPARK_DOCUMENT_OVERLAY:-}" ]]; then
    OVERLAY="$(realpath "$SPARK_DOCUMENT_OVERLAY")"
    CP="$OVERLAY:$CP";friend="$OVERLAY,$J"
fi
if [[ -n "${LUMEN_KXML_JAR:-}" ]]; then
    CP="$(realpath "$LUMEN_KXML_JAR"):$CP";ANDROID+=(qa/jvm/android/Xml.kt);USEXML=xml
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
-no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$friend" -classpath "$CP" \
"${ANDROID[@]}" qa/jvm/DocumentCache340Checks.kt -d "$D/checks.jar"
java -Xmx512m -cp "$D/checks.jar:$CP" dev.lumen.chat.DocumentCache340ChecksKt "$MODE" "$USEXML"
