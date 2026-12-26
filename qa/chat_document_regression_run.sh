#!/usr/bin/env bash
# Existing generation, calculator, artifact and network checks, compiled against the exact integrated APK-input JAR.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"
APP="$(realpath "${1:?Usage: qa/chat_document_regression_run.sh app.jar}")"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$(printf '%s:' "$PWD"/vendor/*.jar)"
names=(ImageGeneration360Checks ImagePresentation361Checks VisualRouting362Checks ToolSkillRepairChecks ModelToolProtocol130Checks ModelCalculatorGenerationChecks ChatArtifactChecks ArtifactGenerationChecks BatchResearchChecks ApiDiagnostics210Checks McpSearchChecks PublicPageReaderChecks refactor_network_checks arch_network_checks)
if [[ $# -gt 1 ]];then shift;names=("$@");fi
tests=();for name in "${names[@]}";do tests+=("qa/jvm/$name.kt");done
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
  qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "${tests[@]}" -d "$OUT/check.jar"
failed=0
for name in "${names[@]}";do
  echo "SUITE $name"
  if ! java -cp "$OUT/check.jar:$CP" "dev.lumen.chat.${name^}Kt";then failed=1;fi
done
exit "$failed"
