#!/usr/bin/env bash
# Compile real native controls using Android SDK; run pure selector mapping on host JVM.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}")"; C="$T/compiler"; AJ="$T/sdk/android-35/android.jar"; OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-settings-controls.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$C/stdlib.jar:$AJ:$T/api-test-json.jar"
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" \
 qa/jvm/SettingsControlChecks.kt app/src/main/java/dev/lumen/chat/{SparkSettingsControls,SparkDesignTokens,SparkAccent,SparkLocale,SparkVisualStyle,SparkTypography,AnswerSizePreview,Reasoning,Api,ApiWireJson,NativeToolContract,ApiCall,ApiDeadline,ApiDiagnostics}.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.SettingsControlChecksKt
