#!/usr/bin/env bash
# Independent output; production Android compile + offline existing and focused Agent tool fixtures.
set -euo pipefail
cd "$(dirname "$0")"
TC="${LUMEN_TOOLCHAIN:-/tmp/lumen-toolchain}"
S=../app/src/main/java/dev/lumen/chat
JSON="${LUMEN_ORG_JSON_JAR:-$TC/api-test-json.jar}"
OUT=.tmp/agent-ux
mkdir -p "$OUT"
java -Xmx1g -cp "$TC/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 11 -cp "$JSON:$TC/sdk/android-35/android.jar:$TC/compiler/stdlib.jar" -d "$OUT/checks.jar" "$S"/{AgentWeather,AgentWeatherActivity,AgentWeatherJobService,WeatherIntent,WeatherCityRanking,WeatherChatTool,AgentRoute,RouteActivity,RouteIntent,RouteChatTool,RouteChatCardView,Api,Reasoning,Data,SparkMascotView,SparkMascotAppearance,ApiWireJson,NativeToolContract,ConfirmedFileCommit,ChatStatePolicy,ApiCall,ApiDeadline,ApiDiagnostics,PartialGenerationJournal}.kt jvm/{WeatherIntentChecks,RouteIntentChecks,AgentUxChecks,MascotMotionChecks}.kt
for cls in WeatherIntentChecks RouteIntentChecks AgentUxChecks MascotMotionChecks; do java -cp "$OUT/checks.jar:$JSON:$TC/sdk/android-35/android.jar:$TC/compiler/stdlib.jar" dev.lumen.chat.${cls}Kt; done
# Source gate: explicit manual settings actions compare exact current schedule. No double dialog or stale result.
python3 - <<'PY'
from pathlib import Path
s=Path('../app/src/main/java/dev/lumen/chat/AgentWeatherActivity.kt').read_text()
assert s.count('AgentWeatherStore.enableIfCurrent(this,existing,')==1
assert 'AgentWeatherStore.disableIfCurrent(this,existing)' in s
assert 'if(restoredQuery==null&&configureOnly&&prefillCity!=null)search()' in s
assert 'override fun onSaveInstanceState(outState:Bundle)' in s
assert 'selected?.takeIf{resolvedQuery==text}' in s and 'outState.putInt(STATE_HOUR,chosenHour);outState.putInt(STATE_MINUTE,chosenMinute)' in s
assert 'if(!configureOnly)load(city)' in s
assert 'val old=pending;pending=null;old?.cancel()' in s
assert 'if(dead||pending!==call)return@runOnUiThread' in s
assert 'WeatherCityRanking.rank(parts.first,parts.second,items)' in s
assert 'if(pending!=null)return@rowButton' in s and 'isEnabled=city!=null&&pending==null' in s
assert 'setPositiveButton("Включить")' not in s
assert 'requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS)' in s
print('PASS schedule UI source gate: first-entry prefill once; recreation restores city/time without network; forecast selection loads forecast; stale result cancellation, one explicit enable, Android permission retained')
PY
