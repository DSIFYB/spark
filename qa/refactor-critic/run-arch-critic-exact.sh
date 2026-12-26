#!/usr/bin/env bash
# Single compilation of independent fixtures against one frozen application
# JAR/APK. Only test-spawned local JVM files and a loopback socket are touched.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
jar="$(realpath "${1:?exact candidate JAR}")"
apk="$(realpath "${2:?exact candidate APK}")"
stable="$(realpath "${3:?2.7.2 stable APK}")"
expectedJar="${4:?candidate JAR digest}"
expectedApk="${5:?candidate APK digest}"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
verifyHashes(){
    printf '%s  %s\n%s  %s\n' "$expectedJar" "$jar" "$expectedApk" "$apk" | sha256sum -c
}
verifyHashes
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$toolchain/sdk/android-35/android.jar"
cp="$cp:$toolchain/pdf/extracted/classes.jar:$toolchain/pdf/bcprov.jar:$toolchain/pdf/bcpkix.jar:$toolchain/pdf/bcutil.jar"
sed -e 's@// CANDIDATE_SINK@,partialSink=ChatGenerationCheckpoint(store,request,job.assistantId)@' \
    -e 's@// CANDIDATE_RECOVER@return store.recoverPartialGeneration(id)@' \
    "$qa/CrashRecoveryCritic.kt" > "$work/CrashRecoveryCritic.kt"
sed -e 's@// START_BOUND@parent.bounded(budget).use{scope ->@' \
    -e 's@parent /\* CALL \*/@scope.call@' -e 's@// END_BOUND@}@' \
    "$qa/DeadlineSocketCritic.kt" > "$work/DeadlineSocketCritic.kt"
sed 's@/\* PAGE_COUNT \*/@,1@' "$qa/PdfReadbackCritic.kt" > "$work/PdfReadbackCritic.kt"
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" \
    "$project"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
    "$qa"/{StorageFailureCritic,WorkReceiptCritic,PdfLogStub,PurePolicyCritic}.kt \
    "$work"/{CrashRecoveryCritic,DeadlineSocketCritic,PdfReadbackCritic}.kt -d "$work/checks.jar"
run(){ java -cp "$work/checks.jar:$cp" "dev.lumen.chat.$1" "${@:2}"; }
fail=0
check(){ "$@" || { echo "FAIL gate: $*";fail=$((fail+1)); }; }
check run StorageFailureCriticKt
check run WorkReceiptCriticKt
for scenario in plain moved endpoint deleted temporary artifact; do
    folder="$work/$scenario"
    mkdir -p "$folder"
    status=0
    run CrashRecoveryCriticKt crash "$folder" "$scenario" || status=$?
    if [[ "$status" != 77 ]];then echo "FAIL crash-child $scenario: unexpected exit $status";fail=$((fail+1));continue;fi
    check run CrashRecoveryCriticKt recover "$folder" "$scenario" candidate
done
check run DeadlineSocketCriticKt candidate
check run PdfReadbackCriticKt candidate
check run PurePolicyCriticKt
check bash "$qa/verify-apk.sh" "$apk" "$jar" "$stable" 49
verifyHashes
printf 'Independent exact gate failures: %s\n' "$fail"
((fail==0))
