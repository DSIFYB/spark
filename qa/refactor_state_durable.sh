#!/usr/bin/env bash
# Production ChatStore/GenerationRunner/WorkspaceRepository, with synthetic filesystem publication failure.
set -euo pipefail
cd "$(dirname "$0")/.."
mode="${1:-fixed}"
TC="${LUMEN_TOOLCHAIN:-../spark-toolchain}"
APP="$(realpath "${2:-${SPARK_BASELINE_JAR:-../spark_micro_ui/out/work/app.jar}}")"
SRC=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d)"
trap 'rm -rf -- "$OUT"' EXIT
DEPS="$TC/compiler/stdlib.jar:$TC/api-test-json.jar:$TC/sdk/android-35/android.jar"
CP="$APP:$DEPS"
FRIEND="$APP"
if [[ "$mode" == fixed ]]; then
    java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
        -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$FRIEND" \
        "$SRC"/{Data,ConfirmedFileCommit,ChatStatePolicy,WorkspaceRepository}.kt -d "$OUT/patch.jar"
    CP="$OUT/patch.jar:$CP"
    FRIEND="$OUT/patch.jar,$FRIEND"
elif [[ "$mode" != baseline && "$mode" != exact ]]; then
    echo "Expected baseline, fixed, or exact <app.jar>" >&2
    exit 2
fi
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$FRIEND" \
    qa/jvm/android/{Context,Cursor,Uri}.kt qa/jvm/refactor_state_{atomic_file,durable}.kt \
    qa/jvm/{ProjectChecks,AgentStorageChecks,WorkRepositoryChecks,ParallelGenerationChecks}.kt \
    qa/refactor-critic/StorageFailureCritic.kt -d "$OUT/check.jar"
status=0
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.Refactor_state_durableKt || status=1
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.StorageFailureCriticKt || status=1
if [[ "$mode" != baseline ]]; then
    for suite in ProjectChecks AgentStorageChecks WorkRepositoryChecks ParallelGenerationChecks; do
        java -cp "$OUT/check.jar:$CP" "dev.lumen.chat.${suite}Kt" || status=1
    done
fi
exit "$status"
