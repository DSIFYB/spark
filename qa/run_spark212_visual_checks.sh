#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"
APP="$(realpath "${1:-out/work/app.jar}")"
C="$T/compiler"; CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/Spark212VisualChecks.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.Spark212VisualChecksKt
python3 - <<'PY2'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat')
m=(p/'MainActivity.kt').read_text();w=(p/'WorkActivity.kt').read_text();nav=(p/'SparkCompactNavigation.kt').read_text();timer=(p/'SparkTimerReceiptCard.kt').read_text();weather=(p/'WeatherChatTool.kt').read_text()
assert 'SparkGlassMaterial.surface(this@MainActivity,darkMode,20)' in m
assert w.count('SparkGlassMaterial.surface(this@WorkController,dark,20)')==2
assert 'SparkGlassMaterial.surface(c,darkMode,20,true)' in nav
assert 'LinearLayout.LayoutParams(0,dp(c,48),1f)' in nav
assert 'SparkContextMeter(this,colors.accent,colors.line)' in m
assert 'contextMeter?.progress=((used.toLong()*1000)/budget' in m
assert 'SparkInstrumentScale.cellFraction(fraction,i,36)' in timer and 'SparkTimers.status(context,receipt.id)' in timer
assert 'chanceOfPrecipitation(rain)' in weather and 'WeatherConditionMark.kind(condition)' in weather
assert 'raw?.takeIf{it.isFinite()&&it in 0.0..100.0}' in weather
assert 'fontStyle()=="sans"' in m and 'answerTypeface=answerFont()' in m
print("PASS source wiring: 48dp navigation, shared composer chrome, real values, saved font preference.")
PY2
