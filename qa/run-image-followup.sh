#!/usr/bin/env bash
# Exact production JARs, real worker/store and PNG transactions, injected HTTP mocks only.
set -euo pipefail
A=$(realpath "${1:?exact 4.0 baseline JAR}")
B=$(realpath "${2:?exact candidate JAR}")
R=$(realpath -m "${3:?output directory}")
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
mkdir -p "$R"
CP="$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
compile(){
  local app=$1 target=$2; shift 2
  java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$app" -classpath "$app:$CP" \
    qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$@" -d "$target"
}
sha256sum "$A" "$B"
compile "$A" "$R/baseline-tests.jar" qa/jvm/ImageFollowupBaseline.kt
java -Xmx384m -cp "$R/baseline-tests.jar:$A:$CP" dev.lumen.chat.ImageFollowupBaselineKt
compile "$B" "$R/candidate-tests.jar" qa/jvm/{ImageFollowupChecks,ImageGeneration360Checks,ImagePresentation361Checks,ImageRetention390Checks}.kt
for test in ImageFollowupChecks ImageGeneration360Checks ImagePresentation361Checks ImageRetention390Checks; do
  echo "Running $test"
  java -Xmx384m -cp "$R/candidate-tests.jar:$B:$CP" "dev.lumen.chat.${test}Kt"
done
