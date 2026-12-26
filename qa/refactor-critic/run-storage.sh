#!/usr/bin/env bash
# Only fixture bytecode is compiled; all Spark classes come from the provided JAR.
set -euo pipefail
qa="$(cd -- "$(dirname -- "$0")" && pwd)"
project="$(cd -- "$qa/../.." && pwd)"
jar="$(realpath "${1:?pass exact app.jar path}")"
toolchain="$(realpath "${LUMEN_TOOLCHAIN:-$project/../spark-toolchain}")"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
expected="${2:-$(sha256sum "$jar" | cut -d' ' -f1)}"
printf 'Candidate JAR %s\n' "$expected"
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
cp="$jar:$toolchain/compiler/stdlib.jar:$toolchain/api-test-json.jar:$toolchain/sdk/android-35/android.jar"
sources=("$qa/StorageFailureCritic.kt")
main=(StorageFailureCritic)
if [[ "${3:-}" == --with-work ]]; then
    sources+=("$qa/WorkReceiptCritic.kt")
    main+=(WorkReceiptCritic)
fi
java -Xmx1g -cp "$toolchain/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$jar" \
    "$project"/qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
    "${sources[@]}" -d "$work/checks.jar"
result=0
for check in "${main[@]}"; do
    java -cp "$work/checks.jar:$cp" "dev.lumen.chat.${check}Kt" || result=$?
done
printf '%s  %s\n' "$expected" "$jar" | sha256sum -c
exit "$result"
