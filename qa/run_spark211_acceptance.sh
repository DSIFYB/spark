#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")"; APP="$(realpath "${1:-out/work/app.jar}")"; C="$T/compiler"; CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/SparkTimer211Checks.kt qa/jvm/TimerRunner211Checks.kt qa/jvm/WeatherCompound131Checks.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.SparkTimer211ChecksKt app/src/main/java/dev/lumen/chat/SparkTimers.kt app/src/main/java/dev/lumen/chat/SparkTimerReceiver.kt
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.TimerRunner211ChecksKt
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.WeatherCompound131ChecksKt
python3 - <<'PY'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat');m=(p/'MainActivity.kt').read_text();v=(p/'SparkTimerReceiptCard.kt').read_text();manifest=Path('app/src/main/AndroidManifest.xml').read_text()
assert 'SparkTimerReceiptCard(this,timer' in m and 'AgentTimerIntent.parse(latest.text)' in m
assert 'SparkTimers.restore(applicationContext)' in m and 'SparkTimers.runningCount(applicationContext)' in m
assert 'scheduleReceipt.isNotBlank()' in m and 'msg.text.substringBefore("\\n\\n")' in m
assert '1000L' in v and 'removeCallbacks(ticker)' in v and 'onDetachedFromWindow' in v and 'SparkTimers.status' in v
assert 'SparkTimerReceiver" android:exported="false"' in manifest and 'RECORD_AUDIO' not in manifest
assert 'SPARK_VOICE_CONCEPT_RU.md' in Path('ROADMAP_SPARK_RU.md').read_text()
print('PASS source wiring: visible-only timer update, actual schedule receipt, no microphone implementation')
PY
