#!/usr/bin/env bash
# Identical deterministic mock model outputs against exact released/candidate JARs.
set -euo pipefail
A=$(realpath "${1:?exact 3.8.0 JAR}")
B="${2:?exact 3.8.1 JAR or --baseline-only}"
R=$(realpath -m "${3:?output directory}")
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$R"
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
sha256sum "$A"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$A" -classpath "$A:$CP" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 qa/jvm/{WorkDuplicate381Checks,WorkTeam130Checks,WorkTeam230Checks,WorkParallelHelperChecks,WorkLeaseChecks}.kt -d "$R/tests.jar"
java -Xmx384m -cp "$R/tests.jar:$A:$CP" dev.lumen.chat.WorkDuplicate381ChecksKt --baseline
if [[ "$B" != --baseline-only ]]; then
 B=$(realpath "$B");sha256sum "$B"
 for test in WorkDuplicate381Checks WorkTeam130Checks WorkTeam230Checks WorkParallelHelperChecks WorkLeaseChecks; do
    echo "Running $test"
    java -Xmx384m -cp "$R/tests.jar:$B:$CP" "dev.lumen.chat.${test}Kt"
 done
fi
