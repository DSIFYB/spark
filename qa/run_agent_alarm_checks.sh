#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"; C="$T/compiler"; A="$T/sdk/android-35/android.jar"; J="$T/api-test-json.jar"
OUT="$(mktemp -d /tmp/spark-agent-alarm-XXXXXX)"; trap 'rm -rf "$OUT"' EXIT
S=app/src/main/java/dev/lumen/chat
java -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$C/stdlib.jar:$A:$J" qa/jvm/AgentAlarmChecks.kt "$S"/{AlarmIntent,AlarmLedger,SparkAlarms,SparkAlarmPlaybackService,SparkAlarmActivity,SparkAlarmReceipt,SparkAlarmReceiptCard,SparkDesignTokens}.kt -d "$OUT/checks.jar"
java -cp "$OUT/checks.jar:$C/stdlib.jar:$J:$A" dev.lumen.chat.AgentAlarmChecksKt
python3 - <<'PY'
from pathlib import Path
p=Path('app/src/main/java/dev/lumen/chat')
a=(p/'SparkAlarms.kt').read_text();m=(p/'MainActivity.kt').read_text();play=(p/'SparkAlarmPlaybackService.kt').read_text()
manifest=Path('app/src/main/AndroidManifest.xml').read_text()
assert 'setAlarmClock(' in a and 'canScheduleExactAlarms()' in a and 'PendingIntent.FLAG_IMMUTABLE' in a
assert 'createDeviceProtectedStorageContext()' in a and 'SparkAlarms.claim(context,id,at)' in a
assert all(x in manifest for x in ('android.permission.SCHEDULE_EXACT_ALARM','android.permission.VIBRATE','android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED','android:foregroundServiceType="systemExempted"'))
assert 'com.android.alarm.permission.SET_ALARM' not in manifest and 'USE_FULL_SCREEN_INTENT' not in manifest
f=m.split('private fun executeAgentAlarm(',1)[1].split('private fun sendDraft()',1)[0]
assert 'SparkAlarms.execute' in f and 'GenerationCoordinator.start' not in f and 'ApiClient' not in f
assert 'if(!consumeDraft&&isAgentChat(c.id)' in m and 'AgentAlarmIntent.parseCommand' in m
assert 'AlarmClock.ACTION_SET_ALARM' not in m
assert 'ringValid(this,claim)' in play and 'USAGE_ALARM' in play and 'STREAM_ALARM' in play and 'START_NOT_STICKY' in play
assert 'stopForeground(STOP_FOREGROUND_REMOVE)' in play and 'setFullScreenIntent' not in play
print('PASS: owned exact Android schedule, private source/notification stop, no API or retry replay (source audit)')
PY
