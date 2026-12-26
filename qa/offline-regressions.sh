#!/usr/bin/env bash
# Additional independent regressions on the same full Android application JAR.
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")
APP=$(realpath "${1:-out/work/app.jar}")
mkdir -p out/qa
R=$(mktemp -d "$PWD/out/qa/regressions.XXXXXXXX")
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar:$T/pdf/extracted/classes.jar:$T/pdf/bcprov.jar:$T/pdf/bcpkix.jar:$T/pdf/bcutil.jar"
for jar in vendor/*.jar; do CP+=":$PWD/$jar"; done
tests=(SparkGestureNavigationChecks NativeToolEnvelope371Checks ImageContext405Checks ImageGeneration360Checks ImagePresentation361Checks ProviderSwitchChecks PublicPageReaderChecks GenerationWorker301Checks SparkApiPolishChecks ParallelGenerationChecks AgentMemoryChecks ProjectChecks ChatMemory212Checks NavigationScopeChecks SamsungWorkLifecycleChecks WeatherCancellationChecks TimerContext240Checks SamsungAlarmTimingChecks)
sources=()
for test in "${tests[@]}"; do sources+=("qa/jvm/$test.kt"); done
sha256sum "$APP"
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 "-Xfriend-paths=$APP" -classpath "$CP" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt "${sources[@]}" -d "$R/tests.jar"
failed=0
for test in "${tests[@]}"; do
 echo "Running $test"
 java -Xmx256m -cp "$R/tests.jar:$CP" "dev.lumen.chat.${test}Kt" || failed=1
done
python3 qa/provider_switch_source_checks.py || failed=1
python3 qa/image_viewer361_source_checks.py || failed=1
python3 qa/gesture_navigation_source_checks.py || failed=1
python3 qa/ui_image_mode_408_checks.py || failed=1
bash qa/run_mascot_alt_checks.sh "$APP" || failed=1
exit "$failed"
