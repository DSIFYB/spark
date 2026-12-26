#!/usr/bin/env bash
# Exact app.jar comparative smoke. Usage: run_spark_perf_smoke.sh baseline.jar [candidate.jar]
# All outputs are local synthetic fixture metrics. No provider, device or SDK implementation claims.
set -euo pipefail
BASE="$(realpath "${1:?exact baseline app.jar required}")"
FINAL=""
if [[ -n "${2:-}" ]]; then FINAL="$(realpath "$2")"; fi
cd "$(dirname "$0")"
TC="$(realpath "${LUMEN_TOOLCHAIN:-../../spark-toolchain}")"
C="$TC/compiler"
DEP="$C/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
TMP="$(mktemp -d)";trap 'rm -rf "$TMP"' EXIT
run() {
    local jar="$1" path="$2"
    echo "EXACT JAR SHA256 $(sha256sum "$jar" | cut -d' ' -f1)"
    # Use same fixtures, compile against the selected exact jar, no production source stubs/rebuild.
    java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$jar:$DEP" \
        jvm/SparkPerfSmokeChecks.kt jvm/ContextChecks.kt jvm/StreamRefresh220Checks.kt -d "$TMP/checks.jar"
    java -Xms256m -Xmx768m -cp "$TMP/checks.jar:$jar:$DEP" dev.lumen.chat.SparkPerfSmokeChecksKt | tee "$path"
    java -Xmx768m -cp "$TMP/checks.jar:$jar:$DEP" dev.lumen.chat.ContextChecksKt
    java -Xmx768m -cp "$TMP/checks.jar:$jar:$DEP" dev.lumen.chat.StreamRefresh220ChecksKt
}
run "$BASE" "$TMP/base.txt"
if [[ -n "$FINAL" ]]; then
    run "$FINAL" "$TMP/final.txt"
    diff -u <(grep '^FINGERPRINT' "$TMP/base.txt") <(grep '^FINGERPRINT' "$TMP/final.txt")
    echo 'PASS exact baseline/candidate context and SSE fingerprints identical across all budgets'
fi
echo 'TIMING is local warmed JVM median of 7 operations, not network/model or phone frame timing.'
