#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T="$(realpath "${LUMEN_TOOLCHAIN:-../spark-toolchain}")";APP="$(realpath "${1:-out/work/app.jar}")"; C="$T/compiler"; CP="$APP:$C/stdlib.jar:$T/api-test-json.jar:$T/sdk/android-35/android.jar"
OUT="$(mktemp -d)";trap 'rm -rf "$OUT"' EXIT
java -Xmx1g -cp "$C/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -classpath "$CP" -Xfriend-paths="$APP" qa/jvm/ExplicitLocal210Checks.kt qa/jvm/ApiDiagnostics210Checks.kt qa/jvm/AgentAlarmChecks.kt qa/jvm/WorkHost200Checks.kt qa/jvm/SparkModeMotion210Checks.kt -d "$OUT/checks.jar"
for suite in ExplicitLocal210Checks ApiDiagnostics210Checks AgentAlarmChecks SparkModeMotion210Checks; do java -cp "$OUT/checks.jar:$CP" "dev.lumen.chat.${suite}Kt"; done
java -cp "$OUT/checks.jar:$CP" dev.lumen.chat.WorkHost200ChecksKt app/src/main/java/dev/lumen/chat/WorkActivity.kt
python3 - <<'PY'
from pathlib import Path
m=Path('app/src/main/java/dev/lumen/chat/MainActivity.kt').read_text()
assert 'work().show(carrier,state,currentSettings=settings)' in m and 'mountConversationBody(host,view)' in m and 'mountConversationBody(host,outer)' in m
assert 'incoming.animate().alpha(1f).translationX(0f)' in m and 'finishModeMotion();pendingAlarmReceiptAnimation=null' in m
assert 'SparkApiDiagnostics.stopSnapshot()' in m and 'DIAGNOSTIC_EXPORT_REQUEST=85' in m and 'uri?.scheme!="content"' in m
assert 'startCheck(current,current.messages+pending.message,current.title,true)' in m and 'if(isAgentChat(c.id)&&latest.attachments.isEmpty()&&researchModeNext==ResearchMode.OFF)' in m
assert 'if(parsed is DirectToolIntent.Weather||parsed is DirectToolIntent.Route)return true' in m
assert 'SparkAlarmReceiptCard(this,alarm' in m and 'pendingAlarmReceiptAnimation=finalMessage.id' in m
print('PASS source integration — one native host, permission preflight, real receipt, explicit diagnostic export (not device interaction)')
PY
