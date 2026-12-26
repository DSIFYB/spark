#!/usr/bin/env bash
# Independent acceptance on exact app.jar; no app source overlay and no test service routes running on Android.
set -euo pipefail
critic="$(cd "$(dirname "$0")" && pwd)"
if [[ -f "$critic/../../build-cli.sh" ]]; then default_lab="$(cd "$critic/../.." && pwd)"; else default_lab="$critic/../spark_micro_ui"; fi
lab="$(realpath "${SPARK_UI_LAB:-$default_lab}")"
tools="$(realpath "${LUMEN_TOOLCHAIN:-$lab/../spark-toolchain}")"
app="$(realpath "${1:-$lab/out/work/app.jar}")"
expected="${2:-$(sha256sum "$app" | cut -d' ' -f1)}"
native="$(realpath "${3:-$lab/../spark-quickjs-host}")"
cp="$app:$tools/compiler/stdlib.jar:$tools/api-test-json.jar:$tools/sdk/android-35/android.jar:$(printf '%s:' "$lab"/vendor/*.jar)"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
export LUMEN_TOOLCHAIN="$tools"
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
java -Xmx1g -cp "$tools/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
   -no-stdlib -no-reflect -jvm-target 11 -classpath "$cp" -Xfriend-paths="$app" -d "$work/micro-critic.jar" \
   "$critic/MicroCriticalChecks.kt" "$critic/SmoothRevealCritical.kt" \
   "$lab/qa/jvm/"{ApiDiagnostics210Checks,StreamPresentationChecks,MarkdownTableChecks,TimerContext240Checks,SettingsControlChecks,SettingsMicroChecks}.kt
run(){ java -cp "$work/micro-critic.jar:$cp" "dev.lumen.chat.$1"; }
printf '\n### Critical projections, visual contract & bounded reveal\n'
run MicroCriticalChecksKt
printf '\n### Exact opt-in diagnostics and display integrity\n'
run ApiDiagnostics210ChecksKt
run StreamPresentationChecksKt
printf '\n### Table and preferences\n'
run MarkdownTableChecksKt
run SettingsControlChecksKt
run SettingsMicroChecksKt
bash "$lab/qa/run_spark260_prefs_checks.sh" "$app"
printf '\n### True timer / Work sandbox / web reader runtime\n'
run TimerContext240ChecksKt
bash "$lab/qa/run_quickjs_model_route.sh" "$app" "$native"
bash "$lab/qa/run_runtime_public_page_checks.sh" "$app"
printf '\n### Native source wiring (not Android rendering, TalkBack or pixel QA)\n'
python3 "$lab/qa/ui_activity_trail_271_checks.py"
python3 "$lab/qa/ui_settings_micro_checks.py"
printf '%s  %s\n' "$expected" "$app" | sha256sum -c
