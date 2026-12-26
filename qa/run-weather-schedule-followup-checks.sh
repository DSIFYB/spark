#!/usr/bin/env bash
# Real exact app.jar, captured synthetic geocodes and checked chat storage. No Android job or provider request.
set -euo pipefail
cd "$(dirname "$0")/.."
A=$(realpath "${1:?pass exact app.jar}")
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
O=$(mktemp -d);trap 'rm -rf "$O"' EXIT
CP="$A:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar;do CP+=":$PWD/$jar";done
names=(WeatherScheduleFollowupChecks AgentLocalActionChecks WeatherCompound131Checks WeatherCivilTime300Checks WeatherCancellationChecks SamsungWeatherFollowupChecks WeatherIntentChecks WeatherChecks WeatherRepeat201Checks ChatMemory212Checks WeatherCardChecks WeatherCards221Checks)
src=();for name in "${names[@]}";do src+=("qa/jvm/$name.kt");done
sha256sum "$A"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$A" -classpath "$CP" qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "${src[@]}" -d "$O/tests.jar"
for name in "${names[@]}";do echo "Running $name"; java -Xmx256m -cp "$O/tests.jar:$CP" "dev.lumen.chat.${name}Kt";done
