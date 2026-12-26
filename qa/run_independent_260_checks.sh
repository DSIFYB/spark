#!/usr/bin/env bash
# Independent exact-JAR acceptance. Never compile feature sources into fixtures.
set -euo pipefail
cd "$(dirname "$0")/.."
app="$(realpath "$1")"; expected="$2"
tc="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
c="$tc/compiler"; cp="$app:$c/stdlib.jar:$tc/api-test-json.jar:$tc/sdk/android-35/android.jar"
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
printf '%s  %s\n' "$expected" "$app" | sha256sum -c; unzip -tq "$app"
# Gate 1 includes durable store fixture, signed APK verified separately once built.
# Group tests deliberately cover critical regressions and not every historical assertion.
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt \
 qa/jvm/{Spark260CriticGeometry,SparkNavigationChecks,ChatChromeSizingChecks,SettingsResponsiveAcceptance,ChatMessagePresentation240Checks,WorkTurn240Checks,WorkResult142Checks,CodingPreview140Checks,WorkTeam230Checks,ParallelGenerationChecks,SparkSignalInstrumentChecks,TimerContext240Checks,MascotMotion260CriticChecks,WeatherCards221Checks}.kt \
 -d "$out/check.jar"
run(){ java -cp "$out/check.jar:$cp" "dev.lumen.chat.${1}Kt"; }
echo 'Gate 1: legacy durable records and upgrade-safe project scoping'
# ProjectChecks and ParallelGenerationChecks have historically used the same
# private JVM top-level resolver name. Keep the two fixtures in separate JARs.
java -Xmx1g -cp "$c/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" \
 qa/jvm/android/{Context,Cursor,Uri,AtomicFile}.kt qa/jvm/ProjectChecks.kt -d "$out/project.jar"
java -cp "$out/project.jar:$cp" dev.lumen.chat.ProjectChecksKt
echo 'Gate 2: three-destination route binding and state separation'; run SparkNavigationChecks; python3 qa/ui_native_260_critic.py
echo 'Gate 3: pure 360/411 normal/high-font geometry and responsive controls'; run ChatChromeSizingChecks; run SettingsResponsiveAcceptance
echo 'Gate 4: exact palette/contrast/body and user settings'; run Spark260CriticGeometry; run ChatMessagePresentation240Checks; qa/run_spark260_prefs_checks.sh "$app"
echo 'Gate 5: truthful Work files, preview and helpers'; run WorkTurn240Checks; run WorkResult142Checks; run CodingPreview140Checks; run WorkTeam230Checks; python3 qa/ui_work_transcript_240_checks.py
echo 'Gate 6: independent live host runner jobs, persistence and stop/delete'; run ParallelGenerationChecks
echo 'Gate 7: exact instrument values and durable local receipt behavior'; run SparkSignalInstrumentChecks; run TimerContext240Checks; run MascotMotion260CriticChecks; run WeatherCards221Checks
echo 'Gate 8: PHYSICAL DEVICE NOT TESTED — see ACCEPTANCE_260_NATIVE_CRITIC_RU.md'
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
