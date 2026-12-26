#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; C="$T/compiler"; SDK="$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
S=app/src/main/java/dev/lumen/chat
APP="${1:-}"
if [[ -n "$APP" ]]; then
  APP="$(realpath "$APP")"; CP="$APP:$C/stdlib.jar:$SDK"
  java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$CP" -Xfriend-paths="$APP" qa/jvm/{InlineWidgetPresentation221Checks,InlineWidgetChecks}.kt -d "$OUT/check.jar"
else
  CP="$C/stdlib.jar:$SDK"
  java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$CP" "$S"/{SparkLocale,InlineWidgets,InlineWidgetMarkup}.kt qa/jvm/{InlineWidgetPresentation221Checks,InlineWidgetChecks}.kt -d "$OUT/check.jar"
fi
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.InlineWidgetPresentation221ChecksKt
java -cp "$OUT/check.jar:$CP" dev.lumen.chat.InlineWidgetChecksKt "$OUT"
node qa/inline_widget_vm_checks.cjs "$OUT/overlap.html" "$OUT/quotes.html" "$S/InlineWidgets.kt"
python3 - <<'PY'
from pathlib import Path
s=Path('app/src/main/java/dev/lumen/chat/InlineWidgets.kt').read_text()
assert 'reveal(refreshed)' in s and 'session.ready=true' in s
assert 'if(session.ready)return' in s and 'view.alpha=if(current.ready)1f else 0f' in s
assert 'if(!current.ready)slot.host.addView(loadingLayer' in s
assert 'session.probeQueued=false;session.probeTicket++' in s
assert 'view.removeCallbacks(watchdog)' in s and 'if(waiting!=null&&waiting.probeQueued&&!waiting.paused&&!paused' in s
assert 'ValueAnimator.areAnimatorsEnabled()' in s and 'onInteractionEnd?.invoke()' in s
print('PASS source lifecycle wires: overlay remains until measured layout, one-shot fade, reparent keeps state, paused callbacks invalidated, watchdog, touch refresh')
PY
