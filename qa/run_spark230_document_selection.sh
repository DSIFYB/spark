#!/usr/bin/env bash
# Exact app jar; optional second path is where the two real synthetic fixtures are kept.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
C="$T/compiler"
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
OUT="${2:-$WORK/fixtures}"
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 \
    -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/Spark230DocumentSelectionChecks.kt -d "$WORK/checks.jar"
java -Xmx512m -cp "$WORK/checks.jar:$CP" dev.lumen.chat.Spark230DocumentSelectionChecksKt "$OUT"
if command -v pandoc >/dev/null 2>&1; then
    for v in 1 2; do
        pandoc -f docx -t html --mathml "$OUT/prompt-analysis-v$v.docx" > "$WORK/v$v.html"
        grep -q '11. Передача результата' "$WORK/v$v.html"
    done
    printf '%s\n' 'PASS independent Pandoc DOCX reader opens both versions through the last chapter.'
fi
