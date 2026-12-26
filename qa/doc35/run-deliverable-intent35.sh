#!/usr/bin/env bash
# Exact compiled application classes; no network, no keys, read-only frozen benchmark prompts.
set -euo pipefail
D="$(cd "$(dirname "$0")" && pwd)"; APP="$(realpath "${1:?compiled application JAR}")"; CASES="$(realpath "${2:?frozen cases.json}")"
T="${LUMEN_TOOLCHAIN:?set LUMEN_TOOLCHAIN to existing Spark compiler/SDK directory}"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
java -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$APP" -classpath "$CP" \
 "$D/DeliverableIntent35Checks.kt" "$D/../jvm/CompoundArtifactIntentChecks.kt" -d "$OUT/intent.jar"
java -cp "$OUT/intent.jar:$CP" dev.lumen.chat.DeliverableIntent35ChecksKt "$CASES"
java -cp "$OUT/intent.jar:$CP" dev.lumen.chat.CompoundArtifactIntentChecksKt
