#!/usr/bin/env bash
# Baseline reproduces old loss; candidate must preserve durable prefix.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")"&&pwd)"
project="$(cd -- "$qa/../.."&&pwd)"
jar="$(realpath "${1:?exact JAR required}")"
mode="${2:-candidate}"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
expected="$(sha256sum "$jar"|cut -d' ' -f1)"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$toolchain/sdk/android-35/android.jar"
if [[ "$mode" == baseline ]]; then
    cp "$qa/CrashRecoveryCritic.kt" "$work/"
    cases=(plain)
else
    # Prod callback/API only; no application class is compiled into the fixture.
    sed -e 's@// CANDIDATE_SINK@,partialSink=ChatGenerationCheckpoint(store,request,job.assistantId)@' \
        -e 's@// CANDIDATE_RECOVER@return store.recoverPartialGeneration(id)@' \
        "$qa/CrashRecoveryCritic.kt" > "$work/CrashRecoveryCritic.kt"
    cases=(plain moved endpoint deleted temporary artifact)
fi
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$jar" -classpath "$cp" \
    "$project"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "$qa/StorageFailureCritic.kt" \
    "$work/CrashRecoveryCritic.kt" -d "$work/checks.jar"
for scenario in "${cases[@]}"; do
    folder="$work/$scenario"
    mkdir -p "$folder"
    status=0
    java -cp "$work/checks.jar:$cp" dev.lumen.chat.CrashRecoveryCriticKt crash "$folder" "$scenario" || status=$?
    if [[ "$status" != 77 ]]; then echo "FAIL child process did not reach intentional halt ($status)"; exit 1; fi
    java -cp "$work/checks.jar:$cp" dev.lumen.chat.CrashRecoveryCriticKt recover "$folder" "$scenario" "$mode"
done
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
