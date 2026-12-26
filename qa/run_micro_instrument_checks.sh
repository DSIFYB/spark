#!/usr/bin/env bash
# Real projection and parser behavior; optional source overlay during development.
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
S=app/src/main/java/dev/lumen/chat
OUT="$(mktemp -d "${TMPDIR:-/tmp}/spark-micro-instruments.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$APP:$T/compiler/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OVERLAY=()
if [[ "${SPARK_MICRO_INSTRUMENT_OVERLAY:-0}" == 1 ]]; then
    OVERLAY=("$S"/{SparkTimerReceiptCard,MarkdownTableView,SparkDateSeries,SparkTimerOperations}.kt)
fi
java -Xmx1g -cp "$T/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 11 -Xfriend-paths="$APP" -classpath "$CP" \
    qa/jvm/{MicroInstrumentChecks,MarkdownTableChecks}.kt "${OVERLAY[@]}" -d "$OUT/check.jar"
for test in MicroInstrumentChecks MarkdownTableChecks; do
    java -cp "$OUT/check.jar:$CP" "dev.lumen.chat.${test}Kt"
done
python3 - <<'PY'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat')
t=(p/'SparkTimerReceiptCard.kt').read_text(); main=(p/'MainActivity.kt').read_text()
view=t[t.index('    /** Only this render channel'):t.index('    private fun poll()')]
assert 'SparkTimers.status(context,receipt)' in t[t.index('    private fun poll()'):]
assert 'SparkTimers.' not in view
assert 'postDelayed(animationTick,delay)' in view and 'if(!animationPosted)' in view
assert '!reducedMotion&&hasWindowFocus()&&motionPermitted()&&ValueAnimator.areAnimatorsEnabled()' in view
assert 'needsFreshDial' in view and 'cancelAnimationTick()' in t[t.index('    override fun onDetachedFromWindow'):t.index('    private fun cancelTick()')]
assert 'SparkTimerReceiptCard(this,timer,darkMode,!motionOn(),SparkLocale.isEnglish(this)){resumed&&drawer==null&&page=="chat"}' in main
assert 'ACCESSIBILITY_LIVE_REGION_NONE' in t and 'IMPORTANT_FOR_ACCESSIBILITY_NO' in t
assert 'clipToOutline=true' in (p/'MarkdownTableView.kt').read_text()
print('PASS source wiring: matched occurrence checked once per poll, bounded render path, hide/detach cancellation, accessibility and native chart (not Android rendering)')
PY
