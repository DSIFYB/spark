#!/usr/bin/env bash
# Kotlin host tests + Android SDK compile check of the actual native settings widgets.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"; AJ="$T/sdk/android-35/android.jar"
APP="$(realpath "${1:?pass exact compiled app.jar (or the 2.7 baseline with --overlay)}")"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-settings-micro.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$AJ"
SOURCES=()
if [[ "${2:-}" == --overlay ]]; then
  SOURCES+=(app/src/main/java/dev/lumen/chat/{SparkSettingsControls,SparkTypography,SparkDesignTokens}.kt)
fi
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" \
 "${SOURCES[@]}" qa/jvm/{SettingsMicroChecks,SettingsControlChecks}.kt -d "$OUT/checks.jar"
for tst in SettingsMicroChecksKt SettingsControlChecksKt; do java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.$tst"; done
python3 qa/ui_settings_micro_checks.py
