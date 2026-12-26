#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-../spark_docs_base/out/work/app.jar}")"
OUT="$(mktemp -d /tmp/spark-reasoning-axis.XXXXXX)"; trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/sdk/android-35/android.jar:$T/api-test-json.jar"
OVERLAY=()
if [[ "${AXIS_EXACT_JAR:-0}" != 1 ]];then OVERLAY=(app/src/main/java/dev/lumen/chat/SparkSettingsControls.kt);fi
java -XX:ActiveProcessorCount=2 -XX:-UsePerfData -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" qa/jvm/ReasoningAxisChecks.kt "${OVERLAY[@]}" -d "$OUT/check.jar"
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.ReasoningAxisChecksKt
python3 - <<'PY2'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat')
c=(p/'SparkSettingsControls.kt').read_text();m=(p/'MainActivity.kt').read_text();w=(p/'WorkActivity.kt').read_text()
q=c.split('fun showQuickReasoning(',1)[1].split('fun showReasoning(',1)[0]
r=c.split('fun showReasoning(',1)[1]
assert 's.reasoningSlider(ordered.lastIndex,original,' in q and 's.reasoningSlider(ranked.lastIndex,lastPosition,' in r
assert 's.thinSlider(' not in q+r and c.count('s.thinSlider(')==3
assert 'bar.manualSelected=v!=null&&ordered.any{it.id==v.id}' in q and 'bar.manualSelected=chosen!=null' in r
assert 'layoutDirection=View.LAYOUT_DIRECTION_LTR' in c.split('internal class ReasoningStepBar',1)[1].split('internal class SettingsSelectionMark',1)[0]
assert 'SettingsChrome.mix(bg,ink,.48f)' in c
assert 'selectionGuard.take(s.dialog.isShowing)' in q and 'QuickReasoningPolicy.requiresWarning(choice,selected)' in q
assert 'if(!dragging)choose(choice)' in q and 'if(cancelled){cancelled=false;bar.progress=original;preview(currentChoice);return}' in q
assert 'else view?.let{choosePosition(it.progress)}' in r and 's.footer{if(available.any{it.id==selected})onSave(selected)}' in r
assert 'SparkSettingsControls.showQuickReasoning' in m and 'SparkSettingsControls.showQuickReasoning' in w and 'SparkSettingsControls.showReasoning' in m
print('PASS native Chat/Work quick and full Settings entry wiring; other thin sliders, accessibility range, cancellation and explicit Save retained')
PY2
